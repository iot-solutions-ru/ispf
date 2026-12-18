package com.ispf.server.sim;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimRunArchiveControllerTest {
    @Test
    void checksOnlyTopLevelJobOverrides() {
        var controller = new SimRunArchiveController(null, null, null, null, null,
                new tools.jackson.databind.ObjectMapper(), null);
        assertTrue(controller.standardWindow("{\"params\":{\"horizonMinutes\":1,\"timeOriginMinutes\":2}}"));
        assertFalse(controller.standardWindow("{\"horizonMinutes\":1}"));
        assertFalse(controller.standardWindow("{\"timeOriginMinutes\":0}"));
        assertFalse(controller.standardWindow("invalid"));
    }

    @Test
    void mapsClobAndNormalizesColumnLabels() {
        var db = new org.springframework.jdbc.core.JdbcTemplate(
                new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:simrows"));
        var row = db.queryForObject("SELECT CAST('{}' AS CLOB) AS PARAMS_JSON", SimSql.ROW);
        org.junit.jupiter.api.Assertions.assertEquals(Map.of("params_json", "{}"), row);
    }

    private SimInputs inputs(double x, int stock, int model, int scenario) {
        return new SimInputs("model", UUID.randomUUID().toString(), "adapter",
                Map.of("scenarios", scenario, "logic", model), Map.of("x", x),
                Map.of("stock", stock), List.of(), List.of(), 0);
    }

    @Test
    void ignoresCaptureTimeAndPresetEditsButRequiresIdenticalExecutionInputs() {
        var current = inputs(2, 3, 4, 5);
        assertTrue(SimRunArchiveController.matches(current, inputs(2, 3, 4, 6)));
        assertFalse(SimRunArchiveController.matches(current, inputs(3, 3, 4, 5)));
        assertFalse(SimRunArchiveController.matches(current, inputs(2, 4, 4, 5)));
        assertFalse(SimRunArchiveController.matches(current, inputs(2, 3, 5, 5)));
        assertFalse(SimRunArchiveController.matches(current, null));
    }
}
