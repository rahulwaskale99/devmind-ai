package com.devmind.ai.repository;

import java.util.UUID;

public record CodeNodeSummary(
        UUID id,
        String kind,
        String name,
        String qualifiedName,
        String filePath,
        String packageName,
        String annotations,
        int startLine,
        int endLine,
        boolean test,
        String signature,
        String httpMethod,
        String route,
        String tableName
) {
}
