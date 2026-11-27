package com.devmind.ai.replay;

import com.devmind.ai.common.SqlTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ReplaySourceJdbcRepository {
    private final JdbcTemplate jdbcTemplate;

    public ReplaySourceJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void upsert(UUID versionId, String originalFilename, String sha256, long sizeBytes,
                       byte[] content, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO replay_version_sources
                            (version_id, archive_sha256, archive_size_bytes, original_filename, content, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (version_id) DO UPDATE
                        SET archive_sha256 = EXCLUDED.archive_sha256,
                            archive_size_bytes = EXCLUDED.archive_size_bytes,
                            original_filename = EXCLUDED.original_filename,
                            content = EXCLUDED.content,
                            created_at = EXCLUDED.created_at
                        """,
                versionId, sha256, sizeBytes, originalFilename, content, SqlTime.utc(now));
    }

    public Optional<ReplayDtos.VersionSourceResponse> findMetadata(UUID versionId) {
        List<ReplayDtos.VersionSourceResponse> sources = jdbcTemplate.query("""
                        SELECT version_id, original_filename, archive_size_bytes, archive_sha256, created_at
                        FROM replay_version_sources
                        WHERE version_id = ?
                        """,
                (resultSet, rowNumber) -> new ReplayDtos.VersionSourceResponse(
                        resultSet.getObject("version_id", UUID.class),
                        resultSet.getString("original_filename"),
                        resultSet.getLong("archive_size_bytes"),
                        resultSet.getString("archive_sha256"),
                        resultSet.getObject("created_at", java.time.OffsetDateTime.class).toInstant()
                ),
                versionId);
        return sources.stream().findFirst();
    }

    public Optional<StoredSource> findContent(UUID versionId) {
        List<StoredSource> sources = jdbcTemplate.query("""
                        SELECT version_id, original_filename, archive_size_bytes, archive_sha256, content
                        FROM replay_version_sources
                        WHERE version_id = ?
                        """,
                (resultSet, rowNumber) -> new StoredSource(
                        resultSet.getObject("version_id", UUID.class),
                        resultSet.getString("original_filename"),
                        resultSet.getLong("archive_size_bytes"),
                        resultSet.getString("archive_sha256"),
                        resultSet.getBytes("content")
                ),
                versionId);
        return sources.stream().findFirst();
    }

    public record StoredSource(
            UUID versionId,
            String originalFilename,
            long sizeBytes,
            String sha256,
            byte[] content
    ) {
    }
}
