package com.ispf.server.report;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportServiceNonscalarDefaultTest {

    @Test
    void nonscalarDefaultIsRejected() {
        IllegalArgumentException object = assertThrows(
                IllegalArgumentException.class,
                () -> ReportSqlQuery.requireScalarDefaults(Map.of("p", Map.of("n", 1)))
        );
        assertEquals("Report parameter p must be a scalar value", object.getMessage());

        IllegalArgumentException list = assertThrows(
                IllegalArgumentException.class,
                () -> ReportSqlQuery.requireScalarDefaults(Map.of("p", List.of(1)))
        );
        assertEquals("Report parameter p must be a scalar value", list.getMessage());
    }

    @Test
    void scalarDefaultsAreAccepted() {
        assertDoesNotThrow(() -> ReportSqlQuery.requireScalarDefaults(null));
        assertDoesNotThrow(() -> ReportSqlQuery.requireScalarDefaults(Map.of(
                "n", 1,
                "flag", true,
                "label", "ready"
        )));
    }
}
