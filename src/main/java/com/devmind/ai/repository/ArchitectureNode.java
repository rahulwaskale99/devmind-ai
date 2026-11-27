package com.devmind.ai.repository;

import java.util.List;
import java.util.UUID;

public record ArchitectureNode(
        String id,
        String kind,
        String name,
        String qualifiedName,
        String filePath,
        String packageName,
        UUID nodeId,
        int typeCount,
        int methodCount,
        int testCount,
        Integer startLine,
        Integer endLine
) {
}
