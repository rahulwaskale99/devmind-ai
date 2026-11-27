package com.devmind.ai.repository;

import java.util.List;

public record CodeNodeDetail(
        CodeNodeSummary node,
        String returnType,
        String sourceExcerpt,
        boolean sourceTruncated,
        int childCount,
        List<GraphEdgeView> outgoing,
        List<GraphEdgeView> incoming
) {
}
