package com.ispf.server.report;

import com.ispf.server.report.ReportService.ReportColumn;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportServiceBlankColumnTest {

    @Test
    void blankColumnFieldIsRejected() {
        IllegalArgumentException blank = assertThrows(
                IllegalArgumentException.class,
                () -> ReportService.requireColumnFields(List.of(new ReportColumn(" ", "Label")))
        );
        assertEquals("Report column field is required", blank.getMessage());

        IllegalArgumentException empty = assertThrows(
                IllegalArgumentException.class,
                () -> ReportService.requireColumnFields(List.of(new ReportColumn("", "")))
        );
        assertEquals("Report column field is required", empty.getMessage());
    }

    @Test
    void blankLabelWithFieldIsAllowed() {
        assertDoesNotThrow(() ->
                ReportService.requireColumnFields(List.of(new ReportColumn("value", ""))));
        assertDoesNotThrow(() -> ReportService.requireColumnFields(null));
    }
}
