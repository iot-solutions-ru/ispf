package com.ispf.server.audit;

/**
 * What kind of caller made a change. Stored as {@link #wireValue()} in audit details and
 * deployment history.
 */
public enum AuditActorKind {
    /** A signed-in person working in the Web Console or a hosted ui-pack. */
    HUMAN_UI("human_ui"),
    /** A bearer token presented by something other than the Web Console (scripts, CI, integrations). */
    API_TOKEN("api_token"),
    /** A platform agent tool call: MCP, the in-console AI agent, or the AI solution generator. */
    AI_AGENT("ai_agent"),
    /** Platform code with no caller: startup, schedulers, background sync. */
    SYSTEM("system"),
    /** The caller could not be classified from server-side facts. */
    UNKNOWN("unknown");

    private final String wireValue;

    AuditActorKind(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}
