package com.ispf.plugin.sim.io;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * First-worksheet (or named sheet) reader for simple XLSX workbooks: shared strings, inline
 * strings, and numeric cells. No styles, formulas, or external links.
 */
public final class XlsxTabularSource implements TabularSource {

    public static final String ID = "xlsx";
    /** Excel's last column is XFD (16 384). Wider refs are rejected before a row is padded. */
    static final int EXCEL_MAX_COLUMN = 16_384;
    /** Practical width for a tabular import. Far below XFD so one cell cannot allocate a huge row. */
    static final int MAX_TABLE_COLUMNS = 512;
    private static final int MAX_ROWS = 100_000;
    private static final int MAX_ZIP_ENTRIES = 64;
    private static final int MAX_UNCOMPRESSED_BYTES = 8 * 1024 * 1024;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public TabularTable read(InputStream in, String sheet) throws IOException {
        byte[] bytes = in.readAllBytes();
        Map<String, byte[]> files = unzip(bytes, sheet);
        if (files.isEmpty()) {
            return TabularTable.empty("xlsx", "not a zip/xlsx workbook");
        }
        List<String> shared = readSharedStrings(files.get("xl/sharedStrings.xml"));
        String sheetPath = resolveSheet(files, sheet);
        byte[] sheetXml = files.get(sheetPath);
        if (sheetXml == null) {
            return TabularTable.empty(sheetPath, "worksheet not found: " + sheetPath);
        }
        List<List<String>> grid = readSheet(sheetXml, shared);
        if (grid.isEmpty()) {
            return TabularTable.empty(sheetPath, "worksheet has no rows");
        }
        int width = 0;
        for (List<String> row : grid) {
            width = Math.max(width, row.size());
        }
        List<String> columns = new ArrayList<>();
        List<String> header = grid.getFirst();
        for (int c = 0; c < width; c++) {
            String name = c < header.size() ? header.get(c) : "";
            columns.add(name == null || name.isBlank() ? columnName(c) : name);
        }
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> errors = new ArrayList<>(TabularTable.duplicateColumnErrors(columns));
        int limit = Math.min(grid.size(), MAX_ROWS + 1);
        if (grid.size() > MAX_ROWS + 1) {
            errors.add("truncated to " + MAX_ROWS + " data rows");
        }
        for (int r = 1; r < limit; r++) {
            List<String> cells = grid.get(r);
            boolean blank = true;
            for (String cell : cells) {
                if (cell != null && !cell.isBlank()) {
                    blank = false;
                    break;
                }
            }
            if (blank) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (int c = 0; c < columns.size(); c++) {
                row.put(columns.get(c), c < cells.size() && cells.get(c) != null ? cells.get(c) : "");
            }
            rows.add(row);
        }
        return new TabularTable(sheetPath, columns, rows, errors);
    }

    private static String resolveSheet(Map<String, byte[]> files, String sheet) throws IOException {
        if (sheet == null || sheet.isBlank()) {
            if (files.containsKey("xl/worksheets/sheet1.xml")) {
                return "xl/worksheets/sheet1.xml";
            }
        }
        byte[] workbook = files.get("xl/workbook.xml");
        byte[] rels = files.get("xl/_rels/workbook.xml.rels");
        String wanted = sheet == null || sheet.isBlank() ? null : sheet;
        if (workbook == null || rels == null) {
            if (wanted != null) {
                throw new IOException("worksheet not found: " + wanted);
            }
            return "xl/worksheets/sheet1.xml";
        }
        Map<String, String> nameToRid = sheetNames(workbook);
        Map<String, String> ridToTarget = relationships(rels);
        String rid = null;
        if (wanted != null) {
            rid = nameToRid.get(wanted);
            if (rid == null) {
                for (var e : nameToRid.entrySet()) {
                    if (e.getKey().equalsIgnoreCase(wanted)) {
                        rid = e.getValue();
                        break;
                    }
                }
            }
            if (rid == null) {
                throw new IOException("worksheet not found: " + wanted);
            }
        } else if (!nameToRid.isEmpty()) {
            rid = nameToRid.values().iterator().next();
        }
        if (rid == null) {
            return "xl/worksheets/sheet1.xml";
        }
        String target = ridToTarget.get(rid);
        if (target == null) {
            return "xl/worksheets/sheet1.xml";
        }
        if (target.startsWith("/")) {
            target = target.substring(1);
        }
        if (!target.startsWith("xl/")) {
            target = "xl/" + target;
        }
        return target;
    }

