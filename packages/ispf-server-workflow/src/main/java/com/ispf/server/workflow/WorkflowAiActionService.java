package com.ispf.server.workflow;

import com.ispf.ai.LlmException;
import com.ispf.ai.LlmMessage;
import com.ispf.ai.LlmProvider;
import com.ispf.ai.LlmRequest;
import com.ispf.ai.LlmResponse;
import com.ispf.ai.openai.OpenAiCompatibleLlmProvider;
import com.ispf.plugin.workflow.WorkflowException;
import com.ispf.server.config.AiProperties;
import com.ispf.server.spi.CredentialLookup;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * BPMN AI service tasks (ADR-0049 Wave 2): {@code LLM_COMPLETE} and prompt-only {@code INVOKE_AGENT}.
 * Multi-step tool loops are not implemented here (use tree-first agent or {@code invoke_workflow_tool}).
 * {@code modelRef} may be {@code platform-default}, a model id, or a credentials vault path
 * ({@code root...}) with encrypted API key and optional metadata {@code baseUrl}/{@code model}.
 */
@Service
public class WorkflowAiActionService {

    private final AiProperties aiProperties;
    private final CredentialLookup credentialService;
    private final ObjectMapper objectMapper;

    public WorkflowAiActionService(
            AiProperties aiProperties,
            CredentialLookup credentialService,
            ObjectMapper objectMapper
    ) {
        this.aiProperties = aiProperties;
        this.credentialService = credentialService;
        this.objectMapper = objectMapper;
    }

    public String llmComplete(String prompt, String modelRef, int timeoutMs) throws WorkflowException {
        if (prompt == null || prompt.isBlank()) {
            throw new WorkflowException("LLM prompt is empty");
        }
        if (!aiProperties.isEnabled() || "noop".equalsIgnoreCase(aiProperties.getProvider())) {
            return "{\"severity\":\"info\",\"reason\":\"AI disabled (noop)\",\"echo\":"
                    + quote(prompt.length() > 200 ? prompt.substring(0, 200) : prompt) + "}";
        }
        try {
            ResolvedLlmEndpoint endpoint = resolveEndpoint(modelRef, timeoutMs);
            LlmProvider provider = new OpenAiCompatibleLlmProvider(
                    endpoint.baseUrl(),
                    endpoint.model(),
                    endpoint.apiKey(),
                    endpoint.timeout()
            );
            LlmResponse response = provider.complete(new LlmRequest(
                    endpoint.model(),
                    List.of(
                            new LlmMessage("system", "You are an OT automation assistant. Reply concisely."),
                            new LlmMessage("user", prompt)
                    ),
                    Math.min(aiProperties.getMaxTokens(), 4096),
                    aiProperties.getTemperature()
            ));
            return response.content() == null ? "" : response.content().trim();
        } catch (LlmException e) {
            throw new WorkflowException("LLM_COMPLETE failed: " + e.getMessage(), e);
        }
    }

    public String invokeAgent(
            String goal,
            String agentMode,
            String toolAllowlist,
            int maxSteps
    ) throws WorkflowException {
        if (goal == null || goal.isBlank()) {
            throw new WorkflowException("Agent goal is empty");
        }
        String allow = toolAllowlist == null ? "" : toolAllowlist.trim();
        if (!allow.isBlank()) {
            throw new WorkflowException(
                    "INVOKE_AGENT multi-step tool loop is not implemented (non-empty toolAllowlist). "
                            + "Use LLM_COMPLETE for a single completion, tree-first agent, or invoke_workflow_tool.");
        }
        int steps = maxSteps <= 0 ? 1 : Math.min(maxSteps, 32);
        if (steps > 1) {
            throw new WorkflowException(
                    "INVOKE_AGENT multi-step tool loop is not implemented (maxSteps=" + steps + "). "
                            + "Use maxSteps=1 with an empty toolAllowlist for one LLM completion, or LLM_COMPLETE.");
        }
        return llmComplete(goal, "platform-default", aiProperties.getTimeoutSeconds() * 1000);
    }

    public static String interpolate(String template, Map<String, String> variables) {
        if (template == null) {
            return "";
        }
        String result = template;
        if (variables != null) {
            for (Map.Entry<String, String> entry : variables.entrySet()) {
                result = result.replace("${" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
            }
        }
        return result;
    }

    private ResolvedLlmEndpoint resolveEndpoint(String modelRef, int timeoutMs) throws WorkflowException {
        Duration timeout = timeoutMs > 0
                ? Duration.ofMillis(timeoutMs)
                : Duration.ofSeconds(Math.max(1, aiProperties.getTimeoutSeconds()));

        String baseUrl = aiProperties.getBaseUrl();
        String apiKey = platformApiKey();
        String model = aiProperties.getModel();

        if (modelRef != null && !modelRef.isBlank() && !"platform-default".equals(modelRef)) {
            if (modelRef.startsWith("root.")) {
                Optional<String> secret = credentialService.resolveSecret(modelRef);
                if (secret.isPresent() && !secret.get().isBlank()) {
                    apiKey = secret.get();
                }
                Map<String, String> meta = readCredentialMetadata(modelRef);
                if (meta.containsKey("baseUrl") && !meta.get("baseUrl").isBlank()) {
                    baseUrl = meta.get("baseUrl");
                }
                if (meta.containsKey("model") && !meta.get("model").isBlank()) {
                    model = meta.get("model");
                }
            } else {
                model = modelRef;
            }
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new WorkflowException(
                    "LLM base URL is not configured: set ISPF_AI_BASE_URL (ispf.ai.base-url) "
                            + "or baseUrl in the metadata of the modelRef credential");
        }
        if (model == null || model.isBlank()) {
            throw new WorkflowException(
                    "LLM model is not configured: set ISPF_AI_MODEL (ispf.ai.model), "
                            + "or model in the metadata of the modelRef credential, or use a model id as modelRef");
        }
        return new ResolvedLlmEndpoint(baseUrl, model, apiKey == null ? "" : apiKey, timeout);
    }

    private Map<String, String> readCredentialMetadata(String objectPath) {
        Map<String, Object> described = credentialService.describe(objectPath);
        Object raw = described.get("metadataJson");
        if (raw == null || raw.toString().isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = objectMapper.readTree(raw.toString());
            Map<String, String> meta = new java.util.LinkedHashMap<>();
            if (node != null && node.isObject()) {
                node.properties().forEach(entry -> {
                    if (entry.getValue() != null && entry.getValue().isValueNode()) {
                        meta.put(entry.getKey(), entry.getValue().asString());
                    }
                });
            }
            return meta;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String platformApiKey() {
        String apiKey = aiProperties.getApiKey();
        if ((apiKey == null || apiKey.isBlank()) && aiProperties.getApiKeyEnv() != null) {
            String env = System.getenv(aiProperties.getApiKeyEnv());
            if (env != null && !env.isBlank()) {
                apiKey = env;
            }
        }
        return apiKey;
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private record ResolvedLlmEndpoint(String baseUrl, String model, String apiKey, Duration timeout) {
    }
}
