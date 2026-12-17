package com.ispf.server.report;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class ReportExternalFieldTest {

    private static final DataSchema STRING = DataSchema.builder("text").field("value", FieldType.STRING).build();
    private static final String REPORT = "root.platform.reports.kit";
    private static final String SOURCE = "root.platform.data-sources.kit-ds";

    @Mock
    private ObjectManager objectManager;
    @Mock
    private ReportTemplateStore templateStore;
    @Mock
    private TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    private ObjectTree tree;
    private PlatformObject report;
    private ReportService service;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        report = new PlatformObject("kit", REPORT, ObjectType.REPORT, "kit", "", null);
        tree.register(report);
        tree.register(new PlatformObject("ds", SOURCE, ObjectType.DATA_SOURCE, "ds", "", null));
        lenient().when(objectManager.tree()).thenReturn(tree);
        lenient().when(tenantLocalDataAccessGuard.requireAllowedDataSourceLookupPath(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        service = new ReportService(
                objectManager,
                null,
                null,
                null,
                null,
                null,
                templateStore,
                null,
                null,
                null,
                null,
                new ObjectMapper(),
                null,
                tenantLocalDataAccessGuard,
                null,
                null
        );
    }

    @Test
    void unreadableMetadataIsRejected() {
        assertEquals(
                "Invalid report columns JSON",
                rejection("columns", "{")
        );
        assertEquals(
                "Invalid report parameters JSON",
                rejection("parameters", "{")
        );
        assertEquals(
                "Invalid defaultParameters JSON",
                rejection("defaultParameters", "{")
        );
    }

    @Test
    void blankColumnAndParameterAreRejected() {
        assertEquals(
                "Report column field is required",
                rejection("columns", "[{\"field\":\" \",\"label\":\"x\"}]")
        );
        assertEquals(
                "Report parameter name is required",
                rejection("parameters", "[\" \"]")
        );
    }

    @Test
    void blankTitleAndBadLayoutAndFormatAreRejected() {
        assertEquals("Report title is required", rejection("title", "   "));
        assertEquals("Invalid layout JSON", rejection("layout", "{"));
        assertEquals("Unsupported template format: exe", rejection("templateFormat", "exe"));
    }

    @Test
    void missingDataSourceIsRejectedAndBlankStaysAllowed() {
        assertEquals(
                "Unknown data source: root.platform.data-sources.missing",
                rejection("dataSourcePath", "root.platform.data-sources.missing")
        );
        service.validateExternalReportField(report, "dataSourcePath", text(""));
        service.validateExternalReportField(report, "dataSourcePath", text(SOURCE));
    }

    @Test
    void blankTreeSelectorIsRejectedOnlyForTreeReports() {
        assertEquals("", stored("devicePathPattern", "   "));
        report.addVariable(new Variable(
                "reportType",
                STRING,
                true,
                true,
                text("tree-variables")
        ));
        assertEquals(
                "Report devicePathPattern is required for tree-variables reports",
                rejection("devicePathPattern", "   ")
        );
        assertEquals(
                "Report variableName is required for tree-variables reports",
                rejection("variableName", "   ")
        );
    }

    @Test
    void paddedTitleFormatSourceAndParameterNamesAreNormalized() {
        assertEquals("Kit", stored("title", "  Kit  "));
        assertEquals("xlsx", stored("templateFormat", "XLSX"));
        assertEquals("xlsx", stored("templateFormat", "  XLSX  "));
        assertEquals(SOURCE, stored("dataSourcePath", "  " + SOURCE + "  "));
        assertEquals("", stored("dataSourcePath", "   "));
        assertEquals("[\"id\"]", stored("parameters", "[\"  id  \"]"));
        assertEquals("root.platform.devices.", stored("devicePathPattern", "  root.platform.devices.  "));
    }

    @Test
    void jsonNullMetadataIsRejected() {
        assertEquals("Invalid report columns JSON", rejection("columns", "null"));
        assertEquals("Invalid report columns JSON", rejection("columns", "[null]"));
        assertEquals("Invalid report parameters JSON", rejection("parameters", "null"));
        assertEquals("Invalid report parameters JSON", rejection("parameters", "[null]"));
        assertEquals("Invalid defaultParameters JSON", rejection("defaultParameters", "null"));
    }

    @Test
    void directColumnWriteRetainsSummaryReferences() {
        String layout = """
                {"ispfSummaryV1":{"operation":"sum","field":"power","group":"",
                "decimals":2,"label":"Power","totalLabel":"Total"}}
                """;
        report.addVariable(new Variable("layout", STRING, true, true, text(layout)));
        String valid = "[{\"field\":\"power\",\"label\":\"Output\"}]";
        assertEquals(valid, stored("columns", valid));
        assertEquals("Select an existing report column for the summary",
                rejection("columns", valid.replace("power", "voltage")));
    }

    @Test
    void previouslyStoredInvalidLayoutIsKept() {
        report.addVariable(new Variable("layout", STRING, true, true, text("{")));

        assertEquals("{", stored("layout", "{"));
        assertEquals("Invalid layout JSON", rejection("layout", "{ "));
    }

    @Test
    void treeReportTypeRequiresStoredSelectors() {
        assertEquals(
                "Report devicePathPattern is required for tree-variables reports",
                rejection("reportType", "tree-variables")
        );
        assertEquals(
                "Report devicePathPattern is required for tree-variables reports",
                rejection("reportType", " tree-variables ")
        );
        report.addVariable(new Variable(
                "devicePathPattern", STRING, true, true, text("root.platform.devices.")));
        report.addVariable(new Variable("variableName", STRING, true, true, text("temp")));

        assertEquals("tree-variables", stored("reportType", " tree-variables "));
        assertEquals("sql", stored("reportType", " sql "));
    }

    private String rejection(String name, String value) {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service.validateExternalReportField(report, name, text(value))
        );
        return exception.getMessage();
    }

    private String stored(String name, String value) {
        DataRecord normalized = service.validateExternalReportField(report, name, text(value));
        return String.valueOf(normalized.firstRow().get("value"));
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING, Map.of("value", value));
    }
}
