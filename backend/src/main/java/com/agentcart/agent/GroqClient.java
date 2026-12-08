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

final class GroqClient implements AgentProvider {
    private static final int MAX_RESPONSE_CHARS = 65536;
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

        HttpRequest outbound = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(settings.requestTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
        int retryCount = retryAllowed ? settings.retries() : 0;
        for (int attempt = 0; ; attempt++) {
            try {
                return send(outbound);
            } catch (ProviderFailure failure) {
                if (!failure.kind.retryable || attempt >= retryCount) {
                    throw failure;
                }
                waitToRetry(attempt);
            }
        }
    }

    private Reply send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            switch (response.statusCode()) {
                case 200: return parse(response.body());
                case 401, 403: throw new ProviderFailure(ProviderFailure.Kind.CREDENTIALS);
                case 429: throw new ProviderFailure(ProviderFailure.Kind.THROTTLED);
                default:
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
