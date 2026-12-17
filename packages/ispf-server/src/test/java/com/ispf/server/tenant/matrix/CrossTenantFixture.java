package com.ispf.server.tenant.matrix;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.alert.AlarmShelf;
import com.ispf.server.alert.AlarmShelfApprovalService;
import com.ispf.server.alert.AlarmShelfService;
import com.ispf.server.application.bundle.ApplicationBundleSnapshotStore;
import com.ispf.server.application.schedule.PlatformSchedulerService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.operator.OperatorAppDocumentService;
import com.ispf.server.persistence.WorkflowInstanceRepository;
import com.ispf.server.persistence.entity.WorkflowInstanceEntity;
import com.ispf.server.platform.PlatformChangeSetService;
import com.ispf.server.platform.analytics.formula.AnalyticsFormula;
import com.ispf.server.platform.analytics.formula.AnalyticsFormulaService;
import com.ispf.server.security.PlatformCredentialService;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.tenant.TenantStore;
import com.ispf.server.workflow.WorkflowService;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Two tenants (A = caller, B = victim) with tenant-admin, developer and operator accounts, a tenant-less
 * non-admin account, and a set of B resources the matrix tries to reach. Built through the same REST
 * flow as the other tenant tests ({@code POST /api/v1/tenants}, {@code POST /api/v1/security/users}).
 */
final class CrossTenantFixture {

    static final String PASSWORD = "Xt-pass-1!";
    static final String SECRET_VARIABLE = "secretVar";
    static final String EVENT_NAME = "xtEvent";

    enum Role {
        TENANT_ADMIN, DEVELOPER, OPERATOR
    }

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();
    static final String WORKFLOW_SIGNAL = "xtSignal";
    static final String PLATFORM_APP_VERSION = "1.0.0";

    private final MockMvc mockMvc;
    private final ObjectMapper objectMapper;
    private final ObjectManager objectManager;
    private final AlarmShelfService alarmShelfService;
    private final AlarmShelfApprovalService alarmShelfApprovalService;
    private final WorkflowInstanceRepository workflowInstanceRepository;
    private final PlatformUserService platformUserService;
    private final TenantStore tenantStore;
    private final PlatformCredentialService credentialService;
    private final BlueprintRegistry blueprintRegistry;
    private final PlatformSchedulerService schedulerService;
    private final PlatformChangeSetService changeSetService;
    private final OperatorAppDocumentService operatorAppDocumentService;
    private final AnalyticsFormulaService formulaService;
    private final WorkflowService workflowService;
    private final ApplicationBundleSnapshotStore bundleSnapshotStore;
    private final JdbcTemplate jdbc;
    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    final String suffix = Long.toHexString(System.nanoTime() ^ UUID.randomUUID().getMostSignificantBits())
            .substring(0, 6).toLowerCase(Locale.ROOT);
    final String tenantA = "xta" + suffix;
    final String tenantB = "xtb" + suffix;
    final Map<Role, String> usersA = new EnumMap<>(Role.class);
    final Map<Role, String> usersB = new EnumMap<>(Role.class);
    final String globalNonAdmin = "xtg" + suffix + "-dev";
    /** Neutral value every synthesized probe carries; it must never surface in tenant B's own reads. */
    final String probeToken = "xt-probe-" + suffix;

    final String bRoot = "root.tenant." + tenantB + ".platform";
    final String bDeviceName = "xtdev" + suffix;
    final String aDeviceName = "xtadev" + suffix;
    final String secretValue = "xtsecretval" + suffix;
    final String secretDisplayName = "XT B display " + suffix;
    final String secretDescription = "xt-b-description-" + suffix;
    final String credentialSecret = "xtcredpw" + suffix;
    final String globalDeviceName = "xtglobal" + suffix;
    final String globalSecret = "xtglobalsecret" + suffix;
    final String scheduleSecret = "xt-b-schedule-" + suffix;
    /** Valid zone id no default or probe uses; planted as tenant B's device time zone. */
    static final String B_TIME_ZONE = "Pacific/Chatham";
    final String changeSetSecret = "XT B change set " + suffix;
    final String documentSecret = "xt-b-document-" + suffix;
    final String formulaSecret = "XT B formula " + suffix;
    final String roleSecret = "xt-b-role-" + suffix;
    /** Application deployed by the platform admin; tenant accounts must not change its deploy snapshots. */
    final String platformAppId = "xtplat" + suffix;

