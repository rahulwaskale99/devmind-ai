package com.devmind.ai.documents;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<Document, UUID> {
    Optional<Document> findByIdAndUserId(UUID id, UUID userId);

    Optional<Document> findByUserIdAndContentSha256(UUID userId, String contentSha256);

    java.util.List<Document> findByUserIdOrderByCreatedAtDesc(UUID userId);

    java.util.List<Document> findByStatus(Document.Status status);

    org.springframework.data.domain.Page<Document> findByUserId(UUID userId,
            org.springframework.data.domain.Pageable pageable);
}
