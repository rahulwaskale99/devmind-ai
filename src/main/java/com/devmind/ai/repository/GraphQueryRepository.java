package com.devmind.ai.repository;

import com.devmind.ai.common.PageResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class GraphQueryRepository {
    private static final String NODE_COLUMNS = """
            n.id, n.kind, n.name, n.qualified_name, f.path AS file_path,
            n.package_name, n.annotations, n.start_line, n.end_line, n.is_test,
            n.signature, n.http_method, n.route, n.table_name
            """;
    private static final RowMapper<CodeNodeSummary> NODE_MAPPER = (resultSet, rowNumber) -> mapNode(resultSet);

    private static final Set<String> IMPACT_EDGE_KINDS = Set.of(
            "CALLS", "DEPENDS_ON", "EXTENDS", "IMPLEMENTS",
            "USES_ENTITY", "ACCESSES_ENTITY", "HANDLED_BY", "MAPS_TO_TABLE"
    );
    private static final Set<String> FLOW_EDGE_KINDS = Set.of(
            "HANDLED_BY", "CALLS", "ACCESSES_ENTITY", "MAPS_TO_TABLE"
    );
    private static final Set<String> TYPE_EDGE_KINDS = Set.of("DEPENDS_ON", "EXTENDS", "IMPLEMENTS");
    private static final Set<String> NAVIGABLE_EDGE_KINDS = Set.of(
            "CALLS", "DEPENDS_ON", "EXTENDS", "IMPLEMENTS", "USES_ENTITY",
            "ACCESSES_ENTITY", "HANDLED_BY", "MAPS_TO_TABLE"
    );
    private static final String TYPE_KINDS_SQL =
            "('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')";

    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    public GraphQueryRepository(JdbcTemplate jdbcTemplate, NamedParameterJdbcTemplate namedJdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.namedJdbcTemplate = namedJdbcTemplate;
    }

    public GraphSummaryResponse summary(UUID projectId) {
        Map<String, Long> nodesByKind = counts("code_nodes", projectId);
        Map<String, Long> edgesByKind = counts("code_edges", projectId);
        return new GraphSummaryResponse(
                nodesByKind.values().stream().mapToInt(Long::intValue).sum(),
                edgesByKind.values().stream().mapToInt(Long::intValue).sum(),
                nodesByKind,
                edgesByKind
        );
    }

    public PageResponse<CodeNodeSummary> search(UUID projectId, String kind, String query,
                                                int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE n.project_id = :projectId ");
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("limit", size)
                .addValue("offset", page * size);
        if (kind != null && !kind.isBlank()) {
            where.append(" AND n.kind = :kind ");
            parameters.addValue("kind", kind);
        }
        if (query != null && !query.isBlank()) {
            where.append("""
                     AND (lower(n.name) LIKE :pattern
                          OR lower(n.qualified_name) LIKE :pattern
                          OR lower(f.path) LIKE :pattern)
                    """);
            parameters.addValue("pattern", "%" + query.toLowerCase() + "%");
        }
        String from = " FROM code_nodes n JOIN repository_files f ON f.id = n.file_id " + where;
        Integer total = namedJdbcTemplate.queryForObject(
                "SELECT count(*)" + from, parameters, Integer.class);
        int totalElements = total == null ? 0 : total;
        List<CodeNodeSummary> content = namedJdbcTemplate.query("""
                        SELECT
                        """ + NODE_COLUMNS + from + """
                         ORDER BY n.kind, n.name, n.start_line
                         LIMIT :limit OFFSET :offset
                        """, parameters, NODE_MAPPER);
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        return new PageResponse<>(content, page, size, totalElements, totalPages);
    }

    public Optional<CodeNodeDetail> detail(UUID projectId, UUID nodeId) {
        List<NodeRow> rows = jdbcTemplate.query("""
                        SELECT n.id, n.kind, n.name, n.qualified_name, f.path AS file_path,
                               n.package_name, n.annotations, n.start_line, n.end_line,
                               n.is_test, n.signature, n.return_type,
                               n.http_method, n.route, n.table_name, f.content
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE n.project_id = ? AND n.id = ?
                        """,
                (resultSet, rowNumber) -> new NodeRow(
                        mapNode(resultSet),
                        resultSet.getString("return_type"),
                        resultSet.getString("content")
                ),
                projectId, nodeId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        NodeRow row = rows.get(0);
        int childCount = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM code_nodes WHERE project_id = ? AND parent_id = ?
                """, Integer.class, projectId, nodeId);
        SourceExcerpt excerpt = excerpt(row.content(), row.node().startLine(), row.node().endLine());
        return Optional.of(new CodeNodeDetail(
                row.node(),
                row.returnType(),
                excerpt.text(),
                excerpt.truncated(),
                childCount,
                edges(projectId, nodeId, "outgoing", Set.of()),
                edges(projectId, nodeId, "incoming", Set.of())
        ));
    }

    public List<GraphEdgeView> directDependencies(UUID projectId, UUID nodeId) {
        return edges(projectId, nodeId, "outgoing", Set.of("CONTAINS"));
    }

    public boolean nodeExists(UUID projectId, UUID nodeId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM code_nodes WHERE project_id = ? AND id = ?
                """, Integer.class, projectId, nodeId);
        return count != null && count > 0;
    }

    public Optional<CodeNodeSummary> findNode(UUID projectId, UUID nodeId) {
        List<CodeNodeSummary> nodes = jdbcTemplate.query("""
                        SELECT
                        """ + NODE_COLUMNS + """
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE n.project_id = ? AND n.id = ?
                        """,
                NODE_MAPPER, projectId, nodeId);
        return nodes.stream().findFirst();
    }

    public TraversalResult callers(UUID projectId, UUID nodeId, int depth) {
        return traversal(projectId, nodeId, depth, Set.of("CALLS"), Direction.INBOUND, true, false);
    }

    public TraversalResult impact(UUID projectId, UUID nodeId, int depth) {
        return traversal(projectId, nodeId, depth, IMPACT_EDGE_KINDS, Direction.INBOUND, true, false);
    }

    public AffectedTestsResponse affectedTests(UUID projectId, UUID nodeId, int depth) {
        TraversalResult result = traversal(projectId, nodeId, depth, IMPACT_EDGE_KINDS,
                Direction.INBOUND, true, true);
        List<AffectedTest> tests = result.nodes().stream()
                .map(node -> new AffectedTest(node.node(), node.depth(), node.viaEdgeId()))
                .toList();
        return new AffectedTestsResponse(tests.size(), tests);
    }

    public TraversalResult requestFlow(UUID projectId, UUID nodeId, int depth) {
        return traversal(projectId, nodeId, depth, FLOW_EDGE_KINDS, Direction.OUTBOUND, false, false);
    }

    public List<GraphEdgeView> navigableEdges(UUID projectId) {
        return projectEdges(projectId, NAVIGABLE_EDGE_KINDS);
    }

    public List<GraphEdgeView> typeEdges(UUID projectId) {
        return projectEdges(projectId, TYPE_EDGE_KINDS);
    }

    public Map<UUID, CodeNodeSummary> nodes(UUID projectId, Collection<UUID> nodeIds) {
        Map<UUID, CodeNodeSummary> nodes = new LinkedHashMap<>();
        if (nodeIds.isEmpty()) {
            return nodes;
        }
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("nodeIds", nodeIds);
        namedJdbcTemplate.query("""
                        SELECT
                        """ + NODE_COLUMNS + """
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE n.project_id = :projectId AND n.id IN (:nodeIds)
                        """,
                parameters,
                NODE_MAPPER).forEach(node -> nodes.put(node.id(), node));
        return nodes;
    }

    public ArchitectureViewResponse architecture(UUID projectId, String groupBy) {
        return switch (groupBy) {
            case "PACKAGE" -> packageArchitecture(projectId);
            case "FILE" -> fileArchitecture(projectId);
            default -> typeArchitecture(projectId);
        };
    }

    private List<GraphEdgeView> projectEdges(UUID projectId, Set<String> kinds) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("kinds", kinds);
        return namedJdbcTemplate.query("""
                        SELECT e.id, e.kind, e.source_node_id, sn.name AS source_node_name,
                               e.target_node_id, tn.name AS target_node_name, e.target_label,
                               e.resolution, f.path AS file_path, e.line_number, e.evidence
                        FROM code_edges e
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files f ON f.id = e.file_id
                        WHERE e.project_id = :projectId AND e.kind IN (:kinds)
                        ORDER BY e.kind, sn.name, tn.name, e.line_number
                        LIMIT 50000
                        """,
                parameters,
                GraphQueryRepository::mapEdge);
    }

    private ArchitectureViewResponse typeArchitecture(UUID projectId) {
        List<ArchitectureNode> nodes = jdbcTemplate.query("""
                        SELECT n.id, n.name, n.qualified_name, f.path AS file_path, n.package_name,
                               n.start_line, n.end_line,
                               count(c.id) FILTER (WHERE c.kind IN
                                   ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')) AS type_count,
                               count(c.id) FILTER (WHERE c.kind IN ('METHOD', 'CONSTRUCTOR')) AS method_count,
                               count(c.id) FILTER (WHERE c.is_test) AS test_count
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        LEFT JOIN code_nodes c ON c.parent_id = n.id
                        WHERE n.project_id = ? AND n.kind IN """ + TYPE_KINDS_SQL + """
                        GROUP BY n.id, f.path
                        ORDER BY n.name, n.qualified_name
                        """,
                (resultSet, rowNumber) -> new ArchitectureNode(
                        resultSet.getObject("id", UUID.class).toString(),
                        "TYPE",
                        resultSet.getString("name"),
                        resultSet.getString("qualified_name"),
                        resultSet.getString("file_path"),
                        resultSet.getString("package_name"),
                        resultSet.getObject("id", UUID.class),
                        resultSet.getInt("type_count"),
                        resultSet.getInt("method_count"),
                        resultSet.getInt("test_count"),
                        resultSet.getInt("start_line"),
                        resultSet.getInt("end_line")
                ),
                projectId);
        List<ArchitectureEdge> edges = jdbcTemplate.query("""
                        SELECT e.kind, sn.id AS source_id, tn.id AS target_id, count(*) AS weight,
                               (array_agg(f.path ORDER BY e.id))[1] AS file_path,
                               (array_agg(e.line_number ORDER BY e.id))[1] AS line_number,
                               (array_agg(e.evidence ORDER BY e.id))[1] AS evidence
                        FROM code_edges e
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files f ON f.id = e.file_id
                        WHERE e.project_id = ? AND e.kind IN ('DEPENDS_ON', 'EXTENDS', 'IMPLEMENTS')
                          AND sn.kind IN """ + TYPE_KINDS_SQL + """
                          AND tn.kind IN """ + TYPE_KINDS_SQL + """
                        GROUP BY e.kind, sn.id, tn.id
                        ORDER BY sn.id, tn.id, e.kind
                        """,
                (resultSet, rowNumber) -> new ArchitectureEdge(
                        resultSet.getString("source_id"),
                        resultSet.getString("target_id"),
                        resultSet.getString("kind"),
                        resultSet.getInt("weight"),
                        resultSet.getString("file_path"),
                        resultSet.getInt("line_number"),
                        resultSet.getString("evidence")
                ),
                projectId);
        return new ArchitectureViewResponse("TYPE", nodes.size(), edges.size(), nodes, edges);
    }

    private ArchitectureViewResponse packageArchitecture(UUID projectId) {
        List<ArchitectureNode> nodes = jdbcTemplate.query("""
                        SELECT coalesce(nullif(n.package_name, ''), '(default)') AS package_name,
                               min(f.path) AS file_path,
                               count(*) FILTER (WHERE n.kind IN
                                   ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')) AS type_count,
                               count(*) FILTER (WHERE n.kind IN ('METHOD', 'CONSTRUCTOR')) AS method_count,
                               count(*) FILTER (WHERE n.is_test) AS test_count
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE n.project_id = ? AND n.package_name IS NOT NULL
                        GROUP BY coalesce(nullif(n.package_name, ''), '(default)')
                        ORDER BY package_name
                        """,
                (resultSet, rowNumber) -> {
                    String name = resultSet.getString("package_name");
                    return new ArchitectureNode(
                            "package:" + name,
                            "PACKAGE",
                            name,
                            name,
                            resultSet.getString("file_path"),
                            name,
                            null,
                            resultSet.getInt("type_count"),
                            resultSet.getInt("method_count"),
                            resultSet.getInt("test_count"),
                            null,
                            null
                    );
                },
                projectId);
        List<ArchitectureEdge> edges = jdbcTemplate.query("""
                        SELECT e.kind,
                               coalesce(nullif(sn.package_name, ''), '(default)') AS source_id,
                               coalesce(nullif(tn.package_name, ''), '(default)') AS target_id,
                               count(*) AS weight,
                               (array_agg(f.path ORDER BY e.id))[1] AS file_path,
                               (array_agg(e.line_number ORDER BY e.id))[1] AS line_number,
                               (array_agg(e.evidence ORDER BY e.id))[1] AS evidence
                        FROM code_edges e
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files f ON f.id = e.file_id
                        WHERE e.project_id = ? AND e.kind IN ('DEPENDS_ON', 'EXTENDS', 'IMPLEMENTS')
                          AND coalesce(nullif(sn.package_name, ''), '(default)')
                              <> coalesce(nullif(tn.package_name, ''), '(default)')
                        GROUP BY e.kind, source_id, target_id
                        ORDER BY source_id, target_id, e.kind
                        """,
                (resultSet, rowNumber) -> new ArchitectureEdge(
                        "package:" + resultSet.getString("source_id"),
                        "package:" + resultSet.getString("target_id"),
                        resultSet.getString("kind"),
                        resultSet.getInt("weight"),
                        resultSet.getString("file_path"),
                        resultSet.getInt("line_number"),
                        resultSet.getString("evidence")
                ),
                projectId);
        return new ArchitectureViewResponse("PACKAGE", nodes.size(), edges.size(), nodes, edges);
    }

    private ArchitectureViewResponse fileArchitecture(UUID projectId) {
        List<ArchitectureNode> nodes = jdbcTemplate.query("""
                        SELECT f.path AS file_path, min(n.package_name) AS package_name,
                               min(n.start_line) AS start_line, max(n.end_line) AS end_line,
                               count(*) FILTER (WHERE n.kind IN
                                   ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')) AS type_count,
                               count(*) FILTER (WHERE n.kind IN ('METHOD', 'CONSTRUCTOR')) AS method_count,
                               count(*) FILTER (WHERE n.is_test) AS test_count
                        FROM code_nodes n
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE n.project_id = ? AND n.kind IN """ + TYPE_KINDS_SQL + """
                        GROUP BY f.path
                        ORDER BY f.path
                        """,
                (resultSet, rowNumber) -> {
                    String path = resultSet.getString("file_path");
                    return new ArchitectureNode(
                            "file:" + path,
                            "FILE",
                            fileName(path),
                            path,
                            path,
                            resultSet.getString("package_name"),
                            null,
                            resultSet.getInt("type_count"),
                            resultSet.getInt("method_count"),
                            resultSet.getInt("test_count"),
                            resultSet.getInt("start_line"),
                            resultSet.getInt("end_line")
                    );
                },
                projectId);
        List<ArchitectureEdge> edges = jdbcTemplate.query("""
                        SELECT e.kind, 'file:' || sf.path AS source_id, 'file:' || tf.path AS target_id,
                               count(*) AS weight, sf.path AS file_path,
                               (array_agg(e.line_number ORDER BY e.id))[1] AS line_number,
                               (array_agg(e.evidence ORDER BY e.id))[1] AS evidence
                        FROM code_edges e
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        JOIN repository_files sf ON sf.id = sn.file_id
                        JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files tf ON tf.id = tn.file_id
                        WHERE e.project_id = ? AND e.kind IN ('DEPENDS_ON', 'EXTENDS', 'IMPLEMENTS')
                          AND sn.kind IN """ + TYPE_KINDS_SQL + """
                          AND tn.kind IN """ + TYPE_KINDS_SQL + """
                          AND sf.path <> tf.path
                        GROUP BY e.kind, sf.path, tf.path
                        ORDER BY sf.path, tf.path, e.kind
                        """,
                (resultSet, rowNumber) -> new ArchitectureEdge(
                        resultSet.getString("source_id"),
                        resultSet.getString("target_id"),
                        resultSet.getString("kind"),
                        resultSet.getInt("weight"),
                        resultSet.getString("file_path"),
                        resultSet.getInt("line_number"),
                        resultSet.getString("evidence")
                ),
                projectId);
        return new ArchitectureViewResponse("FILE", nodes.size(), edges.size(), nodes, edges);
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private TraversalResult traversal(UUID projectId, UUID nodeId, int maxDepth, Set<String> edgeKinds,
                                      Direction direction, boolean includeDescendants, boolean testsOnly) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("nodeId", nodeId)
                .addValue("maxDepth", maxDepth)
                .addValue("kinds", edgeKinds)
                .addValue("limit", 2000);
        String cte = traversalCte(direction, includeDescendants);
        String testFilter = testsOnly ? " AND n.kind = 'METHOD' AND n.is_test = TRUE " : "";
        List<TraversalNode> nodes = namedJdbcTemplate.query(
                cte + """
                        , ranked AS (
                            SELECT node_id, depth, via_edge_id,
                                   ROW_NUMBER() OVER (PARTITION BY node_id ORDER BY depth) AS rn
                            FROM walk
                            WHERE depth > 0
                        )
                        SELECT
                        """ + NODE_COLUMNS + """
                             , r.depth, r.via_edge_id
                        FROM ranked r
                        JOIN code_nodes n ON n.id = r.node_id
                        JOIN repository_files f ON f.id = n.file_id
                        WHERE r.rn = 1
                        """ + testFilter + """
                        ORDER BY r.depth, n.kind, n.name
                        LIMIT :limit
                        """,
                parameters,
                (resultSet, rowNumber) -> new TraversalNode(
                        mapNode(resultSet),
                        resultSet.getInt("depth"),
                        resultSet.getObject("via_edge_id", UUID.class)
                ));
        List<GraphEdgeView> traversalEdges = namedJdbcTemplate.query(
                cte + """
                        SELECT DISTINCT e.id, e.kind, e.source_node_id, sn.name AS source_node_name,
                               e.target_node_id, tn.name AS target_node_name, e.target_label,
                               e.resolution, f.path AS file_path, e.line_number, e.evidence
                        FROM walk w
                        JOIN code_edges e ON e.id = w.via_edge_id
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        LEFT JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files f ON f.id = e.file_id
                        WHERE w.depth > 0
                        ORDER BY e.line_number, e.kind
                        LIMIT :limit
                        """,
                parameters,
                GraphQueryRepository::mapEdge);
        return new TraversalResult(nodes, traversalEdges);
    }

    private String traversalCte(Direction direction, boolean includeDescendants) {
        String seed = includeDescendants
                ? """
                  SELECT id AS node_id
                  FROM code_nodes
                  WHERE project_id = :projectId AND id = :nodeId
                  UNION
                  SELECT child.id
                  FROM code_nodes child
                  JOIN seeds s ON child.parent_id = s.node_id
                  WHERE child.project_id = :projectId
                  """
                : """
                  SELECT id AS node_id
                  FROM code_nodes
                  WHERE project_id = :projectId AND id = :nodeId
                  """;
        String recursive = direction == Direction.INBOUND
                ? """
                  SELECT e.source_node_id, w.depth + 1, e.id, w.path || e.source_node_id
                  FROM code_edges e
                  JOIN walk w ON e.target_node_id = w.node_id
                  WHERE w.depth < :maxDepth
                    AND e.project_id = :projectId
                    AND e.kind IN (:kinds)
                    AND NOT e.source_node_id = ANY(w.path)
                  """
                : """
                  SELECT e.target_node_id, w.depth + 1, e.id, w.path || e.target_node_id
                  FROM code_edges e
                  JOIN walk w ON e.source_node_id = w.node_id
                  WHERE w.depth < :maxDepth
                    AND e.project_id = :projectId
                    AND e.kind IN (:kinds)
                    AND e.target_node_id IS NOT NULL
                    AND NOT e.target_node_id = ANY(w.path)
                  """;
        return """
                WITH RECURSIVE seeds(node_id) AS (
                """ + seed + """
                ),
                walk(node_id, depth, via_edge_id, path) AS (
                    SELECT node_id, 0, NULL::uuid, ARRAY[node_id] FROM seeds
                    UNION ALL
                """ + recursive + """
                )
                """;
    }

    private List<GraphEdgeView> edges(UUID projectId, UUID nodeId, String direction, Set<String> excludedKinds) {
        String column = "outgoing".equals(direction) ? "e.source_node_id" : "e.target_node_id";
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("nodeId", nodeId);
        String exclusion = "";
        if (!excludedKinds.isEmpty()) {
            exclusion = " AND e.kind NOT IN (:excludedKinds) ";
            parameters.addValue("excludedKinds", excludedKinds);
        }
        return namedJdbcTemplate.query("""
                        SELECT e.id, e.kind, e.source_node_id, sn.name AS source_node_name,
                               e.target_node_id, tn.name AS target_node_name, e.target_label,
                               e.resolution, f.path AS file_path, e.line_number, e.evidence
                        FROM code_edges e
                        JOIN code_nodes sn ON sn.id = e.source_node_id
                        LEFT JOIN code_nodes tn ON tn.id = e.target_node_id
                        JOIN repository_files f ON f.id = e.file_id
                        WHERE e.project_id = :projectId AND
                        """ + column + " = :nodeId " + exclusion + """
                        ORDER BY e.line_number, e.kind
                        """,
                parameters,
                GraphQueryRepository::mapEdge);
    }

    private Map<String, Long> counts(String table, UUID projectId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query("SELECT kind, count(*) AS total FROM " + table + " WHERE project_id = ? GROUP BY kind ORDER BY kind",
                (resultSet, rowNumber) -> Map.entry(resultSet.getString("kind"), resultSet.getLong("total")),
                projectId).forEach(entry -> counts.put(entry.getKey(), entry.getValue()));
        return counts;
    }

    private static CodeNodeSummary mapNode(ResultSet resultSet) throws SQLException {
        return new CodeNodeSummary(
                resultSet.getObject("id", UUID.class),
                resultSet.getString("kind"),
                resultSet.getString("name"),
                resultSet.getString("qualified_name"),
                resultSet.getString("file_path"),
                resultSet.getString("package_name"),
                resultSet.getString("annotations"),
                resultSet.getInt("start_line"),
                resultSet.getInt("end_line"),
                resultSet.getBoolean("is_test"),
                resultSet.getString("signature"),
                resultSet.getString("http_method"),
                resultSet.getString("route"),
                resultSet.getString("table_name")
        );
    }

    private static GraphEdgeView mapEdge(ResultSet resultSet, int rowNumber) throws SQLException {
        return new GraphEdgeView(
                resultSet.getObject("id", UUID.class),
                resultSet.getString("kind"),
                resultSet.getObject("source_node_id", UUID.class),
                resultSet.getString("source_node_name"),
                resultSet.getObject("target_node_id", UUID.class),
                resultSet.getString("target_node_name"),
                resultSet.getString("target_label"),
                resultSet.getString("resolution"),
                resultSet.getString("file_path"),
                resultSet.getInt("line_number"),
                resultSet.getString("evidence")
        );
    }

    private static SourceExcerpt excerpt(String content, int startLine, int endLine) {
        if (content == null || content.isEmpty()) {
            return new SourceExcerpt("", false);
        }
        List<String> lines = content.lines().toList();
        int start = Math.max(1, Math.min(startLine, Math.max(1, lines.size())));
        int requestedEnd = Math.max(start, endLine);
        int end = Math.min(Math.min(requestedEnd, lines.size()), start + 119);
        StringBuilder builder = new StringBuilder();
        boolean truncated = end < requestedEnd;
        for (int line = start; line <= end; line++) {
            String text = lines.get(line - 1);
            if (builder.length() + text.length() + 1 > 6000) {
                truncated = true;
                break;
            }
            if (!builder.isEmpty()) {
                builder.append('\n');
            }
            builder.append(text);
        }
        if (builder.length() >= 6000) {
            truncated = true;
            builder.setLength(6000);
        }
        return new SourceExcerpt(builder.toString(), truncated);
    }

    private enum Direction {
        INBOUND,
        OUTBOUND
    }

    private record NodeRow(CodeNodeSummary node, String returnType, String content) {
    }

    private record SourceExcerpt(String text, boolean truncated) {
    }
}
