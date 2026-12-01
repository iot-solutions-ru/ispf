package com.ispf.server.tenant;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.alert.AlertRule;
import com.ispf.server.alert.AlertRuleService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.ObjectTreeLoadSyncService;
import com.ispf.server.platform.analytics.engine.AnalyticsTagCatalogService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression suite for the independent review of the core tenant tree isolation: mixed-case tenant ids,
 * LIKE wildcards in tenant ids, sync of canonical paths, fail-closed scope filter and async scope propagation.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true"
})
class TenantReviewHardeningE2ETest {

    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    private static final DataSchema EVENT_PAYLOAD = DataSchema.builder("overheatPayload")
            .field("value", FieldType.STRING)
            .build();

    @TestConfiguration
    @EnableAsync
    static class ProbeConfiguration {

        @Bean
        AsyncScopeProbe asyncScopeProbe() {
            return new AsyncScopeProbe();
        }

        @Bean
        ScopeProbeController scopeProbeController() {
            return new ScopeProbeController();
        }
    }

    static class AsyncScopeProbe {

        @Async
        public CompletableFuture<String> scope() {
            return CompletableFuture.completedFuture(ObjectTreeTenantContext.current().toString());
        }
    }

    @RestController
    static class ScopeProbeController {

        @GetMapping("/api/v1/auth/scope-probe/callable")
        public Callable<String> callable() {
            return () -> ObjectTreeTenantContext.current().toString();
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectManager objectManager;
    @Autowired
    private AlertRuleService alertRuleService;
    @Autowired
    private AnalyticsTagCatalogService analyticsTagCatalogService;
    @Autowired
    private TenantPlatformCatalogBootstrap catalogBootstrap;
    @Autowired
    private AsyncScopeProbe asyncScopeProbe;
    @MockitoSpyBean
    private ObjectTreeLoadSyncService loadSyncService;

    @Test
    void mixedCaseTenantBackgroundAlertStillEvaluatesInsideItsOwnPartition() {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 6);
        String tenant = "MixedCo" + suffix;
        catalogBootstrap.ensureTenantPlatformCatalog(tenant, tenant);

        String canonical = ObjectTreeTenantContext.callWithTenant(tenant, () ->
                createDevice("root.platform.devices", "sensor-m", 10.0));
        assertThat(canonical).isEqualTo("root.tenant." + tenant + ".platform.devices.sensor-m");

        AlertRule rule = ObjectTreeTenantContext.callWithTenant(tenant, () ->
                alertRuleService.create(new AlertRuleService.CreateAlertRuleRequest(
                        "mixed-case-high-" + suffix,
                        "root.platform.devices.sensor-m",
                        "temperature",
                        "self.temperature[\"value\"] > 50.0",
                        "mixedRaised",
                        null,
                        true,
                        false,
                        0,
                        false,
                        "HIGH",
                        false,
                        null,
                        null,
                        null,
                        null,
                        0,
                        0,
                        null,
                        null
                )));
        objectManager.setVariableValue(
                canonical,
                "temperature",
                DataRecord.single(DOUBLE_VALUE, Map.of("value", 95.0))
        );

        assertThat(ObjectTreeTenantContext.current().isUnscoped()).isTrue();
        alertRuleService.evaluateRule(alertRuleService.get(rule.id()));

        assertThat(alertRuleService.get(rule.id()).lastConditionMet()).isTrue();
    }

    @Test
    void historyCountOfATenantWithUnderscoreDoesNotCountNeighbouringTenants() {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 5);
        String neighbour = "x" + suffix + "axb";
        String wildcardTenant = "x" + suffix + "a_b";
        catalogBootstrap.ensureTenantPlatformCatalog(neighbour, neighbour);
        ObjectTreeTenantContext.runWithTenant(neighbour, () ->
                createDevice("root.platform.devices", "hist-dev", 1.0));

        long neighbourCount = ObjectTreeTenantContext.callWithTenant(neighbour, () ->
                analyticsTagCatalogService.countHistoryEnabledVariables(null));
        long wildcardCount = ObjectTreeTenantContext.callWithTenant(wildcardTenant, () ->
                analyticsTagCatalogService.countHistoryEnabledVariables(null));

        assertThat(neighbourCount).isGreaterThanOrEqualTo(1L);
        assertThat(wildcardCount).isZero();
    }

    @Test
    void syncFromDatabaseCanonicalizesVirtualPathsAndRefusesForeignOnes() {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 5);
        String tenant = "sync" + suffix;
        String other = "othr" + suffix;
        catalogBootstrap.ensureTenantPlatformCatalog(tenant, tenant);
        catalogBootstrap.ensureTenantPlatformCatalog(other, other);
        String canonical = ObjectTreeTenantContext.callWithTenant(tenant, () ->
                createDevice("root.platform.devices", "sync-dev", 3.0));
        String foreign = ObjectTreeTenantContext.callWithTenant(other, () ->
                createDevice("root.platform.devices", "sync-dev", 4.0));
        String virtual = "root.platform.devices.sync-dev";

