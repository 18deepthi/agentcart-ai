package com.agentcart.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
@EnableConfigurationProperties(AgentSettings.class)
class AgentConfiguration {
    @Bean
    AgentProvider groqProvider(ObjectMapper json, AgentSettings settings, Environment environment) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return new GroqClient(json, settings, http, URI.create("https://api.groq.com/openai/v1/chat/completions"),
                environment.getProperty("GROQ_API_KEY", "").strip());
    }
}
