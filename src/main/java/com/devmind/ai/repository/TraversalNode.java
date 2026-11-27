package com.devmind.ai.repository;

import java.util.UUID;

public record TraversalNode(CodeNodeSummary node, int depth, UUID viaEdgeId) {
}
