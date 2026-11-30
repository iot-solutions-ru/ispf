package com.ispf.server.report;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportServiceBlankParameterTest {

    @Test
    void blankParameterNameIsRejected() {
        IllegalArgumentException whitespace = assertThrows(
                IllegalArgumentException.class,
                () -> ReportService.requireParameterNames(List.of(" "))
        );
        assertEquals("Report parameter name is required", whitespace.getMessage());

        IllegalArgumentException empty = assertThrows(
                IllegalArgumentException.class,
                () -> ReportService.requireParameterNames(List.of(""))
        );
        assertEquals("Report parameter name is required", empty.getMessage());

        IllegalArgumentException nullEntry = assertThrows(
                IllegalArgumentException.class,
                () -> ReportService.requireParameterNames(Arrays.asList("from", null))
        );
        assertEquals("Report parameter name is required", nullEntry.getMessage());
    }

    @Test
    void parameterNamesAreTrimmed() {
        assertNull(ReportService.requireParameterNames(null));
        assertEquals(List.of("from", "to"), ReportService.requireParameterNames(List.of(" from ", "to")));
    }
}
