package com.devmind.ai.repository;

import java.util.UUID;

public record GraphEdgeView(
        UUID id,
        String kind,
        UUID sourceNodeId,
        String sourceNodeName,
        UUID targetNodeId,
        String targetNodeName,
        String targetLabel,
        String resolution,
        String filePath,
        int lineNumber,
        String evidence
) {
}
