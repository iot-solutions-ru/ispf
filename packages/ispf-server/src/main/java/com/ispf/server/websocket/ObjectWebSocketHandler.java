package com.ispf.server.websocket;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.server.application.catalog.ApplicationEventCatalogService;
import com.ispf.server.config.WebSocketProperties;
import com.ispf.server.concurrent.ElasticWorkerLauncher;
import com.ispf.server.federation.FederationPaths;
import com.ispf.server.federation.FederationSubscribePollService;
import com.ispf.server.object.ObjectChangeEvent;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.object.pubsub.ClusterPathInterestStore;
import com.ispf.server.object.pubsub.ObjectWebSocketPathInterestRegistry;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableMemberAccessService;
import com.ispf.server.tenant.TenantVirtualRoot;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class ObjectWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ObjectWebSocketHandler.class);
    private static final String SUBSCRIBE_ATTR = "subscribedInterest";
    static final String LAST_SEND_FAILURE_ATTR = "lastObjectChangeSendFailure";
    static final String SEND_QUEUE_OVERFLOW_ATTR = "objectChangeSendQueueOverflow";

    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    /** Reverse index: subscribed path → sessions interested in that path (path-wide or any variables). */
    private final ConcurrentHashMap<String, Set<WebSocketSession>> pathSubscriptions = new ConcurrentHashMap<>();
    private final WebSocketProperties webSocketProperties;
    private final ConcurrentLinkedQueue<PendingSend> pendingSends = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<String, AtomicInteger> sessionPendingSendCounts = new ConcurrentHashMap<>();
    private final AtomicInteger pendingSendCount = new AtomicInteger();
    private final AtomicInteger droppedSendCount = new AtomicInteger();
    private final AtomicInteger sendFailureCount = new AtomicInteger();
    private final ConcurrentLinkedQueue<Map<String, Object>> recentSendFailures = new ConcurrentLinkedQueue<>();
    private ElasticWorkerLauncher sendWorkers;
    private final ObjectMapper objectMapper;
    private final FederationSubscribePollService federationSubscribePollService;
    private final ObjectPresenceService presenceService;
    private final ObjectManager objectManager;
    private final ApplicationEventCatalogService eventCatalogService;
    private final ObjectWebSocketPathInterestRegistry pathInterestRegistry;
    private final ClusterPathInterestStore clusterPathInterestStore;
    private final ObjectAccessService objectAccessService;
    private final VariableMemberAccessService variableMemberAccessService;
    private static final int REPLAY_CAPACITY = 1024;
    private final String streamId = java.util.UUID.randomUUID().toString();
    private final Object replayLock = new Object();
    private final AtomicLong replaySeq = new AtomicLong();
    private ReplayCursor replayBuffer = new ReplayCursor(0, REPLAY_CAPACITY);
    /** Client message types by {@code type}; any other type is ignored. */
    private final Map<String, MessageHandler> messageHandlers = Map.of(
            "subscribe", this::handleSubscribe,
            "subscribe_events", this::handleSubscribeEvents,
            "presence", this::handlePresence
    );

    public ObjectWebSocketHandler(
            WebSocketProperties webSocketProperties,
            ObjectMapper objectMapper,
            FederationSubscribePollService federationSubscribePollService,
            ObjectPresenceService presenceService,
            ObjectManager objectManager,
            ApplicationEventCatalogService eventCatalogService,
            ObjectWebSocketPathInterestRegistry pathInterestRegistry,
            ClusterPathInterestStore clusterPathInterestStore,
            ObjectAccessService objectAccessService,
            VariableMemberAccessService variableMemberAccessService
    ) {
        this.webSocketProperties = webSocketProperties;
        this.objectMapper = objectMapper;
        this.federationSubscribePollService = federationSubscribePollService;
        this.presenceService = presenceService;
        this.objectManager = objectManager;
        this.eventCatalogService = eventCatalogService;
        this.pathInterestRegistry = pathInterestRegistry;
        this.clusterPathInterestStore = clusterPathInterestStore;
        this.objectAccessService = objectAccessService;
        this.variableMemberAccessService = variableMemberAccessService;
    }

    @PostConstruct
    void startSendWorkers() {
        sendWorkers = new ElasticWorkerLauncher(
                webSocketProperties.resolvedSendElastic(),
                pendingSendCount::get,
                "ws-object-send",
                this::drainOneSend
        );
        sendWorkers.start();
    }

    private boolean drainOneSend() {
        PendingSend item = pendingSends.poll();
        if (item == null) {
            return false;
        }
        deliver(item);
        return true;
    }

    @PreDestroy
    void shutdownSendWorkers() {
        if (sendWorkers != null) {
            sendWorkers.close();
        }
        PendingSend item;
        while ((item = pendingSends.poll()) != null) {
            deliver(item);
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        // No broadcast: live interest starts only after an explicit non-empty subscribe.
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        discardPending(session);
        sessionPendingSendCounts.remove(session.getId());
        removeSessionFromIndex(session);
        Object username = session.getAttributes().get("username");
        Object path = session.getAttributes().get("presencePath");
        if (username instanceof String user && path instanceof String presencePath) {
            presenceService.remove(presencePath, user);
        }
        refreshFederationPollSubscriptions();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        JsonNode node = objectMapper.readTree(message.getPayload());
        String type = node.path("type").asString("");
        String tenantId = sessionTenantId(session);
        if (tenantId != null) {
            try {
                ObjectTreeTenantContext.runWithTenant(tenantId, () -> {
                    try {
                        dispatchTextMessage(session, node, type);
                    } catch (IOException ex) {
                        throw new java.io.UncheckedIOException(ex);
                    }
                });
            } catch (java.io.UncheckedIOException ex) {
                throw ex.getCause();
            }
            return;
        }
        dispatchTextMessage(session, node, type);
    }

    /** Message types a client may send on this socket. */
    public Set<String> messageTypes() {
        return messageHandlers.keySet();
    }

    private void dispatchTextMessage(WebSocketSession session, JsonNode node, String type) throws IOException {
        MessageHandler handler = messageHandlers.get(type);
        if (handler != null) {
            handler.handle(session, node);
        }
    }

    /** Direct reply to a client message. Shares the per-session lock with queued sends: one writer at a time. */
    private void sendReply(WebSocketSession session, Object payload) throws IOException {
        TextMessage message = new TextMessage(objectMapper.writeValueAsString(payload));
        synchronized (session) {
            if (session.isOpen()) {
                session.sendMessage(message);
            }
        }
    }

    @FunctionalInterface
    private interface MessageHandler {
        void handle(WebSocketSession session, JsonNode node) throws IOException;
    }

    private void handleSubscribeEvents(WebSocketSession session, JsonNode node) throws IOException {
        String appId = node.path("appId").asString(null);
        if (appId == null || appId.isBlank()) {
            sendReply(session, Map.of(
                    "type", "subscribe_events_result",
                    "accepted", List.of(),
                    "rejected", List.of(Map.of("event", "*", "reason", "APP_ID_REQUIRED"))
            ));
            return;
        }
        List<String> events = new ArrayList<>();
        JsonNode eventsNode = node.get("events");
        if (eventsNode != null && eventsNode.isArray()) {
            eventsNode.forEach(entry -> {
                if (entry.isString()) {
                    String eventId = entry.asString().trim();
                    if (!eventId.isBlank()) {
                        events.add(eventId);
                    }
                }
            });
        }
        Map<String, Object> result = eventCatalogService.filterSubscribableEvents(
                appId,
                events,
                sessionRoles(session)
        );
        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("type", "subscribe_events_result");
        response.put("appId", appId);
        response.putAll(result);
        sendReply(session, response);
    }

    @SuppressWarnings("unchecked")
    private List<String> sessionRoles(WebSocketSession session) {
        Object raw = session.getAttributes().get("roles");
        if (raw instanceof List<?> roles) {
            List<String> normalized = new ArrayList<>();
            for (Object role : roles) {
                if (role instanceof String value && !value.isBlank()) {
                    normalized.add(value);
                }
            }
            if (!normalized.isEmpty()) {
                return normalized;
            }
        }
        return List.of();
    }

    private void handleSubscribe(WebSocketSession session, JsonNode node) throws IOException {
        SessionInterest next = canonicalizeInterest(SessionInterest.parse(node), sessionTenantId(session));
        next = filterReadablePaths(next, sessionAuthentication(session));
        @SuppressWarnings("unchecked")
        SessionInterest previous = (SessionInterest) session.getAttributes().get(SUBSCRIBE_ATTR);
        session.getAttributes().put(SUBSCRIBE_ATTR, next);
        updateSubscriptionIndex(session, previous, next);
        refreshFederationPollSubscriptions();
        replaySince(session, next, node);
    }

    /**
     * Re-sends buffered object frames newer than the client's {@code lastSeq}.
     * A cursor older than the retained window gets {@code replay_gap} instead of a partial delta.
     */
    private void replaySince(WebSocketSession session, SessionInterest interest, JsonNode node) {
        JsonNode cursor = node.get("lastSeq");
        if (cursor == null || !cursor.isNumber() || interest == null || interest.isEmpty()) {
            return;
        }
        long since = cursor.asLong();
        List<ReplayCursor.ReplayItem> delta;
        boolean gap;
        long newest;
        synchronized (replayLock) {
            Long oldest = replayBuffer.oldestSeq();
            newest = replayBuffer.newestSeq();
            // A positive cursor only has meaning within the process that issued it.
            gap = (since > 0 && !streamId.equals(node.path("streamId").asString("")))
                    || since > newest || (oldest != null && oldest > since + 1);
            delta = gap ? List.of() : replayBuffer.deltaSince(since);
        }
        if (gap) {
            Map<String, Object> reset = new java.util.LinkedHashMap<>();
            reset.put("type", "replay_gap");
            reset.put("lastSeq", newest);
            reset.put("streamId", streamId);
            sendJson(session, "replay", reset);
            return;
        }
        for (ReplayCursor.ReplayItem item : delta) {
            if (!(item.payload() instanceof Map<?, ?> stored)) {
                continue;
            }
            Map<String, Object> message = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : stored.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    message.put(key, entry.getValue());
                }
            }
            String eventPath = message.get("path") instanceof String path ? path : "";
            String variableName = message.get("variableName") instanceof String name ? name : "";
            if (!sessionMayReceive(session, interest, eventPath, variableName)) {
                continue;
            }
            String pathForClient = virtualizeForSession(eventPath, session);
            if (pathForClient == null) {
                continue;
            }
            message.put("path", pathForClient);
            sendJson(session, eventPath, message);
        }
    }

    private boolean sessionMayReceive(
            WebSocketSession session,
            SessionInterest interest,
            String eventPath,
            String variableName
    ) {
        String tenantId = sessionTenantId(session);
        if (tenantId != null && !ObjectTreeTenantContext.isCanonicalVisible(
                eventPath, ObjectTreeTenantContext.Scope.tenant(tenantId))) {
            return false;
        }
        if (interest == null || !interest.matches(eventPath, variableName)) {
            return false;
        }
        return canSessionAccess(session, eventPath, variableName);
    }

    private boolean canSessionAccess(WebSocketSession session, String eventPath, String variableName) {
        String tenantId = sessionTenantId(session);
        if (tenantId != null) {
            return ObjectTreeTenantContext.callWithTenant(tenantId, () -> checkSessionAccess(session, eventPath, variableName));
        }
        return checkSessionAccess(session, eventPath, variableName);
    }

    private boolean checkSessionAccess(WebSocketSession session, String eventPath, String variableName) {
        if (!canSessionRead(session, eventPath)) {
            return false;
        }
        if (variableName == null || variableName.isBlank()) {
            return true;
        }
        return canSessionReadVariable(session, eventPath, variableName);
    }

    void resizeReplayBufferForTest(int capacity) {
        synchronized (replayLock) {
            replayBuffer = new ReplayCursor(0, capacity);
        }
    }

    /** Drop subscribed paths the session principal cannot READ, mirroring REST object filtering. */
    private SessionInterest filterReadablePaths(SessionInterest interest, Authentication authentication) {
        if (interest == null || authentication == null) {
            return interest;
        }
        Set<String> pathWide = new HashSet<>();
        for (String path : interest.pathWide) {
            if (objectAccessService.canRead(path, authentication)) {
                pathWide.add(path);
            }
        }
        Map<String, Set<String>> variablesByPath = new java.util.HashMap<>();
        for (Map.Entry<String, Set<String>> entry : interest.variablesByPath.entrySet()) {
            if (objectAccessService.canRead(entry.getKey(), authentication)) {
                Set<String> readableVariables = entry.getValue().stream()
                        .filter(variableName -> variableMemberAccessService.canRead(
                                entry.getKey(),
                                variableName,
                                authentication
                        ))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
                if (!readableVariables.isEmpty()) {
                    variablesByPath.put(entry.getKey(), readableVariables);
                }
            }
        }
        return new SessionInterest(pathWide, variablesByPath);
    }

    private static Authentication sessionAuthentication(WebSocketSession session) {
        Object raw = session.getAttributes().get(WebSocketAuthHandshakeInterceptor.AUTHENTICATION_ATTRIBUTE);
        return raw instanceof Authentication authentication ? authentication : null;
    }

    /**
     * Per-object READ check at delivery: subscribing to a readable ancestor must not leak
     * events from ACL-protected descendants. Sessions without a handshake identity
     * (RBAC disabled) keep the legacy open behavior.
     */
    private boolean canSessionRead(WebSocketSession session, String eventPath) {
        Authentication authentication = sessionAuthentication(session);
        return authentication == null || objectAccessService.canRead(eventPath, authentication);
    }

    private boolean canSessionReadVariable(
            WebSocketSession session,
            String eventPath,
            String variableName
    ) {
        Authentication authentication = sessionAuthentication(session);
        return authentication == null
                || variableMemberAccessService.canRead(eventPath, variableName, authentication);
    }

    private void handlePresence(WebSocketSession session, JsonNode node) throws IOException {
        String path = node.path("path").asString(null);
        String username = node.path("username").asString(null);
        String mode = node.path("mode").asString("view");
        if (path == null || username == null) {
            return;
        }
        String tenantId = sessionTenantId(session);
        if (tenantId != null && !ObjectTreeTenantContext.isValidPath(path)) {
            return;
        }
        String canonical = TenantVirtualRoot.toCanonical(path, tenantId);
        if (tenantId != null && !ObjectTreeTenantContext.isCanonicalVisible(
                canonical, ObjectTreeTenantContext.Scope.tenant(tenantId))) {
            return;
        }
        session.getAttributes().put("username", username);
        session.getAttributes().put("presencePath", canonical);
        presenceService.heartbeat(canonical, username, mode);
        String responsePath = virtualizeForSession(canonical, session);
        Map<String, Object> response = Map.of(
                "type", "presence",
                "path", responsePath != null ? responsePath : path,
                "entries", presenceService.listForPath(canonical).stream()
                        .map(entry -> Map.of(
                                "username", entry.username(),
                                "mode", entry.mode(),
                                "lastSeen", entry.lastSeen().toString()
                        ))
                        .toList()
        );
        sendReply(session, response);
    }

    private static String sessionTenantId(WebSocketSession session) {
        Object raw = session.getAttributes().get("tenantId");
        return raw instanceof String value && !value.isBlank() ? value : null;
    }

    private static SessionInterest canonicalizeInterest(SessionInterest interest, String tenantId) {
        if (interest == null || tenantId == null || tenantId.isBlank()) {
            return interest;
        }
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.Scope.tenant(tenantId);
        Set<String> pathWide = new HashSet<>();
        for (String path : interest.pathWide) {
            if (!ObjectTreeTenantContext.isValidPath(path)) {
                continue;
            }
            String canonical = TenantVirtualRoot.toCanonical(path, tenantId);
            if (ObjectTreeTenantContext.isCanonicalVisible(canonical, scope)) {
                pathWide.add(canonical);
            }
        }
        Map<String, Set<String>> variablesByPath = new java.util.HashMap<>();
        for (Map.Entry<String, Set<String>> entry : interest.variablesByPath.entrySet()) {
            if (!ObjectTreeTenantContext.isValidPath(entry.getKey())) {
                continue;
            }
            String canonical = TenantVirtualRoot.toCanonical(entry.getKey(), tenantId);
            if (ObjectTreeTenantContext.isCanonicalVisible(canonical, scope)) {
                variablesByPath.put(canonical, entry.getValue());
            }
        }
        return new SessionInterest(pathWide, variablesByPath);
    }

    private static String virtualizeForSession(String canonicalPath, WebSocketSession session) {
        String tenantId = sessionTenantId(session);
        if (tenantId == null) {
            return canonicalPath;
        }
        return TenantVirtualRoot.toVirtual(canonicalPath, tenantId);
    }

    public int activeSessionCount() {
        return (int) sessions.stream().filter(WebSocketSession::isOpen).count();
    }

    public int sendFailureCount() {
        return sendFailureCount.get();
    }

    public int pendingSendDepth() {
        return Math.max(0, pendingSendCount.get());
    }

    public int droppedSendCount() {
        return droppedSendCount.get();
    }

    public List<Map<String, Object>> sessionDeliveryErrors() {
        return List.copyOf(recentSendFailures);
    }

    @EventListener
    public void onObjectChange(ObjectChangeEvent event) {
        Long revision = event.revision();
        if (revision == null) {
            try {
                revision = objectManager.require(event.path()).revision();
            } catch (Exception ignored) {
                revision = null;
            }
        }
        Map<String, Object> canonical = new java.util.LinkedHashMap<>();
        canonical.put("type", event.type().name());
        canonical.put("path", event.path());
        canonical.put("variableName", event.variableName() != null ? event.variableName() : "");
        canonical.put("timestamp", event.timestamp().toString());
        canonical.put("streamId", streamId);
        if (revision != null) {
            canonical.put("revision", revision);
        }
        if (event.changedBy() != null) {
            canonical.put("changedBy", event.changedBy());
        }
        if (event.value() != null) {
            canonical.put("value", event.value());
        }
        if (event.previousValue() != null) {
            canonical.put("previousValue", event.previousValue());
        }
        synchronized (replayLock) {
            canonical.put("seq", replaySeq.incrementAndGet());
            replayBuffer.offer((Long) canonical.get("seq"), new java.util.LinkedHashMap<>(canonical));
        }
        for (WebSocketSession session : sessionsForEvent(event.path(), event.variableName())) {
            if (!session.isOpen()) {
                continue;
            }
            String pathForClient = virtualizeForSession(event.path(), session);
            if (pathForClient == null) {
                continue;
            }
            Map<String, Object> message = new java.util.LinkedHashMap<>(canonical);
            message.put("path", pathForClient);
            sendJson(session, event.path(), message);
        }
    }

    private void sendJson(WebSocketSession session, String path, Map<String, Object> message) {
        TextMessage payload;
        try {
            payload = new TextMessage(objectMapper.writeValueAsString(message));
        } catch (tools.jackson.core.JacksonException e) {
            recordSendFailure(session, path, e);
            return;
        }
        sendAsync(session, path, payload);
    }

    private void sendAsync(WebSocketSession session, String path, TextMessage payload) {
        enqueueSend(session, path, payload, 0);
    }

    private void enqueueSend(WebSocketSession session, String path, TextMessage payload, int attempt) {
        if (session == null || !session.isOpen() || payload == null) {
            return;
        }
        int max = webSocketProperties.getPendingSendMax();
        AtomicInteger sessionDepth = sessionPendingSendCounts.computeIfAbsent(
                session.getId(),
                ignored -> new AtomicInteger()
        );
        while (true) {
            int current = sessionDepth.get();
            if (current >= max) {
                dropOverflow(session, path);
                return;
            }
            if (sessionDepth.compareAndSet(current, current + 1)) {
                break;
            }
        }
        pendingSendCount.incrementAndGet();
        pendingSends.offer(new PendingSend(session, path, payload, attempt));
        sendWorkers.signalWork();
    }

    private void deliver(PendingSend item) {
        boolean stillQueued = item.queued.compareAndSet(true, false);
        if (stillQueued) {
            pendingSendCount.decrementAndGet();
            releaseSessionPendingSlot(item.session);
        }
        TextMessage payload = item.payload.getAndSet(null);
        if (!stillQueued || payload == null || item.session == null || !item.session.isOpen()) {
            return;
        }
        try {
            synchronized (item.session) {
                if (item.session.isOpen()) {
                    item.session.sendMessage(payload);
                }
            }
        } catch (Exception e) {
            if (item.attempt == 0 && item.session.isOpen()) {
                enqueueSend(item.session, item.path, payload, 1);
                return;
            }
            recordSendFailure(item.session, item.path, e);
        }
    }

    private void dropOverflow(WebSocketSession session, String path) {
        droppedSendCount.incrementAndGet();
        if (session.getAttributes().putIfAbsent(SEND_QUEUE_OVERFLOW_ATTR, Boolean.TRUE) != null) {
            return;
        }
        log.warn(
                "Closing websocket session {} — per-session object-change send queue at capacity {} (path {})",
                session.getId(),
                webSocketProperties.getPendingSendMax(),
                path
        );
        discardPending(session);
        try {
            session.close(CloseStatus.SERVICE_OVERLOAD);
        } catch (Exception ex) {
            log.debug("Websocket session {} close after send-queue overflow failed: {}", session.getId(), ex.toString());
        }
    }

    private void discardPending(WebSocketSession session) {
        if (session == null) {
            return;
        }
        for (PendingSend item : pendingSends) {
            if (item.session != session) {
                continue;
            }
            item.payload.set(null);
            if (item.queued.compareAndSet(true, false)) {
                pendingSendCount.decrementAndGet();
                releaseSessionPendingSlot(session);
            }
        }
        if (sendWorkers != null) {
            sendWorkers.signalWork();
        }
    }

    private void releaseSessionPendingSlot(WebSocketSession session) {
        if (session == null) {
            return;
        }
        AtomicInteger depth = sessionPendingSendCounts.get(session.getId());
        if (depth != null) {
            depth.decrementAndGet();
        }
    }

    private static final class PendingSend {
        private final WebSocketSession session;
        private final String path;
        private final AtomicReference<TextMessage> payload;
        private final int attempt;
        private final AtomicBoolean queued = new AtomicBoolean(true);

        private PendingSend(WebSocketSession session, String path, TextMessage payload, int attempt) {
            this.session = session;
            this.path = path;
            this.payload = new AtomicReference<>(payload);
            this.attempt = attempt;
        }
    }

    private void recordSendFailure(WebSocketSession session, String path, Exception error) {
        sendFailureCount.incrementAndGet();
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName()
                : error.getMessage();
        session.getAttributes().put(LAST_SEND_FAILURE_ATTR, message);
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("sessionId", session.getId());
        row.put("path", path);
        row.put("open", session.isOpen());
        row.put("error", message);
        recentSendFailures.add(row);
        while (recentSendFailures.size() > 16) {
            recentSendFailures.poll();
        }
        log.error("Object-change delivery failed for session {} path {}: {}", session.getId(), path, message);
    }

    private Set<WebSocketSession> sessionsForEvent(String eventPath, String variableName) {
        Set<WebSocketSession> candidates = new HashSet<>();
        if (pathSubscriptions.isEmpty()) {
            return candidates;
        }
        String prefix = "";
        for (String part : eventPath.split("\\.")) {
            prefix = prefix.isEmpty() ? part : prefix + "." + part;
            Set<WebSocketSession> subs = pathSubscriptions.get(prefix);
            if (subs != null) {
                candidates.addAll(subs);
            }
        }
        String childPrefix = eventPath + ".";
        for (Map.Entry<String, Set<WebSocketSession>> entry : pathSubscriptions.entrySet()) {
            if (entry.getKey().startsWith(childPrefix)) {
                candidates.addAll(entry.getValue());
            }
        }
        Set<WebSocketSession> targets = new HashSet<>();
        for (WebSocketSession session : candidates) {
            String tenantId = sessionTenantId(session);
            if (tenantId != null && !ObjectTreeTenantContext.isCanonicalVisible(
                    eventPath, ObjectTreeTenantContext.Scope.tenant(tenantId))) {
                continue;
            }
            if (!canSessionAccess(session, eventPath, variableName)) {
                continue;
            }
            if (variableName == null || variableName.isBlank()) {
                targets.add(session);
                continue;
            }
            Object raw = session.getAttributes().get(SUBSCRIBE_ATTR);
            if (raw instanceof SessionInterest interest && interest.allowsVariable(eventPath, variableName)) {
                targets.add(session);
            }
        }
        return targets;
    }

    private void updateSubscriptionIndex(WebSocketSession session, SessionInterest previous, SessionInterest next) {
        if (previous != null) {
            clearInterest(session, previous);
        }
        if (next == null || next.isEmpty()) {
            return;
        }
        for (String path : next.allPaths()) {
            pathSubscriptions.computeIfAbsent(path, ignored -> ConcurrentHashMap.newKeySet()).add(session);
            if (next.isPathWide(path)) {
                pathInterestRegistry.subscribePath(path);
                clusterPathInterestStore.subscribePath(path);
            } else {
                Set<String> variables = next.variablesFor(path);
                pathInterestRegistry.subscribeVariables(path, variables);
                // Cluster keeps path-level interest so owners still publish across replicas.
                clusterPathInterestStore.subscribePath(path);
            }
        }
    }

    private void clearInterest(WebSocketSession session, SessionInterest interest) {
        for (String path : interest.allPaths()) {
            Set<WebSocketSession> subs = pathSubscriptions.get(path);
            if (subs != null) {
                subs.remove(session);
                if (subs.isEmpty()) {
                    pathSubscriptions.remove(path);
                }
            }
            if (interest.isPathWide(path)) {
                pathInterestRegistry.unsubscribePath(path);
                clusterPathInterestStore.unsubscribePath(path);
            } else {
                Set<String> variables = interest.variablesFor(path);
                pathInterestRegistry.unsubscribeVariables(path, variables);
                clusterPathInterestStore.unsubscribePath(path);
            }
        }
    }

    private void removeSessionFromIndex(WebSocketSession session) {
        Object raw = session.getAttributes().get(SUBSCRIBE_ATTR);
        if (raw instanceof SessionInterest interest) {
            clearInterest(session, interest);
        }
        for (Set<WebSocketSession> subs : pathSubscriptions.values()) {
            subs.remove(session);
        }
        pathSubscriptions.entrySet().removeIf(entry -> entry.getValue().isEmpty());
    }

    @SuppressWarnings("unchecked")
    private void refreshFederationPollSubscriptions() {
        Set<String> federated = new HashSet<>();
        for (WebSocketSession session : sessions) {
            Object raw = session.getAttributes().get(SUBSCRIBE_ATTR);
            if (raw instanceof SessionInterest interest) {
                for (String path : interest.allPaths()) {
                    if (FederationPaths.isCatalogMirrorPath(path)) {
                        federated.add(path);
                    }
                }
            }
        }
        federationSubscribePollService.replaceSubscriptions(federated);
    }

    /**
     * Parsed WS {@code subscribe} payload.
     * Path without {@code variablesByPath} entry (or with {@code "*"}) = path-wide interest.
     */
    static final class SessionInterest {
        private final Set<String> pathWide;
        private final Map<String, Set<String>> variablesByPath;

        SessionInterest(Set<String> pathWide, Map<String, Set<String>> variablesByPath) {
            this.pathWide = Set.copyOf(pathWide);
            this.variablesByPath = Map.copyOf(variablesByPath);
        }

        static SessionInterest parse(JsonNode node) {
            Set<String> paths = new HashSet<>();
            JsonNode pathsNode = node.get("paths");
            if (pathsNode != null && pathsNode.isArray()) {
                pathsNode.forEach(entry -> {
                    if (entry.isString()) {
                        String path = entry.asString().trim();
                        if (!path.isBlank()) {
                            paths.add(path);
                        }
                    }
                });
            }
            Map<String, Set<String>> variablesByPath = new java.util.HashMap<>();
            JsonNode varsNode = node.get("variablesByPath");
            if (varsNode != null && varsNode.isObject()) {
                varsNode.properties().forEach(property -> {
                    String path = property.getKey() == null ? "" : property.getKey().trim();
                    if (path.isBlank() || !paths.contains(path)) {
                        return;
                    }
                    Set<String> variables = new HashSet<>();
                    JsonNode list = property.getValue();
                    if (list != null && list.isArray()) {
                        list.forEach(entry -> {
                            if (entry.isString()) {
                                String name = entry.asString().trim();
                                if (!name.isBlank()) {
                                    variables.add(name);
                                }
                            }
                        });
                    }
                    if (!variables.isEmpty() && !variables.contains("*")) {
                        variablesByPath.put(path, Set.copyOf(variables));
                    }
                });
            }
            Set<String> pathWide = new HashSet<>();
            for (String path : paths) {
                if (!variablesByPath.containsKey(path)) {
                    pathWide.add(path);
                }
            }
            return new SessionInterest(pathWide, variablesByPath);
        }

        boolean isEmpty() {
            return pathWide.isEmpty() && variablesByPath.isEmpty();
        }

        Set<String> allPaths() {
            Set<String> all = new HashSet<>(pathWide);
            all.addAll(variablesByPath.keySet());
            return all;
        }

        boolean isPathWide(String path) {
            return pathWide.contains(path);
        }

        Set<String> variablesFor(String path) {
            return variablesByPath.getOrDefault(path, Set.of());
        }

        boolean allowsPath(String eventPath) {
            for (String path : allPaths()) {
                if (pathMatches(path, eventPath)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Blank variable name means a structure or event frame: any subscription on the path qualifies.
         * A named variable still has to be in the variable set, or the path has to be path-wide.
         */
        boolean matches(String eventPath, String variableName) {
            if (variableName == null || variableName.isBlank()) {
                return allowsPath(eventPath);
            }
            return allowsVariable(eventPath, variableName);
        }

        boolean allowsVariable(String eventPath, String variableName) {
            for (String path : pathWide) {
                if (pathMatches(path, eventPath)) {
                    return true;
                }
            }
            for (Map.Entry<String, Set<String>> entry : variablesByPath.entrySet()) {
                if (pathMatches(entry.getKey(), eventPath) && entry.getValue().contains(variableName)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean pathMatches(String subscribed, String eventPath) {
            return eventPath.equals(subscribed)
                    || eventPath.startsWith(subscribed + ".")
                    || subscribed.startsWith(eventPath + ".");
        }
    }
}
