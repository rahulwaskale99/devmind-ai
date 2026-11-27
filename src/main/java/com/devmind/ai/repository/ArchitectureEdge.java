package com.devmind.ai.repository;

public record ArchitectureEdge(
        String sourceId,
        String targetId,
        String kind,
        int weight,
        String filePath,
        Integer lineNumber,
        String evidence
) {
}
