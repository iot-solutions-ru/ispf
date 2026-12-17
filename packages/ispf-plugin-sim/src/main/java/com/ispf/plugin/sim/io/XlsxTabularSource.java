package com.ispf.plugin.sim.io;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * First-worksheet (or named sheet) reader for simple XLSX workbooks: shared strings, inline
 * strings, and numeric cells. No styles, formulas, or external links.
 */
public final class XlsxTabularSource implements TabularSource {

    public static final String ID = "xlsx";
    private static final int MAX_ROWS = 100_000;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public TabularTable read(InputStream in, String sheet) throws IOException {
        byte[] bytes = in.readAllBytes();
        Map<String, byte[]> files = unzip(bytes);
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
        List<String> errors = new ArrayList<>();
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
        if (workbook == null || rels == null) {
            return "xl/worksheets/sheet1.xml";
        }
        Map<String, String> nameToRid = sheetNames(workbook);
        Map<String, String> ridToTarget = relationships(rels);
        String wanted = sheet == null || sheet.isBlank() ? null : sheet;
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

    private static Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    files.put(entry.getName().replace('\\', '/'), zip.readAllBytes());
                }
                zip.closeEntry();
            }
        } catch (IOException ex) {
            return Map.of();
        }
        return files;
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
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("si".equals(local)) {
                        inSi = true;
                        text = new StringBuilder();
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && inSi && text != null) {
                    text.append(reader.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT && "si".equals(reader.getLocalName())) {
                    out.add(text == null ? "" : text.toString());
                    inSi = false;
                    text = null;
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
            StringBuilder value = null;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("row".equals(local)) {
                        row = new ArrayList<>();
                    } else if ("c".equals(local)) {
                        cellType = attr(reader, "t");
                        cellRef = attr(reader, "r");
                        value = new StringBuilder();
                    } else if ("v".equals(local) || "t".equals(local)) {
                        inV = true;
                    } else if ("is".equals(local)) {
                        inInline = true;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && inV && value != null) {
                    value.append(reader.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String local = reader.getLocalName();
                    if ("v".equals(local) || "t".equals(local)) {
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

    private static void place(List<String> row, String cellRef, String text) {
        int index = columnIndex(cellRef);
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

    static int columnIndex(String cellRef) {
        if (cellRef == null) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < cellRef.length(); i++) {
            char ch = cellRef.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                n = n * 26 + (ch - 'A' + 1);
            } else if (ch >= 'a' && ch <= 'z') {
                n = n * 26 + (ch - 'a' + 1);
            } else {
                break;
            }
        }
        return Math.max(0, n - 1);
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
