package com.devmind.ai.repository;

import java.util.List;

public record GraphAnalysis(List<GraphNodeDraft> nodes, List<GraphEdgeDraft> edges) {
}
