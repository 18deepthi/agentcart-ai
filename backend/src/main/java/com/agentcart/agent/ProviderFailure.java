package com.agentcart.agent;

import org.springframework.http.HttpStatus;

final class ProviderFailure extends RuntimeException {
    enum Kind {
        UNCONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "Set GROQ_API_KEY to enable the assistant.", false),
        TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Groq took too long to respond.", true),
        THROTTLED(HttpStatus.SERVICE_UNAVAILABLE, "Groq is rate limiting requests. Try again later.", true),
        UNAVAILABLE(HttpStatus.BAD_GATEWAY, "Groq is temporarily unavailable.", true),
        CREDENTIALS(HttpStatus.SERVICE_UNAVAILABLE, "Groq rejected the configured credentials.", false),
        REQUEST_REJECTED(HttpStatus.BAD_GATEWAY, "Groq rejected the request. Check the configured tool-capable model.", false),
        TOOL_GENERATION_FAILED(HttpStatus.BAD_GATEWAY, "Groq could not generate a valid tool call. Please try again.", true),
        INVALID_RESPONSE(HttpStatus.BAD_GATEWAY, "Groq returned an invalid completion.", false),
        INTERRUPTED(HttpStatus.SERVICE_UNAVAILABLE, "The assistant request was interrupted.", false);

        final HttpStatus status;
        final String detail;
        final boolean retryable;

        Kind(HttpStatus status, String detail, boolean retryable) {
            this.status = status;
            this.detail = detail;
            this.retryable = retryable;
        }
    }

    final Kind kind;

    ProviderFailure(Kind kind) {
        super(kind.detail);
        this.kind = kind;
    }
}
