package com.devmind.ai.repository;

import com.devmind.ai.common.PageResponse;
import com.devmind.ai.common.ResourceNotFoundException;
import com.devmind.ai.config.RepositoryProperties;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class GraphQueryService {
    private final RepositoryProjectRepository projectRepository;
    private final GraphQueryRepository graphRepository;
    private final RepositoryProperties properties;

    public GraphQueryService(RepositoryProjectRepository projectRepository,
                             GraphQueryRepository graphRepository,
                             RepositoryProperties properties) {
        this.projectRepository = projectRepository;
        this.graphRepository = graphRepository;
        this.properties = properties;
    }

    public GraphSummaryResponse summary(UUID userId, UUID projectId) {
        requireReadyProject(userId, projectId);
        return graphRepository.summary(projectId);
    }

    public PageResponse<CodeNodeSummary> search(UUID userId, UUID projectId, String kind,
                                                String query, int page, int size) {
        requireReadyProject(userId, projectId);
        String normalizedKind = kind == null || kind.isBlank()
                ? null
                : kind.trim().toUpperCase(Locale.ROOT);
        String normalizedQuery = query == null ? null : query.trim();
        if (normalizedQuery != null && normalizedQuery.length() > 200) {
            throw new InvalidRepositoryException("Search query is too long");
        }
        return graphRepository.search(projectId, normalizedKind, normalizedQuery, page, size);
    }

    public CodeNodeDetail node(UUID userId, UUID projectId, UUID nodeId) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        return graphRepository.detail(projectId, nodeId)
                .orElseThrow(() -> new ResourceNotFoundException("Graph node not found"));
    }

    public List<GraphEdgeView> dependencies(UUID userId, UUID projectId, UUID nodeId) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        return graphRepository.directDependencies(projectId, nodeId);
    }

    public TraversalResult callers(UUID userId, UUID projectId, UUID nodeId, Integer depth) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        return graphRepository.callers(projectId, nodeId, resolveDepth(depth));
    }

    public TraversalResult impact(UUID userId, UUID projectId, UUID nodeId, Integer depth) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        return graphRepository.impact(projectId, nodeId, resolveDepth(depth));
    }

    public AffectedTestsResponse affectedTests(UUID userId, UUID projectId, UUID nodeId, Integer depth) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        return graphRepository.affectedTests(projectId, nodeId, resolveDepth(depth));
    }

    public TraversalResult requestFlow(UUID userId, UUID projectId, UUID nodeId, Integer depth) {
        requireReadyProject(userId, projectId);
        CodeNodeSummary node = requireNode(projectId, nodeId);
        if (!"API_ENDPOINT".equals(node.kind())) {
            throw new InvalidRepositoryException("Request flow requires an API_ENDPOINT node");
        }
        return graphRepository.requestFlow(projectId, nodeId, resolveDepth(depth));
    }

    public ArchitectureViewResponse architecture(UUID userId, UUID projectId, String groupBy) {
        requireReadyProject(userId, projectId);
        String normalized = groupBy == null || groupBy.isBlank()
                ? "TYPE"
                : groupBy.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("TYPE", "PACKAGE", "FILE").contains(normalized)) {
            throw new InvalidRepositoryException("groupBy must be one of TYPE, PACKAGE, FILE");
        }
        return graphRepository.architecture(projectId, normalized);
    }

    public DependencyCyclesResponse cycles(UUID userId, UUID projectId) {
        requireReadyProject(userId, projectId);
        List<GraphEdgeView> edges = graphRepository.typeEdges(projectId);
        List<DependencyAlgorithms.Link> links = edges.stream()
                .map(edge -> new DependencyAlgorithms.Link(edge.sourceNodeId(), edge.targetNodeId()))
                .toList();
        List<Set<UUID>> components = DependencyAlgorithms.cycles(links);
        Set<UUID> nodeIds = new LinkedHashSet<>();
        components.forEach(nodeIds::addAll);
        Map<UUID, CodeNodeSummary> nodes = graphRepository.nodes(projectId, nodeIds);

        List<DependencyCycle> cycles = components.stream()
                .sorted(Comparator.comparingInt((Set<UUID> component) -> component.size()).reversed())
                .limit(50)
                .map(component -> {
                    List<CodeNodeSummary> cycleNodes = component.stream()
                            .map(nodes::get)
                            .filter(Objects::nonNull)
                            .sorted(Comparator.comparing(CodeNodeSummary::name)
                                    .thenComparing(CodeNodeSummary::qualifiedName))
                            .toList();
                    List<GraphEdgeView> cycleEdges = edges.stream()
                            .filter(edge -> component.contains(edge.sourceNodeId())
                                    && component.contains(edge.targetNodeId()))
                            .toList();
                    List<String> kinds = cycleEdges.stream()
                            .map(GraphEdgeView::kind)
                            .distinct()
                            .sorted()
                            .toList();
                    UUID representative = component.iterator().next();
                    return new DependencyCycle(representative.toString(), cycleNodes.size(),
                            cycleEdges.size(), cycleNodes, kinds);
                })
                .toList();
        return new DependencyCyclesResponse(cycles.size(), cycles);
    }

    public DependencyPathsResponse paths(UUID userId, UUID projectId, UUID nodeId,
                                         UUID targetNodeId, Integer maxLength) {
        requireReadyProject(userId, projectId);
        requireNode(projectId, nodeId);
        requireNode(projectId, targetNodeId);
        if (nodeId.equals(targetNodeId)) {
            throw new InvalidRepositoryException("Source and target nodes must differ");
        }
        int maxEdges = maxLength == null ? 6 : maxLength;
        if (maxEdges < 2 || maxEdges > 12) {
            throw new InvalidRepositoryException("Path length must be between 2 and 12");
        }
        List<GraphEdgeView> edges = graphRepository.navigableEdges(projectId);
        List<DependencyAlgorithms.Link> links = edges.stream()
                .map(edge -> new DependencyAlgorithms.Link(edge.sourceNodeId(), edge.targetNodeId()))
                .toList();
        String direction = "FORWARD";
        List<List<UUID>> found = DependencyAlgorithms.shortestPaths(links, nodeId, targetNodeId, maxEdges, 3);
        if (found.isEmpty()) {
            List<DependencyAlgorithms.Link> reversed = links.stream()
                    .map(link -> new DependencyAlgorithms.Link(link.target(), link.source()))
                    .toList();
            found = DependencyAlgorithms.shortestPaths(reversed, nodeId, targetNodeId, maxEdges, 3);
            if (!found.isEmpty()) {
                direction = "REVERSE";
            }
        }
        Set<UUID> nodeIds = new LinkedHashSet<>();
        found.forEach(nodeIds::addAll);
        Map<UUID, CodeNodeSummary> nodes = graphRepository.nodes(projectId, nodeIds);
        Map<String, GraphEdgeView> edgeByPair = new LinkedHashMap<>();
        for (GraphEdgeView edge : edges) {
            edgeByPair.putIfAbsent(edge.sourceNodeId() + "|" + edge.targetNodeId(), edge);
        }
        List<DependencyPath> paths = new ArrayList<>();
        for (List<UUID> pathNodeIds : found) {
            List<CodeNodeSummary> pathNodes = pathNodeIds.stream()
                    .map(nodes::get)
                    .filter(Objects::nonNull)
                    .toList();
            if (pathNodes.size() < 2) {
                continue;
            }
            List<GraphEdgeView> pathEdges = new ArrayList<>();
            for (int i = 0; i < pathNodeIds.size() - 1; i++) {
                GraphEdgeView edge = edgeByPair.get(pathNodeIds.get(i) + "|" + pathNodeIds.get(i + 1));
                if (edge == null && "REVERSE".equals(direction)) {
                    edge = edgeByPair.get(pathNodeIds.get(i + 1) + "|" + pathNodeIds.get(i));
                }
                if (edge != null) {
                    pathEdges.add(edge);
                }
            }
            paths.add(new DependencyPath(pathNodes, pathEdges));
        }
        return new DependencyPathsResponse(nodeId, targetNodeId, direction, paths.size(), paths);
    }

    private RepositoryProject requireReadyProject(UUID userId, UUID projectId) {
        RepositoryProject project = projectRepository.findByIdAndUserId(projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found"));
        if (project.getStatus() != RepositoryProject.Status.READY) {
            throw new RepositoryStateException("REPOSITORY_NOT_READY",
                    "Repository graph is not ready for queries");
        }
        return project;
    }

    private CodeNodeSummary requireNode(UUID projectId, UUID nodeId) {
        if (!graphRepository.nodeExists(projectId, nodeId)) {
            throw new ResourceNotFoundException("Graph node not found");
        }
        return graphRepository.findNode(projectId, nodeId)
                .orElseThrow(() -> new ResourceNotFoundException("Graph node not found"));
    }

    private int resolveDepth(Integer depth) {
        int requested = depth == null ? properties.defaultQueryDepth() : depth;
        if (requested <= 0 || requested > properties.maxQueryDepth()) {
            throw new InvalidRepositoryException(
                    "Traversal depth must be between 1 and " + properties.maxQueryDepth());
        }
        return requested;
    }
}
