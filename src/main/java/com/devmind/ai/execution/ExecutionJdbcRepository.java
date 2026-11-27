package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.common.SqlTime;
import com.devmind.ai.replay.Comparison;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ExecutionJdbcRepository {
    private static final String RUN_SELECT = """
            SELECT id, plan_id, status, execution_status, profile, image, network_mode,
                   environment_snapshot, error_code, error_message,
                   request_exclusions, started_at, finished_at, created_at
            FROM execution_runs
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public ExecutionJdbcRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void insertRun(UUID id, UUID projectId, UUID planId, UUID requestedBy,
                          ExecutionProfile profile, ExecutionDtos.ExecutionEnvironment environment,
                          String requestExclusions, Instant now) {
        String snapshot;
        try {
            snapshot = objectMapper.writeValueAsString(environment);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize execution environment", ex);
        }
        String networkMode = ExecutionProperties.POLICY_VERSION.equals(environment.policyVersion())
                ? "isolated" : environment.networkMode();
        jdbcTemplate.update("""
                        INSERT INTO execution_runs
                            (id, project_id, plan_id, requested_by, profile, status, execution_status,
                             image, network_mode, environment_snapshot, request_exclusions, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'QUEUED', 'NOT_EVALUATED', ?, ?, CAST(? AS JSONB), ?, ?, ?)
                        """,
                id, projectId, planId, requestedBy, profile.name(), environment.image(), networkMode,
                snapshot, requestExclusions, SqlTime.utc(now), SqlTime.utc(now));
    }

    public void markRunning(UUID id, Instant now) {
        jdbcTemplate.update("""
                        UPDATE execution_runs
                        SET status = 'RUNNING', started_at = ?, updated_at = ?
                        WHERE id = ?
                        """,
                SqlTime.utc(now), SqlTime.utc(now), id);
    }

    public void markFinished(UUID id, RunStatus status, EvaluationStatus evaluationStatus,
                             String errorCode, String errorMessage, Instant now) {
        jdbcTemplate.update("""
                        UPDATE execution_runs
                        SET status = ?, execution_status = ?, error_code = ?, error_message = ?,
                            finished_at = ?, updated_at = ?
                        WHERE id = ?
                        """,
                status.name(), evaluationStatus.name(), errorCode, clip(errorMessage, 2000),
                SqlTime.utc(now), SqlTime.utc(now), id);
    }

    public boolean hasActiveRun(UUID planId) {
        Integer count = jdbcTemplate.queryForObject("""
                        SELECT count(*) FROM execution_runs
                        WHERE plan_id = ? AND status IN ('QUEUED', 'RUNNING')
                        """, Integer.class, planId);
        return count != null && count > 0;
    }

    public Optional<ExecutionDtos.RunSummary> findRun(UUID projectId, UUID planId, UUID runId) {
        List<ExecutionDtos.RunSummary> runs = jdbcTemplate.query(
                RUN_SELECT + " WHERE project_id = ? AND plan_id = ? AND id = ?",
                this::mapRun, projectId, planId, runId);
        return runs.stream().findFirst();
    }

    public Optional<ExecutionDtos.RunSummary> findRunById(UUID runId) {
        List<ExecutionDtos.RunSummary> runs = jdbcTemplate.query(
                RUN_SELECT + " WHERE id = ?", this::mapRun, runId);
        return runs.stream().findFirst();
    }

    public List<ExecutionDtos.RunSummary> listRuns(UUID planId) {
        return jdbcTemplate.query(
                RUN_SELECT + " WHERE plan_id = ? ORDER BY created_at DESC LIMIT 50",
                this::mapRun, planId);
    }

    public void insertStep(UUID runId, ExecutionSide side, UUID versionId, ExecutionPhase phase,
                           StepStatus status, Integer exitCode, Long durationMs, String detail,
                           String log, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO execution_steps
                            (id, run_id, side, version_id, phase, status, exit_code, duration_ms,
                             detail, log, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), runId, side.name(), versionId, phase.name(), status.name(),
                exitCode, durationMs, clip(detail, 2000), clip(log, 100_000), SqlTime.utc(now));
    }

    public void upsertScenarioResult(UUID runId, UUID scenarioId, ExecutionSide side,
                                     Outcome outcome, Comparison comparison, Integer httpStatus,
                                     String responseBody, Long durationMs, String detail,
                                     String errorCode, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO execution_scenario_results
                            (id, run_id, scenario_id, side, outcome, comparison, http_status,
                             response_body, duration_ms, detail, error_code, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (run_id, scenario_id, side) DO UPDATE SET
                            outcome = EXCLUDED.outcome,
                            comparison = EXCLUDED.comparison,
                            http_status = EXCLUDED.http_status,
                            response_body = EXCLUDED.response_body,
                            duration_ms = EXCLUDED.duration_ms,
                            detail = EXCLUDED.detail,
                            error_code = EXCLUDED.error_code
                        """,
                UUID.randomUUID(), runId, scenarioId, side.name(), outcome.name(), comparison.name(),
                httpStatus, clip(responseBody, 10_000), durationMs, clip(detail, 4000), errorCode,
                SqlTime.utc(now));
    }

    public void insertInvariantResult(UUID runId, UUID scenarioId, UUID invariantId,
                                      ExecutionSide side, String status, String detail, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO execution_invariant_results
                            (id, run_id, scenario_id, invariant_id, side, status, detail, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), runId, scenarioId, invariantId, side.name(), status,
                clip(detail, 2000), SqlTime.utc(now));
    }

    public List<ExecutionDtos.StepView> steps(UUID runId) {
        return jdbcTemplate.query("""
                        SELECT side, version_id, phase, status, exit_code, duration_ms, detail, log
                        FROM execution_steps
                        WHERE run_id = ?
                        ORDER BY created_at, phase
                        """,
                (resultSet, rowNumber) -> new ExecutionDtos.StepView(
                        ExecutionSide.valueOf(resultSet.getString("side")),
                        resultSet.getObject("version_id", UUID.class),
                        ExecutionPhase.valueOf(resultSet.getString("phase")),
                        StepStatus.valueOf(resultSet.getString("status")),
                        integerOrNull(resultSet, "exit_code"),
                        resultSet.getObject("duration_ms", Long.class),
                        resultSet.getString("detail"),
                        resultSet.getString("log")
                ),
                runId);
    }

    public List<ExecutionDtos.ScenarioResultView> scenarioResults(UUID runId) {
        return jdbcTemplate.query("""
                        SELECT r.scenario_id, s.name AS scenario_name, r.side, r.outcome, r.comparison,
                               r.http_status, r.response_body, r.duration_ms, r.detail, r.error_code
                        FROM execution_scenario_results r
                        JOIN behaviour_scenarios s ON s.id = r.scenario_id
                        WHERE r.run_id = ?
                        ORDER BY s.name, r.side
                        """,
                (resultSet, rowNumber) -> new ExecutionDtos.ScenarioResultView(
                        resultSet.getObject("scenario_id", UUID.class),
                        resultSet.getString("scenario_name"),
                        ExecutionSide.valueOf(resultSet.getString("side")),
                        Outcome.valueOf(resultSet.getString("outcome")),
                        Comparison.valueOf(resultSet.getString("comparison")),
                        integerOrNull(resultSet, "http_status"),
                        resultSet.getString("response_body"),
                        resultSet.getObject("duration_ms", Long.class),
                        resultSet.getString("detail"),
                        resultSet.getString("error_code")
                ),
                runId);
    }

    public List<ExecutionDtos.InvariantResultView> invariantResults(UUID runId) {
        return jdbcTemplate.query("""
                        SELECT r.scenario_id, r.invariant_id, i.name AS invariant_name, r.side,
                               r.status, r.detail
                        FROM execution_invariant_results r
                        JOIN business_invariants i ON i.id = r.invariant_id
                        WHERE r.run_id = ?
                        ORDER BY i.name, r.side
                        """,
                (resultSet, rowNumber) -> new ExecutionDtos.InvariantResultView(
                        resultSet.getObject("scenario_id", UUID.class),
                        resultSet.getObject("invariant_id", UUID.class),
                        resultSet.getString("invariant_name"),
                        ExecutionSide.valueOf(resultSet.getString("side")),
                        resultSet.getString("status"),
                        resultSet.getString("detail")
                ),
                runId);
    }

    private ExecutionDtos.RunSummary mapRun(ResultSet resultSet, int rowNumber) throws SQLException {
        return new ExecutionDtos.RunSummary(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("plan_id", UUID.class),
                RunStatus.valueOf(resultSet.getString("status")),
                EvaluationStatus.valueOf(resultSet.getString("execution_status")),
                ExecutionProfile.valueOf(resultSet.getString("profile")),
                environment(resultSet),
                resultSet.getString("error_code"),
                resultSet.getString("error_message"),
                splitExclusions(resultSet.getString("request_exclusions")),
                instant(resultSet, "started_at"),
                instant(resultSet, "finished_at"),
                instant(resultSet, "created_at")
        );
    }

    private ExecutionDtos.ExecutionEnvironment environment(ResultSet resultSet) throws SQLException {
        String snapshot = resultSet.getString("environment_snapshot");
        if (snapshot != null && !snapshot.isBlank()) {
            try {
                return objectMapper.readValue(snapshot, ExecutionDtos.ExecutionEnvironment.class);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Could not read execution environment snapshot", ex);
            }
        }
        return new ExecutionDtos.ExecutionEnvironment(
                resultSet.getString("profile"),
                resultSet.getString("image"),
                resultSet.getString("network_mode"),
                null, null, null, null, null,
                splitExclusions(resultSet.getString("request_exclusions")),
                null, null, "legacy-unknown");
    }

    private static List<String> splitExclusions(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .toList();
    }

    private static Integer integerOrNull(ResultSet resultSet, String column) throws SQLException {
        int value = resultSet.getInt(column);
        return resultSet.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
