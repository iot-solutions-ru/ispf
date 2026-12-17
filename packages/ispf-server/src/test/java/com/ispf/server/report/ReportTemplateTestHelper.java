package com.ispf.server.report;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

final class ReportTemplateTestHelper {

    private ReportTemplateTestHelper() {
    }

    static byte[] band(String text) throws IOException {
        try (var book = new org.apache.poi.hssf.usermodel.HSSFWorkbook();
             var out = new java.io.ByteArrayOutputStream()) {
            var sheet = book.createSheet("Data");
            sheet.createRow(0).createCell(0).setCellValue(text);
            var name = book.createName();
            name.setNameName("Band1");
            name.setRefersToFormula("Data!$A$1:$A$1");
            book.write(out);
            return out.toByteArray();
        }
    }

    static byte[] smokeTestTemplate() {
        try (InputStream input = ReportTemplateTestHelper.class.getResourceAsStream("/yarg/smoke-test.xls")) {
            if (input == null) {
                throw new IllegalStateException("Missing test resource /yarg/smoke-test.xls");
            }
            return input.readAllBytes();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
