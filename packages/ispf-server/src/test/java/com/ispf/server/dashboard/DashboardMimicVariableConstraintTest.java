package com.ispf.server.dashboard;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.mimic.MimicService;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardMimicVariableConstraintTest {

    private static final DataSchema TEXT = DataSchema.builder("value")
            .field("value", FieldType.STRING)
            .build();

    private final DashboardService dashboardService =
            new DashboardService(mock(ObjectManager.class), null, new ObjectMapper(), null);
    private final MimicService mimicService = new MimicService(mock(ObjectManager.class), null);
    private final DashboardMimicVariableConstraint constraint =
            new DashboardMimicVariableConstraint(dashboardService, mimicService);

    @Test
    void blankDashboardAndMimicTitlesAreRejected() {
        PlatformObject dashboard = object(ObjectType.DASHBOARD);
        PlatformObject mimic = object(ObjectType.MIMIC);
        DataRecord spaces = DataRecord.single(TEXT, Map.of("value", "   "));
        IllegalArgumentException dashboardTitle = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(dashboard, "title", spaces)
        );
        IllegalArgumentException mimicTitle = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(mimic, "title", spaces)
        );
        assertEquals("title must not be blank", dashboardTitle.getMessage());
        assertEquals("title must not be blank", mimicTitle.getMessage());
    }

    @Test
    void unreadableLayoutAndDiagramAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(
                        object(ObjectType.DASHBOARD),
                        "layout",
                        DataRecord.single(TEXT, Map.of("value", "{"))
                )
        );
        IllegalArgumentException diagram = assertThrows(
                IllegalArgumentException.class,
                () -> constraint.validateAndNormalize(
                        object(ObjectType.MIMIC),
                        "diagram",
                        DataRecord.single(TEXT, Map.of("value", "{"))
                )
        );
        assertEquals("Invalid diagramJson string", diagram.getMessage());
    }

    @Test
    void readableTitleIsUnchanged() {
        PlatformObject dashboard = object(ObjectType.DASHBOARD);
        DataRecord title = DataRecord.single(TEXT, Map.of("value", "Pump"));
        assertSame(title, constraint.validateAndNormalize(dashboard, "title", title));
    }

    private static PlatformObject object(ObjectType type) {
        PlatformObject node = mock(PlatformObject.class);
        when(node.type()).thenReturn(type);
        return node;
    }
}
