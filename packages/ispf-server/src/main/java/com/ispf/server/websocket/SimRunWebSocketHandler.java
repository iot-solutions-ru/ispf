package com.ispf.server.websocket;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimRunSessionRegistry;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal single-node sim run WebSocket channel ({@code /ws/sim}).
 *
 * <p>Primary live control/poses path remains REST {@code GET /api/v1/sim/runs/{id}/control}.
 * This stub authenticates like {@code /ws/objects}, accepts {@code subscribe}/{@code ping},
 * and returns a one-shot in-memory {@link SimRunSessionRegistry} snapshot when a run is active
 * on <em>this</em> node — only after the same model read ACL / tenant scope as REST control.
 * Multi-node affinity is harness/doc only — no cross-replica fan-out.
 */
@Component
public class SimRunWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(SimRunWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final SimRunSessionRegistry sessionRegistry;
    private final SimExperimentService experimentService;
    private final ObjectAccessService objectAccessService;
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private TenantScopeService tenantScopeService;
    private TenantVirtualRootService tenantVirtualRootService;

    public SimRunWebSocketHandler(
            ObjectMapper objectMapper,
            SimRunSessionRegistry sessionRegistry,
            SimExperimentService experimentService,
            ObjectAccessService objectAccessService
    ) {
        this.objectMapper = objectMapper;
        this.sessionRegistry = sessionRegistry;
        this.experimentService = experimentService;
        this.objectAccessService = objectAccessService;
    }

    @Autowired(required = false)
    void setTenantServices(
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        sessions.put(session.getId(), session);
        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("type", "hello");
        hello.put("channel", "sim");
        hello.put("transport", "rest-primary");
        hello.put(
                "hint",
                "Poll GET /api/v1/sim/runs/{runId}/control for live poses/control. "
                        + "This WS is a single-node stub; multi-node affinity is not implemented."
        );
        hello.put("controlPath", "/api/v1/sim/runs/{runId}/control");
        sendJson(session, hello);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        JsonNode root;
        try {
            root = objectMapper.readTree(message.getPayload());
        } catch (Exception ex) {
            sendJson(session, Map.of("type", "error", "message", "invalid JSON"));
            return;
        }
        String type = root.path("type").asText("");
        if ("ping".equals(type)) {
            sendJson(session, Map.of("type", "pong"));
            return;
        }
        if ("subscribe".equals(type)) {
            handleSubscribe(session, root);
            return;
        }
        sendJson(session, Map.of(
                "type", "error",
                "message", "unsupported type; use subscribe or ping",
                "transport", "rest-primary"
        ));
    }

    private void handleSubscribe(WebSocketSession session, JsonNode root) throws IOException {
        String runIdRaw = root.path("runId").asText("").trim();
        if (runIdRaw.isEmpty()) {
            sendJson(session, Map.of(
                    "type", "subscribe_ack",
                    "ok", false,
                    "message", "runId required",
                    "transport", "rest-primary"
            ));
            return;
        }
        UUID runId;
        try {
            runId = UUID.fromString(runIdRaw);
        } catch (IllegalArgumentException ex) {
            sendJson(session, Map.of(
                    "type", "subscribe_ack",
                    "ok", false,
                    "message", "invalid runId",
                    "transport", "rest-primary"
            ));
            return;
        }
        Authentication authentication = sessionAuthentication(session);
        try {
            requireReadRun(runId, authentication);
        } catch (ResponseStatusException ex) {
            sendJson(session, Map.of(
                    "type", "subscribe_ack",
                    "ok", false,
                    "message", "access denied",
                    "transport", "rest-primary"
            ));
            return;
        } catch (IllegalArgumentException ex) {
            sendJson(session, Map.of(
                    "type", "subscribe_ack",
                    "ok", false,
                    "message", "unknown run",
                    "transport", "rest-primary"
            ));
            return;
        }
        Map<String, Object> status = sessionRegistry.statusOrInactive(runId);
        Map<String, Object> ack = new LinkedHashMap<>();
        ack.put("type", "subscribe_ack");
        ack.put("ok", true);
        ack.put("runId", runId.toString());
        ack.put("transport", "rest-primary");
        ack.put("snapshot", status);
        ack.put(
                "note",
                "Snapshot is single-node in-memory only. Console should keep REST polling as primary."
        );
        sendJson(session, ack);
    }

    /** Same bar as {@code SimController.getControl}: tenant scope + model READ ACL. */
    private void requireReadRun(UUID runId, Authentication authentication) {
        String modelPath = experimentService.modelPathOfRun(runId);
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
    }

    private String canonicalPath(String path, Authentication authentication) {
        if (path == null || tenantVirtualRootService == null) {
            return path;
        }
        return tenantVirtualRootService.toCanonical(path, authentication);
    }

    private void requireScope(String path, Authentication authentication) {
        if (tenantScopeService != null && path != null && !path.isBlank()) {
            tenantScopeService.requirePathInScope(path, authentication);
        }
    }

    private static Authentication sessionAuthentication(WebSocketSession session) {
        Object raw = session.getAttributes().get(WebSocketAuthHandshakeInterceptor.AUTHENTICATION_ATTRIBUTE);
        return raw instanceof Authentication authentication ? authentication : null;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
    }

    private void sendJson(WebSocketSession session, Map<String, ?> payload) throws IOException {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(payload)));
        } catch (IOException ex) {
            log.debug("sim ws send failed session={}", session.getId(), ex);
            throw ex;
        }
    }
}
