package com.ispf.server.object;

import com.ispf.core.binding.BindingActivators;
import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.platform.analytics.engine.AnalyticsTagCatalogService;
import com.ispf.server.platform.analytics.formula.BindingFormulaResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BindingRulesServiceMissingContextPathTest {

    private static final String DASHBOARD = "root.platform.dashboards.ctx-proof";

    @Mock
    private ObjectManager objectManager;

    @Mock
    private PlatformObject dashboard;

    @Mock
    private BindingFormulaResolver bindingFormulaResolver;

    @Mock
    private BindingPeriodicScheduleRegistry periodicScheduleRegistry;

    @Mock
    private BindingPeriodicScheduler periodicScheduler;

    @Mock
    private AnalyticsTagCatalogService tagCatalogService;

    @Test
    void objectTreePathIsRejectedAsContextTarget() {
        stubDashboard();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service().saveRules(DASHBOARD, List.of(contextRule("root.platform.devices.ctx-missing")))
        );
        assertEquals("Unknown context path root: root", error.getMessage());
        verify(objectManager, never()).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void singleSegmentContextPathIsRejected() {
        stubDashboard();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service().saveRules(DASHBOARD, List.of(contextRule("params")))
        );
        assertEquals("Invalid context path: params", error.getMessage());
        verify(objectManager, never()).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void blankSegmentContextPathIsRejected() {
        stubDashboard();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service().saveRules(DASHBOARD, List.of(contextRule("params.")))
        );
        assertEquals("Invalid context path: params.", error.getMessage());
        verify(objectManager, never()).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void paramsModeContextPathIsAccepted() {
        stubDashboard();
        assertDoesNotThrow(() -> service().saveRules(DASHBOARD, List.of(contextRule("params.mode"))));
        verify(objectManager).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void widgetsVisibleContextPathIsAccepted() {
        stubDashboard();
        assertDoesNotThrow(
                () -> service().saveRules(DASHBOARD, List.of(contextRule("widgets.alarm-panel.visible")))
        );
        verify(objectManager).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void paddedContextPathIsTrimmedOnSave() throws Exception {
        stubDashboard();
        ObjectMapper mapper = new ObjectMapper();
        BindingRulesService service = new BindingRulesService(
                objectManager,
                mapper,
                periodicScheduleRegistry,
                periodicScheduler,
                null,
                null,
                null,
                bindingFormulaResolver,
                tagCatalogService
        );

        service.saveRules(DASHBOARD, List.of(contextRule("  params. mode  ")));

        ArgumentCaptor<com.ispf.core.model.DataRecord> recordCaptor =
                ArgumentCaptor.forClass(com.ispf.core.model.DataRecord.class);
        verify(objectManager).upsertSystemVariable(any(), any(), any(), recordCaptor.capture());
        String json = String.valueOf(recordCaptor.getValue().firstRow().get("value"));
        assertTrue(json.contains("\"path\":\"params.mode\""), json);
    }

    @Test
    void allowingUnresolvedKeepsLegacyAndPlaceholderContextPaths() {
        stubDashboard();
        BindingRule legacy = contextRule("root.platform.devices.old");
        BindingRule placeholder = contextRule("${root}.mode");
        assertDoesNotThrow(
                () -> service().saveRulesAllowingUnresolvedPlaceholders(DASHBOARD, List.of(legacy, placeholder))
        );
        verify(objectManager).upsertSystemVariable(any(), any(), any(), any());
    }

    @Test
    void liveSaveStillRejectsLegacyContextPath() {
        stubDashboard();
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> service().saveRules(DASHBOARD, List.of(contextRule("root.platform.devices.old")))
        );
        assertEquals("Unknown context path root: root", error.getMessage());
        verify(objectManager, never()).upsertSystemVariable(any(), any(), any(), any());
    }

    private void stubDashboard() {
        when(objectManager.require(DASHBOARD)).thenReturn(dashboard);
        // Reject paths throw in normalizeRules before DASHBOARD-type / persist reads these.
        lenient().when(dashboard.type()).thenReturn(ObjectType.DASHBOARD);
        lenient().when(dashboard.getVariable(BindingRulesConstants.RULES_VARIABLE)).thenReturn(Optional.empty());
        // Reject paths throw before formula resolve.
        lenient().when(bindingFormulaResolver.resolve(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private BindingRulesService service() {
        return new BindingRulesService(
                objectManager,
                new ObjectMapper(),
                periodicScheduleRegistry,
                periodicScheduler,
                null,
                null,
                null,
                bindingFormulaResolver,
                tagCatalogService
        );
    }

    private static BindingRule contextRule(String path) {
        return new BindingRule(
                "ctx",
                "ctx",
                false,
                0,
                new BindingActivators(false, List.of(), null, 0),
                "",
                "false",
                new BindingTarget("context", null, "value", path, null)
        );
    }
}
