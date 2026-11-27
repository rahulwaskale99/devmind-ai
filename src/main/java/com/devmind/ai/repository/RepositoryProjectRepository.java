package com.devmind.ai.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RepositoryProjectRepository extends JpaRepository<RepositoryProject, UUID> {
    Optional<RepositoryProject> findByIdAndUserId(UUID id, UUID userId);

    Page<RepositoryProject> findByUserId(UUID userId, Pageable pageable);

    List<RepositoryProject> findByStatus(RepositoryProject.Status status);

    @Modifying
    @Transactional
    @Query("""
            UPDATE RepositoryProject r
            SET r.status = :newStatus, r.errorCode = :errorCode, r.updatedAt = CURRENT_TIMESTAMP
            WHERE r.id = :id AND r.status = :expectedStatus
            """)
    int transitionStatus(@Param("id") UUID id,
                         @Param("expectedStatus") RepositoryProject.Status expectedStatus,
                         @Param("newStatus") RepositoryProject.Status newStatus,
                         @Param("errorCode") String errorCode);

    @Modifying
    @Transactional
    @Query("""
            UPDATE RepositoryProject r
            SET r.status = :readyStatus, r.errorCode = NULL,
                r.nodeCount = :nodeCount, r.edgeCount = :edgeCount, r.updatedAt = CURRENT_TIMESTAMP
            WHERE r.id = :id AND r.status = :processingStatus
            """)
    int markReady(@Param("id") UUID id,
                  @Param("processingStatus") RepositoryProject.Status processingStatus,
                  @Param("readyStatus") RepositoryProject.Status readyStatus,
                  @Param("nodeCount") int nodeCount,
                  @Param("edgeCount") int edgeCount);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
            UPDATE RepositoryProject r
            SET r.status = :processingStatus, r.errorCode = NULL,
                r.nodeCount = 0, r.edgeCount = 0, r.updatedAt = CURRENT_TIMESTAMP
            WHERE r.id = :id AND r.status IN (:readyStatus, :failedStatus)
            """)
    int restartAnalysis(@Param("id") UUID id,
                        @Param("processingStatus") RepositoryProject.Status processingStatus,
                        @Param("readyStatus") RepositoryProject.Status readyStatus,
                        @Param("failedStatus") RepositoryProject.Status failedStatus);
}
