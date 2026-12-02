package com.ispf.server.application;

import com.ispf.server.application.bundle.ApplicationBundleDeployService.BundleBlueprint;
import com.ispf.server.application.bundle.BundleArtifactDeployers;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.application.data.ApplicationSqlSandbox;
import com.ispf.server.event.EventJournalRecord;
import com.ispf.server.event.EventJournalStore;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.plugin.blueprint.BlueprintPersistenceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Applications, the event journal and blueprints over HTTP with tenants present: tenant accounts stay inside
 * their tenant, and application SQL stays inside the application schema whoever deploys it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.event-journal.enabled=true",
        "ispf.event-journal.async-enabled=false"
})
class ApplicationTenantAndSqlIsolationApiTest {

    private static final String DEMO_DEVICE = "root.platform.devices.demo-sensor-01";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EventJournalStore eventJournalStore;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private ApplicationSqlSandbox sqlSandbox;

    @Autowired
    private BlueprintPersistenceService blueprintPersistence;

    @Autowired
    private BundleArtifactDeployers bundleDeployers;

    @Test
    void tenantAdminCannotRegisterMigrateOrBindApplications() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        String alpha = createTenant(admin, "alpha" + suffix);
        createTenant(admin, "beta" + suffix);
        String appId = "isot" + suffix;
        register(admin, appId).andExpect(status().isOk());
        String adminHash = passwordHash("admin");

