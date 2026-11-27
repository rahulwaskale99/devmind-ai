package com.devmind.ai.repository;

import java.util.List;

public record TraversalResult(
        List<TraversalNode> nodes,
        List<GraphEdgeView> edges
) {
}
