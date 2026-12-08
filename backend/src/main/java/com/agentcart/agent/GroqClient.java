package com.agentcart.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class GroqClient implements AgentProvider {
    private static final int MAX_RESPONSE_CHARS = 65536;
    private static final Logger LOG = LoggerFactory.getLogger(GroqClient.class);
    private static final Set<String> ERROR_CODES = Set.of("invalid_api_key", "invalid_request_error",
            "rate_limit_exceeded", "model_not_found", "model_decommissioned", "tool_use_failed",
            "service_unavailable", "internal_server_error");
    private final ObjectMapper json;
    private final AgentSettings settings;
    private final HttpClient http;
    private final URI endpoint;
    private final String key;

    GroqClient(ObjectMapper json, AgentSettings settings, HttpClient http, URI endpoint, String key) {
        this.json = json;
        this.settings = settings;
        this.http = http;
        this.endpoint = endpoint;
        this.key = key;
    }

    @Override
    public String source() {
        return "groq";
    }

    @Override
    public boolean configured() {
        return !key.isBlank();
    }

    @Override
    public Reply complete(List<JsonNode> messages, List<JsonNode> tools, boolean allowTools, boolean retryAllowed) {
        if (key.isBlank()) {
            throw new ProviderFailure(ProviderFailure.Kind.UNCONFIGURED);
        }
        if (!key.matches("[!-~]{1,512}")) {
            throw new ProviderFailure(ProviderFailure.Kind.CREDENTIALS);
        }
        ObjectNode request = json.createObjectNode();
        request.put("model", settings.model());
        request.put("temperature", 0);
        request.put("max_completion_tokens", 800);
        request.set("messages", json.valueToTree(messages));
        if (!tools.isEmpty()) {
            request.set("tools", json.valueToTree(tools));
            request.put("tool_choice", allowTools ? "auto" : "none");
            request.put("parallel_tool_calls", false);
        }

        int retryCount = retryAllowed ? settings.retries() : 0;
        for (int attempt = 0; ; attempt++) {
            HttpRequest outbound = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofMillis(settings.requestTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
            try {
                return send(outbound, allowTools, attempt);
            } catch (ProviderFailure failure) {
                if (!failure.kind.retryable || attempt >= retryCount) {
                    throw failure;
                }
                if (failure.kind == ProviderFailure.Kind.TOOL_GENERATION_FAILED) {
                    request.put("temperature", Math.min(0.2 * (attempt + 1), 1.0));
                }
                waitToRetry(attempt);
            }
        }
    }

    private Reply send(HttpRequest request, boolean allowTools, int attempt) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LOG.warn("Groq request failed: HTTP status={}, error code={}, error type={}, tool choice={}, attempt={}, tool failure={}, failed generation={}",
                        response.statusCode(), safeErrorField(response.body(), "code"), safeErrorField(response.body(), "type"),
                        allowTools ? "auto" : "none", attempt + 1, toolFailureCategory(response.body()),
                        failedGenerationShape(response.body()));
            }
            switch (response.statusCode()) {
                case 200: return parse(response.body());
                case 401, 403: throw new ProviderFailure(ProviderFailure.Kind.CREDENTIALS);
                case 429: throw new ProviderFailure(ProviderFailure.Kind.THROTTLED);
                default:
                    if (response.statusCode() == 400 && "tool_use_failed".equals(safeErrorField(response.body(), "code"))) {
                        throw new ProviderFailure(ProviderFailure.Kind.TOOL_GENERATION_FAILED);
                    }
                    throw new ProviderFailure(response.statusCode() >= 500
                            ? ProviderFailure.Kind.UNAVAILABLE : ProviderFailure.Kind.REQUEST_REJECTED);
            }
        } catch (HttpTimeoutException exception) {
            throw new ProviderFailure(ProviderFailure.Kind.TIMEOUT);
        } catch (IOException exception) {
            throw new ProviderFailure(ProviderFailure.Kind.UNAVAILABLE);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ProviderFailure(ProviderFailure.Kind.INTERRUPTED);
        }
    }

    // Provider text can contain model output and user data. Emit categories only, never the text itself.
    private String toolFailureCategory(String body) {
        JsonNode error = errorNode(body);
        JsonNode reason = error.path("failed_generation").path("reason");
        String description = (error.path("message").asText("") + " " + reason.asText(""))
                .toLowerCase(Locale.ROOT);
        if ((description.contains("json") && (description.contains("invalid") || description.contains("not valid") || description.contains("parse")))) return "invalid_json";
        if ((description.contains("tool") || description.contains("function")) &&
                (description.contains("not found") || description.contains("not defined") || description.contains("unknown") || description.contains("undefined") || description.contains("not in request.tools"))) return "unknown_tool";
        if (description.contains("schema") || description.contains("validation") || description.contains("parameters") || description.contains("arguments")) return "arguments_or_schema";
        if (description.contains("tool_choice") || description.contains("tool choice")) return "tool_choice";
        return "unclassified";
    }

    private String failedGenerationShape(String body) {
        JsonNode value = errorNode(body).path("failed_generation");
        if (value.isTextual()) return "text";
        if (value.isObject()) return "object";
        if (value.isArray()) return "array";
        return "absent_or_other";
    }

    private JsonNode errorNode(String body) {
        if (body == null || body.length() > MAX_RESPONSE_CHARS) return json.missingNode();
        try {
            JsonNode root = json.readTree(body);
            return root == null ? json.missingNode() : root.path("error");
        } catch (IOException exception) {
            return json.missingNode();
        }
    }

    private String safeErrorField(String body, String field) {
        if (body == null || body.length() > MAX_RESPONSE_CHARS) return "unavailable";
        try {
            JsonNode value = json.readTree(body).path("error").path(field);
            String text = value.isTextual() ? value.textValue() : "";
            return ERROR_CODES.contains(text) ? text : "other";
        } catch (IOException | NullPointerException exception) {
            return "unavailable";
        }
    }

    private void waitToRetry(int attempt) {
        try {
            Thread.sleep(200L * (attempt + 1));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ProviderFailure(ProviderFailure.Kind.INTERRUPTED);
        }
    }

    Reply parse(String body) {
        if (body.length() > MAX_RESPONSE_CHARS) {
            throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
        }
        try {
            JsonNode root = json.readTree(body);
            if (root == null) throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
            JsonNode message = root.path("choices").path(0).path("message");
            JsonNode content = message.path("content");
            JsonNode calls = message.path("tool_calls");
            if (!"assistant".equals(message.path("role").asText()) ||
                    (!content.isTextual() && !content.isNull() && !content.isMissingNode()) ||
                    (!calls.isMissingNode() && !calls.isNull() && !calls.isArray())) {
                throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
            }

            List<Call> result = new ArrayList<>();
            for (JsonNode entry : calls) {
                JsonNode function = entry.path("function");
                if (!"function".equals(entry.path("type").asText()) ||
                        !entry.path("id").isTextual() || !function.path("name").isTextual() ||
                        !function.path("arguments").isTextual()) {
                    throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
                }
                result.add(new Call(entry.path("id").textValue(), function.path("name").textValue(),
                        function.path("arguments").textValue()));
            }
            if (!content.isTextual() && result.isEmpty()) {
                throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
            }
            return new Reply(content.textValue(), List.copyOf(result));
        } catch (JsonProcessingException exception) {
            throw new ProviderFailure(ProviderFailure.Kind.INVALID_RESPONSE);
        }
    }
}
