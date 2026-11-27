package com.devmind.ai.repository;

import java.util.List;

public record DependencyPath(
        List<CodeNodeSummary> nodes,
        List<GraphEdgeView> edges
) {
}
