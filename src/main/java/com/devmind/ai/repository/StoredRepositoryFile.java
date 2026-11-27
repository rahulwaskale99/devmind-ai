package com.devmind.ai.repository;

import java.util.UUID;

public record StoredRepositoryFile(
        UUID id,
        String path,
        String language,
        boolean test,
        int lineCount,
        String content
) {
}
