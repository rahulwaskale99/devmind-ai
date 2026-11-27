package com.devmind.ai.execution;

import com.devmind.ai.behaviour.ScenarioType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read model for executing a replay plan: which scenarios exist, what HTTP
 * exchange each one describes, and which graph test methods each links to.
 */
@Repository
public class ExecutionPlanRepository {
    private final JdbcTemplate jdbcTemplate;

    public ExecutionPlanRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public PlanExecution load(UUID planId) {
        UUID projectId = jdbcTemplate.queryForObject("""
                        SELECT p.project_id FROM replay_plans p WHERE p.id = ?
                        """,
                UUID.class, planId);
        UUID baselineVersionId = jdbcTemplate.queryForObject("""
                        SELECT baseline_version_id FROM replay_plans WHERE id = ?
                        """,
                UUID.class, planId);
        UUID candidateVersionId = jdbcTemplate.queryForObject("""
                        SELECT candidate_version_id FROM replay_plans WHERE id = ?
                        """,
                UUID.class, planId);

        Map<UUID, ScenarioBuilder> scenarios = new LinkedHashMap<>();
        jdbcTemplate.query("""
                        SELECT s.id, s.name, s.scenario_type, latest.http_method, latest.request_path,
                               latest.request_body
                        FROM replay_plan_scenarios ps
                        JOIN behaviour_scenarios s ON s.id = ps.scenario_id
                        LEFT JOIN LATERAL (
                            SELECT c.http_method, c.request_path, c.request_body
                            FROM scenario_captures c
                            WHERE c.scenario_id = s.id
                              AND c.capture_kind = 'API_EXCHANGE'
                              AND c.request_path IS NOT NULL
                            ORDER BY c.observed_at DESC, c.created_at DESC
                            LIMIT 1
                        ) latest ON TRUE
                        WHERE ps.plan_id = ?
                        ORDER BY s.name
                        """,
                resultSet -> {
                    scenarios.put(resultSet.getObject("id", UUID.class), new ScenarioBuilder(
                            resultSet.getObject("id", UUID.class),
                            resultSet.getString("name"),
                            ScenarioType.valueOf(resultSet.getString("scenario_type")),
                            resultSet.getString("http_method"),
                            resultSet.getString("request_path"),
                            resultSet.getString("request_body")));
                },
                planId);

        jdbcTemplate.query("""
                        SELECT l.scenario_id, n.id, n.name, n.qualified_name
                        FROM scenario_node_links l
                        JOIN replay_plan_scenarios ps
                          ON ps.scenario_id = l.scenario_id AND ps.plan_id = ?
                        JOIN code_nodes n ON n.id = l.node_id
                        WHERE l.relation = 'VERIFIES' AND n.kind = 'METHOD' AND n.is_test = TRUE
                        ORDER BY n.name
                        """,
                resultSet -> {
                    ScenarioBuilder builder = scenarios.get(resultSet.getObject("scenario_id", UUID.class));
                    if (builder != null) {
                        builder.tests.add(new TestSelector(
                                resultSet.getObject("id", UUID.class),
                                resultSet.getString("name"),
                                resultSet.getString("qualified_name")));
                    }
                },
                planId);

        jdbcTemplate.query("""
                        SELECT i.scenario_id, i.id, i.name, i.statement
                        FROM business_invariants i
                        JOIN replay_plan_scenarios ps
                          ON ps.scenario_id = i.scenario_id AND ps.plan_id = ?
                        ORDER BY i.created_at
                        """,
                resultSet -> {
                    ScenarioBuilder builder = scenarios.get(resultSet.getObject("scenario_id", UUID.class));
                    if (builder != null) {
                        builder.invariants.add(new InvariantRef(
                                resultSet.getObject("scenario_id", UUID.class),
                                resultSet.getObject("id", UUID.class),
                                resultSet.getString("name"),
                                resultSet.getString("statement")));
                    }
                },
                planId);

        List<PlannedScenario> planned = scenes(scenarios);
        return new PlanExecution(planId, projectId, baselineVersionId, candidateVersionId, planned);
    }

    private List<PlannedScenario> scenes(Map<UUID, ScenarioBuilder> scenarios) {
        List<PlannedScenario> result = new ArrayList<>();
        scenarios.values().forEach(builder -> result.add(new PlannedScenario(
                builder.id, builder.name, builder.type, builder.httpMethod, builder.path,
                builder.requestBody, List.copyOf(builder.tests), List.copyOf(builder.invariants))));
        return List.copyOf(result);
    }

    private static final class ScenarioBuilder {
        private final UUID id;
        private final String name;
        private final ScenarioType type;
        private final String httpMethod;
        private final String path;
        private final String requestBody;
        private final List<TestSelector> tests = new ArrayList<>();
        private final List<InvariantRef> invariants = new ArrayList<>();

        private ScenarioBuilder(UUID id, String name, ScenarioType type, String httpMethod,
                                String path, String requestBody) {
            this.id = id;
            this.name = name;
            this.type = type;
            this.httpMethod = httpMethod;
            this.path = path;
            this.requestBody = requestBody;
        }
    }

    public record PlanExecution(
            UUID planId,
            UUID projectId,
            UUID baselineVersionId,
            UUID candidateVersionId,
            List<PlannedScenario> scenarios
    ) {
    }

    public record PlannedScenario(
            UUID id,
            String name,
            ScenarioType type,
            String httpMethod,
            String path,
            String requestBody,
            List<TestSelector> tests,
            List<InvariantRef> invariants
    ) {
        public boolean httpExecutable() {
            return type == ScenarioType.API_REQUEST
                    && httpMethod != null
                    && path != null
                    && HttpTargets.path(path).isPresent();
        }
    }

    public record TestSelector(UUID nodeId, String nodeName, String qualifiedName) {
    }

    public record InvariantRef(UUID scenarioId, UUID id, String name, String statement) {
    }
}
