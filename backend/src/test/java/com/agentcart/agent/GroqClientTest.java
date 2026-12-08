package com.agentcart.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class GroqClientTest {
    private static final String NATIVE_REPLY = """
            {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
              {"id":"call_1","type":"function","function":{"name":"searchProducts","arguments":"{\\"q\\":\\"desk\\"}"}}
            ]}}]}
            """;
    private final ObjectMapper json = new ObjectMapper();
    private HttpClient transport;

    @BeforeEach
    void setup() {
        transport = mock(HttpClient.class);
    }

    @Test
    void sendsNativeStructuresAndParsesArguments() throws Exception {
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenAnswer(invocation -> {
            HttpRequest request = invocation.getArgument(0);
            assertThat(request.headers().firstValue("Authorization")).contains("Bearer test-credential");
            JsonNode body = json.readTree(body(request));
            assertThat(body.path("model").asText()).isEqualTo("test-model");
            assertThat(body.path("tool_choice").asText()).isEqualTo("auto");
            assertThat(body.at("/tools/0/type").asText()).isEqualTo("function");
            assertThat(body.toString()).doesNotContain("test-credential");
            return response(200, NATIVE_REPLY);
        });
        var reply = client("test-credential").complete(List.of(json.readTree("{\"role\":\"user\",\"content\":\"Desk\"}")),
                List.of(json.readTree("{\"type\":\"function\"}")), true, true);
        assertThat(reply.calls()).containsExactly(new AgentProvider.Call("call_1", "searchProducts", "{\"q\":\"desk\"}"));
    }

    @Test
    void missingCredentialNeverSendsAnHttpRequest() {
        assertThatThrownBy(() -> client("").complete(List.of(), List.of(), true, true))
                .isInstanceOfSatisfying(ProviderFailure.class, failure ->
                        assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.UNCONFIGURED));
        verifyNoInteractions(transport);
    }

    @Test
    void malformedCredentialNeverEntersTheTransport() {
        assertThatThrownBy(() -> client("private\ninvalid").complete(List.of(), List.of(), true, true))
                .isInstanceOfSatisfying(ProviderFailure.class, failure -> {
                    assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.CREDENTIALS);
                    assertThat(failure.getMessage()).doesNotContain("private");
                });
        verifyNoInteractions(transport);
    }

    @Test
    void retriesOneTransientResponseBeforeTools() throws Exception {
        var throttled = response(429, "never echo");
        var completed = response(200, NATIVE_REPLY);
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(throttled, completed);
        assertThat(client("test-credential").complete(List.of(), List.of(), true, true).calls()).hasSize(1);
        verify(transport, times(2)).send(any(), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void timeoutAfterWriteIsNotRetriedOrDisclosed() throws Exception {
        when(transport.send(any(), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("sensitive transport detail"));
        assertThatThrownBy(() -> client("test-credential").complete(List.of(), List.of(), false, false))
                .isInstanceOfSatisfying(ProviderFailure.class, failure -> {
                    assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.TIMEOUT);
                    assertThat(failure.getMessage()).doesNotContain("sensitive");
                });
        verify(transport).send(any(), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void credentialAndMalformedResponsesAreSanitized() throws Exception {
        var denied = response(401, "sensitive body");
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(denied);
        assertThatThrownBy(() -> client("test-credential").complete(List.of(), List.of(), true, true))
                .isInstanceOfSatisfying(ProviderFailure.class, failure -> {
                    assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.CREDENTIALS);
                    assertThat(failure.getMessage()).doesNotContain("sensitive");
                });
        verify(transport).send(any(), any(HttpResponse.BodyHandler.class));
        assertThatThrownBy(() -> client("test-credential").parse("{\"choices\":[]}"))
                .isInstanceOfSatisfying(ProviderFailure.class, failure ->
                        assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.INVALID_RESPONSE));
    }

    @Test
    void logsOnlyAllowlistedProviderErrorDetails(CapturedOutput output) throws Exception {
        var rejected = response(400,
                "{\"error\":{\"code\":\"tool_use_failed\",\"type\":\"invalid_request_error\","
                        + "\"message\":\"secret credential and private prompt\"}}");
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(rejected);
        assertThatThrownBy(() -> client("test-credential").complete(List.of(), List.of(), true, false))
                .isInstanceOf(ProviderFailure.class);
        assertThat(output.getOut()).contains("status=400", "tool_use_failed", "invalid_request_error")
                .doesNotContain("secret credential", "private prompt", "test-credential");
    }

    @Test
    void retriesToolGenerationFailureWithAdjustedTemperatureAndSafeCategory(CapturedOutput output) throws Exception {
        var rejected = response(400, """
                {"error":{"code":"tool_use_failed","type":"invalid_request_error",
                "message":"Invalid tool call generated","failed_generation":{
                "reason":"Tool call arguments are not valid JSON","attempted_arguments":"private arguments"}}}
                """);
        var completed = response(200, NATIVE_REPLY);
        List<JsonNode> requests = new java.util.ArrayList<>();
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenAnswer(invocation -> {
            requests.add(json.readTree(body(invocation.getArgument(0))));
            return requests.size() == 1 ? rejected : completed;
        });
        assertThat(client("test-credential").complete(List.of(), List.of(), true, true).calls()).hasSize(1);
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).path("temperature").asDouble()).isZero();
        assertThat(requests.get(1).path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(output.getOut()).contains("tool failure=invalid_json", "failed generation=object")
                .doesNotContain("private arguments", "test-credential");
    }

    @Test
    void neverRetriesToolGenerationFailureAfterAttemptedWrite() throws Exception {
        var rejected = response(400, "{\"error\":{\"code\":\"tool_use_failed\"}}");
        when(transport.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(rejected);
        assertThatThrownBy(() -> client("test-credential").complete(List.of(), List.of(), true, false))
                .isInstanceOfSatisfying(ProviderFailure.class, failure ->
                        assertThat(failure.kind).isEqualTo(ProviderFailure.Kind.TOOL_GENERATION_FAILED));
        verify(transport).send(any(), any(HttpResponse.BodyHandler.class));
    }

    private GroqClient client(String key) {
        return new GroqClient(json, new AgentSettings("test-model", 100, 100, 1, 4, 4),
                transport, URI.create("https://example.invalid/completions"), key);
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    private static String body(HttpRequest request) throws Exception {
        var result = new CompletableFuture<String>();
        var bytes = new java.io.ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer chunk) {
                byte[] buffer = new byte[chunk.remaining()];
                chunk.get(buffer);
                bytes.writeBytes(buffer);
            }
            public void onError(Throwable error) { result.completeExceptionally(error); }
            public void onComplete() { result.complete(bytes.toString(StandardCharsets.UTF_8)); }
        });
        return result.get(2, TimeUnit.SECONDS);
    }
}