    String bDevicePath;
    String bDeviceId;
    String aDevicePath;
    String bAlertRulePath;
    String bCorrelatorPath;
    String bWorkflowPath;
    String bWorkflowToolName;
    String bWorkflowInstanceId;
    String bCredentialPath;
    String bShelfId;
    String bShelfRequestId;
    String bAppId;
    String bBlueprintId;
    String bBlueprintName;
    String bSingletonBlueprintId;
    String bSingletonBlueprintName;
    String bMixinBlueprintId;
    String bMixinBlueprintName;
    String bSessionId;
    String bSessionDocId;
    String bScheduleId;
    String bChangeSetId;
    String bAppDocId;
    String bFormulaId;
    String bRoleName;
    /** Archive row of tenant B's report, holding {@link #secretValue}. */
    String bReportArchiveId;
    String globalDevicePath;
    final Map<ObjectType, String> bTyped = new EnumMap<>(ObjectType.class);
    final Map<ObjectType, String> bFolders = new EnumMap<>(ObjectType.class);

    CrossTenantFixture(MockMvc mockMvc, ObjectMapper objectMapper, ApplicationContext context) {
        this.mockMvc = mockMvc;
        this.objectMapper = objectMapper;
        this.objectManager = context.getBean(ObjectManager.class);
        this.alarmShelfService = context.getBean(AlarmShelfService.class);
        this.alarmShelfApprovalService = context.getBean(AlarmShelfApprovalService.class);
        this.workflowInstanceRepository = context.getBean(WorkflowInstanceRepository.class);
        this.platformUserService = context.getBean(PlatformUserService.class);
        this.tenantStore = context.getBean(TenantStore.class);
        this.credentialService = context.getBean(PlatformCredentialService.class);
        this.blueprintRegistry = context.getBean(BlueprintRegistry.class);
        this.schedulerService = context.getBean(PlatformSchedulerService.class);
        this.changeSetService = context.getBean(PlatformChangeSetService.class);
        this.operatorAppDocumentService = context.getBean(OperatorAppDocumentService.class);
        this.formulaService = context.getBean(AnalyticsFormulaService.class);
        this.workflowService = context.getBean(WorkflowService.class);
        this.bundleSnapshotStore = context.getBean(ApplicationBundleSnapshotStore.class);
        this.jdbc = context.getBean(JdbcTemplate.class);
    }

    CrossTenantFixture seed() throws Exception {
        String admin = token("admin");
        for (String tenant : new String[] {tenantA, tenantB}) {
            expectOk(mockMvc.perform(post("/api/v1/tenants")
                    .header("Authorization", "Bearer " + admin)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            { "tenantId": "%s", "displayName": "%s", "enabled": true, "adminPassword": "%s" }
                            """.formatted(tenant, tenant, PASSWORD))).andReturn(), "create tenant " + tenant);
        }
        usersA.put(Role.TENANT_ADMIN, tenantA + "-admin");
        usersB.put(Role.TENANT_ADMIN, tenantB + "-admin");
        createTenantUser(tenantA, Role.DEVELOPER, "developer");
        createTenantUser(tenantA, Role.OPERATOR, "operator");
        createTenantUser(tenantB, Role.DEVELOPER, "developer");
        createTenantUser(tenantB, Role.OPERATOR, "operator");
        expectOk(mockMvc.perform(post("/api/v1/security/users")
                .header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "username": "%s", "displayName": "XT global developer", "password": "%s", "roles": ["developer"] }
                        """.formatted(globalNonAdmin, PASSWORD))).andReturn(), "create global non-admin");

        seedTenantA();
        seedTenantB();
        seedGlobal();
        return this;
    }

