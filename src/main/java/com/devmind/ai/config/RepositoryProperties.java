package com.devmind.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "devmind.repository")
public record RepositoryProperties(
        @DefaultValue("26214400") long maxArchiveSize,
        @DefaultValue("52428800") long maxUncompressedSize,
        @DefaultValue("1048576") int maxFileSize,
        @DefaultValue("5000") int maxEntries,
        @DefaultValue("2000") int maxJavaFiles,
        @DefaultValue("1024") int maxPathLength,
        @DefaultValue("5") int defaultQueryDepth,
        @DefaultValue("8") int maxQueryDepth
) {
    public RepositoryProperties {
        if (maxArchiveSize <= 0) {
            throw new IllegalArgumentException("max-archive-size must be positive");
        }
        if (maxUncompressedSize <= 0) {
            throw new IllegalArgumentException("max-uncompressed-size must be positive");
        }
        if (maxFileSize <= 0 || maxFileSize > maxUncompressedSize) {
            throw new IllegalArgumentException("max-file-size must be positive and within max-uncompressed-size");
        }
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("max-entries must be positive");
        }
        if (maxJavaFiles <= 0 || maxJavaFiles > maxEntries) {
            throw new IllegalArgumentException("max-java-files must be between one and max-entries");
        }
        if (maxPathLength < 64) {
            throw new IllegalArgumentException("max-path-length must be at least 64");
        }
        if (defaultQueryDepth <= 0 || defaultQueryDepth > maxQueryDepth) {
            throw new IllegalArgumentException("default-query-depth must be within max-query-depth");
        }
        if (maxQueryDepth > 20) {
            throw new IllegalArgumentException("max-query-depth must not exceed 20");
        }
    }
}
