package com.ispf.server.dashboard;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.mimic.MimicService;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Dashboard {@code layout} and {@code title} writes, and mimic {@code diagram} and {@code title}
 * writes, use the same checks as the layout, diagram, and title save. The class lives in the
 * dashboard package and covers both object types.
 */
@Component
public class DashboardMimicVariableConstraint implements ObjectVariableConstraint {

    private final DashboardService dashboardService;
    private final MimicService mimicService;

    public DashboardMimicVariableConstraint(DashboardService dashboardService, MimicService mimicService) {
        this.dashboardService = dashboardService;
        this.mimicService = mimicService;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        if (node == null || variableName == null) {
            return false;
        }
        if (node.type() == ObjectType.DASHBOARD) {
            return "layout".equals(variableName) || "title".equals(variableName);
        }
        return node.type() == ObjectType.MIMIC
                && ("diagram".equals(variableName) || "title".equals(variableName));
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        if ("title".equals(variableName)) {
            return requireTitle(value);
        }
        if (node.type() == ObjectType.DASHBOARD) {
            return requireLayout(value);
        }
        return requireDiagram(value);
    }

    private static DataRecord requireTitle(DataRecord value) {
        Object raw = rawValue(value);
        if (raw instanceof CharSequence text && text.toString().isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        return value;
    }

    private DataRecord requireLayout(DataRecord value) {
        Object raw = rawValue(value);
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Invalid layout JSON");
        }
        String stored = dashboardService.layoutTextForStore(text);
        if (stored.equals(text)) {
            return value;
        }
        return DataRecord.single(value.schema(), Map.of("value", stored));
    }

    private DataRecord requireDiagram(DataRecord value) {
        Object raw = rawValue(value);
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Invalid diagramJson string");
        }
        mimicService.requireDiagramJson(text);
        return value;
    }

    private static Object rawValue(DataRecord value) {
        if (value == null || value.rowCount() == 0) {
            return null;
        }
        return value.firstRow().get("value");
    }
}
