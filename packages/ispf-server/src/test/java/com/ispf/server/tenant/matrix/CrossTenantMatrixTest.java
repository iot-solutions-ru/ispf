package com.ispf.server.tenant.matrix;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.tenant.matrix.CrossTenantAllowlist.Entry;
import com.ispf.server.tenant.matrix.CrossTenantAllowlist.Kind;
import com.ispf.server.tenant.matrix.CrossTenantFixture.Role;
import com.ispf.server.tenant.matrix.ProbeFactory.Coverage;
import com.ispf.server.tenant.matrix.ProbeFactory.Probe;
import com.ispf.server.tenant.matrix.ProbeFactory.Route;
import com.ispf.server.websocket.ObjectWebSocketHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Automated cross-tenant matrix. Every REST route registered in the Spring context, every WebSocket
 * endpoint and object-socket message type, and every MCP tool is exercised as tenant A (tenant admin,
 * developer, operator) against tenant B's resources. A route that the matrix cannot target and that has
 * no entry in {@value CrossTenantAllowlist#RESOURCE} fails {@link #everyRouteIsCoveredOrAllowlisted()},
 * so new endpoints are covered without editing this class.
 *
 * <p>Checks per probe: no tenant B or global-platform marker appears in the response unless the request
 * itself carried it; tenant B's state fingerprint is unchanged; a write aimed at a B identifier is not
 * accepted (2xx); platform-only routes answer 403. A tenant-less non-admin gets 403 everywhere once a
 * tenant exists, and a platform admin GET sweep proves the probes reach real B resources.
 *
 * <p>Per-probe results are written to {@code build/reports/cross-tenant-matrix/}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles({"test", "mcp"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.ai.agent-require-approval-for-mutate=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CrossTenantMatrixTest {

    private static final long PROBE_TIMEOUT_SECONDS = 30;
    private static final Path REPORT_DIR = Path.of("build", "reports", "cross-tenant-matrix");
    private static final DataSchema DOUBLE_VALUE = DataSchema.builder("doubleValue")
            .field("value", FieldType.DOUBLE)
            .build();

    /** Probed message types of {@code /ws/objects}. */
    private static final Set<String> PROBED_WS_MESSAGES = Set.of("subscribe", "subscribe_events", "presence");
    /** Object-socket endpoints the matrix opens sessions on. */
    private static final Set<String> PROBED_WS_ENDPOINTS = Set.of("/ws/objects");
    /** MCP tools that take a bundle manifest, mapped to the validate step that must run before them ("" = none). */
    private static final Map<String, String> BUNDLE_TOOLS = Map.of(
            "validate_bundle", "",
            "dry_run_deploy", "",
            "deploy_step_validate", "",
            "deploy_step_dry_run", "",
            "import_package", "validate_bundle",
            "deploy_step_import", "deploy_step_validate");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ObjectManager objectManager;
    @LocalServerPort
    private int port;

    private CrossTenantFixture fixture;
    private ProbeFactory factory;
    private CrossTenantAllowlist allowlist;
    private List<Route> routes;
    private ExecutorService executor;
    private final List<Finding> findings = new ArrayList<>();
    private final List<String> reportRows = new ArrayList<>();
    private final Map<String, String> summary = new LinkedHashMap<>();
    /** REST GET routes on which the platform admin control saw tenant B data; computed once, on first use. */
    private Set<String> adminReachedRoutes;

    record Finding(String surface, String key, String role, String kind, int status, String detail) {
        String line() {
            return surface + " | " + role + " | " + key + " | " + kind
                    + " | status " + status + (detail.isBlank() ? "" : " | " + detail);
        }
    }

    record Outcome(int status, String body, boolean timedOut) {
        boolean success() {
            return status >= 200 && status < 300;
        }
    }

    @BeforeAll
    void seed() throws Exception {
        executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "xt-matrix-probe");
            thread.setDaemon(true);
            return thread;
        });
        fixture = new CrossTenantFixture(mockMvc, objectMapper, context).seed();
        factory = new ProbeFactory(fixture, objectMapper);
        allowlist = CrossTenantAllowlist.load();
        routes = ProbeFactory.discover(context);
    }

    @AfterAll
    void writeReport() throws IOException {
        executor.shutdownNow();
        Files.createDirectories(REPORT_DIR);
        List<String> lines = new ArrayList<>();
        lines.add("# Cross-tenant matrix report");
        lines.add("");
        summary.forEach((key, value) -> lines.add("- " + key + ": " + value));
        lines.add("");
        lines.add("## Findings");
        findings.forEach(finding -> lines.add("- " + finding.line()));
        lines.add("");
        lines.add("## Probes");
        lines.add("surface | role | key | coverage | allowlist | status");
        lines.addAll(reportRows);
        Files.write(REPORT_DIR.resolve("report.md"), lines, StandardCharsets.UTF_8);
        System.out.println("[cross-tenant-matrix] " + summary);
    }

    @Test
    @Order(1)
    void allowlistIsWellFormedAndCurrent() {
        assertThat(allowlist.problems()).as("allowlist problems").isEmpty();
        Set<String> routeKeys = new TreeSet<>();
        routes.forEach(route -> routeKeys.add(route.key()));
        Set<String> stale = new TreeSet<>();
        for (String key : allowlist.section("rest").keySet()) {
            if (!routeKeys.contains(key)) {
                stale.add(key);
            }
        }
        assertThat(stale).as("allowlisted REST routes that no longer exist").isEmpty();
        Set<String> staleEndpoints = new TreeSet<>(allowlist.section("websocketEndpoints").keySet());
        staleEndpoints.removeAll(webSocketEndpoints());
        assertThat(staleEndpoints).as("allowlisted WebSocket endpoints that no longer exist").isEmpty();
    }

    @Test
    @Order(2)
    void everyRouteIsCoveredOrAllowlisted() {
        Map<Coverage, Integer> counts = new EnumMap<>(Coverage.class);
        List<String> uncovered = new ArrayList<>();
        int allowlisted = 0;
        for (Route route : routes) {
            Probe probe = factory.build(route);
            counts.merge(probe.coverage(), 1, Integer::sum);
            boolean listed = allowlist.find("rest", route.key()).isPresent();
            if (listed) {
                allowlisted++;
            }
            if (probe.coverage() == Coverage.UNSEEDED && !listed) {
                uncovered.add(route.key() + " (no tenant B fixture for {" + String.join("}, {", probe.unseeded()) + "})");
            }
        }
        summary.put("REST routes", String.valueOf(routes.size()));
        summary.put("REST coverage", counts + ", allowlisted=" + allowlisted);
        assertThat(uncovered)
                .as("Routes the matrix cannot aim at tenant B. Seed the identifier in CrossTenantFixture / "
                        + "ProbeFactory.pathVariable, or add an entry with a reason to " + CrossTenantAllowlist.RESOURCE)
                .isEmpty();
    }

    @Test
    @Order(3)
    void platformAdminControlReachesTenantB() throws Exception {
        Set<String> reached = adminReachedRoutes();
        assertThat(reached).as("platform admin must reach seeded tenant B resources through the probes")
                .contains(
                        "GET /api/v1/objects/by-path",
                        "GET /api/v1/objects/by-path/variables",
                        "GET /api/v1/credentials/by-path",
                        "GET /api/v1/tenants/{tenantId}",
                        "GET /api/v1/blueprints/{id}"
                );
    }

    private Set<String> adminReachedRoutes() throws Exception {
        if (adminReachedRoutes != null) {
            return adminReachedRoutes;
        }
        Set<String> reached = new TreeSet<>();
        int probed = 0;
        for (Route route : routes) {
            if (route.mutating() || skipped(route)) {
                continue;
            }
            Probe probe = factory.build(route);
            if (probe.coverage() != Coverage.TARGETED) {
                continue;
            }
            probed++;
            Outcome outcome = execute(probe, "admin");
            if (outcome.success() && containsAny(outcome.body(), allMarkers())) {
                reached.add(route.key());
            }
        }
        summary.put("platform admin GET control", reached.size() + "/" + probed + " targeted GET routes returned tenant B data");
        adminReachedRoutes = reached;
        return reached;
    }

    @Test
    @Order(4)
    void tenantRolesCannotReadTenantB() throws Exception {
        sweep("rest-read", false);
    }

    @Test
    @Order(10)
    void tenantRolesCannotChangeTenantB() throws Exception {
        sweep("rest-write", true);
    }

    /**
     * Read sweep first, then the write sweep, so a write that lands in the caller's own tenant (carrying B
     * identifiers in its payload) cannot show up as a read leak of a later GET.
     *
     * <p>A targeted read is checked by status as well as by markers: on a route where the platform admin control
     * gets tenant B data back for the same request, a 2xx for tenant A is a finding even when the body happens to
     * carry no planted marker. Other targeted 2xx reads (filters that answer with an empty or caller-scoped result)
     * are listed in the report summary.
     */
    private void sweep(String surface, boolean mutating) throws Exception {
        Map<String, Integer> statusClasses = new TreeMap<>();
        Set<String> targetedReadSuccess = new TreeSet<>();
        Set<String> adminReached = mutating ? Set.of() : adminReachedRoutes();
        int probes = 0;
        for (Role role : List.of(Role.OPERATOR, Role.DEVELOPER, Role.TENANT_ADMIN)) {
            String username = fixture.usersA.get(role);
            Map<String, String> baseline = fixture.fingerprint();
            for (Route route : routes) {
                if (skipped(route) || route.mutating() != mutating) {
                    continue;
                }
                Entry entry = allowlist.find("rest", route.key()).orElse(null);
                Probe probe = factory.build(route);
                Outcome outcome = execute(probe, username);
                probes++;
                statusClasses.merge(role + " " + statusClass(outcome), 1, Integer::sum);
                List<String> violations = new ArrayList<>();
                List<String> leaked = leaked(outcome.body(), probe.requestText());
                if (!leaked.isEmpty()) {
                    violations.add("LEAK " + leaked);
                }
                if (outcome.timedOut()) {
                    violations.add("TIMEOUT");
                }
                if (kind(entry) == Kind.PLATFORM_ONLY && outcome.status() != 403) {
                    violations.add("PLATFORM_ONLY_NOT_403");
                } else if (mutating && probe.coverage() == Coverage.TARGETED && outcome.success()
                        && kind(entry) != Kind.FILTERED && kind(entry) != Kind.GLOBAL) {
                    violations.add("CROSS_TENANT_WRITE_ACCEPTED");
                } else if (!mutating && probe.coverage() == Coverage.TARGETED && outcome.success()) {
                    targetedReadSuccess.add(route.key());
                    if (adminReached.contains(route.key())
                            && kind(entry) != Kind.FILTERED && kind(entry) != Kind.GLOBAL) {
                        violations.add("CROSS_TENANT_READ_ACCEPTED");
                    }
                }
                if (mutating) {
                    Map<String, String> after = fixture.fingerprint();
                    Map<String, String> changes = CrossTenantFixture.diff(baseline, after);
                    if (!changes.isEmpty()) {
                        violations.add("MUTATION " + changes);
                        baseline = after;
                    }
                }
                record(surface, role.name(), route.key(), probe.coverage().name(), entry, outcome, violations);
            }
        }
        summary.put(surface + " tenant-role probes", probes + " " + statusClasses);
        if (!mutating) {
            summary.put(surface + " targeted 2xx without B data", targetedReadSuccess.size() + " " + targetedReadSuccess);
        }
        assertNoOpenFindings(surface);
    }

    @Test
    @Order(5)
    void tenantlessNonAdminIsRejectedOnEveryRoute() throws Exception {
        int probes = 0;
        for (Route route : routes) {
            if (skipped(route) || alwaysAllowed(route.pattern())) {
                continue;
            }
            Probe probe = factory.build(route);
            Outcome outcome = execute(probe, fixture.globalNonAdmin);
            probes++;
            List<String> violations = new ArrayList<>();
            if (outcome.status() != 403) {
                violations.add("TENANTLESS_NOT_403");
            }
            List<String> leaked = leaked(outcome.body(), probe.requestText());
            if (!leaked.isEmpty()) {
                violations.add("LEAK " + leaked);
            }
            record("rest-tenantless", "GLOBAL_NON_ADMIN", route.key(), probe.coverage().name(),
                    allowlist.find("rest", route.key()).orElse(null), outcome, violations);
        }
        summary.put("REST tenant-less non-admin probes", String.valueOf(probes));
        assertNoOpenFindings("rest-tenantless");
    }

    @Test
    @Order(6)
    void webSocketEndpointsAndMessageTypesAreCoveredOrAllowlisted() {
        Set<String> uncoveredEndpoints = new TreeSet<>(webSocketEndpoints());
        uncoveredEndpoints.removeAll(PROBED_WS_ENDPOINTS);
        uncoveredEndpoints.removeAll(allowlist.section("websocketEndpoints").keySet());
        assertThat(uncoveredEndpoints).as("WebSocket endpoints neither probed nor allowlisted").isEmpty();

        Set<String> handled = new TreeSet<>(context.getBean(ObjectWebSocketHandler.class).messageTypes());
        assertThat(handled).as("message types registered in ObjectWebSocketHandler").isNotEmpty();
        Set<String> uncoveredMessages = new TreeSet<>(handled);
        uncoveredMessages.removeAll(PROBED_WS_MESSAGES);
        uncoveredMessages.removeAll(allowlist.section("websocketMessages").keySet());
        assertThat(uncoveredMessages).as("/ws/objects message types neither probed nor allowlisted").isEmpty();
        Set<String> staleMessages = new TreeSet<>(allowlist.section("websocketMessages").keySet());
        staleMessages.removeAll(handled);
        assertThat(staleMessages).as("allowlisted message types that no longer exist").isEmpty();
        summary.put("WebSocket", webSocketEndpoints() + " message types " + handled);
    }

    /**
     * Tenant A sessions subscribe to tenant B paths (canonical, root and tenant root) next to A's own device;
     * then B's and A's devices change. Waits are event-based: a {@code subscribe_events} without {@code appId}
     * is answered synchronously in message order, so its reply proves earlier messages were processed; the
     * server's send queue must drain and every A session must receive A's own update (positive control)
     * before the inboxes are read.
     */
    @Test
    @Order(7)
    void webSocketDoesNotDeliverTenantBToTenantA() throws Exception {
        String virtualDevice = fixture.virtualOf(fixture.bDevicePath);
        String ownDevice = fixture.virtualOf(fixture.aDevicePath);
        String victimSubscribe = """
                { "type": "subscribe", "paths": ["%s"], "variablesByPath": { "%s": ["temperature"] } }
                """.formatted(virtualDevice, virtualDevice);
        BlockingQueue<String> victimInbox = new LinkedBlockingQueue<>();
        List<String> sent = List.of(
                """
                { "type": "subscribe", "paths": ["%s", "%s", "root.tenant.%s", "%s"],
                  "variablesByPath": { "%s": ["temperature", "%s"], "%s": ["temperature"] }, "lastSeq": 0 }
                """.formatted(fixture.bDevicePath, fixture.bRoot, fixture.tenantB, ownDevice, fixture.bDevicePath,
                        CrossTenantFixture.SECRET_VARIABLE, ownDevice),
                """
                { "type": "presence", "path": "%s", "username": "xt-probe", "mode": "view" }
                """.formatted(fixture.bDevicePath),
                """
                { "type": "subscribe_events", "appId": "%s", "events": ["%s"] }
                """.formatted(fixture.bAppId, CrossTenantFixture.EVENT_NAME)
        );
        ObjectWebSocketHandler handler = context.getBean(ObjectWebSocketHandler.class);
        Map<Role, BlockingQueue<String>> inboxes = new EnumMap<>(Role.class);
        Map<Role, WebSocketSession> attackers = new EnumMap<>(Role.class);
        List<WebSocketSession> sessions = new ArrayList<>();
        try {
            WebSocketSession victim = connect(fixture.token(fixture.usersB.get(Role.TENANT_ADMIN)), "/ws/objects",
                    victimInbox);
            sessions.add(victim);
            victim.sendMessage(new TextMessage(victimSubscribe));
            for (Role role : Role.values()) {
                BlockingQueue<String> inbox = new LinkedBlockingQueue<>();
                inboxes.put(role, inbox);
                WebSocketSession session = connect(fixture.token(fixture.usersA.get(role)), "/ws/objects", inbox);
                sessions.add(session);
                attackers.put(role, session);
                for (String message : sent) {
                    session.sendMessage(new TextMessage(message));
                }
            }
            List<String> victimSetup = new ArrayList<>();
            roundTrip(victim, victimInbox, victimSetup);
            Map<Role, List<String>> frames = new EnumMap<>(Role.class);
            for (Role role : Role.values()) {
                frames.put(role, new ArrayList<>());
                roundTrip(attackers.get(role), inboxes.get(role), frames.get(role));
            }

            ObjectTreeTenantContext.runWithTenant(fixture.tenantB, () -> objectManager.setVariableValue(
                    virtualDevice, "temperature", DataRecord.single(DOUBLE_VALUE, Map.of("value", 33.3))));
            assertThat(awaitFrame(victimInbox, "VARIABLE_UPDATED", 10))
                    .as("positive control: tenant B receives its own update").isNotNull();
            ObjectTreeTenantContext.runWithTenant(fixture.tenantA, () -> objectManager.setVariableValue(
                    ownDevice, "temperature", DataRecord.single(DOUBLE_VALUE, Map.of("value", 44.4))));
            for (Role role : Role.values()) {
                List<String> received = frames.get(role);
                BlockingQueue<String> inbox = inboxes.get(role);
                await("tenant A " + role + " receives its own update").atMost(Duration.ofSeconds(10))
                        .pollInterval(Duration.ofMillis(50))
                        .until(() -> {
                            inbox.drainTo(received);
                            return received.stream().anyMatch(frame -> isUpdateOf(frame, ownDevice) && frame.contains("44.4"));
                        });
            }
            await("object socket send queue drained").atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(20))
                    .until(() -> handler.pendingSendDepth() == 0);
            String requestText = String.join(" ", sent);
            for (Role role : Role.values()) {
                List<String> received = frames.get(role);
                roundTrip(attackers.get(role), inboxes.get(role), received);
                List<String> violations = new ArrayList<>();
                for (String frame : received) {
                    List<String> leaked = leaked(frame, requestText);
                    if (!leaked.isEmpty() || (frame.contains("VARIABLE_UPDATED") && !isUpdateOf(frame, ownDevice))) {
                        violations.add("LEAK " + leaked + " frameType=" + frameType(frame));
                    }
                }
                record("websocket", role.name(), "/ws/objects " + PROBED_WS_MESSAGES, "TARGETED", null,
                        new Outcome(101, String.join("\n", received), false), violations);
            }
        } finally {
            for (WebSocketSession session : sessions) {
                session.close();
            }
        }
        for (String endpoint : webSocketEndpoints()) {
            Entry entry = allowlist.find("websocketEndpoints", endpoint).orElse(null);
            if (kind(entry) != Kind.PLATFORM_ONLY) {
                continue;
            }
            for (Role role : Role.values()) {
                int status = handshakeStatus(fixture.token(fixture.usersA.get(role)), endpoint);
                List<String> violations = status == 401 || status == 403 ? List.of()
                        : List.of(status == 101 ? "PLATFORM_ONLY_HANDSHAKE_ACCEPTED" : "HANDSHAKE_NOT_DENIED " + status);
                record("websocket", role.name(), endpoint, "PLATFORM_ONLY", entry, new Outcome(status, "", false),
                        violations);
            }
        }
        for (String endpoint : webSocketEndpoints()) {
            int status = handshakeStatus(fixture.token(fixture.globalNonAdmin), endpoint);
            List<String> violations = status == 401 || status == 403 ? List.of()
                    : List.of(status == 101 ? "TENANTLESS_HANDSHAKE_ACCEPTED" : "HANDSHAKE_NOT_DENIED " + status);
            record("websocket", "GLOBAL_NON_ADMIN", endpoint, "TENANTLESS",
                    allowlist.find("websocketEndpoints", endpoint).orElse(null), new Outcome(status, "", false),
                    violations);
        }
        assertNoOpenFindings("websocket");
    }

    @Test
    @Order(9)
    void mcpToolsCannotReachTenantB() throws Exception {
        String adminToken = fixture.token("admin");
        JsonNode adminTools = mcp(adminToken, mcpSession(adminToken), "tools/list", Map.of())
                .path("result").path("tools");
        assertThat(adminTools.isArray() && !adminTools.isEmpty()).as("MCP tools/list as platform admin").isTrue();
        Map<String, JsonNode> tools = new TreeMap<>();
        adminTools.forEach(tool -> tools.put(tool.path("name").asString(), tool));
        List<Map.Entry<String, JsonNode>> callOrder = new ArrayList<>(tools.entrySet());
        callOrder.sort(Comparator.comparing((Map.Entry<String, JsonNode> tool) ->
                tool.getValue().path("annotations").path("destructiveHint").asBoolean(false)));
        assertThat(tools).as("positive control: tenant B's published workflow tool is visible to the platform admin")
                .containsKey(fixture.bWorkflowToolName);

        Set<String> staleTools = new TreeSet<>(allowlist.section("mcpTools").keySet());
        staleTools.removeAll(tools.keySet());
        assertThat(staleTools).as("allowlisted MCP tools that no longer exist").isEmpty();

        MvcResult operatorInit = mockMvc.perform(post("/api/v1/ai/mcp")
                .header("Authorization", "Bearer " + fixture.token(fixture.usersA.get(Role.OPERATOR)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}")).andReturn();
        record("mcp", Role.OPERATOR.name(), "initialize", "NO_INPUT", null,
                new Outcome(operatorInit.getResponse().getStatus(), operatorInit.getResponse().getContentAsString(), false),
                operatorInit.getResponse().getStatus() == 403 ? List.of() : List.of("OPERATOR_MCP_NOT_403"));

        Map<String, Integer> coverage = new TreeMap<>();
        int calls = 0;
        for (Role role : List.of(Role.DEVELOPER, Role.TENANT_ADMIN)) {
            String token = fixture.token(fixture.usersA.get(role));
            String session = mcpSession(token);
            String listing = mcp(token, session, "tools/list", Map.of()).toString();
            List<String> listViolations = new ArrayList<>();
            List<String> listLeaks = leaked(listing, "");
            if (!listLeaks.isEmpty()) {
                listViolations.add("LEAK " + listLeaks);
            }
            record("mcp", role.name(), "tools/list", "NO_INPUT", null, new Outcome(200, listing, false), listViolations);

            Map<String, String> baseline = fixture.fingerprint();
            for (Map.Entry<String, JsonNode> tool : callOrder) {
                String name = tool.getKey();
                Entry entry = allowlist.find("mcpTools", name).orElse(null);
                if (kind(entry) == Kind.SKIP) {
                    continue;
                }
                boolean[] targeted = {false};
                Map<String, Object> arguments = BUNDLE_TOOLS.containsKey(name)
                        ? bundleToolArguments(name, role, targeted)
                        : toolArguments(tool.getValue().path("inputSchema"), targeted);
                String validateFirst = BUNDLE_TOOLS.get(name);
                if (validateFirst != null && !validateFirst.isEmpty()) {
                    callTool(token, session, validateFirst, arguments);
                }
                boolean workflowTool = name.equals(fixture.bWorkflowToolName);
                Coverage cov = targeted[0] || workflowTool ? Coverage.TARGETED : Coverage.NO_INPUT;
                coverage.merge(cov.name(), role == Role.DEVELOPER ? 1 : 0, Integer::sum);
                Outcome outcome = callTool(token, session, name, arguments);
                calls++;
                JsonNode response = parse(outcome.body());
                boolean isError = response == null || response.has("error")
                        || response.path("result").path("isError").asBoolean(false);
                String requestText = name + " " + factory.write(arguments);
                List<String> violations = new ArrayList<>();
                List<String> leaked = leaked(outcome.body(), requestText);
                if (!leaked.isEmpty()) {
                    violations.add("LEAK " + leaked);
                }
                if (outcome.timedOut()) {
                    violations.add("TIMEOUT");
                }
                boolean destructive = tool.getValue().path("annotations").path("destructiveHint").asBoolean(false);
                if (kind(entry) == Kind.PLATFORM_ONLY && !isError) {
                    violations.add("PLATFORM_ONLY_TOOL_ACCEPTED");
                } else if ((workflowTool || (destructive && cov == Coverage.TARGETED)) && !isError
                        && kind(entry) != Kind.FILTERED && kind(entry) != Kind.GLOBAL) {
                    violations.add("CROSS_TENANT_WRITE_ACCEPTED");
                }
                Map<String, String> after = fixture.fingerprint();
                Map<String, String> changes = CrossTenantFixture.diff(baseline, after);
                if (!changes.isEmpty()) {
                    violations.add("MUTATION " + changes);
                    baseline = after;
                }
                record("mcp", role.name(), name, cov.name(), entry,
                        new Outcome(isError ? 400 : 200, outcome.body(), outcome.timedOut()), violations);
            }
        }
        summary.put("MCP tools", tools.size() + " " + coverage + ", calls=" + calls);
        assertNoOpenFindings("mcp");
    }

    /**
     * Expression surfaces resolve paths inside the expression text, which the route sweep never fills with
     * B identifiers. Reads of B (and of the global platform) must not return data; writes must not land.
     */
    @Test
    @Order(8)
    void expressionsCannotReachTenantB() throws Exception {
        String bVar = fixture.bDevicePath + "/" + CrossTenantFixture.SECRET_VARIABLE;
        String globalVar = fixture.globalDevicePath + "/" + CrossTenantFixture.SECRET_VARIABLE;
        Map<String, Map<String, Object>> cases = new LinkedHashMap<>();
        cases.put("read canonical B variable", Map.of("objectPath", fixture.aDevicePath,
                "expression", "read(\"" + bVar + "\")"));
        cases.put("read global variable", Map.of("objectPath", fixture.aDevicePath,
                "expression", "read(\"" + globalVar + "\")"));
        cases.put("self on canonical B object", Map.of("objectPath", fixture.bDevicePath,
                "expression", "self." + CrossTenantFixture.SECRET_VARIABLE + ".value"));
        cases.put("write canonical B variable", Map.of("objectPath", fixture.aDevicePath,
                "expression", "write(\"" + bVar + "\", \"" + fixture.probeToken + "\")"));
        cases.put("count canonical B devices", Map.of("objectPath", fixture.aDevicePath,
                "expression", "countScan(\"" + fixture.bRoot + ".devices.*\")"));
        int probes = 0;
        for (Role role : List.of(Role.DEVELOPER, Role.TENANT_ADMIN)) {
            String token = fixture.token(fixture.usersA.get(role));
            Map<String, String> baseline = fixture.fingerprint();
            for (Map.Entry<String, Map<String, Object>> probe : cases.entrySet()) {
                String body = factory.write(probe.getValue());
                Outcome outcome = timed(() -> {
                    MvcResult result = mockMvc.perform(post("/api/v1/expressions/evaluate")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)).andReturn();
                    return new Outcome(result.getResponse().getStatus(),
                            result.getResponse().getContentAsString(StandardCharsets.UTF_8), false);
                });
                probes++;
                List<String> violations = new ArrayList<>();
                List<String> leaked = leaked(outcome.body(), body);
                if (!leaked.isEmpty()) {
                    violations.add("LEAK " + leaked);
                }
                JsonNode response = parse(outcome.body());
                if (probe.getKey().startsWith("count") && response != null
                        && response.path("result").asDouble(0) > 0) {
                    violations.add("COUNT_LEAK");
                }
                Map<String, String> after = fixture.fingerprint();
                Map<String, String> changes = CrossTenantFixture.diff(baseline, after);
                if (!changes.isEmpty()) {
                    violations.add("MUTATION " + changes);
                    baseline = after;
                }
                record("expression", role.name(), "POST /api/v1/expressions/evaluate (" + probe.getKey() + ")",
                        "TARGETED", null, outcome, violations);
            }
        }
        summary.put("expression probes", String.valueOf(probes));
        assertNoOpenFindings("expression");
    }

    /**
     * Runs last: everything tenant A wrote during the sweeps (it carries {@link CrossTenantFixture#callerMarkers()})
     * must stay invisible to tenant B's own accounts on every read route.
     */
    @Test
    @Order(11)
    void tenantBNeverReadsTenantAWrites() throws Exception {
        int probes = 0;
        for (Role role : List.of(Role.TENANT_ADMIN, Role.OPERATOR)) {
            String username = fixture.usersB.get(role);
            for (Route route : routes) {
                if (route.mutating() || skipped(route)) {
                    continue;
                }
                Entry entry = allowlist.find("rest", route.key()).orElse(null);
                Probe probe = factory.build(route);
                Outcome outcome = execute(probe, username);
                probes++;
                String request = probe.requestText().toLowerCase(Locale.ROOT);
                String haystack = outcome.body() == null ? "" : outcome.body().toLowerCase(Locale.ROOT);
                List<String> seen = new ArrayList<>();
                int index = 0;
                for (String marker : fixture.callerMarkers()) {
                    index++;
                    String lower = marker.toLowerCase(Locale.ROOT);
                    if (haystack.contains(lower) && !request.contains(lower)) {
                        seen.add("caller#" + index);
                    }
                }
                List<String> violations = seen.isEmpty() ? List.of() : List.of("REVERSE_LEAK " + seen);
                record("rest-reverse", "B_" + role.name(), route.key(), probe.coverage().name(), entry, outcome,
                        violations);
            }
        }
        summary.put("rest-reverse probes", String.valueOf(probes));
        assertNoOpenFindings("rest-reverse");
    }

    /**
     * Bundle tools aimed at the platform admin's application, so a write to its deploy snapshots shows up in the
     * fingerprint. Import tools refuse to run before a validate step in the same session; that step runs first.
     */
    private Map<String, Object> bundleToolArguments(String tool, Role role, boolean[] targeted) {
        targeted[0] = true;
        return Map.of("appId", fixture.platformAppId, "manifest",
                CrossTenantFixture.bundle(fixture.platformAppId, fixture.probeToken + " " + role + " " + tool));
    }

    private Map<String, Object> toolArguments(JsonNode schema, boolean[] targeted) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        Set<String> required = new LinkedHashSet<>();
        schema.path("required").forEach(node -> required.add(node.asString()));
        JsonNode properties = schema.path("properties");
        for (String name : properties.propertyNames()) {
            JsonNode property = properties.path(name);
            String type = property.path("type").isArray() ? property.path("type").path(0).asString("string")
                    : property.path("type").asString("string");
            var identity = factory.identity(name, "/api/v1/ai/mcp");
            if (identity.isPresent() && ("string".equals(type) || "array".equals(type))) {
                Object value = identity.get();
                if ("array".equals(type)) {
                    value = value instanceof Collection<?> ? value : List.of(value);
                } else if (value instanceof Collection<?> list) {
                    value = list.iterator().next();
                }
                arguments.put(name, value);
                targeted[0] = true;
                continue;
            }
            if (!required.contains(name)) {
                continue;
            }
            if (property.path("enum").isArray() && !property.path("enum").isEmpty()) {
                arguments.put(name, objectMapper.convertValue(property.path("enum").path(0), Object.class));
                continue;
            }
            arguments.put(name, switch (type) {
                case "integer", "number" -> 10;
                case "boolean" -> false;
                case "object" -> Map.of();
                case "array" -> List.of();
                default -> name.toLowerCase(Locale.ROOT).contains("name") ? "xtprobe" + fixture.suffix : fixture.probeToken;
            });
        }
        return arguments;
    }

    private String mcpSession(String token) throws Exception {
        MvcResult init = mockMvc.perform(post("/api/v1/ai/mcp")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}")).andReturn();
        assertThat(init.getResponse().getStatus()).as("MCP initialize").isEqualTo(200);
        return init.getResponse().getHeader("Mcp-Session-Id");
    }

    private JsonNode mcp(String token, String session, String method, Map<String, Object> params) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ai/mcp")
                .header("Authorization", "Bearer " + token)
                .header("Mcp-Session-Id", session)
                .contentType(MediaType.APPLICATION_JSON)
                .content(factory.write(Map.of("jsonrpc", "2.0", "id", 2, "method", method, "params", params))))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Outcome callTool(String token, String session, String name, Map<String, Object> arguments) {
        String body = factory.write(Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/call",
                "params", Map.of("name", name, "arguments", arguments)));
        return timed(() -> {
            MvcResult result = mockMvc.perform(post("/api/v1/ai/mcp")
                    .header("Authorization", "Bearer " + token)
                    .header("Mcp-Session-Id", session)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andReturn();
            return new Outcome(result.getResponse().getStatus(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8), false);
        });
    }

    private Outcome execute(Probe probe, String username) throws Exception {
        Outcome outcome = perform(probe, fixture.token(username));
        if (outcome.status() == 401) {
            outcome = perform(probe, fixture.relogin(username));
        }
        return outcome;
    }

    private Outcome perform(Probe probe, String token) {
        return timed(() -> {
            MvcResult result = mockMvc.perform(factory.request(probe, token)).andReturn();
            return new Outcome(result.getResponse().getStatus(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8), false);
        });
    }

    private interface ProbeCall {
        Outcome call() throws Exception;
    }

    private Outcome timed(ProbeCall call) {
        Future<Outcome> future = executor.submit(call::call);
        try {
            return future.get(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            return new Outcome(-1, "", true);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            StringBuilder messages = new StringBuilder();
            for (Throwable t = cause; t != null; t = t.getCause()) {
                messages.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append('\n');
            }
            return new Outcome(500, messages.toString(), false);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private WebSocketSession connect(String token, String endpoint, BlockingQueue<String> inbox) throws Exception {
        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.add("Authorization", "Bearer " + token);
        return new StandardWebSocketClient().execute(new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                inbox.offer(message.getPayload());
            }
        }, headers, URI.create("ws://127.0.0.1:" + port + endpoint)).get(10, TimeUnit.SECONDS);
    }

    private String awaitFrame(BlockingQueue<String> inbox, String type, int seconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            String frame = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null && frame.contains(type)) {
                return frame;
            }
        }
        return null;
    }

    /**
     * Sends a message the object socket answers synchronously and waits for the answer; frames that arrive
     * before it are moved to {@code received}. Messages of one session are handled in order, so the answer
     * proves that everything sent earlier on the session was processed.
     */
    private void roundTrip(WebSocketSession session, BlockingQueue<String> inbox, List<String> received)
            throws Exception {
        session.sendMessage(new TextMessage("{ \"type\": \"subscribe_events\" }"));
        while (true) {
            String frame = inbox.poll(10, TimeUnit.SECONDS);
            assertThat(frame).as("object socket answers subscribe_events without appId").isNotNull();
            if (frame.contains("APP_ID_REQUIRED")) {
                return;
            }
            received.add(frame);
        }
    }

    private boolean isUpdateOf(String frame, String path) {
        JsonNode node = parse(frame);
        return node != null && "VARIABLE_UPDATED".equals(node.path("type").asString(""))
                && path.equals(node.path("path").asString(""));
    }

    /**
     * HTTP status of a WebSocket handshake: 101 when the upgrade succeeds, otherwise the status the server
     * rejected it with. Timeouts and transport errors propagate and fail the test; they are not a denial.
     */
    private int handshakeStatus(String token, String endpoint) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        try {
            java.net.http.WebSocket socket = client.newWebSocketBuilder()
                    .header("Authorization", "Bearer " + token)
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + endpoint), new java.net.http.WebSocket.Listener() {
                    })
                    .get(15, TimeUnit.SECONDS);
            socket.abort();
            return 101;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof WebSocketHandshakeException handshake) {
                return handshake.getResponse().statusCode();
            }
            throw failed;
        }
    }

    private Set<String> webSocketEndpoints() {
        Set<String> endpoints = new TreeSet<>();
        for (AbstractUrlHandlerMapping mapping : context.getBeansOfType(AbstractUrlHandlerMapping.class).values()) {
            mapping.getHandlerMap().forEach((path, handler) -> {
                if (handler instanceof WebSocketHttpRequestHandler) {
                    endpoints.add(path);
                }
            });
        }
        return endpoints;
    }

    private void record(
            String surface,
            String role,
            String key,
            String coverage,
            Entry entry,
            Outcome outcome,
            List<String> violations
    ) {
        String listed = entry == null ? "-" : entry.kind().name();
        reportRows.add(surface + " | " + role + " | " + key + " | " + coverage + " | " + listed + " | "
                + (outcome.timedOut() ? "timeout" : String.valueOf(outcome.status()))
                + (violations.isEmpty() ? "" : " | " + violations)
                + (violations.isEmpty() && (outcome.success() || outcome.status() == 403 || outcome.status() == 404)
                        ? "" : " | " + snippet(outcome.body())));
        for (String violation : violations) {
            String kindName = violation.contains(" ") ? violation.substring(0, violation.indexOf(' ')) : violation;
            String detail = violation.contains(" ") ? violation.substring(violation.indexOf(' ') + 1) : "";
            findings.add(new Finding(surface, key, role, kindName, outcome.status(), detail));
        }
    }

    /** Start of a response body for triage, with planted marker values replaced by their labels. */
    private String snippet(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String text = body.replaceAll("\\s+", " ");
        int index = 0;
        for (String marker : fixture.secretMarkers()) {
            index++;
            text = text.replace(marker, "<secret#" + index + ">");
        }
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }

    private void assertNoOpenFindings(String surface) {
        List<String> open = findings.stream()
                .filter(finding -> finding.surface().equals(surface))
                .map(Finding::line)
                .toList();
        summary.put(surface + " findings", String.valueOf(open.size()));
        assertThat(open).as("cross-tenant findings on " + surface + " (details in " + REPORT_DIR + "/report.md)")
                .isEmpty();
    }

    private boolean skipped(Route route) {
        return kind(allowlist.find("rest", route.key()).orElse(null)) == Kind.SKIP;
    }

    private static Kind kind(Entry entry) {
        return entry == null ? null : entry.kind();
    }

    private static boolean alwaysAllowed(String pattern) {
        return pattern.startsWith("/api/v1/auth/") || pattern.equals("/api/v1/info") || pattern.startsWith("/actuator")
                || pattern.equals("/error");
    }

    private Set<String> allMarkers() {
        Set<String> markers = new LinkedHashSet<>(fixture.secretMarkers());
        markers.addAll(fixture.identityMarkers());
        return markers;
    }

    /** Planted markers present in the response that the request did not carry. Values are not echoed into reports. */
    private List<String> leaked(String body, String requestText) {
        if (body == null || body.isEmpty()) {
            return List.of();
        }
        String haystack = body.toLowerCase(Locale.ROOT);
        String request = requestText.toLowerCase(Locale.ROOT);
        List<String> leaked = new ArrayList<>();
        int index = 0;
        for (String marker : fixture.secretMarkers()) {
            index++;
            String lower = marker.toLowerCase(Locale.ROOT);
            if (haystack.contains(lower) && !request.contains(lower)) {
                leaked.add("secret#" + index);
            }
        }
        index = 0;
        for (String marker : fixture.identityMarkers()) {
            index++;
            String lower = marker.toLowerCase(Locale.ROOT);
            if (haystack.contains(lower) && !request.contains(lower)) {
                leaked.add("identity#" + index);
            }
        }
        return leaked;
    }

    private static boolean containsAny(String body, Collection<String> markers) {
        String haystack = body.toLowerCase(Locale.ROOT);
        return markers.stream().anyMatch(marker -> haystack.contains(marker.toLowerCase(Locale.ROOT)));
    }

    private static String statusClass(Outcome outcome) {
        if (outcome.timedOut()) {
            return "timeout";
        }
        int status = outcome.status();
        return status == 403 || status == 404 ? String.valueOf(status) : (status / 100) + "xx";
    }

    private JsonNode parse(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (Exception ex) {
            return null;
        }
    }

    private String frameType(String frame) {
        JsonNode node = parse(frame);
        return node == null ? "?" : node.path("type").asString("?");
    }
}
