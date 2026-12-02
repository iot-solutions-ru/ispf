package com.ispf.server.ai.agent;

import com.ispf.server.application.bundle.ApplicationBundleSnapshotStore;
import com.ispf.server.audit.AuditEventService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Agent tool path: bundle changes made through the shared tool registry are audited as
 * {@code ai_agent} with the tool name, and the deployment history row carries the author.
 */
@SpringBootTest
@ActiveProfiles("test")
class AgentBundleChangeAuditIntegrationTest {

    private static final String APP_ID = "agent-audit-it";

    @Autowired
    private PlatformAgentToolRegistry toolRegistry;

    @Autowired
    private AuditEventService auditEventService;

    @Autowired
    private ApplicationBundleSnapshotStore snapshotStore;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void importAndRollbackThroughAgentToolsAreAuditedAsAiAgent() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "agent-dev", null, List.of(new SimpleGrantedAuthority("ROLE_admin")));
        AgentContext context = new AgentContext("agent-dev", auth, new AgentRunState(), AgentProfile.ADMIN, null, "sess-audit");

        importVersion("1.0.0", context);
        importVersion("1.1.0", context);
        Map<String, Object> rollback = toolRegistry.execute(
                "rollback_application_deploy",
                Map.of("appId", APP_ID, "version", "1.0.0"),
                context
        );
        assertThat(rollback.get("rolledBackTo")).isEqualTo("1.0.0");

        List<AuditEventService.AuditEvent> events = auditEventService.listRecent(AuditEventService.CATEGORY_BUNDLE, 200)
                .stream()
                .filter(event -> APP_ID.equals(event.targetId()))
                .toList();
        assertThat(events).extracting(AuditEventService.AuditEvent::action)
                .contains("bundle.import", "bundle.rollback")
                .doesNotContain("bundle.deploy");

        Map<String, Object> importDetails = details(events.stream()
                .filter(event -> "bundle.import".equals(event.action()))
                .filter(event -> event.detailsJson().contains("\"bundleVersion\":\"1.1.0\""))
                .findFirst()
                .orElseThrow());
        assertThat(importDetails)
                .containsEntry("actorKind", "ai_agent")
                .containsEntry("channel", "agent")
                .containsEntry("agentTool", "import_package")
                .containsEntry("agentSessionId", "sess-audit")
                .containsEntry("source", "agent.import_package")
                .containsEntry("previousVersion", "1.0.0")
                .containsEntry("outcome", "success");

        AuditEventService.AuditEvent rollbackEvent = events.stream()
                .filter(event -> "bundle.rollback".equals(event.action()))
                .findFirst()
                .orElseThrow();
        assertThat(rollbackEvent.actor()).isEqualTo("agent-dev");
        assertThat(details(rollbackEvent))
                .containsEntry("agentTool", "rollback_application_deploy")
                .containsEntry("bundleVersion", "1.0.0")
                .containsEntry("previousVersion", "1.1.0");

        List<Map<String, Object>> history = snapshotStore.listHistory(APP_ID);
        assertThat(history).allSatisfy(row -> {
            assertThat(row).containsEntry("deployedBy", "agent-dev");
            assertThat(row).containsEntry("actorKind", "ai_agent");
        });
    }

    private void importVersion(String version, AgentContext context) throws Exception {
        Map<String, Object> manifest = Map.of(
                "version", version,
                "displayName", "Agent Audit",
                "schemaName", "app_agent_audit_it",
                "migrations", List.of(Map.of(
                        "id", "001_agent_audit_item",
                        "sql", "CREATE TABLE IF NOT EXISTS agent_audit_item (id INT PRIMARY KEY)"
                ))
        );
        Map<String, Object> args = Map.of("appId", APP_ID, "manifest", manifest);
        assertThat(toolRegistry.execute("validate_bundle", args, context).get("status")).isEqualTo("OK");
        Map<String, Object> imported = toolRegistry.execute("import_package", args, context);
        assertThat(imported.get("status")).as(String.valueOf(imported)).isEqualTo("OK");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> details(AuditEventService.AuditEvent event) {
        return objectMapper.readValue(event.detailsJson(), Map.class);
    }
}
