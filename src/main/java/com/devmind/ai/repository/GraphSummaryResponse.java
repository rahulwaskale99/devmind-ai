package com.devmind.ai.repository;

import java.util.Map;

public record GraphSummaryResponse(
        int nodeCount,
        int edgeCount,
        Map<String, Long> nodesByKind,
        Map<String, Long> edgesByKind
) {
}