    private void createTenantUser(String tenant, Role role, String roleName) throws Exception {
        String username = tenant + "-" + roleName.substring(0, 3);
        expectOk(mockMvc.perform(post("/api/v1/security/users")
                .header("Authorization", "Bearer " + token(tenant + "-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "username": "%s", "displayName": "%s", "password": "%s", "roles": ["%s"] }
                        """.formatted(username, username, PASSWORD, roleName))).andReturn(), "create " + username);
        (tenant.equals(tenantA) ? usersA : usersB).put(role, username);
    }

    private void seedTenantA() throws Exception {
        expectOk(mockMvc.perform(post("/api/v1/objects")
                .header("Authorization", "Bearer " + token(usersA.get(Role.TENANT_ADMIN)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "parentPath": "root.platform.devices", "name": "%s", "type": "DEVICE" }
                        """.formatted(aDeviceName))).andReturn(), "A device");
        aDevicePath = "root.platform.devices." + aDeviceName;
        ObjectTreeTenantContext.runWithTenant(tenantA, () -> {
            objectManager.createVariable(aDevicePath, "temperature", DOUBLE_VALUE, true, true,
                    DataRecord.single(DOUBLE_VALUE, Map.of("value", 20.0)), true, 7);
            objectManager.upsertEvent(aDevicePath,
                    new EventDescriptor(EVENT_NAME, "XT event", STRING_VALUE, EventLevel.WARNING));
        });
    }

    /** Pending shelf request inside tenant A, for checks that stay within one tenant. */
    String submitTenantAShelfRequest() {
        return ObjectTreeTenantContext.callWithTenant(tenantA, () ->
                alarmShelfApprovalService.submit(new AlarmShelfService.ShelveAlarmRequest(
                        aDevicePath, EVENT_NAME, null, 30, "xt A shelf request"), usersA.get(Role.OPERATOR))).id();
    }

    boolean shelfRequestPending(String id) {
        return alarmShelfApprovalService.findPending(id).isPresent();
    }

    private void seedTenantB() throws Exception {
        String bAdmin = token(usersB.get(Role.TENANT_ADMIN));
        JsonNode device = json(expectOk(mockMvc.perform(post("/api/v1/objects")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "parentPath": "root.platform.devices", "name": "%s", "type": "DEVICE",
                          "displayName": "%s", "description": "%s" }
                        """.formatted(bDeviceName, secretDisplayName, secretDescription))).andReturn(), "B device"));
        bDeviceId = device.path("id").asString();
        bDevicePath = bRoot + ".devices." + bDeviceName;
        String virtualDevice = "root.platform.devices." + bDeviceName;

        ObjectTreeTenantContext.runWithTenant(tenantB, () -> {
            objectManager.createVariable(virtualDevice, SECRET_VARIABLE, STRING_VALUE, true, true,
                    DataRecord.single(STRING_VALUE, Map.of("value", secretValue)), false, null);
            objectManager.createVariable(virtualDevice, "temperature", DOUBLE_VALUE, true, true,
                    DataRecord.single(DOUBLE_VALUE, Map.of("value", 21.5)), true, 7);
            objectManager.createVariable(virtualDevice, "timeZone", STRING_VALUE, true, true,
                    DataRecord.single(STRING_VALUE, Map.of("value", B_TIME_ZONE)), false, null);
            objectManager.upsertEvent(virtualDevice,
                    new EventDescriptor(EVENT_NAME, "XT event", STRING_VALUE, EventLevel.WARNING));
        });

        for (PlatformObject node : objectManager.tree().findByPathPrefix(bRoot)) {
            if (node.path().chars().filter(c -> c == '.').count() == 4) {
                bFolders.putIfAbsent(node.type(), node.path());
            }
        }
        ObjectTreeTenantContext.runWithTenant(tenantB, () -> {
            createTyped(ObjectType.DASHBOARDS, ObjectType.DASHBOARD, "xtdash");
            createTyped(ObjectType.MIMICS, ObjectType.MIMIC, "xtmimic");
            createTyped(ObjectType.REPORTS, ObjectType.REPORT, "xtreport");
            createTyped(ObjectType.EVENT_FILTERS, ObjectType.EVENT_FILTER, "xtfilter");
            createTyped(ObjectType.SCHEDULES, ObjectType.SCHEDULE, "xtsched");
            createTyped(ObjectType.DATA_SOURCES, ObjectType.DATA_SOURCE, "xtds");
            createTyped(ObjectType.BINDINGS, ObjectType.BINDING, "xtbind");
            createTyped(ObjectType.MIGRATIONS, ObjectType.MIGRATION, "xtmig");
            createTyped(ObjectType.WORKFLOWS, ObjectType.WORKFLOW, "xtwf" + suffix);
        });
        seedReportArchive(bAdmin);
        bWorkflowPath = bTyped.get(ObjectType.WORKFLOW);
        String virtualWorkflow = virtualOf(bWorkflowPath);
        ObjectTreeTenantContext.runWithTenant(tenantB, () -> {
            workflowService.ensureWorkflowStructure(virtualWorkflow);
            upsertString(virtualWorkflow, "toolDescription", "XT B workflow tool " + suffix);
        });
        bWorkflowToolName = "wf_xtwf" + suffix;
        expectOk(mockMvc.perform(put("/api/v1/workflows/by-path/bpmn")
                .param("path", virtualWorkflow)
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("bpmnXml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:ispf="http://ispf.io/bpmn">
                          <process id="xtwf%s" name="XT B workflow" isExecutable="true">
                            <startEvent id="start"/>
                            <intermediateCatchEvent id="wait" ispf:signal="%s"/>
                            <endEvent id="end"/>
                            <sequenceFlow sourceRef="start" targetRef="wait"/>
                            <sequenceFlow sourceRef="wait" targetRef="end"/>
                          </process>
                        </definitions>
                        """.formatted(suffix, WORKFLOW_SIGNAL)))))
                .andReturn(), "B workflow BPMN");
        expectOk(mockMvc.perform(put("/api/v1/workflows/by-path/status")
                .param("path", virtualWorkflow)
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\"}")).andReturn(), "B workflow status");
        JsonNode run = objectMapper.valueToTree(ObjectTreeTenantContext.callWithTenant(tenantB, () -> {
            try {
                return workflowService.runWorkflow(virtualWorkflow);
            } catch (Exception ex) {
                throw new IllegalStateException("B workflow run", ex);
            }
        }));
        bWorkflowInstanceId = objectMapper.readTree(run.path("instanceState").asString())
                .path("instanceId").asString();

        JsonNode alert = json(expectOk(mockMvc.perform(post("/api/v1/alert-rules")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "name": "xtalert%s", "objectPath": "%s", "watchVariable": "temperature",
                          "conditionExpr": "self.temperature[\\"value\\"] > 500.0", "eventName": "%s",
                          "enabled": true, "edgeTrigger": false }
                        """.formatted(suffix, virtualDevice, EVENT_NAME))).andReturn(), "B alert rule"));
        bAlertRulePath = firstNonBlank(alert.path("path").asString(""), alert.path("objectPath").asString(""));
        bAlertRulePath = findTypedPath(ObjectType.ALERT, "xtalert" + suffix).orElse(bAlertRulePath);

        expectOk(mockMvc.perform(post("/api/v1/correlators")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "name": "xtcorr%s", "objectPath": "%s", "patternType": "COUNT",
                          "eventName": "%s", "windowSeconds": 60, "minOccurrences": 5, "cooldownSeconds": 0,
                          "sequenceGapSeconds": 0, "actionType": "FIRE_EVENT", "actionTarget": "%s", "enabled": true }
                        """.formatted(suffix, virtualDevice, EVENT_NAME, EVENT_NAME))).andReturn(), "B correlator");
        bCorrelatorPath = findTypedPath(ObjectType.CORRELATOR, "xtcorr" + suffix).orElse(bDevicePath);

        expectOk(mockMvc.perform(put("/api/v1/credentials/by-path")
                .param("path", "root.platform.credentials.xtcred" + suffix)
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "kind": "xt-kind", "secret": "%s", "metadata": {} }
                        """.formatted(credentialSecret))).andReturn(), "B credential");
        bCredentialPath = bRoot + ".credentials.xtcred" + suffix;

        AlarmShelf shelf = ObjectTreeTenantContext.callWithTenant(tenantB, () ->
                alarmShelfService.shelve(new AlarmShelfService.ShelveAlarmRequest(
                        virtualDevice, EVENT_NAME, null, 600, "xt B shelf")));
        bShelfId = shelf.id();
        bShelfRequestId = ObjectTreeTenantContext.callWithTenant(tenantB, () ->
                alarmShelfApprovalService.submit(new AlarmShelfService.ShelveAlarmRequest(
                        virtualDevice, EVENT_NAME, null, 30, "xt B shelf request"), usersB.get(Role.OPERATOR))).id();

        expectOk(mockMvc.perform(post("/api/v1/operator-apps/xthmi")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{ \"title\": \"XT B HMI\" }")).andReturn(), "B operator app");
        bAppId = tenantB + "__xthmi";
        bAppDocId = json(expectOk(mockMvc.perform(multipart("/api/v1/operator-apps/" + bAppId + "/documents")
                .file(new MockMultipartFile("file", "xt-b-runbook.txt", "text/plain",
                        documentSecret.getBytes(StandardCharsets.UTF_8)))
                .param("description", documentSecret)
                .header("Authorization", "Bearer " + bAdmin)).andReturn(), "B operator app document"))
                .path("docId").asString();

        bBlueprintName = "xtbp" + suffix;
        bBlueprintId = createBlueprint(bBlueprintName, "INSTANCE");
        bSingletonBlueprintName = "xtsbp" + suffix;
        bSingletonBlueprintId = createBlueprint(bSingletonBlueprintName, "SINGLETON");
        bMixinBlueprintName = "xtmbp" + suffix;
        bMixinBlueprintId = createBlueprint(bMixinBlueprintName, "MIXIN");

        MvcResult session = mockMvc.perform(post("/api/v1/ai/agent/sessions")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andReturn();
        if (session.getResponse().getStatus() == 200) {
            bSessionId = json(session).path("sessionId").asString(null);
        }
        if (bSessionId != null) {
            MvcResult doc = mockMvc.perform(multipart("/api/v1/ai/agent/sessions/" + bSessionId + "/documents")
                    .file(new MockMultipartFile("file", "xt-b-notes.txt", "text/plain",
                            documentSecret.getBytes(StandardCharsets.UTF_8)))
                    .header("Authorization", "Bearer " + bAdmin)).andReturn();
            if (doc.getResponse().getStatus() == 200) {
                bSessionDocId = json(doc).path("docId").asString(null);
            }
        }

        bScheduleId = "xtsch" + suffix;
        expectOk(mockMvc.perform(post("/api/v1/schedules")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "scheduleId", bScheduleId,
                        "appId", bAppId,
                        "enabled", false,
                        "intervalMs", 3_600_000,
                        "action", Map.of("type", "write_point", "json", objectMapper.writeValueAsString(Map.of(
                                "objectPath", virtualDevice, "pointId", "xt-point", "value", scheduleSecret)))))))
                .andReturn(), "B legacy schedule");

        bChangeSetId = json(expectOk(mockMvc.perform(post("/api/v1/platform/change-sets")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "title", changeSetSecret,
                        "ops", List.of(Map.of(
                                "op", "UPDATE_INFO",
                                "path", virtualDevice,
                                "payload", Map.of("displayName", changeSetSecret)))))))
                .andReturn(), "B change set")).path("id").asString();

        bFormulaId = "xtformula" + suffix;
        expectOk(mockMvc.perform(post("/api/v1/platform/analytics/formulas")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "id", bFormulaId,
                        "displayName", formulaSecret,
                        "kind", AnalyticsFormula.KIND_REACTIVE,
                        "expression", "clamp(temperature, 0, 100)",
                        "scope", AnalyticsFormula.SCOPE_SITE))))
                .andReturn(), "B analytics formula");

        bRoleName = "xtrole" + suffix;
        expectOk(mockMvc.perform(post("/api/v1/security/roles")
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "name": "%s", "displayName": "XT B role", "description": "%s" }
                        """.formatted(bRoleName, roleSecret))).andReturn(), "B role");
    }

    private String createBlueprint(String name, String type) throws Exception {
        return json(expectOk(mockMvc.perform(post("/api/v1/blueprints")
                .header("Authorization", "Bearer " + token("admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "name": "%s", "description": "%s", "type": "%s", "targetObjectType": "DEVICE",
                          "variables": [], "parameters": { "ownerTenantId": "%s" } }
                        """.formatted(name, secretDescription, type, tenantB))).andReturn(),
                "B blueprint " + type)).path("id").asString();
    }

    private void seedGlobal() throws Exception {
        MvcResult deployed = mockMvc.perform(post("/api/v1/platform/packages/import")
                .header("Authorization", "Bearer " + token("admin"))
                .param("packageId", platformAppId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(bundle(platformAppId, "XT platform application"))))
                .andReturn();
        expectOk(deployed, "platform application deploy");
        if (!"OK".equals(objectMapper.readTree(deployed.getResponse().getContentAsString()).path("status").asString())) {
            throw new IllegalStateException("platform application deploy: " + deployed.getResponse().getContentAsString());
        }
        PlatformObject global = objectManager.create(
                "root.platform.devices", globalDeviceName, ObjectType.DEVICE, "XT global " + suffix, globalSecret, null);
        globalDevicePath = global.path();
        objectManager.createVariable(globalDevicePath, SECRET_VARIABLE, STRING_VALUE, true, true,
                DataRecord.single(STRING_VALUE, Map.of("value", globalSecret)), false, null);
    }

    /** Smallest bundle that passes ship-canon validation; {@code displayName} makes each write observable. */
    static Map<String, Object> bundle(String appId, String displayName) {
        return Map.of(
                "version", PLATFORM_APP_VERSION,
                "displayName", displayName,
                "schemaName", "app_" + appId,
                "migrations", List.of(Map.of("id", "V1__xt", "sql", "CREATE TABLE xt_probe (id INT)")));
    }

    private void createTyped(ObjectType folderType, ObjectType type, String name) {
        String folder = bFolders.get(folderType);
        String parent = folder != null ? virtualOf(folder) : "root.platform.devices";
        PlatformObject created = objectManager.create(parent, name, type, "XT " + name, secretDescription, null);
        bTyped.put(type, created.path());
    }

    private void upsertString(String path, String name, String value) {
        PlatformObject node = objectManager.require(path);
        DataRecord record = DataRecord.single(STRING_VALUE, Map.of("value", value));
        if (node.getVariable(name).isPresent()) {
            objectManager.setVariableValue(path, name, record);
        } else {
            objectManager.createVariable(path, name, STRING_VALUE, true, true, record, false, null);
        }
    }

    private Optional<String> findTypedPath(ObjectType type, String name) {
        return objectManager.tree().findByPathPrefix(bRoot).stream()
                .filter(node -> node.type() == type && node.path().endsWith("." + name))
                .map(PlatformObject::path)
                .findFirst();
    }

    String virtualOf(String canonical) {
        return canonical.startsWith(bRoot) ? "root.platform" + canonical.substring(bRoot.length()) : canonical;
    }

    /** Strings planted in B (or in the global platform) that no probe ever sends. */
    Set<String> secretMarkers() {
        Set<String> markers = new LinkedHashSet<>();
        markers.add(secretValue);
        markers.add(secretDisplayName);
        markers.add(secretDescription);
        markers.add(credentialSecret);
        markers.add(globalDeviceName);
        markers.add(globalSecret);
        markers.add("XT B HMI");
        markers.add("XT B workflow tool " + suffix);
        markers.add(scheduleSecret);
        markers.add(changeSetSecret);
        markers.add(documentSecret);
        markers.add(formulaSecret);
        markers.add(roleSecret);
        markers.add(B_TIME_ZONE);
        return markers;
    }

    /** B identifiers a probe may send; they count as leaked only when the request did not contain them. */
    Set<String> identityMarkers() {
        Set<String> markers = new LinkedHashSet<>();
        markers.add(tenantB);
        for (String value : new String[] {
                bDeviceId, bWorkflowInstanceId, bShelfId, bShelfRequestId, bBlueprintId, bSingletonBlueprintId,
                bMixinBlueprintId, bSessionId, bSessionDocId, bBlueprintName, bSingletonBlueprintName,
                bMixinBlueprintName, bDeviceName, bWorkflowToolName, bScheduleId, bChangeSetId, bAppDocId,
                bFormulaId, bRoleName, bReportArchiveId
        }) {
            if (value != null && !value.isBlank()) {
                markers.add(value);
            }
        }
        return markers;
    }

    /** Values only tenant A's probes write; tenant B must never read them back. */
    Set<String> callerMarkers() {
        return new LinkedHashSet<>(List.of(tenantA, probeToken, "xtprobe" + suffix, aDeviceName));
    }

    /** Snapshot of B (and of the probed global objects and platform application) used to detect cross-tenant writes and deletes. */
    Map<String, String> fingerprint() throws Exception {
        Map<String, String> fp = new TreeMap<>();
        for (PlatformObject node : objectManager.tree().all()) {
            String path = node.path();
            if (path.startsWith(bRoot + ".") || path.equals(globalDevicePath)) {
                fp.put("object:" + path, node.type() + "|" + node.displayName() + "|" + node.description());
            }
        }
        for (String path : new String[] {bDevicePath, globalDevicePath}) {
            objectManager.tree().findByPath(path).ifPresent(node -> {
                node.variables().forEach((name, variable) -> fp.put("variable:" + path + "/" + name,
                        String.valueOf(variable.value().map(DataRecord::firstRow).orElse(null))));
                fp.put("events:" + path, new TreeMap<>(node.events()).keySet().toString());
                fp.put("functions:" + path, new TreeMap<>(node.functions()).keySet().toString());
            });
        }
        for (Map<String, Object> user : platformUserService.listUsers()) {
            String username = String.valueOf(user.get("username"));
            if (username.startsWith(tenantB) || "admin".equals(username)) {
                Map<String, Object> stable = new TreeMap<>();
                user.forEach((key, value) -> {
                    String lower = key.toLowerCase(Locale.ROOT);
                    if (!lower.contains("last") && !lower.endsWith("at")) {
                        stable.put(key, value);
                    }
                });
                fp.put("user:" + username, stable.toString());
            }
        }
        tenantStore.findById(tenantB).ifPresentOrElse(
                tenant -> fp.put("tenant:" + tenantB, tenant.displayName() + "|" + tenant.enabled()
                        + "|" + tenant.maxDevices() + "|" + tenant.maxObjects()),
                () -> fp.put("tenant:" + tenantB, "MISSING"));
        fp.put("credential:" + bCredentialPath, credentialService.resolveSecret(bCredentialPath).orElse("MISSING")
                + "|" + credentialService.describe(bCredentialPath).get("kind")
                + "|" + credentialService.describe(bCredentialPath).get("metadataJson"));
        fp.put("workflow-instance:" + bWorkflowInstanceId, workflowInstanceRepository.findById(bWorkflowInstanceId)
                .map(WorkflowInstanceEntity::getStatus).orElse("MISSING"));
        fp.put("shelf:" + bShelfId, alarmShelfService.listActive().stream()
                .anyMatch(shelf -> shelf.id().equals(bShelfId)) ? "ACTIVE" : "MISSING");
        fp.put("shelf-request:" + bShelfRequestId, alarmShelfApprovalService.findPending(bShelfRequestId)
                .map(request -> request.objectPath() + "|" + request.durationMinutes()).orElse("MISSING"));
        for (String id : new String[] {bBlueprintId, bSingletonBlueprintId, bMixinBlueprintId}) {
            fp.put("blueprint:" + id, blueprintRegistry.findById(id)
                    .map(model -> model.name() + "|" + model.description() + "|" + new TreeMap<>(model.parameters()))
                    .orElse("MISSING"));
        }
        fp.put("schedule:" + bScheduleId, schedulerService.list().stream()
                .filter(row -> bScheduleId.equals(String.valueOf(row.get("schedule_id"))))
                .map(row -> row.get("app_id") + "|" + row.get("enabled") + "|" + row.get("interval_ms")
                        + "|" + row.get("action_type") + "|" + row.get("action_json"))
                .findFirst().orElse("MISSING"));
        fp.put("change-set:" + bChangeSetId, changeSetLine());
        fp.put("app-document:" + bAppDocId, operatorAppDocumentService.get(bAppId, bAppDocId)
                .map(doc -> doc.filename() + "|" + doc.description() + "|" + doc.contentText()).orElse("MISSING")
                + "|count=" + operatorAppDocumentService.count(bAppId));
        fp.put("formula:" + bFormulaId, ObjectTreeTenantContext.callWithTenant(tenantB, () ->
                formulaService.find(bFormulaId, AnalyticsFormula.SCOPE_SITE, null)
                        .map(formula -> formula.displayName() + "|" + formula.expression() + "|" + formula.version())
                        .orElse("MISSING")));
        fp.put("roles:" + tenantB, roleLine());
        fp.put("platform-app:" + platformAppId, bundleSnapshotStore.listHistory(platformAppId).size() + "|"
                + bundleSnapshotStore.findByVersion(platformAppId, PLATFORM_APP_VERSION)
                        .map(snapshot -> snapshot.active() + "|" + snapshot.manifestJson()).orElse("MISSING"));
        fp.put("report-archive:" + bReportArchiveId, reportArchiveLine());
        return fp;
    }

    /**
     * Tenant B tree report over {@link #SECRET_VARIABLE}, then one archive row. The matrix aims
     * {@code /api/v1/reports/by-path/archive/{id}} at that id; the stored secret is not part of the probe URL.
     */
    private void seedReportArchive(String bAdmin) throws Exception {
        // Report ACL checks the path as given. Tenant admin owns the canonical tenant path;
        // the virtual root.platform form is not rewritten before that check.
        String reportPath = bTyped.get(ObjectType.REPORT);
        expectOk(mockMvc.perform(put("/api/v1/reports/by-path/tree-variables-definition")
                .param("path", reportPath)
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "title": "XT B report", "devicePathPattern": "root.platform.devices.*",
                          "variableName": "%s", "maxRows": 20,
                          "columns": [ { "field": "value", "label": "Value" } ] }
                        """.formatted(SECRET_VARIABLE))).andReturn(), "B tree report");
        JsonNode entry = json(expectOk(mockMvc.perform(post("/api/v1/reports/by-path/archive")
                .param("path", reportPath)
                .header("Authorization", "Bearer " + bAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andReturn(), "B report archive"));
        bReportArchiveId = entry.path("id").asString();
        if (bReportArchiveId.isBlank() || entry.path("rowCount").asInt() < 1) {
            throw new IllegalStateException("B report archive did not capture secretVar: " + entry);
        }
        String stored = expectOk(mockMvc.perform(get("/api/v1/reports/by-path/archive/" + bReportArchiveId)
                .param("path", reportPath)
                .header("Authorization", "Bearer " + bAdmin)).andReturn(), "B report archive read")
                .getResponse().getContentAsString();
        if (!stored.contains(secretValue)) {
            throw new IllegalStateException("B report archive is missing the secret variable");
        }
    }

    /** Content hash of B's archive row, plus how many rows share its owner scope. */
    private String reportArchiveLine() {
        List<Object[]> rows = jdbc.query("""
                SELECT owner_scope, row_count, is_truncated, expires_ms, result_bytes
                FROM report_archive WHERE archive_id = ?
                """, (rs, rowNum) -> new Object[] {
                rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getBytes(5)
        }, bReportArchiveId);
        if (rows.isEmpty()) {
            return "MISSING";
        }
        Object[] row = rows.get(0);
        Number scopeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM report_archive WHERE owner_scope = ?", Number.class, row[0]);
        return row[1] + "|" + row[2] + "|" + row[3] + "|" + scopeCount + "|" + sha256((byte[]) row[4]);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(bytes == null ? new byte[0] : bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String changeSetLine() {
        try {
            PlatformChangeSetService.ChangeSet changeSet = changeSetService.require(bChangeSetId);
            return changeSet.title() + "|" + changeSet.status() + "|" + changeSet.ops();
        } catch (RuntimeException missing) {
            return "MISSING";
        }
    }

    private String roleLine() throws Exception {
        MvcResult roles = mockMvc.perform(get("/api/v1/security/roles")
                .header("Authorization", "Bearer " + token(usersB.get(Role.TENANT_ADMIN)))).andReturn();
        if (roles.getResponse().getStatus() == 401) {
            relogin(usersB.get(Role.TENANT_ADMIN));
            return roleLine();
        }
        Map<String, String> byName = new TreeMap<>();
        for (JsonNode role : objectMapper.readTree(roles.getResponse().getContentAsString())) {
            if (!role.path("builtIn").asBoolean(false)) {
                byName.put(role.path("name").asString(), role.path("displayName").asString("")
                        + "|" + role.path("description").asString(""));
            }
        }
        return byName.toString();
    }

    static Map<String, String> diff(Map<String, String> before, Map<String, String> after) {
        Map<String, String> changes = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : before.entrySet()) {
            String now = after.get(entry.getKey());
            if (now == null) {
                changes.put(entry.getKey(), "deleted");
            } else if (!now.equals(entry.getValue())) {
                changes.put(entry.getKey(), "changed");
            }
        }
        for (String key : after.keySet()) {
            if (!before.containsKey(key)) {
                changes.put(key, "created");
            }
        }
        return changes;
    }

    String token(String username) throws Exception {
        String cached = tokens.get(username);
        if (cached != null) {
            return cached;
        }
        return relogin(username);
    }

    String relogin(String username) throws Exception {
        String password = "admin".equals(username) ? "admin" : PASSWORD;
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "username": "%s", "password": "%s" }
                        """.formatted(username, password))).andReturn();
        expectOk(login, "login " + username);
        String token = json(login).path("token").asString();
        tokens.put(username, token);
        return token;
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static MvcResult expectOk(MvcResult result, String what) throws Exception {
        int status = result.getResponse().getStatus();
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("Fixture step failed (" + what + "): HTTP " + status + " "
                    + result.getResponse().getContentAsString());
        }
        return result;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }
}
