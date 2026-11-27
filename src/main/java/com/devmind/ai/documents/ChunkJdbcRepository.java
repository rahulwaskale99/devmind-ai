package com.devmind.ai.documents;

import com.devmind.ai.ai.VectorDimensions;
import com.devmind.ai.retrieval.RetrievedChunk;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class ChunkJdbcRepository {
    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedTemplate;

    public ChunkJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.namedTemplate = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    public void insertChunks(UUID documentId, UUID userId, List<TextChunk> chunks) {
        List<IndexedChunk> indexedChunks = new java.util.ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            indexedChunks.add(new IndexedChunk(i, chunks.get(i)));
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO document_chunks
                    (id, document_id, user_id, chunk_index, content, heading, start_offset, embedding)
                VALUES (?, ?, ?, ?, ?, ?, ?, NULL)
                """, indexedChunks, indexedChunks.size(), (preparedStatement, indexedChunk) -> {
            TextChunk chunk = indexedChunk.chunk();
            preparedStatement.setObject(1, UUID.randomUUID());
            preparedStatement.setObject(2, documentId);
            preparedStatement.setObject(3, userId);
            preparedStatement.setInt(4, indexedChunk.index());
            preparedStatement.setString(5, chunk.content());
            preparedStatement.setString(6, chunk.heading());
            preparedStatement.setInt(7, chunk.startOffset());
        });
    }

    public List<PendingChunk> findPendingChunks(UUID documentId) {
        return jdbcTemplate.query("""
                SELECT id, content FROM document_chunks
                WHERE document_id = ? AND embedding IS NULL
                ORDER BY chunk_index
                """, (resultSet, rowNum) -> new PendingChunk(
                resultSet.getObject("id", UUID.class),
                resultSet.getString("content")
        ), documentId);
    }

    public int updateEmbedding(UUID chunkId, float[] embedding) {
        return jdbcTemplate.update("""
                UPDATE document_chunks SET embedding = CAST(? AS vector)
                WHERE id = ? AND embedding IS NULL
                """, vectorString(embedding), chunkId);
    }

    public List<RetrievedChunk> search(UUID userId, float[] queryEmbedding, int limit) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("embedding", vectorString(queryEmbedding))
                .addValue("limit", limit);
        return namedTemplate.query("""
                SELECT c.id AS chunk_id, c.document_id, d.filename, c.content, c.heading,
                       c.chunk_index, 1 - (c.embedding <=> CAST(:embedding AS vector)) AS score
                FROM document_chunks c
                JOIN documents d ON d.id = c.document_id
                WHERE c.user_id = :userId AND c.embedding IS NOT NULL AND d.status = 'READY'
                ORDER BY c.embedding <=> CAST(:embedding AS vector)
                LIMIT :limit
                """, parameters, (resultSet, rowNum) -> new RetrievedChunk(
                resultSet.getObject("chunk_id", UUID.class),
                resultSet.getObject("document_id", UUID.class),
                resultSet.getString("filename"),
                resultSet.getString("content"),
                resultSet.getString("heading"),
                resultSet.getInt("chunk_index"),
                resultSet.getDouble("score")
        ));
    }

    private String vectorString(float[] vector) {
        if (vector.length != VectorDimensions.PG_VECTOR) {
            throw new IllegalArgumentException("Embedding dimension does not match the database schema");
        }
        StringBuilder value = new StringBuilder(vector.length * 8);
        value.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                value.append(',');
            }
            if (!Float.isFinite(vector[i])) {
                throw new IllegalArgumentException("Embedding contains a non-finite value");
            }
            value.append(vector[i]);
        }
        return value.append(']').toString();
    }

    public record PendingChunk(UUID id, String content) {
    }

    private record IndexedChunk(int index, TextChunk chunk) {
    }
}
