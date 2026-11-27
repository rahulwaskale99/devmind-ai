package com.devmind.ai.repository;

import java.util.UUID;

public record GraphNodeDraft(
        UUID id,
        String kind,
        String name,
        String qualifiedName,
        String filePath,
        UUID parentId,
        int startLine,
        int endLine,
        boolean test,
        String signature,
        String returnType,
        String httpMethod,
        String route,
        String tableName,
        String packageName,
        String annotations
) {
}
