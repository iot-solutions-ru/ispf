package com.ispf.server.platform.analytics.engine;

import com.ispf.core.binding.BindingActivators;
import com.ispf.core.binding.BindingRule;
import com.ispf.core.binding.BindingRuleKind;
import com.ispf.core.binding.BindingTarget;
import com.ispf.core.binding.BindingVariableRef;
import com.ispf.server.config.AnalyticsProperties;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.platform.analytics.catalog.AnalyticsTagLineageService;
import com.ispf.server.platform.analytics.catalog.HistorianRuleMetaService;
import com.ispf.server.platform.analytics.pack.AnalyticsExtensionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalyticsTagCatalogServiceTest {

    private static final String DEVICE_A = "root.platform.devices.device-a";
    private static final String DEVICE_B = "root.platform.devices.device-b";

    @Mock
    private com.ispf.server.object.ObjectManager objectManager;
    @Mock
    private BindingRulesService bindingRulesService;
    @Mock
    private AnalyticsTagLineageService lineageService;
    @Mock
    private AnalyticsScheduleRegistry scheduleRegistry;
    @Mock
    private HistorianRuleMetaService historianRuleMetaService;
    @Mock
    private AnalyticsExtensionRegistry extensionRegistry;
    @Mock
    private JdbcTemplate jdbcTemplate;

    private AnalyticsTagCatalogService catalogService;

    @BeforeEach
    void setUp() {
        catalogService = new AnalyticsTagCatalogService(
                objectManager,
                bindingRulesService,
                new AnalyticsProperties(60_000L, true, true, 60_000L, false, 60_000L, 7, 20, 3000, 600),
                lineageService,
                scheduleRegistry,
                historianRuleMetaService,
                extensionRegistry,
                jdbcTemplate
        );
        org.mockito.Mockito.lenient().when(objectManager.isInitialized()).thenReturn(true);
        org.mockito.Mockito.lenient().when(extensionRegistry.registeredFunctions()).thenReturn(List.of());
        org.mockito.Mockito.lenient().when(jdbcTemplate.queryForList(any(String.class), eq(String.class), any()))
                .thenReturn(List.of(DEVICE_A, DEVICE_B));
    }

    @Test
    void skipsCatalogScanUntilObjectManagerInitialized() {
        when(objectManager.isInitialized()).thenReturn(false);

        assertThat(catalogService.listAllTagDefinitions()).isEmpty();

        verify(jdbcTemplate, org.mockito.Mockito.never())
                .queryForList(any(String.class), eq(String.class), any());
        verify(bindingRulesService, org.mockito.Mockito.never()).listRules(any());
    }

    @Test
    void usesBindingRulesIndexInsteadOfFullTreeScan() {
        when(bindingRulesService.listRules(DEVICE_A)).thenReturn(List.of());
        when(bindingRulesService.listRules(DEVICE_B)).thenReturn(List.of());

        catalogService.listAllTagDefinitions();

        verify(jdbcTemplate).queryForList(any(String.class), eq(String.class), any());
        verify(bindingRulesService).listRules(DEVICE_A);
        verify(bindingRulesService).listRules(DEVICE_B);
        verify(objectManager, org.mockito.Mockito.never()).tree();
    }

    @Test
    void countsHistoryEnabledVariablesUnderPathPrefix() {
        when(jdbcTemplate.queryForObject(any(String.class), eq(Long.class), eq(DEVICE_A), eq(DEVICE_A + ".%")))
                .thenReturn(42L);

        assertThat(catalogService.countHistoryEnabledVariables(DEVICE_A)).isEqualTo(42L);
    }

    @Test
    void tenantCountEscapesLikeWildcardsInTenantIdAndPrefix() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> arg = ArgumentCaptor.forClass(Object.class);
        when(jdbcTemplate.queryForObject(sql.capture(), eq(Long.class), arg.capture())).thenReturn(0L);

        com.ispf.core.object.ObjectTreeTenantContext.runWithTenant("a_b", () ->
                assertThat(catalogService.countHistoryEnabledVariables(null)).isZero());

        assertThat(sql.getValue()).contains("LIKE ? ESCAPE '!'");
        assertThat(arg.getValue()).isEqualTo("root.tenant.a!_b.%");
    }

    @Test
    void prefixCountEscapesLikeWildcardsInThePrefix() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> like = ArgumentCaptor.forClass(Object.class);
        when(jdbcTemplate.queryForObject(sql.capture(), eq(Long.class), any(Object.class), like.capture()))
                .thenReturn(0L);

        catalogService.countHistoryEnabledVariables("root.platform.devices.dev_1%");

        assertThat(sql.getValue()).contains("LIKE ? ESCAPE '!'");
        assertThat(like.getValue()).isEqualTo("root.platform.devices.dev!_1!%.%");
    }

    @Test
    void countsAllHistoryEnabledVariablesWhenPrefixBlank() {
        when(jdbcTemplate.queryForObject(any(String.class), eq(Long.class))).thenReturn(7L);

        assertThat(catalogService.countHistoryEnabledVariables("")).isEqualTo(7L);
        assertThat(catalogService.countHistoryEnabledVariables(null)).isEqualTo(7L);
    }

    @Test
    void objectPathsQueryJoinsObjectNodesToSkipOrphans() {
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.queryForList(sqlCaptor.capture(), eq(String.class), any()))
                .thenReturn(List.of());

        catalogService.listAllTagDefinitions();

        String sql = sqlCaptor.getValue().replaceAll("\\s+", " ").toLowerCase();
        assertThat(sql).contains("join object_nodes");
        assertThat(sql).contains("n.path = v.object_path");
    }

    @Test
    void doesNotCacheEmptyCatalog() {
        when(bindingRulesService.listRules(DEVICE_A)).thenReturn(List.of());
        when(bindingRulesService.listRules(DEVICE_B)).thenReturn(List.of());

        catalogService.listAllTagDefinitions();
        catalogService.listAllTagDefinitions();

        verify(bindingRulesService, times(2)).listRules(DEVICE_A);
        verify(bindingRulesService, times(2)).listRules(DEVICE_B);
    }

    @Test
    void cachesCompiledCatalogUntilInvalidated() {
        BindingRule historianRule = historianAvgRule("rule-a");
        when(bindingRulesService.listRules(DEVICE_A)).thenReturn(List.of(historianRule));
        when(bindingRulesService.listRules(DEVICE_B)).thenReturn(List.of());

        var first = catalogService.listAllTagDefinitions();
        var second = catalogService.listAllTagDefinitions();

        assertThat(first).isNotEmpty();
        assertThat(second).isSameAs(first);
        verify(bindingRulesService, times(1)).listRules(DEVICE_A);
        verify(bindingRulesService, times(1)).listRules(DEVICE_B);

        catalogService.invalidateCatalog();
        catalogService.listAllTagDefinitions();

        verify(bindingRulesService, times(2)).listRules(DEVICE_A);
        verify(bindingRulesService, times(2)).listRules(DEVICE_B);
    }

    @Test
    void failedObjectIsNamedInCatalogSkipsAndOtherTagsRemain() {
        when(bindingRulesService.listRules(DEVICE_A)).thenReturn(List.of(historianAvgRule("rule-a")));
        when(bindingRulesService.listRules(DEVICE_B))
                .thenThrow(new IllegalArgumentException("Invalid binding rules JSON: boom"));

        var tags = catalogService.listAllTagDefinitions();

        assertThat(tags).hasSize(1);
        assertThat(tags.getFirst().objectPath()).isEqualTo(DEVICE_A);
        assertThat(catalogService.lastCatalogSkips()).containsExactly(
                new AnalyticsTagCatalogService.CatalogSkip(DEVICE_B, "Invalid binding rules JSON: boom")
        );

        catalogService.listAllTagDefinitions();
        assertThat(catalogService.lastCatalogSkips()).containsExactly(
                new AnalyticsTagCatalogService.CatalogSkip(DEVICE_B, "Invalid binding rules JSON: boom")
        );
        verify(bindingRulesService, times(1)).listRules(DEVICE_B);
    }

    private static BindingRule historianAvgRule(String id) {
        return new BindingRule(
                id,
                id,
                true,
                0,
                BindingRuleKind.HISTORIAN,
                new BindingActivators(false, List.of(new BindingVariableRef(DEVICE_A, "temperature")), null, 60_000L, false, false),
                "",
                "avg(" + DEVICE_A + "/temperature, 1h)",
                new BindingTarget("variable", "avg-temp", "value", null, null),
                "1h",
                null
        );
    }
}
