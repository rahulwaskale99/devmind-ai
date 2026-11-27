package com.devmind.ai.repository;

import java.util.UUID;

public record AffectedTest(CodeNodeSummary test, int depth, UUID viaEdgeId) {
}
