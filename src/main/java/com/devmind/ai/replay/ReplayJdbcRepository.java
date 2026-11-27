package com.devmind.ai.replay;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.common.SqlTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ReplayJdbcRepository {
    private static final String PLAN_SELECT = """
            SELECT p.id, p.project_id, p.status, p.notes, p.created_at, p.updated_at,
                   b.id AS b_id, b.role AS b_role, b.name AS b_name, b.commit_ref AS b_commit,
                   b.description AS b_description, b.created_at AS b_created,
                   c.id AS c_id, c.role AS c_role, c.name AS c_name, c.commit_ref AS c_commit,
                   c.description AS c_description, c.created_at AS c_created,
                   (SELECT count(*) FROM replay_plan_scenarios s WHERE s.plan_id = p.id) AS scenario_count,
                   (SELECT count(*) FROM replay_plan_scenarios s
                    WHERE s.plan_id = p.id AND s.evidence_source = 'RECORDED') AS recorded_count
            FROM replay_plans p
            JOIN replay_versions b ON b.id = p.baseline_version_id
            JOIN replay_versions c ON c.id = p.candidate_version_id
            """;

    private final JdbcTemplate jdbcTemplate;

    public ReplayJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insertVersion(UUID id, UUID projectId, ReplayVersionRole role, String name,
                              String commitRef, String description, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO replay_versions (id, project_id, role, name, commit_ref, description, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                id, projectId, role.name(), name, commitRef, description, SqlTime.utc(now));
    }

    public Optional<ReplayDtos.VersionResponse> findVersion(UUID projectId, UUID versionId) {
        List<ReplayDtos.VersionResponse> versions = jdbcTemplate.query("""
                        SELECT id, role, name, commit_ref, description, created_at
                        FROM replay_versions
                        WHERE project_id = ? AND id = ?
                        """,
                (resultSet, rowNumber) -> mapVersion(resultSet), projectId, versionId);
        return versions.stream().findFirst();
    }

    public List<ReplayDtos.VersionResponse> listVersions(UUID projectId) {
        return jdbcTemplate.query("""
                        SELECT id, role, name, commit_ref, description, created_at
                        FROM replay_versions
                        WHERE project_id = ?
                        ORDER BY created_at DESC
                        LIMIT 100
                        """,
                (resultSet, rowNumber) -> mapVersion(resultSet), projectId);
    }

    public void insertPlan(UUID id, UUID projectId, UUID baselineVersionId, UUID candidateVersionId,
                           String notes, UUID createdBy, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO replay_plans
                            (id, project_id, baseline_version_id, candidate_version_id, status, notes,
                             created_by, created_at, updated_at)
                        VALUES (?, ?, ?, ?, 'PLANNED', ?, ?, ?, ?)
                        """,
                id, projectId, baselineVersionId, candidateVersionId, notes, createdBy,
                SqlTime.utc(now), SqlTime.utc(now));
    }

    public Optional<ReplayDtos.PlanResponse> findPlan(UUID projectId, UUID planId) {
        List<ReplayDtos.PlanResponse> plans = jdbcTemplate.query(
                PLAN_SELECT + " WHERE p.project_id = ? AND p.id = ?",
                (resultSet, rowNumber) -> mapPlan(resultSet), projectId, planId);
        return plans.stream().findFirst();
    }

    public List<ReplayDtos.PlanResponse> listPlans(UUID projectId) {
        return jdbcTemplate.query(
                PLAN_SELECT + " WHERE p.project_id = ? ORDER BY p.created_at DESC LIMIT 100",
                (resultSet, rowNumber) -> mapPlan(resultSet), projectId);
    }

    public List<CapturableScenario> capturableScenarios(UUID projectId) {
        return jdbcTemplate.query("""
                        SELECT s.id, s.name, capture.outcome, capture.observed_at
                        FROM behaviour_scenarios s
                        JOIN LATERAL (
                            SELECT c.outcome, c.observed_at
                            FROM scenario_captures c
                            WHERE c.scenario_id = s.id
                            ORDER BY c.observed_at DESC, c.created_at DESC
                            LIMIT 1
                        ) capture ON TRUE
                        WHERE s.project_id = ?
                        ORDER BY s.created_at
                        """,
                (resultSet, rowNumber) -> new CapturableScenario(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("name"),
                        Outcome.valueOf(resultSet.getString("outcome")),
                        instant(resultSet, "observed_at")
                ),
                projectId);
    }

    public void insertPlanScenario(UUID planId, CapturableScenario scenario, Instant now) {
        jdbcTemplate.update("""
                        INSERT INTO replay_plan_scenarios
                            (id, plan_id, scenario_id, baseline_outcome, candidate_outcome, comparison,
                             evidence_source, baseline_captured_at, candidate_recorded_at, notes,
                             created_at, updated_at)
                        VALUES (?, ?, ?, ?, NULL, 'UNKNOWN', 'BASELINE_CAPTURE', ?, NULL, NULL, ?, ?)
                        """,
                UUID.randomUUID(), planId, scenario.scenarioId(), scenario.baselineOutcome().name(),
                SqlTime.utc(scenario.capturedAt()), SqlTime.utc(now), SqlTime.utc(now));
    }

    public List<ReplayDtos.PlanScenario> listPlanScenarios(UUID planId) {
        return jdbcTemplate.query("""
                        SELECT ps.scenario_id, s.name AS scenario_name, ps.baseline_outcome,
                               ps.candidate_outcome, ps.comparison, ps.evidence_source,
                               ps.baseline_captured_at, ps.candidate_recorded_at, ps.notes
                        FROM replay_plan_scenarios ps
                        JOIN behaviour_scenarios s ON s.id = ps.scenario_id
                        WHERE ps.plan_id = ?
                        ORDER BY s.name
                        """,
                (resultSet, rowNumber) -> new ReplayDtos.PlanScenario(
                        resultSet.getObject("scenario_id", UUID.class),
                        resultSet.getString("scenario_name"),
                        enumOrNull(Outcome.class, resultSet.getString("baseline_outcome")),
                        enumOrNull(Outcome.class, resultSet.getString("candidate_outcome")),
                        Comparison.valueOf(resultSet.getString("comparison")),
                        resultSet.getString("evidence_source"),
                        instant(resultSet, "baseline_captured_at"),
                        instant(resultSet, "candidate_recorded_at"),
                        resultSet.getString("notes")
                ),
                planId);
    }

    public int updateCandidate(UUID planId, UUID scenarioId, Outcome candidateOutcome,
                               Comparison comparison, Instant observedAt, String notes) {
        return jdbcTemplate.update("""
                        UPDATE replay_plan_scenarios
                        SET candidate_outcome = ?, comparison = ?, evidence_source = 'RECORDED',
                            candidate_recorded_at = ?, notes = COALESCE(?, notes), updated_at = ?
                        WHERE plan_id = ? AND scenario_id = ?
                        """,
                candidateOutcome.name(), comparison.name(), SqlTime.utc(observedAt), notes,
                SqlTime.utc(Instant.now()),
                planId, scenarioId);
    }

    public void markRecorded(UUID planId, Instant now) {
        jdbcTemplate.update("""
                UPDATE replay_plans SET status = 'RECORDED', updated_at = ? WHERE id = ?
                """, SqlTime.utc(now), planId);
    }

    public void updateExecutedCandidate(UUID planId, UUID scenarioId, Outcome candidateOutcome,
                                        Comparison comparison, Instant observedAt) {
        jdbcTemplate.update("""
                        UPDATE replay_plan_scenarios
                        SET candidate_outcome = ?, comparison = ?, evidence_source = 'RECORDED',
                            candidate_recorded_at = ?, updated_at = ?
                        WHERE plan_id = ? AND scenario_id = ?
                        """,
                candidateOutcome.name(), comparison.name(), SqlTime.utc(observedAt),
                SqlTime.utc(Instant.now()), planId, scenarioId);
    }

    private ReplayDtos.VersionResponse mapVersion(ResultSet resultSet) throws SQLException {
        return new ReplayDtos.VersionResponse(
                resultSet.getObject("id", UUID.class),
                ReplayVersionRole.valueOf(resultSet.getString("role")),
                resultSet.getString("name"),
                resultSet.getString("commit_ref"),
                resultSet.getString("description"),
                instant(resultSet, "created_at")
        );
    }

    private ReplayDtos.PlanResponse mapPlan(ResultSet resultSet) throws SQLException {
        ReplayDtos.VersionResponse baseline = new ReplayDtos.VersionResponse(
                resultSet.getObject("b_id", UUID.class),
                ReplayVersionRole.valueOf(resultSet.getString("b_role")),
                resultSet.getString("b_name"),
                resultSet.getString("b_commit"),
                resultSet.getString("b_description"),
                instant(resultSet, "b_created")
        );
        ReplayDtos.VersionResponse candidate = new ReplayDtos.VersionResponse(
                resultSet.getObject("c_id", UUID.class),
                ReplayVersionRole.valueOf(resultSet.getString("c_role")),
                resultSet.getString("c_name"),
                resultSet.getString("c_commit"),
                resultSet.getString("c_description"),
                instant(resultSet, "c_created")
        );
        return new ReplayDtos.PlanResponse(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("project_id", UUID.class),
                ReplayPlanStatus.valueOf(resultSet.getString("status")),
                baseline,
                candidate,
                resultSet.getInt("scenario_count"),
                resultSet.getInt("recorded_count"),
                resultSet.getString("notes"),
                instant(resultSet, "created_at"),
                instant(resultSet, "updated_at")
        );
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static <E extends Enum<E>> E enumOrNull(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    public record CapturableScenario(UUID scenarioId, String name, Outcome baselineOutcome,
                                     Instant capturedAt) {
    }
}
