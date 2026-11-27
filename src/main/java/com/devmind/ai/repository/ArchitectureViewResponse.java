package com.devmind.ai.repository;

import java.util.List;

public record ArchitectureViewResponse(
        String groupBy,
        int nodeCount,
        int edgeCount,
        List<ArchitectureNode> nodes,
        List<ArchitectureEdge> edges
) {
}
