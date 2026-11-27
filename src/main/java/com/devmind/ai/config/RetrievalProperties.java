package com.devmind.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "devmind.retrieval")
public record RetrievalProperties(
        @DefaultValue("5") int topK,
        @DefaultValue("0.05") double minimumScore,
        @DefaultValue("12000") int maximumContextCharacters
) {
    public RetrievalProperties {
        if (topK <= 0) {
            throw new IllegalArgumentException("top-k must be positive");
        }
        if (minimumScore < 0 || minimumScore > 1) {
            throw new IllegalArgumentException("minimum-score must be between zero and one");
        }
        if (maximumContextCharacters <= 0) {
            throw new IllegalArgumentException("maximum-context-characters must be positive");
        }
    }
}