    /**
     * Opens only the workbook index, shared strings, and the one requested sheet.
     * Other zip entries are never inflated, and the parts that are read share one uncompressed budget.
     */
    private static Map<String, byte[]> unzip(byte[] bytes, String sheet) throws IOException {
        Path tmp = Files.createTempFile("ispf-xlsx-", ".zip");
        try {
            Files.write(tmp, bytes);
            try (ZipFile zip = new ZipFile(tmp.toFile())) {
                return readNeeded(zip, sheet);
            }
        } catch (java.util.zip.ZipException ex) {
            return Map.of();
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Map<String, byte[]> readNeeded(ZipFile zip, String sheet) throws IOException {
        Map<String, ZipEntry> index = new LinkedHashMap<>();
        int entries = 0;
        Enumeration<? extends ZipEntry> all = zip.entries();
        while (all.hasMoreElements()) {
            ZipEntry entry = all.nextElement();
            entries++;
            if (entries > MAX_ZIP_ENTRIES) {
                throw new IOException("xlsx has too many entries");
            }
            String name = entry.getName().replace('\\', '/');
            if (!entry.isDirectory() && !name.contains("..")) {
                index.put(name, entry);
            }
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        int used = 0;
        used = copyEntry(zip, index, files, "xl/workbook.xml", used);
        used = copyEntry(zip, index, files, "xl/_rels/workbook.xml.rels", used);
        used = copyEntry(zip, index, files, "xl/sharedStrings.xml", used);
        String sheetPath = resolveSheet(files, sheet);
        if (neededZipEntry(sheetPath)) {
            copyEntry(zip, index, files, sheetPath, used);
        }
        return files;
    }

    private static int copyEntry(
            ZipFile zip, Map<String, ZipEntry> index, Map<String, byte[]> files, String name, int used
    ) throws IOException {
        ZipEntry entry = index.get(name);
        if (entry == null) {
            return used;
        }
        int budget = MAX_UNCOMPRESSED_BYTES - used;
        long declared = entry.getSize();
        if (budget <= 0 || (declared >= 0 && declared > budget)) {
            throw new IOException("xlsx uncompressed size exceeds limit");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] body = readLimited(in, budget);
            files.put(name, body);
            return used + body.length;
        }
    }

    private static byte[] readLimited(InputStream in, int budget) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > budget || total > MAX_UNCOMPRESSED_BYTES) {
                throw new IOException("xlsx uncompressed size exceeds limit");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static boolean neededZipEntry(String name) {
        return "xl/workbook.xml".equals(name)
                || "xl/_rels/workbook.xml.rels".equals(name)
                || "xl/sharedStrings.xml".equals(name)
                || (name.startsWith("xl/worksheets/") && name.endsWith(".xml") && !name.contains(".."));
    }

    private static List<String> readSharedStrings(byte[] xml) throws IOException {
        List<String> out = new ArrayList<>();
        if (xml == null) {
            return out;
        }
        XMLStreamReader reader = reader(xml);
        try {
            StringBuilder text = null;
            boolean inSi = false;
            int phonetic = 0;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("si".equals(local)) {
                        inSi = true;
                        text = new StringBuilder();
                        phonetic = 0;
                    } else if ("rPh".equals(local) && inSi) {
                        phonetic++;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && inSi && phonetic == 0 && text != null) {
                    text.append(reader.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("rPh".equals(local) && phonetic > 0) {
                        phonetic--;
                    } else if ("si".equals(local)) {
                        out.add(text == null ? "" : text.toString());
                        inSi = false;
                        text = null;
                        phonetic = 0;
                    }
                }
            }
        } catch (Exception ex) {
            throw new IOException("sharedStrings: " + ex.getMessage(), ex);
        }
        return out;
    }

    private static List<List<String>> readSheet(byte[] xml, List<String> shared) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        XMLStreamReader reader = reader(xml);
        try {
            List<String> row = null;
            String cellType = null;
            String cellRef = null;
            boolean inV = false;
            boolean inInline = false;
            int phonetic = 0;
            StringBuilder value = null;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("row".equals(local)) {
                        row = new ArrayList<>();
                        phonetic = 0;
                    } else if ("c".equals(local)) {
                        cellType = attr(reader, "t");
                        cellRef = attr(reader, "r");
                        value = new StringBuilder();
                        phonetic = 0;
                    } else if ("rPh".equals(local)) {
                        phonetic++;
                    } else if (("v".equals(local) || "t".equals(local)) && phonetic == 0) {
                        inV = true;
                    } else if ("is".equals(local)) {
                        inInline = true;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && inV && phonetic == 0 && value != null) {
                    value.append(reader.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("rPh".equals(local) && phonetic > 0) {
                        phonetic--;
                    } else if ("v".equals(local) || "t".equals(local)) {
                        inV = false;
                    } else if ("is".equals(local)) {
                        inInline = false;
                    } else if ("c".equals(local) && row != null) {
                        place(row, cellRef, cellText(cellType, value == null ? "" : value.toString(), shared, inInline));
                        cellType = null;
                        cellRef = null;
                        value = null;
                    } else if ("row".equals(local) && row != null) {
                        rows.add(row);
                        row = null;
                        if (rows.size() > MAX_ROWS + 1) {
                            break;
                        }
                    }
                }
            }
        } catch (Exception ex) {
            throw new IOException("worksheet: " + ex.getMessage(), ex);
        }
        return rows;
    }

    private static void place(List<String> row, String cellRef, String text) throws IOException {
        int index = columnIndex(cellRef);
        if (index >= MAX_TABLE_COLUMNS) {
            throw new IOException("table wider than " + MAX_TABLE_COLUMNS + " columns");
        }
        while (row.size() <= index) {
            row.add("");
        }
        row.set(index, text);
    }

    private static String cellText(String type, String raw, List<String> shared, boolean inline) {
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw.trim());
                return idx >= 0 && idx < shared.size() ? shared.get(idx) : raw;
            } catch (NumberFormatException ex) {
                return raw;
            }
        }
        return raw;
    }

    static int columnIndex(String cellRef) throws IOException {
        if (cellRef == null || cellRef.isBlank()) {
            return 0;
        }
        long n = 0;
        for (int i = 0; i < cellRef.length(); i++) {
            char ch = cellRef.charAt(i);
            int digit;
            if (ch >= 'A' && ch <= 'Z') {
                digit = ch - 'A' + 1;
            } else if (ch >= 'a' && ch <= 'z') {
                digit = ch - 'a' + 1;
            } else {
                break;
            }
            n = n * 26 + digit;
            if (n > EXCEL_MAX_COLUMN) {
                throw new IOException("column past XFD");
            }
        }
        if (n <= 0) {
            return 0;
        }
        if (n > MAX_TABLE_COLUMNS) {
            throw new IOException("table wider than " + MAX_TABLE_COLUMNS + " columns");
        }
        return (int) n - 1;
    }

    private static String columnName(int index) {
        int n = index + 1;
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.insert(0, (char) ('A' + (n % 26)));
            n /= 26;
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static Map<String, String> sheetNames(byte[] xml) throws IOException {
        Map<String, String> names = new LinkedHashMap<>();
        XMLStreamReader reader = reader(xml);
        try {
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamConstants.START_ELEMENT && "sheet".equals(reader.getLocalName())) {
                    String name = attr(reader, "name");
                    String rid = attr(reader, "id");
                    if (name != null && rid != null) {
                        names.put(name, rid);
                    }
                }
            }
        } catch (Exception ex) {
            throw new IOException(ex);
        }
        return names;
    }

    private static Map<String, String> relationships(byte[] xml) throws IOException {
        Map<String, String> rels = new LinkedHashMap<>();
        XMLStreamReader reader = reader(xml);
        try {
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamConstants.START_ELEMENT
                        && "Relationship".equals(reader.getLocalName())) {
                    String id = attr(reader, "Id");
                    String target = attr(reader, "Target");
                    if (id != null && target != null) {
                        rels.put(id, target);
                    }
                }
            }
        } catch (Exception ex) {
            throw new IOException(ex);
        }
        return rels;
    }

    private static XMLStreamReader reader(byte[] xml) throws IOException {
        try {
            XMLInputFactory factory = XMLInputFactory.newFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            return factory.createXMLStreamReader(new ByteArrayInputStream(xml));
        } catch (Exception ex) {
            throw new IOException(ex);
        }
    }

    private static String attr(XMLStreamReader reader, String local) {
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            if (local.equals(reader.getAttributeLocalName(i))) {
                return reader.getAttributeValue(i);
            }
        }
        return null;
    }
}
