package com.devmind.ai.repository;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "repository_projects",
        indexes = @Index(name = "idx_repository_projects_user_created", columnList = "user_id, created_at"))
public class RepositoryProject {
    public enum Status {
        PROCESSING,
        READY,
        FAILED
    }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Column(name = "archive_sha256", nullable = false, length = 64)
    private String archiveSha256;

    @Column(name = "archive_size_bytes", nullable = false)
    private long archiveSizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "file_count", nullable = false)
    private int fileCount;

    @Column(name = "java_file_count", nullable = false)
    private int javaFileCount;

    @Column(name = "node_count", nullable = false)
    private int nodeCount;

    @Column(name = "edge_count", nullable = false)
    private int edgeCount;

    @Column(name = "error_code", length = 100)
    private String errorCode;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RepositoryProject() {
    }

    public RepositoryProject(UUID userId, String name, String originalFilename, String archiveSha256,
                             long archiveSizeBytes, int fileCount, int javaFileCount) {
        this.userId = userId;
        this.name = name;
        this.originalFilename = originalFilename;
        this.archiveSha256 = archiveSha256;
        this.archiveSizeBytes = archiveSizeBytes;
        this.fileCount = fileCount;
        this.javaFileCount = javaFileCount;
        this.status = Status.PROCESSING;
    }

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getArchiveSha256() {
        return archiveSha256;
    }

    public long getArchiveSizeBytes() {
        return archiveSizeBytes;
    }

    public Status getStatus() {
        return status;
    }

    public int getFileCount() {
        return fileCount;
    }

    public int getJavaFileCount() {
        return javaFileCount;
    }

    public int getNodeCount() {
        return nodeCount;
    }

    public int getEdgeCount() {
        return edgeCount;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
