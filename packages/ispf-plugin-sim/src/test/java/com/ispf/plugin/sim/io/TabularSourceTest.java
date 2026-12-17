package com.ispf.plugin.sim.io;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TabularSourceTest {

    @Test
    void csvQuotesAndRename() throws Exception {
        String csv = "name,note\n\"a,b\",\"say \"\"hi\"\"\"\n";
        TabularTable table = TabularSources.read("rows.csv", csv.getBytes(StandardCharsets.UTF_8), null,
                Map.of("note", "comment"));
        assertThat(table.columns()).containsExactly("name", "comment");
        assertThat(table.rows()).hasSize(1);
        assertThat(table.rows().getFirst().get("name")).isEqualTo("a,b");
        assertThat(table.rows().getFirst().get("comment")).isEqualTo("say \"hi\"");
        assertThat(table.errors()).isEmpty();
    }

    @Test
    void xlsxSharedStringSheet() throws Exception {
        byte[] xlsx = workbook();
        TabularTable table = TabularSources.read("book.xlsx", xlsx, "Data", Map.of());
        assertThat(table.columns()).containsExactly("id", "qty");
        assertThat(table.rows()).hasSize(1);
        assertThat(table.rows().getFirst().get("id")).isEqualTo("A");
        assertThat(table.rows().getFirst().get("qty")).isEqualTo("3");
    }

    @Test
    void duplicateCsvHeaderIsReported() {
        TabularTable table = CsvTabularSource.parse("a,a\n1,2\n");
        assertThat(table.errors()).anyMatch(error -> error.contains("duplicate column 'a'"));
    }

    @Test
    void renameCollisionIsReported() {
        TabularTable table = CsvTabularSource.parse("left,right\n1,2\n")
                .rename(Map.of("right", "left"));
        assertThat(table.errors()).anyMatch(error -> error.contains("duplicate column 'left'"));
    }

    @Test
    void xlsxZipBombIsRejected() {
        byte[] xlsx = zip(Map.of("xl/sharedStrings.xml", new byte[16 * 1024 * 1024]));
        assertThat(xlsx.length).isLessThan(2_000_000);
        assertThatThrownBy(() -> new XlsxTabularSource().read(new java.io.ByteArrayInputStream(xlsx), null))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("uncompressed size");
    }

    @Test
    void columnPastSheetWidthIsRejected() throws Exception {
        assertThatThrownBy(() -> XlsxTabularSource.columnIndex("XFD1"))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("512");
        assertThatThrownBy(() -> XlsxTabularSource.columnIndex("ZZZZZZZ1"))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("XFD");
        byte[] wide = sheetWithRef("ZZZZZZZ1");
        assertThatThrownBy(() -> TabularSources.read("wide.xlsx", wide, null, Map.of()))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("XFD");
    }

    @Test
    void namedSheetDoesNotInflateOtherSheetsOrSkippedEntries() throws Exception {
        byte[] bulky = new byte[7 * 1024 * 1024];
        Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put("[Content_Types].xml", "<Types></Types>".getBytes(StandardCharsets.UTF_8));
        entries.put("xl/workbook.xml", """
                <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="Bulk" sheetId="1" r:id="rId1"/>
                    <sheet name="Data" sheetId="2" r:id="rId2"/>
                  </sheets>
                </workbook>
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("xl/_rels/workbook.xml.rels", """
                <Relationships>
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Target="worksheets/sheet2.xml"/>
                </Relationships>
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("xl/sharedStrings.xml", """
                <sst><si><t>id</t></si><si><t>A</t></si></sst>
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("xl/worksheets/sheet1.xml", bulky);
        entries.put("xl/worksheets/sheet2.xml", """
                <worksheet><sheetData>
                  <row r="1"><c r="A1" t="s"><v>0</v></c></row>
                  <row r="2"><c r="A2" t="s"><v>1</v></c></row>
                </sheetData></worksheet>
                """.getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < 8; i++) {
            entries.put("xl/media/junk-" + i + ".bin", new byte[1024 * 1024]);
        }
        byte[] xlsx = zip(entries);
        assertThat(xlsx.length).isLessThan(2_000_000);
        TabularTable table = TabularSources.read("book.xlsx", xlsx, "Data", Map.of());
        assertThat(table.columns()).containsExactly("id");
        assertThat(table.rows()).hasSize(1);
        assertThat(table.rows().getFirst().get("id")).isEqualTo("A");
    }

    @Test
    void missingSheetIsAnError() {
        assertThatThrownBy(() -> TabularSources.read("book.xlsx", workbook(), "Missing", Map.of()))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("worksheet not found");
    }

    @Test
    void phoneticHintIsNotPartOfTheCell() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            put(zip, "xl/sharedStrings.xml", """
                    <sst><si><t>base</t><rPh><t>RUBY</t></rPh></si></sst>
                    """);
            put(zip, "xl/worksheets/sheet1.xml", """
                    <worksheet><sheetData>
                      <row r="1"><c r="A1" t="s"><v>0</v></c></row>
                      <row r="2"><c r="A2" t="inlineStr"><is><t>plain</t><rPh><t>HINT</t></rPh></is></c></row>
                    </sheetData></worksheet>
                    """);
        }
        TabularTable table = TabularSources.read("ph.xlsx", bos.toByteArray(), null, Map.of());
        assertThat(table.columns()).containsExactly("base");
        assertThat(table.rows().getFirst().get("base")).isEqualTo("plain");
        assertThat(table.rows().getFirst().get("base")).doesNotContain("RUBY").doesNotContain("HINT");
    }

    private static byte[] workbook() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            put(zip, "[Content_Types].xml", "<Types></Types>");
            put(zip, "xl/workbook.xml", """
                    <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>
                    """);
            put(zip, "xl/_rels/workbook.xml.rels", """
                    <Relationships>
                      <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            put(zip, "xl/sharedStrings.xml", """
                    <sst><si><t>id</t></si><si><t>qty</t></si><si><t>A</t></si></sst>
                    """);
            put(zip, "xl/worksheets/sheet1.xml", """
                    <worksheet><sheetData>
                      <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                      <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>3</v></c></row>
                    </sheetData></worksheet>
                    """);
        }
        return bos.toByteArray();
    }

    private static byte[] sheetWithRef(String ref) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            put(zip, "xl/worksheets/sheet1.xml", """
                    <worksheet><sheetData>
                      <row r="1"><c r="%s"><v>1</v></c></row>
                    </sheetData></worksheet>
                    """.formatted(ref));
        }
        return bos.toByteArray();
    }

    private static byte[] zip(Map<String, byte[]> entries) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bos)) {
                zip.setLevel(9);
                for (var entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            return bos.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void put(ZipOutputStream zip, String name, String xml) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(xml.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
