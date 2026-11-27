package com.devmind.ai.repository;

import java.time.Instant;
import java.util.UUID;

public record RepositoryResponse(
        UUID id,
        String name,
        String originalFilename,
        String status,
        int fileCount,
        int javaFileCount,
        int nodeCount,
        int edgeCount,
        String errorCode,
        Instant createdAt,
        Instant updatedAt
) {
    static RepositoryResponse from(RepositoryProject project) {
        return new RepositoryResponse(
                project.getId(),
                project.getName(),
                project.getOriginalFilename(),
                project.getStatus().name(),
                project.getFileCount(),
                project.getJavaFileCount(),
                project.getNodeCount(),
                project.getEdgeCount(),
                project.getErrorCode(),
                project.getCreatedAt(),
                project.getUpdatedAt()
        );
    }
}
