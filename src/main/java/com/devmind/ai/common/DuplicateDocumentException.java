package com.devmind.ai.common;

import java.util.UUID;

public class DuplicateDocumentException extends RuntimeException {
    private final UUID existingDocumentId;

    public DuplicateDocumentException(UUID existingDocumentId) {
        super("A document with the same content already exists");
        this.existingDocumentId = existingDocumentId;
    }

    public UUID getExistingDocumentId() {
        return existingDocumentId;
    }
}
