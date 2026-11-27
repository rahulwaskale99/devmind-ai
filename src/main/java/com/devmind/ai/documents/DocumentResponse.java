package com.devmind.ai.documents;

import java.time.Instant;
import java.util.UUID;

public record DocumentResponse(
        UUID id,
        String filename,
        String contentType,
        String status,
        int chunkCount,
        String errorCode,
        Instant createdAt,
        Instant updatedAt
) {
    static DocumentResponse from(Document document) {
        return new DocumentResponse(
                document.getId(),
                document.getFilename(),
                document.getContentType(),
                document.getStatus().name(),
                document.getChunkCount(),
                document.getErrorCode(),
                document.getCreatedAt(),
                document.getUpdatedAt()
        );
    }
}