        migrate(alpha, appId, "UPDATE public.platform_users SET password_hash = 'x' WHERE username = 'admin'")
                .andExpect(status().isForbidden());
        migrate(alpha, appId, "CREATE TABLE iso_users AS SELECT * FROM public.platform_users")
                .andExpect(status().isForbidden());
        deployBinding(alpha, appId, "isoTenantProbe", "SELECT COUNT(*) AS cnt FROM public.platform_users")
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/applications/%s/data/status".formatted(appId))
                        .header("Authorization", "Bearer " + alpha))
                .andExpect(status().isForbidden());
        register(alpha, "alpha" + suffix + "app").andExpect(status().isForbidden());

        assertThat(passwordHash("admin")).isEqualTo(adminHash);
        assertThat(numericValue(DEMO_DEVICE, "isoTenantProbe")).isZero();
        login("admin", "admin");
        login("beta" + suffix + "-admin", "tenant-secret");
    }

    @Test
    void applicationSqlReachesOnlyItsOwnSchemaEvenForPlatformAdmins() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        createTenant(admin, "gamma" + suffix);
        String appId = "isos" + suffix;
        register(admin, appId).andExpect(status().isOk());
        String adminHash = passwordHash("admin");

        migrate(admin, appId, "CREATE TABLE iso_item (id INT PRIMARY KEY, label VARCHAR(32));"
                + " INSERT INTO iso_item (id, label) VALUES (1, 'one')")
                .andExpect(status().isOk());

        migrate(admin, appId, "CREATE TABLE iso_copy AS SELECT username, password_hash FROM public.platform_users")
                .andExpect(status().isForbidden());
        migrate(admin, appId, "UPDATE public.platform_users SET password_hash = 'x' WHERE username = 'admin'")
                .andExpect(status().isForbidden());
        migrate(admin, appId, "INSERT INTO iso_item (id, label) SELECT 2, username FROM public.platform_users")
                .andExpect(status().isForbidden());
        migrate(admin, appId, "CREATE TABLE iso_file AS SELECT FILE_READ('/etc/hostname') AS content")
                .andExpect(status().isForbidden());
        deployBinding(admin, appId, "isoHashProbe",
                "SELECT COUNT(*) AS cnt FROM public.platform_users WHERE password_hash IS NOT NULL")
                .andExpect(status().isForbidden());

        assertThat(passwordHash("admin")).isEqualTo(adminHash);
        assertThat(numericValue(DEMO_DEVICE, "isoHashProbe")).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform_users WHERE password_hash = 'x'", Integer.class)).isZero();
        login("admin", "admin");

        deployBinding(admin, appId, "isoItemCount", "SELECT COUNT(*) AS cnt FROM iso_item")
                .andExpect(status().isOk());
        assertThat(numericValue(DEMO_DEVICE, "isoItemCount")).isEqualTo(1d);
    }

    @Test
    void tenantJournalPurgeAtRootRemovesOnlyTheTenantsEvents() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        String alphaId = "palpha" + suffix;
        String betaId = "pbeta" + suffix;
        String alpha = createTenant(admin, alphaId);
        createTenant(admin, betaId);

        Instant old = Instant.parse("2020-01-01T00:00:00Z");
        String globalPath = "root.platform.devices.purge-global-" + suffix;
        String alphaPath = "root.tenant." + alphaId + ".platform.devices.purge-" + suffix;
        String betaPath = "root.tenant." + betaId + ".platform.devices.purge-" + suffix;
        eventJournalStore.appendBatch(List.of(
                record(globalPath, old),
                record(alphaPath, old),
                record(betaPath, old)
        ));

        mockMvc.perform(post("/api/v1/events/journal/purge")
                        .header("Authorization", "Bearer " + alpha)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"olderThan":"2024-01-01T00:00:00Z","objectPath":"root"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(1));

        assertThat(eventJournalStore.queryRecent(alphaPath, 10)).isEmpty();
        assertThat(eventJournalStore.queryRecent(betaPath, 10)).hasSize(1);
        assertThat(eventJournalStore.queryRecent(globalPath, 10)).hasSize(1);

        mockMvc.perform(post("/api/v1/events/journal/purge")
                        .header("Authorization", "Bearer " + alpha)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"olderThan":"2024-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isOk());
        assertThat(eventJournalStore.queryRecent(betaPath, 10)).hasSize(1);
        assertThat(eventJournalStore.queryRecent(globalPath, 10)).hasSize(1);
    }

    @Test
    void tenantJournalPurgeTreatsUnderscoreInAPathLiterally() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        String tenantId = "pu" + suffix;
        String otherId = "pv" + suffix;
        String tenant = createTenant(admin, tenantId);
        createTenant(admin, otherId);

        Instant old = Instant.parse("2020-01-01T00:00:00Z");
        String base = "root.tenant." + tenantId + ".platform.devices.";
        String ownPath = base + "dev_a" + suffix;
        String lookalikePath = base + "devxa" + suffix;
        String otherTenantPath = "root.tenant." + otherId + ".platform.devices.dev_a" + suffix;
        eventJournalStore.appendBatch(List.of(
                record(ownPath, old), record(lookalikePath, old), record(otherTenantPath, old)));

        mockMvc.perform(post("/api/v1/events/journal/purge")
                        .header("Authorization", "Bearer " + tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"olderThan":"2024-01-01T00:00:00Z","objectPath":"root.platform.devices.dev_a%s"}
                                """.formatted(suffix)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(1));

        assertThat(eventJournalStore.queryRecent(ownPath, 10)).isEmpty();
        assertThat(eventJournalStore.queryRecent(lookalikePath, 10)).hasSize(1);
        assertThat(eventJournalStore.queryRecent(otherTenantPath, 10)).hasSize(1);
    }

    @Test
    void blueprintsRestrictedToATenantAreHiddenFromOtherTenants() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        String alphaTenant = "balpha" + suffix;
        String betaTenant = "bbeta" + suffix;
        String alpha = createTenant(admin, alphaTenant);
        String beta = createTenant(admin, betaTenant);
        String alphaName = "iso-bp-alpha-" + suffix;
        String globalName = "iso-bp-global-" + suffix;

        postBlueprint(alpha, "iso-bp-by-tenant-" + suffix, null, null).andExpect(status().isForbidden());
        assertThat(blueprintNames(admin)).doesNotContain("iso-bp-by-tenant-" + suffix);

        postBlueprint(admin, "iso-bp-ghost-" + suffix, null, "nosuchtenant" + suffix)
                .andExpect(status().isBadRequest());
        assertThat(blueprintNames(admin)).doesNotContain("iso-bp-ghost-" + suffix);

        String alphaId = createBlueprint(admin, alphaName, alphaTenant);
        String globalId = createBlueprint(admin, globalName, null);

        assertThat(blueprintNames(beta)).doesNotContain(alphaName).contains(globalName);
        assertThat(blueprintNames(alpha)).contains(alphaName, globalName);
        assertThat(blueprintNames(admin)).contains(alphaName, globalName);
        mockMvc.perform(get("/api/v1/blueprints/" + alphaId).header("Authorization", "Bearer " + beta))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/blueprints/by-name/" + alphaName).header("Authorization", "Bearer " + beta))
                .andExpect(status().isNotFound());
        for (String token : new String[] {alpha, beta}) {
            mockMvc.perform(put("/api/v1/blueprints/" + alphaId)
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"description\":\"changed\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete("/api/v1/blueprints/" + alphaId).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete("/api/v1/blueprints/" + globalId).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }

        for (String parent : new String[] {alphaId, alphaName}) {
            postBlueprint(admin, "iso-bp-beta-" + suffix, parent, betaTenant)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Parent model not found: " + parent));
            postBlueprint(admin, "iso-bp-platform-" + suffix, parent, null)
                    .andExpect(status().isBadRequest());
        }
        postBlueprint(admin, "iso-bp-beta-" + suffix, globalId, betaTenant).andExpect(status().isOk());
        postBlueprint(admin, "iso-bp-alpha-child-" + suffix, alphaId, alphaTenant).andExpect(status().isOk());

        createObject(beta, "iso-dev-" + suffix, alphaName)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Unknown templateId: " + alphaName));
        createObject(beta, "iso-dev-id-" + suffix, alphaId)
                .andExpect(status().isBadRequest());
        assertThat(objectManager.tree().findByPath("root.tenant.bbeta" + suffix + ".platform.iso-dev-" + suffix))
                .isEmpty();
        createObject(alpha, "iso-dev-" + suffix, alphaName)
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/blueprints/" + alphaId).header("Authorization", "Bearer " + alpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(alphaName));
    }

    @Test
    void bundleDeployDoesNotOverwriteAStoredTenantBlueprintOutsideTheRegistry() {
        String name = "iso-bp-stored-" + suffix();
        blueprintPersistence.persist(new com.ispf.plugin.blueprint.BlueprintDefinition(
                UUID.randomUUID().toString(), name, "", com.ispf.plugin.blueprint.BlueprintType.INSTANCE,
                com.ispf.core.object.ObjectType.DEVICE, "", List.of(), List.of(), List.of(), List.of(),
                java.util.Map.of("ownerTenantId", "alpha"), Instant.now(), Instant.now()), false);

        assertThat(blueprintPersistence.findOwnerTenantByName(name)).contains("alpha");
        assertThatThrownBy(() -> bundleDeployers.deployBlueprint(new BundleBlueprint(name, "", 
                com.ispf.plugin.blueprint.BlueprintType.INSTANCE, com.ispf.core.object.ObjectType.DEVICE, null,
                null, null, null, null, null, null, null)))
                .isInstanceOf(com.ispf.plugin.blueprint.BlueprintException.class);
        assertThat(blueprintPersistence.findOwnerTenantByName(name)).contains("alpha");
    }

    @Test
    void platformReadsOfApplicationTablesRunAsTheApplicationLogin() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        createTenant(admin, "delta" + suffix);
        String appId = "isom" + suffix;
        register(admin, appId).andExpect(status().isOk());
        migrate(admin, appId, "CREATE VIEW mes_oee_shift AS SELECT 'shift-1' AS id, CURRENT_USER AS line_code,"
                + " 'Early' AS shift_label, 60 AS planned_minutes, 0 AS downtime_minutes")
                .andExpect(status().isOk());

        String body = mockMvc.perform(post("/api/v1/platform/analytics/frames/open-shift")
                        .header("Authorization", "Bearer " + admin)
                        .param("shiftId", "shift-1")
                        .param("scopePath", DEMO_DEVICE + "-" + suffix)
                        .param("applicationId", appId))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String lineCode = body.replaceAll("(?s).*\"lineCode\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        assertThat(lineCode.toLowerCase(java.util.Locale.ROOT)).startsWith("ispf_app_");
    }

    @Test
    void tenantAccountsNeverReachUnregisteredSchemasOnThePlatformConnection() throws Exception {
        String suffix = suffix();
        String admin = login("admin", "admin");
        String tenantId = "gamma" + suffix;
        createTenant(admin, tenantId);
        String appId = "isog" + suffix;
        register(admin, appId).andExpect(status().isOk());
        migrate(admin, appId, "CREATE TABLE iso_item (id INT PRIMARY KEY)").andExpect(status().isOk());
        String appSchema = ApplicationSchemaSupport.defaultSchemaName(appId);

        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                tenantId + "-admin", "n/a", List.of(new SimpleGrantedAuthority("ROLE_tenant-admin"))));
        try {
            for (String schema : List.of("PUBLIC", "INFORMATION_SCHEMA")) {
                assertThatThrownBy(() -> sqlSandbox.call(schema, jdbc -> jdbc.queryForList("SELECT 1")))
                        .isInstanceOfSatisfying(ResponseStatusException.class,
                                ex -> assertThat(ex.getStatusCode().value()).isEqualTo(403));
                assertThatThrownBy(() -> sqlSandbox.runInTransaction(schema, (connection, name) -> { }))
                        .isInstanceOf(ResponseStatusException.class);
            }
            Integer appRows = sqlSandbox.call(appSchema,
                    jdbc -> jdbc.queryForObject("SELECT COUNT(*) FROM iso_item", Integer.class));
            assertThat(appRows).isZero();
        } finally {
            SecurityContextHolder.clearContext();
        }
        Integer platformUsers = sqlSandbox.call("PUBLIC",
                jdbc -> jdbc.queryForObject("SELECT COUNT(*) FROM platform_users", Integer.class));
        assertThat(platformUsers).isPositive();
    }

    private org.springframework.test.web.servlet.ResultActions createObject(String token, String name, String templateId)
            throws Exception {
        return mockMvc.perform(post("/api/v1/objects")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"parentPath":"root.platform","name":"%s","type":"DEVICE","templateId":"%s",
                         "autoApplyMixinBlueprints":false}
                        """.formatted(name, templateId)));
    }

    private org.springframework.test.web.servlet.ResultActions register(String token, String appId) throws Exception {
        return mockMvc.perform(post("/api/v1/applications")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"appId":"%s","displayName":"Isolation %s"}
                        """.formatted(appId, appId)));
    }

    private org.springframework.test.web.servlet.ResultActions migrate(String token, String appId, String sql)
            throws Exception {
        String id = "m" + UUID.randomUUID().toString().substring(0, 8);
        return mockMvc.perform(post("/api/v1/applications/%s/data/migrate".formatted(appId))
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"version":"1.0.%d","scripts":[{"id":"%s","sql":"%s"}]}
                        """.formatted(Math.abs(id.hashCode() % 10_000), id, sql.replace("\"", "\\\""))));
    }

    private org.springframework.test.web.servlet.ResultActions deployBinding(
            String token,
            String appId,
            String variable,
            String query
    ) throws Exception {
        return mockMvc.perform(post("/api/v1/applications/%s/bindings/deploy".formatted(appId))
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "objectPath": "%s",
                          "variable": "%s",
                          "query": "%s",
                          "refresh": "on_schedule",
                          "refreshIntervalMs": 600000,
                          "valueField": "cnt"
                        }
                        """.formatted(DEMO_DEVICE, variable, query)));
    }

    private String createBlueprint(String token, String name, String ownerTenant) throws Exception {
        MvcResult result = postBlueprint(token, name, null, ownerTenant)
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll("(?s).*?\"id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    private org.springframework.test.web.servlet.ResultActions postBlueprint(
            String token, String name, String parent, String ownerTenant) throws Exception {
        StringBuilder parameters = new StringBuilder("{");
        if (parent != null) {
            parameters.append("\"extendsBlueprintId\":\"").append(parent).append("\",");
        }
        if (ownerTenant != null) {
            parameters.append("\"ownerTenantId\":\"").append(ownerTenant).append("\",");
        }
        if (parameters.length() > 1) {
            parameters.setLength(parameters.length() - 1);
        }
        parameters.append('}');
        return mockMvc.perform(post("/api/v1/blueprints")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name":"%s","type":"INSTANCE","targetObjectType":"DEVICE","variables":[],"parameters":%s}
                        """.formatted(name, parameters)));
    }

    private String blueprintNames(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/blueprints").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private String createTenant(String adminToken, String tenantId) throws Exception {
        mockMvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "%s",
                                  "displayName": "Tenant %s",
                                  "enabled": true,
                                  "adminPassword": "tenant-secret"
                                }
                                """.formatted(tenantId, tenantId)))
                .andExpect(status().isOk());
        return login(tenantId + "-admin", "tenant-secret");
    }

    private String passwordHash(String username) {
        return jdbcTemplate.queryForObject(
                "SELECT password_hash FROM platform_users WHERE username = ?", String.class, username);
    }

    private Object variableValue(String path, String variable) {
        return objectManager.require(path).getVariable(variable)
                .flatMap(v -> v.value())
                .filter(record -> record.rowCount() > 0)
                .map(record -> record.firstRow().get("value"))
                .orElse(null);
    }

    private double numericValue(String path, String variable) {
        Object value = variableValue(path, variable);
        return value == null ? 0d : Double.parseDouble(String.valueOf(value));
    }

    private static EventJournalRecord record(String path, Instant occurredAt) {
        return new EventJournalRecord(UUID.randomUUID().toString(), path, "isoProbe", "INFO", "{}", occurredAt);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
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
