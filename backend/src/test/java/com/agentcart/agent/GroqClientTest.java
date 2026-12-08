package com.agentcart.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

    private GroqClient client(String key) {
        return new GroqClient(json, new AgentSettings("test-model", 100, 100, 1, 4, 4),
                transport, URI.create("https://example.invalid/completions"), key);
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        if (status == 200) when(response.body()).thenReturn(body);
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
