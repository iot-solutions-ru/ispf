package com.ispf.server.websocket;

import tools.jackson.databind.ObjectMapper;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimRunSessionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SimRunWebSocketHandlerTest {

    private SimRunSessionRegistry registry;
    private SimExperimentService experimentService;
    private ObjectAccessService objectAccessService;
    private SimRunWebSocketHandler handler;
    private final List<String> sent = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        registry = new SimRunSessionRegistry();
        experimentService = mock(SimExperimentService.class);
        objectAccessService = mock(ObjectAccessService.class);
        handler = new SimRunWebSocketHandler(
                new ObjectMapper(),
                registry,
                experimentService,
                objectAccessService
        );
        sent.clear();
    }

    private WebSocketSession openSession() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
        java.util.Map<String, Object> attrs = new java.util.concurrent.ConcurrentHashMap<>();
        attrs.put(
                WebSocketAuthHandshakeInterceptor.AUTHENTICATION_ATTRIBUTE,
                new UsernamePasswordAuthenticationToken("admin", "n/a", List.of())
        );
        when(session.getAttributes()).thenReturn(attrs);
        doAnswer(inv -> {
            TextMessage msg = inv.getArgument(0);
            sent.add(msg.getPayload());
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        handler.afterConnectionEstablished(session);
        return session;
    }

    @Test
    void helloDeclaresRestPrimary() throws Exception {
        openSession();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst()).contains("\"transport\":\"rest-primary\"");
        assertThat(sent.getFirst()).contains("\"channel\":\"sim\"");
    }

    @Test
    void subscribeReturnsSnapshotAfterReadAcl() throws Exception {
        WebSocketSession session = openSession();
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn("root.platform.sim.models.demo");
        registry.register(runId, new RunControl());
        sent.clear();
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"subscribe\",\"runId\":\"" + runId + "\"}"
        ));
        verify(objectAccessService).requireRead(eq("root.platform.sim.models.demo"), any());
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst()).contains("subscribe_ack");
        assertThat(sent.getFirst()).contains(runId.toString());
        assertThat(sent.getFirst()).contains("\"active\":true");
        assertThat(sent.getFirst()).contains("rest-primary");
    }

    @Test
    void subscribeDeniesWithoutReadAcl() throws Exception {
        WebSocketSession session = openSession();
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn("root.platform.sim.models.secret");
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "denied"))
                .when(objectAccessService).requireRead(eq("root.platform.sim.models.secret"), any());
        registry.register(runId, new RunControl());
        sent.clear();
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"subscribe\",\"runId\":\"" + runId + "\"}"
        ));
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst()).contains("\"ok\":false");
        assertThat(sent.getFirst()).contains("access denied");
        assertThat(sent.getFirst()).doesNotContain("\"snapshot\"");
        assertThat(sent.getFirst()).doesNotContain("\"paused\"");
    }
}
