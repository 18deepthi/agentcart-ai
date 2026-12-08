package com.agentcart.agent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("agentcart.agent")
@Validated
record AgentSettings(@NotBlank String model,
                     @Min(100) @Max(15000) int connectTimeoutMs,
                     @Min(100) @Max(30000) int requestTimeoutMs,
                     @Min(0) @Max(2) int retries,
                     @Min(1) @Max(8) int maxRounds,
                     @Min(1) @Max(16) int historyTurns) {}
