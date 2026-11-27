package com.devmind.ai.repository;

public record ExtractedFile(
        String path,
        String language,
        String content,
        long sizeBytes,
        int lineCount,
        String contentSha256,
        boolean test
) {
}