        ObjectTreeTenantContext.runWithTenant(tenant, () -> {
            objectManager.syncPathFromDatabase(virtual);
            objectManager.reloadPathFromDatabase(virtual);
            objectManager.syncVariableFromDatabase(virtual, "temperature");
            objectManager.syncPathFromDatabase(foreign);
            objectManager.reloadPathFromDatabase(foreign);
            objectManager.syncVariableFromDatabase(foreign, "temperature");
            objectManager.syncPathFromDatabase("root.platform.devices..sync-dev");
            objectManager.syncPathFromDatabase("root.platform.devices/sync-dev");
        });

        verify(loadSyncService, atLeastOnce()).syncPathFromDatabase(eq(canonical));
        verify(loadSyncService, atLeastOnce()).reloadPathFromDatabase(eq(canonical));
        verify(loadSyncService, atLeastOnce()).syncVariableFromDatabase(eq(canonical), eq("temperature"));
        verify(loadSyncService, never()).syncPathFromDatabase(eq(virtual));
        verify(loadSyncService, never()).reloadPathFromDatabase(eq(virtual));
        verify(loadSyncService, never()).syncVariableFromDatabase(eq(virtual), eq("temperature"));
        verify(loadSyncService, never()).syncPathFromDatabase(eq(foreign));
        verify(loadSyncService, never()).reloadPathFromDatabase(eq(foreign));
        verify(loadSyncService, never()).syncVariableFromDatabase(eq(foreign), eq("temperature"));
        verify(loadSyncService, never()).syncPathFromDatabase(eq("root.platform.devices..sync-dev"));
        verify(loadSyncService, never()).syncPathFromDatabase(eq("root.platform.devices/sync-dev"));

        objectManager.syncPathFromDatabase(virtual);
        verify(loadSyncService).syncPathFromDatabase(eq(virtual));
    }

    @Test
    void multiTenantDeploymentFailsClosedForUsersWithoutTenantAssignment() throws Exception {
        String suffix = Long.toHexString(System.nanoTime()).substring(0, 6);
        String adminToken = login("admin", "admin");
        createTenant(adminToken, "fc" + suffix, "fc-secret");

        String operatorToken = login("operator", "operator");
        mockMvc.perform(get("/api/v1/objects/search").param("q", "zzz-none")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/objects/search").param("q", "zzz-none")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        String tenantToken = login("fc" + suffix + "-admin", "fc-secret");
        mockMvc.perform(get("/api/v1/objects/search").param("q", "zzz-none")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk());
    }

    @Test
    void asyncAnnotatedAndMvcCallableWorkRunInTheSubmittersScopeOnly() throws Exception {
        String scoped = ObjectTreeTenantContext.callWithTenant("alpha-async", () -> {
            try {
                return asyncScopeProbe.scope().get();
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
        assertThat(scoped).isEqualTo("TENANT(alpha-async)");
        assertThat(asyncScopeProbe.scope().get()).isEqualTo("UNSCOPED");

        String suffix = Long.toHexString(System.nanoTime()).substring(0, 6);
        String adminToken = login("admin", "admin");
        createTenant(adminToken, "cb" + suffix, "cb-secret");
        String tenantToken = login("cb" + suffix + "-admin", "cb-secret");

        MvcResult started = mockMvc.perform(get("/api/v1/auth/scope-probe/callable")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("TENANT(cb" + suffix + ")"));

        MvcResult adminStarted = mockMvc.perform(get("/api/v1/auth/scope-probe/callable")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(adminStarted))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string("UNSCOPED"));
    }

    private String createDevice(String parentPath, String name, double initialTemp) {
        PlatformObject created = objectManager.create(parentPath, name, ObjectType.DEVICE, name, "", null);
        String canonical = created.path();
        objectManager.createVariable(
                canonical,
                "temperature",
                DOUBLE_VALUE,
                true,
                true,
                DataRecord.single(DOUBLE_VALUE, Map.of("value", initialTemp)),
                true,
                7
        );
        objectManager.upsertEvent(canonical, new EventDescriptor(
                "overheat",
                "Overheat",
                EVENT_PAYLOAD,
                EventLevel.WARNING
        ));
        return canonical;
    }

    private void createTenant(String adminToken, String tenantId, String password) throws Exception {
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "displayName": "%s",
                                  "enabled": true,
                                  "adminPassword": "%s"
                                }
                                """.formatted(tenantId, tenantId, password)))
                .andExpect(status().isOk());
    }

    private String login(String username, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "username": "%s", "password": "%s" }
                                """.formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        return login.getResponse().getContentAsString()
                .replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }
}
