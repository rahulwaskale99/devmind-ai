package com.devmind.ai.repository;

import com.devmind.ai.common.SqlTime;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class RepositoryFileJdbcRepository {
    private static final String INSERT_SQL = """
            INSERT INTO repository_files
                (id, project_id, path, language, size_bytes, line_count, content_sha256, is_test, content, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public RepositoryFileJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insertAll(UUID projectId, List<ExtractedFile> files) {
        List<ExtractedFile> batch = List.copyOf(files);
        Instant createdAt = Instant.now();
        jdbcTemplate.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                ExtractedFile file = batch.get(index);
                int column = 1;
                statement.setObject(column++, UUID.randomUUID());
                statement.setObject(column++, projectId);
                statement.setString(column++, file.path());
                statement.setString(column++, file.language());
                statement.setLong(column++, file.sizeBytes());
                statement.setInt(column++, file.lineCount());
                statement.setString(column++, file.contentSha256());
                statement.setBoolean(column++, file.test());
                statement.setString(column++, file.content());
                statement.setObject(column, SqlTime.utc(createdAt));
            }

            @Override
            public int getBatchSize() {
                return batch.size();
            }
        });
    }

    public List<StoredRepositoryFile> findAll(UUID projectId) {
        return jdbcTemplate.query("""
                        SELECT id, path, language, is_test, line_count, content
                        FROM repository_files
                        WHERE project_id = ?
                        ORDER BY path
                        """,
                (resultSet, rowNumber) -> new StoredRepositoryFile(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("path"),
                        resultSet.getString("language"),
                        resultSet.getBoolean("is_test"),
                        resultSet.getInt("line_count"),
                        resultSet.getString("content")
                ),
                projectId);
    }

    public Map<String, UUID> fileIds(UUID projectId) {
        Map<String, UUID> ids = new HashMap<>();
        jdbcTemplate.query("SELECT id, path FROM repository_files WHERE project_id = ?",
                (resultSet, rowNumber) -> Map.entry(
                        resultSet.getString("path"),
                        resultSet.getObject("id", UUID.class)),
                projectId).forEach(entry -> ids.put(entry.getKey(), entry.getValue()));
        return ids;
    }
}
