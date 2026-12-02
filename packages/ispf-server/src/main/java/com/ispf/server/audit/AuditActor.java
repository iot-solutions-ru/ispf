package com.ispf.server.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Who made a change, resolved from server-side facts at the time of the change.
 *
 * @param username      authenticated principal name; null when there is none
 * @param kind          caller classification
 * @param authMethod    how the principal authenticated ({@code session_token}, {@code oidc_jwt},
 *                      {@code ui_pack_session}, {@code role_header}, {@code federation_on_behalf},
 *                      {@code none}, {@code other})
 * @param tenantId      tenant of the principal; null for platform (global) principals
 * @param tenantResolved false when the tenant directory could not be read
 * @param channel       agent channel ({@code mcp}, {@code agent}, {@code solution_generator}) or null
 * @param agentSessionId agent session, when the agent path supplied one
 * @param agentTool     agent tool name, when known
 * @param reason        free-text reason from {@code X-ISPF-Change-Reason}, trimmed and capped
 */
public record AuditActor(
        String username,
        AuditActorKind kind,
        String authMethod,
        String tenantId,
        boolean tenantResolved,
        String channel,
        String agentSessionId,
        String agentTool,
        String reason
) {

    public static AuditActor system() {
        return new AuditActor(null, AuditActorKind.SYSTEM, "none", null, true, null, null, null, null);
    }

    /** Value for the {@code actor} column: the username, or the kind when there is no principal. */
    public String actorLabel() {
        return username != null && !username.isBlank() ? username : kind.wireValue();
    }

    public Map<String, Object> toDetails() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("actorKind", kind.wireValue());
        details.put("authMethod", authMethod);
        details.put("tenantScope", tenantId != null ? "tenant" : "platform");
        if (tenantId != null) {
            details.put("tenantId", tenantId);
        }
        if (!tenantResolved) {
            details.put("tenantResolved", false);
        }
        putIfPresent(details, "channel", channel);
        putIfPresent(details, "agentSessionId", agentSessionId);
        putIfPresent(details, "agentTool", agentTool);
        putIfPresent(details, "reason", reason);
        return details;
    }

    private static void putIfPresent(Map<String, Object> details, String key, String value) {
        if (value != null && !value.isBlank()) {
            details.put(key, value);
        }
    }
}
