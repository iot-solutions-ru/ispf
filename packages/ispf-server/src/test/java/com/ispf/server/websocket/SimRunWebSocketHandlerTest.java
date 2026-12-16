package com.ispf.server.websocket;

import tools.jackson.databind.ObjectMapper;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.server.sim.SimRunSessionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SimRunWebSocketHandlerTest {

    private SimRunSessionRegistry registry;
    private SimRunWebSocketHandler handler;
    private final List<String> sent = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        registry = new SimRunSessionRegistry();
        handler = new SimRunWebSocketHandler(new ObjectMapper(), registry);
        sent.clear();
    }

    private WebSocketSession openSession() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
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
    void subscribeReturnsSingleNodeSnapshot() throws Exception {
        WebSocketSession session = openSession();
        UUID runId = UUID.randomUUID();
        registry.register(runId, new RunControl());
        sent.clear();
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"subscribe\",\"runId\":\"" + runId + "\"}"
        ));
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst()).contains("subscribe_ack");
        assertThat(sent.getFirst()).contains(runId.toString());
        assertThat(sent.getFirst()).contains("\"active\":true");
        assertThat(sent.getFirst()).contains("rest-primary");
    }
}
