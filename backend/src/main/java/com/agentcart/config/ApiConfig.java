package com.agentcart.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.web.util.HttpSessionMutexListener;

import java.time.Clock;

@Configuration
@OpenAPIDefinition(info = @Info(title = "AgentCart AI", version = "0.1",
        description = "Fictional commerce. Bootstrap /api/session and send X-CSRF-Token on cart and checkout writes. Checkout is simulated and requires explicit approval."))
class ApiConfig {
    @Bean
    ServletListenerRegistrationBean<HttpSessionMutexListener> shoppingSessionMutex() {
        return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
    }

    @Bean
    OpenApiCustomizer commerceResponses() {
        return specification -> specification.getPaths().forEach((path, operations) ->
                operations.readOperationsMap().forEach((method, operation) -> {
                    if (method == PathItem.HttpMethod.GET || !path.startsWith("/api/")) {
                        return;
                    }
                    operation.addParametersItem(new HeaderParameter().name("X-CSRF-Token")
                            .required(true).schema(new StringSchema())
                            .description("Token returned by GET /api/session for your session cookie."));
                    operation.getResponses().addApiResponse("403", new ApiResponse().description("Missing or invalid CSRF token"));
                    if (!path.startsWith("/api/agent/")) {
                        operation.getResponses().addApiResponse("409",
                                new ApiResponse().description("Cart or checkout constraint conflict"));
                    }
                }));
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
