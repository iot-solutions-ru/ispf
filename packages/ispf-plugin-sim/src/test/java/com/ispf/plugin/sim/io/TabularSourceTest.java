package com.ispf.plugin.sim.io;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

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

    private static void put(ZipOutputStream zip, String name, String xml) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(xml.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
