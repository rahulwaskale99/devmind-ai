package com.devmind.ai.repository;

import java.util.List;
import java.util.UUID;

public record DependencyPathsResponse(
        UUID fromNodeId,
        UUID toNodeId,
        String direction,
        int pathCount,
        List<DependencyPath> paths
) {
}
