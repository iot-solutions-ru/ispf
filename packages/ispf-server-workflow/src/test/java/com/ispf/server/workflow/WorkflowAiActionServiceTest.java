package com.ispf.server.workflow;

import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.server.config.AiProperties;
import com.ispf.server.spi.CredentialLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkflowAiActionServiceTest {

    private WorkflowAiActionService service;

    @BeforeEach
    void setUp() {
        AiProperties ai = new AiProperties();
        ai.setProvider("noop");
        CredentialLookup credentials = new CredentialLookup() {
            @Override
            public Optional<String> resolveSecret(String objectPath) {
                return Optional.empty();
            }

            @Override
            public Map<String, Object> describe(String objectPath) {
                return Map.of();
            }
        };
        service = new WorkflowAiActionService(ai, credentials, new ObjectMapper());
    }

    @Test
    void invokeAgentPromptOnlyUsesLlmComplete() throws WorkflowException {
        String out = service.invokeAgent("Summarize pump trend", "ask", "", 1);
        assertTrue(out.contains("noop"));
    }

    @Test
    void invokeAgentRejectsNonEmptyToolAllowlist() {
        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> service.invokeAgent("goal", "ask", "get_variable_history", 1)
        );
        assertTrue(ex.getMessage().contains("toolAllowlist"));
    }

    @Test
    void llmCompleteWithoutBaseUrlFailsInsteadOfCallingAPublicDefault() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        ai.setBaseUrl("");
        WorkflowAiActionService configured = new WorkflowAiActionService(ai, emptyCredentials(), new ObjectMapper());

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "platform-default", 1000)
        );
        assertTrue(ex.getMessage().contains("base URL is not configured"));
    }

    @Test
    void llmCompleteWithoutBaseUrlFailsForPlainModelRef() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        WorkflowAiActionService configured = new WorkflowAiActionService(ai, emptyCredentials(), new ObjectMapper());

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "some-model", 1000)
        );
        assertTrue(ex.getMessage().contains("ISPF_AI_BASE_URL"));
    }

    @Test
    void llmCompleteWithoutModelFailsWhenBaseUrlIsSet() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        ai.setBaseUrl("http://127.0.0.1:1/v1");
        WorkflowAiActionService configured = new WorkflowAiActionService(ai, emptyCredentials(), new ObjectMapper());

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "platform-default", 1000)
        );
        assertTrue(ex.getMessage().contains("model is not configured"), ex.getMessage());
        assertTrue(ex.getMessage().contains("ISPF_AI_MODEL"), ex.getMessage());
    }

    @Test
    void llmCompleteWithoutModelAndBaseUrlReportsBaseUrlFirst() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        WorkflowAiActionService configured = new WorkflowAiActionService(ai, emptyCredentials(), new ObjectMapper());

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "platform-default", 1000)
        );
        assertTrue(ex.getMessage().contains("base URL is not configured"), ex.getMessage());
    }

    @Test
    void llmCompleteWithoutModelFailsForCredentialWithoutModel() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        WorkflowAiActionService configured = new WorkflowAiActionService(
                ai,
                credentials("site-key", "{\"baseUrl\":\"http://127.0.0.1:1/v1\"}"),
                new ObjectMapper()
        );

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "root.platform.credentials.llm", 1000)
        );
        assertTrue(ex.getMessage().contains("model is not configured"), ex.getMessage());
    }

    @Test
    void llmCompleteUsesBaseUrlModelAndKeyFromCredentialMetadata() throws Exception {
        try (RecordingLlmServer server = new RecordingLlmServer()) {
            AiProperties ai = new AiProperties();
            ai.setProvider("openai-compatible");
            ai.setBaseUrl("http://127.0.0.1:1/v1");
            ai.setModel("platform-model");
            WorkflowAiActionService configured = new WorkflowAiActionService(
                    ai,
                    credentials("site-key", "{\"baseUrl\":\"" + server.baseUrl() + "/v1\",\"model\":\"site-model\"}"),
                    new ObjectMapper()
            );

            String answer = configured.llmComplete("Summarize pump trend", "root.platform.credentials.llm", 5000);

            assertEquals("pong", answer);
            assertEquals("/v1/chat/completions", server.path.get());
            assertEquals("Bearer site-key", server.authorization.get());
            assertTrue(server.body.get().contains("\"model\":\"site-model\""), server.body.get());
        }
    }

    @Test
    void llmCompleteSendsPlatformModelToHostOnlyBaseUrlWithV1Appended() throws Exception {
        try (RecordingLlmServer server = new RecordingLlmServer()) {
            AiProperties ai = new AiProperties();
            ai.setProvider("ollama");
            ai.setBaseUrl(server.baseUrl());
            ai.setModel("qwen2.5:14b");
            WorkflowAiActionService configured = new WorkflowAiActionService(ai, emptyCredentials(), new ObjectMapper());

            String answer = configured.llmComplete("Summarize pump trend", "platform-default", 5000);

            assertEquals("pong", answer);
            assertEquals("/v1/chat/completions", server.path.get());
            assertNull(server.authorization.get());
            assertTrue(server.body.get().contains("\"model\":\"qwen2.5:14b\""), server.body.get());
        }
    }

    private static CredentialLookup credentials(String secret, String metadataJson) {
        return new CredentialLookup() {
            @Override
            public Optional<String> resolveSecret(String objectPath) {
                return Optional.of(secret);
            }

            @Override
            public Map<String, Object> describe(String objectPath) {
                return Map.of("metadataJson", metadataJson);
            }
        };
    }

    private static final class RecordingLlmServer implements AutoCloseable {
        final AtomicReference<String> path = new AtomicReference<>();
        final AtomicReference<String> authorization = new AtomicReference<>();
        final AtomicReference<String> body = new AtomicReference<>();
        private final HttpServer server;

        RecordingLlmServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                path.set(exchange.getRequestURI().getPath());
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] reply = "{\"model\":\"m\",\"choices\":[{\"message\":{\"content\":\"pong\"},\"finish_reason\":\"stop\"}]}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(reply);
                }
            });
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static CredentialLookup emptyCredentials() {
        return new CredentialLookup() {
            @Override
            public Optional<String> resolveSecret(String objectPath) {
                return Optional.empty();
            }

            @Override
            public Map<String, Object> describe(String objectPath) {
                return Map.of();
            }
        };
    }

    @Test
    void invokeAgentRejectsMaxStepsAboveOne() {
        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> service.invokeAgent("goal", "ask", "", 8)
        );
        assertTrue(ex.getMessage().contains("maxSteps"));
    }
}
