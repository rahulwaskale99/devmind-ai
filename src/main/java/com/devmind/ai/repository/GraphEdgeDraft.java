package com.devmind.ai.repository;

import java.util.UUID;

public record GraphEdgeDraft(
        String kind,
        UUID sourceNodeId,
        UUID targetNodeId,
        String targetLabel,
        String resolution,
        String filePath,
        int lineNumber,
        String evidence
) {
}
