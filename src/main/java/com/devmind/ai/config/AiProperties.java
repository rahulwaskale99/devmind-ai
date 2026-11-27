package com.devmind.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "devmind.ai")
public record AiProperties(
        @DefaultValue("local") String provider,
        @DefaultValue("1536") int localEmbeddingDimensions,
        OpenAI openai
) {
    public AiProperties {
        if (provider == null || !provider.equalsIgnoreCase("local") && !provider.equalsIgnoreCase("openai")) {
            throw new IllegalArgumentException("AI provider must be either local or openai");
        }
        if (localEmbeddingDimensions <= 0) {
            throw new IllegalArgumentException("local-embedding-dimensions must be positive");
        }
    }

    public record OpenAI(
            @DefaultValue("https://api.openai.com/v1") String baseUrl,
            @DefaultValue("") String apiKey,
            @DefaultValue("text-embedding-3-small") String embeddingModel,
            @DefaultValue("gpt-4o-mini") String chatModel,
            @DefaultValue("3s") Duration connectTimeout,
            @DefaultValue("30s") Duration readTimeout,
            @DefaultValue("3") int maxAttempts,
            @DefaultValue("250ms") Duration retryDelay,
            @DefaultValue("1024") int maxOutputTokens
    ) {
        public OpenAI {
            if (connectTimeout.isZero() || connectTimeout.isNegative()
                    || readTimeout.isZero() || readTimeout.isNegative()) {
                throw new IllegalArgumentException("AI provider timeouts must be positive");
            }
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("AI provider max-attempts must be at least one");
            }
            if (retryDelay.isNegative()) {
                throw new IllegalArgumentException("AI provider retry-delay cannot be negative");
            }
            if (maxOutputTokens <= 0) {
                throw new IllegalArgumentException("AI provider max-output-tokens must be positive");
            }
        }
    }
}
