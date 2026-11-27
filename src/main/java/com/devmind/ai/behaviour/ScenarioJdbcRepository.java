package com.devmind.ai.behaviour;

import com.devmind.ai.common.SqlTime;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ScenarioJdbcRepository {
    private static final TypeReference<Map<String, String>> HEADERS_TYPE = new TypeReference<>() {
    };
    private static final String SUMMARY_COLUMNS = """
            s.id, s.project_id, s.name, s.description, s.scenario_type, s.status,
            s.entry_node_id, en.name AS entry_node_name,
            (SELECT count(*) FROM scenario_captures c WHERE c.scenario_id = s.id) AS capture_count,
            (SELECT count(*) FROM test_evidence t WHERE t.scenario_id = s.id) AS test_count,
            (SELECT count(*) FROM business_invariants i WHERE i.scenario_id = s.id) AS invariant_count,
            (SELECT count(*) FROM scenario_node_links l WHERE l.scenario_id = s.id) AS link_count,
            s.created_at, s.updated_at
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<ScenarioDtos.ScenarioSummary> summaryMapper =
            (resultSet, rowNumber) -> mapSummary(resultSet);

    public ScenarioJdbcRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void insertScenario(UUID id, UUID projectId, UUID userId, String name, String description,
                               ScenarioType type, UUID entryNodeId, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO behaviour_scenarios
                            (id, project_id, user_id, name, description, scenario_type, status,
                             entry_node_id, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)
                        """,
                id, projectId, userId, name, description, type.name(), entryNodeId,
                SqlTime.utc(now), SqlTime.utc(now));
    }

    public Optional<ScenarioDtos.ScenarioSummary> findSummary(UUID projectId, UUID scenarioId) {
        List<ScenarioDtos.ScenarioSummary> summaries = jdbcTemplate.query("""
                        SELECT
                        """ + SUMMARY_COLUMNS + """
                        FROM behaviour_scenarios s
                        LEFT JOIN code_nodes en ON en.id = s.entry_node_id
                        WHERE s.project_id = ? AND s.id = ?
                        """,
                summaryMapper, projectId, scenarioId);
        return summaries.stream().findFirst();
    }

    public List<ScenarioDtos.ScenarioSummary> listSummaries(UUID projectId) {
        return jdbcTemplate.query("""
                        SELECT
                        """ + SUMMARY_COLUMNS + """
                        FROM behaviour_scenarios s
                        LEFT JOIN code_nodes en ON en.id = s.entry_node_id
                        WHERE s.project_id = ?
                        ORDER BY s.created_at DESC
                        LIMIT 200
                        """,
                summaryMapper, projectId);
    }

    public int delete(UUID projectId, UUID scenarioId) {
        return jdbcTemplate.update("DELETE FROM behaviour_scenarios WHERE project_id = ? AND id = ?",
                projectId, scenarioId);
    }

    public void markCaptured(UUID scenarioId, Instant now) {
        jdbcTemplate.update("""
                UPDATE behaviour_scenarios SET status = 'CAPTURED', updated_at = ?
                WHERE id = ? AND status = 'DRAFT'
                """, SqlTime.utc(now), scenarioId);
    }

    public int countCaptures(UUID scenarioId) {
        return count("scenario_captures", scenarioId);
    }

    public int countTestEvidence(UUID scenarioId) {
        return count("test_evidence", scenarioId);
    }

    public int countInvariants(UUID scenarioId) {
        return count("business_invariants", scenarioId);
    }

    public int countLinks(UUID scenarioId) {
        return count("scenario_node_links", scenarioId);
    }

    private int count(String table, UUID scenarioId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE scenario_id = ?", Integer.class, scenarioId);
        return count == null ? 0 : count;
    }

    public void insertCapture(UUID scenarioId, CaptureRow row) {
        jdbcTemplate.update("""
                        INSERT INTO scenario_captures
                            (id, scenario_id, capture_kind, source, http_method, request_path,
                             request_headers, request_body, response_status, response_body,
                             duration_ms, outcome, notes, observed_at, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), scenarioId, row.kind().name(), row.source().name(),
                row.httpMethod(), row.path(), writeHeaders(row.requestHeaders()), row.requestBody(),
                row.responseStatus(), row.responseBody(), row.durationMs(), row.outcome().name(),
                row.notes(), SqlTime.utc(row.observedAt()), SqlTime.utc(Instant.now()));
    }

    public List<ScenarioDtos.CaptureResponse> listCaptures(UUID scenarioId) {
        return jdbcTemplate.query("""
                        SELECT id, capture_kind, source, http_method, request_path, request_headers,
                               request_body, response_status, response_body, duration_ms, outcome,
                               notes, observed_at, created_at
                        FROM scenario_captures
                        WHERE scenario_id = ?
                        ORDER BY observed_at DESC, created_at DESC
                        LIMIT 200
                        """,
                (resultSet, rowNumber) -> new ScenarioDtos.CaptureResponse(
                        resultSet.getObject("id", UUID.class),
                        CaptureKind.valueOf(resultSet.getString("capture_kind")),
                        CaptureSource.valueOf(resultSet.getString("source")),
                        resultSet.getString("http_method"),
                        resultSet.getString("request_path"),
                        readHeaders(resultSet.getString("request_headers")),
                        resultSet.getString("request_body"),
                        (Integer) resultSet.getObject("response_status"),
                        resultSet.getString("response_body"),
                        (Integer) resultSet.getObject("duration_ms"),
                        Outcome.valueOf(resultSet.getString("outcome")),
                        resultSet.getString("notes"),
                        instant(resultSet, "observed_at"),
                        instant(resultSet, "created_at")
                ),
                scenarioId);
    }

    public void insertTestEvidence(UUID projectId, UUID scenarioId, UUID testNodeId, TestEvidenceRow row) {
        jdbcTemplate.update("""
                        INSERT INTO test_evidence
                            (id, project_id, scenario_id, test_node_id, test_name, suite, status,
                             duration_ms, source, evidence_url, executed_at, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), projectId, scenarioId, testNodeId, row.testName(), row.suite(),
                row.status().name(), row.durationMs(), row.source().name(), row.evidenceUrl(),
                SqlTime.utc(row.executedAt()), SqlTime.utc(Instant.now()));
    }

    public List<ScenarioDtos.TestEvidenceResponse> listTestEvidence(UUID scenarioId) {
        return jdbcTemplate.query("""
                        SELECT t.id, t.test_name, t.suite, t.status, t.duration_ms, t.source,
                               t.evidence_url, t.executed_at, t.test_node_id, n.name AS test_node_name
                        FROM test_evidence t
                        LEFT JOIN code_nodes n ON n.id = t.test_node_id
                        WHERE t.scenario_id = ?
                        ORDER BY t.executed_at DESC
                        LIMIT 500
                        """,
                (resultSet, rowNumber) -> new ScenarioDtos.TestEvidenceResponse(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("test_name"),
                        resultSet.getString("suite"),
                        Outcome.valueOf(resultSet.getString("status")),
                        (Integer) resultSet.getObject("duration_ms"),
                        CaptureSource.valueOf(resultSet.getString("source")),
                        resultSet.getString("evidence_url"),
                        instant(resultSet, "executed_at"),
                        resultSet.getObject("test_node_id", UUID.class),
                        resultSet.getString("test_node_name")
                ),
                scenarioId);
    }

    public void insertInvariant(UUID projectId, UUID scenarioId, InvariantRow row) {
        jdbcTemplate.update("""
                        INSERT INTO business_invariants
                            (id, project_id, scenario_id, name, statement, severity,
                             verification_status, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'UNVERIFIED', ?)
                        """,
                UUID.randomUUID(), projectId, scenarioId, row.name(), row.statement(),
                row.severity().name(), SqlTime.utc(Instant.now()));
    }

    public List<ScenarioDtos.InvariantResponse> listInvariants(UUID scenarioId) {
        return jdbcTemplate.query("""
                        SELECT id, name, statement, severity, verification_status, created_at
                        FROM business_invariants
                        WHERE scenario_id = ?
                        ORDER BY severity, created_at
                        LIMIT 100
                        """,
                (resultSet, rowNumber) -> new ScenarioDtos.InvariantResponse(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("name"),
                        resultSet.getString("statement"),
                        InvariantSeverity.valueOf(resultSet.getString("severity")),
                        resultSet.getString("verification_status"),
                        instant(resultSet, "created_at")
                ),
                scenarioId);
    }

    public int insertLink(UUID scenarioId, LinkRow row) {
        return jdbcTemplate.update("""
                        INSERT INTO scenario_node_links (id, scenario_id, node_id, relation, evidence, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (scenario_id, node_id, relation) DO NOTHING
                        """,
                UUID.randomUUID(), scenarioId, row.nodeId(), row.relation().name(),
                row.evidence(), SqlTime.utc(Instant.now()));
    }

    public void setEntryNodeIfEmpty(UUID scenarioId, UUID nodeId, Instant now) {
        jdbcTemplate.update("""
                UPDATE behaviour_scenarios SET entry_node_id = ?, updated_at = ?
                WHERE id = ? AND entry_node_id IS NULL
                """, nodeId, SqlTime.utc(now), scenarioId);
    }

    public List<ScenarioDtos.LinkedNode> listLinks(UUID scenarioId) {
        return jdbcTemplate.query("""
                        SELECT l.id, l.node_id, n.name AS node_name, n.kind, f.path AS file_path,
                               n.start_line, l.relation, l.evidence
                        FROM scenario_node_links l
                        JOIN code_nodes n ON n.id = l.node_id
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE l.scenario_id = ?
                        ORDER BY l.relation, n.name
                        LIMIT 200
                        """,
                (resultSet, rowNumber) -> new ScenarioDtos.LinkedNode(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("node_id", UUID.class),
                        resultSet.getString("node_name"),
                        resultSet.getString("kind"),
                        resultSet.getString("file_path"),
                        resultSet.getInt("start_line"),
                        LinkRelation.valueOf(resultSet.getString("relation")),
                        resultSet.getString("evidence")
                ),
                scenarioId);
    }

    private ScenarioDtos.ScenarioSummary mapSummary(ResultSet resultSet) throws SQLException {
        return new ScenarioDtos.ScenarioSummary(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("project_id", UUID.class),
                resultSet.getString("name"),
                resultSet.getString("description"),
                ScenarioType.valueOf(resultSet.getString("scenario_type")),
                ScenarioStatus.valueOf(resultSet.getString("status")),
                resultSet.getObject("entry_node_id", UUID.class),
                resultSet.getString("entry_node_name"),
                resultSet.getInt("capture_count"),
                resultSet.getInt("test_count"),
                resultSet.getInt("invariant_count"),
                resultSet.getInt("link_count"),
                instant(resultSet, "created_at"),
                instant(resultSet, "updated_at")
        );
    }

    private String writeHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(headers);
        } catch (JsonProcessingException ex) {
            throw new BehaviourValidationException("INVALID_HEADERS", "Request headers could not be serialized");
        }
    }

    private Map<String, String> readHeaders(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, HEADERS_TYPE);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    public record CaptureRow(
            CaptureKind kind,
            CaptureSource source,
            String httpMethod,
            String path,
            Map<String, String> requestHeaders,
            String requestBody,
            Integer responseStatus,
            String responseBody,
            Integer durationMs,
            Outcome outcome,
            String notes,
            Instant observedAt
    ) {
    }

    public record TestEvidenceRow(
            String testName,
            String suite,
            Outcome status,
            Integer durationMs,
            CaptureSource source,
            String evidenceUrl,
            Instant executedAt
    ) {
    }

    public record InvariantRow(String name, String statement, InvariantSeverity severity) {
    }

    public record LinkRow(UUID nodeId, LinkRelation relation, String evidence) {
    }
}
