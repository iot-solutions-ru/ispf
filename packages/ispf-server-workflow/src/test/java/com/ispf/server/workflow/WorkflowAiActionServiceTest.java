package com.ispf.server.workflow;

import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.server.config.AiProperties;
import com.ispf.server.spi.CredentialLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;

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
    void llmCompleteUsesBaseUrlFromCredentialMetadata() {
        AiProperties ai = new AiProperties();
        ai.setProvider("openai-compatible");
        CredentialLookup credentials = new CredentialLookup() {
            @Override
            public Optional<String> resolveSecret(String objectPath) {
                return Optional.of("site-key");
            }

            @Override
            public Map<String, Object> describe(String objectPath) {
                return Map.of("metadataJson", "{\"baseUrl\":\"http://127.0.0.1:1/v1\",\"model\":\"site-model\"}");
            }
        };
        WorkflowAiActionService configured = new WorkflowAiActionService(ai, credentials, new ObjectMapper());

        WorkflowException ex = assertThrows(
                WorkflowException.class,
                () -> configured.llmComplete("Summarize pump trend", "root.platform.credentials.llm", 1000)
        );
        assertTrue(ex.getMessage().startsWith("LLM_COMPLETE failed"));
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
