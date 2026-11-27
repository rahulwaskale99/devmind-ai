package com.devmind.ai.retrieval;

import java.util.UUID;

public record RetrievedChunk(
        UUID chunkId,
        UUID documentId,
        String filename,
        String content,
        String heading,
        int chunkIndex,
        double score
) {
}
