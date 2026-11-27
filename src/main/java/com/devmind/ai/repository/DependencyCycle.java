package com.devmind.ai.repository;

import java.util.List;
import java.util.UUID;

public record DependencyCycle(
        String componentId,
        int nodeCount,
        int edgeCount,
        List<CodeNodeSummary> nodes,
        List<String> edgeKinds
) {
}
