package com.devmind.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "devmind.ingestion")
public record IngestionProperties(
        @DefaultValue("1200") int chunkSize,
        @DefaultValue("200") int chunkOverlap,
        @DefaultValue("32") int embeddingBatchSize,
        @DefaultValue("5242880") long maxFileSize
) {
    public IngestionProperties {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunk-size must be positive");
        }
        if (chunkOverlap < 0 || chunkOverlap >= chunkSize) {
            throw new IllegalArgumentException("chunk-overlap must be between zero and chunk-size");
        }
        if (embeddingBatchSize <= 0) {
            throw new IllegalArgumentException("embedding-batch-size must be positive");
        }
        if (maxFileSize <= 0) {
            throw new IllegalArgumentException("max-file-size must be positive");
        }
    }
}
