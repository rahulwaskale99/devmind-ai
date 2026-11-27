package com.devmind.ai.repository;

import com.devmind.ai.common.SqlTime;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class GraphJdbcRepository {
    private static final String INSERT_NODE = """
            INSERT INTO code_nodes
                (id, project_id, file_id, parent_id, kind, name, qualified_name,
                 package_name, annotations, start_line, end_line, is_test, signature,
                 return_type, http_method, route, table_name, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String INSERT_EDGE = """
            INSERT INTO code_edges
                (id, project_id, source_node_id, target_node_id, target_label, kind,
                 resolution, file_id, line_number, evidence, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public GraphJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void replaceGraph(UUID projectId, GraphAnalysis analysis, Map<String, UUID> fileIds) {
        deleteGraph(projectId);
        insertNodes(projectId, analysis.nodes(), fileIds);
        insertEdges(projectId, analysis.edges(), fileIds);
    }

    public void deleteGraph(UUID projectId) {
        jdbcTemplate.update("DELETE FROM code_edges WHERE project_id = ?", projectId);
        jdbcTemplate.update("DELETE FROM code_nodes WHERE project_id = ?", projectId);
    }

    private void insertNodes(UUID projectId, List<GraphNodeDraft> nodes, Map<String, UUID> fileIds) {
        Instant createdAt = Instant.now();
        jdbcTemplate.batchUpdate(INSERT_NODE, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                GraphNodeDraft node = nodes.get(index);
                UUID fileId = fileIds.get(node.filePath());
                if (fileId == null) {
                    throw new RepositoryAnalysisException("UNKNOWN_SOURCE_FILE",
                            "Graph node references an unknown source file");
                }
                int column = 1;
                statement.setObject(column++, node.id());
                statement.setObject(column++, projectId);
                statement.setObject(column++, fileId);
                setUuid(statement, column++, node.parentId());
                statement.setString(column++, node.kind());
                statement.setString(column++, node.name());
                statement.setString(column++, node.qualifiedName());
                statement.setString(column++, node.packageName());
                statement.setString(column++, node.annotations());
                statement.setInt(column++, node.startLine());
                statement.setInt(column++, node.endLine());
                statement.setBoolean(column++, node.test());
                statement.setString(column++, node.signature());
                statement.setString(column++, node.returnType());
                statement.setString(column++, node.httpMethod());
                statement.setString(column++, node.route());
                statement.setString(column++, node.tableName());
                statement.setObject(column, SqlTime.utc(createdAt));
            }

            @Override
            public int getBatchSize() {
                return nodes.size();
            }
        });
    }

    private void insertEdges(UUID projectId, List<GraphEdgeDraft> edges, Map<String, UUID> fileIds) {
        Instant createdAt = Instant.now();
        jdbcTemplate.batchUpdate(INSERT_EDGE, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                GraphEdgeDraft edge = edges.get(index);
                UUID fileId = fileIds.get(edge.filePath());
                if (fileId == null) {
                    throw new RepositoryAnalysisException("UNKNOWN_SOURCE_FILE",
                            "Graph edge references an unknown source file");
                }
                int column = 1;
                statement.setObject(column++, UUID.randomUUID());
                statement.setObject(column++, projectId);
                statement.setObject(column++, edge.sourceNodeId());
                setUuid(statement, column++, edge.targetNodeId());
                statement.setString(column++, edge.targetLabel());
                statement.setString(column++, edge.kind());
                statement.setString(column++, edge.resolution());
                statement.setObject(column++, fileId);
                statement.setInt(column++, edge.lineNumber());
                statement.setString(column++, edge.evidence());
                statement.setObject(column, SqlTime.utc(createdAt));
            }

            @Override
            public int getBatchSize() {
                return edges.size();
            }
        });
    }

    private void setUuid(PreparedStatement statement, int index, UUID value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.OTHER);
        } else {
            statement.setObject(index, value);
        }
    }
}
