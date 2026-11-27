package com.devmind.ai.documents;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<Document, UUID> {
    Optional<Document> findByIdAndUserId(UUID id, UUID userId);

    Optional<Document> findByUserIdAndContentSha256(UUID userId, String contentSha256);

    java.util.List<Document> findByUserIdOrderByCreatedAtDesc(UUID userId);

    java.util.List<Document> findByStatus(Document.Status status);

    org.springframework.data.domain.Page<Document> findByUserId(UUID userId,
            org.springframework.data.domain.Pageable pageable);

    @Modifying
    @Transactional
    @Query("""
            UPDATE Document d
            SET d.status = :newStatus, d.errorCode = :errorCode, d.updatedAt = CURRENT_TIMESTAMP
            WHERE d.id = :id AND d.status = :expectedStatus
            """)
    int transitionStatus(@Param("id") UUID id,
                         @Param("expectedStatus") Document.Status expectedStatus,
                         @Param("newStatus") Document.Status newStatus,
                         @Param("errorCode") String errorCode);
}
