package com.devmind.ai.behaviour;

import com.devmind.ai.common.ResourceNotFoundException;
import com.devmind.ai.repository.CodeNodeSummary;
import com.devmind.ai.repository.GraphQueryRepository;
import com.devmind.ai.repository.RepositoryProject;
import com.devmind.ai.repository.RepositoryProjectRepository;
import com.devmind.ai.repository.RepositoryStateException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ScenarioService {
    private static final Set<String> HTTP_METHODS = Set.of(
            "GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
    private static final Set<String> ENTRY_NODE_KINDS = Set.of(
            "API_ENDPOINT", "METHOD", "CONSTRUCTOR", "CLASS", "INTERFACE", "ENUM", "RECORD");
    private static final int MAX_CAPTURES = 200;
    private static final int MAX_TEST_EVIDENCE = 500;
    private static final int MAX_INVARIANTS = 100;
    private static final int MAX_LINKS = 200;
    private static final int MAX_HEADERS = 30;

    private final RepositoryProjectRepository projectRepository;
    private final GraphQueryRepository graphRepository;
    private final ScenarioJdbcRepository scenarioRepository;

    public ScenarioService(RepositoryProjectRepository projectRepository,
                           GraphQueryRepository graphRepository,
                           ScenarioJdbcRepository scenarioRepository) {
        this.projectRepository = projectRepository;
        this.graphRepository = graphRepository;
        this.scenarioRepository = scenarioRepository;
    }

    public ScenarioDtos.ScenarioSummary create(UUID userId, UUID projectId,
                                                ScenarioDtos.CreateScenario request) {
        requireReadyProject(userId, projectId);
        String name = request.name().trim();
        if (name.isEmpty()) {
            throw new BehaviourValidationException("Scenario name is required");
        }
        if (request.entryNodeId() != null) {
            requireEntryNode(projectId, request.entryNodeId());
        }
        UUID scenarioId = UUID.randomUUID();
        scenarioRepository.insertScenario(scenarioId, projectId, userId, name,
                trimToNull(request.description()), request.type(), request.entryNodeId(), Instant.now());
        return requireScenario(projectId, scenarioId);
    }

    public List<ScenarioDtos.ScenarioSummary> list(UUID userId, UUID projectId) {
        requireReadyProject(userId, projectId);
        return scenarioRepository.listSummaries(projectId);
    }

    public ScenarioDtos.ScenarioDetail detail(UUID userId, UUID projectId, UUID scenarioId) {
        requireReadyProject(userId, projectId);
        requireScenario(projectId, scenarioId);
        return detailOf(projectId, scenarioId);
    }

    @Transactional
    public void delete(UUID userId, UUID projectId, UUID scenarioId) {
        requireReadyProject(userId, projectId);
        int deleted = scenarioRepository.delete(projectId, scenarioId);
        if (deleted == 0) {
            throw new ResourceNotFoundException("Scenario not found");
        }
    }

    @Transactional
    public ScenarioDtos.ScenarioDetail recordCapture(UUID userId, UUID projectId, UUID scenarioId,
                                                     ScenarioDtos.RecordCapture request) {
        requireReadyProject(userId, projectId);
        requireScenario(projectId, scenarioId);
        validateCapture(request);
        if (scenarioRepository.countCaptures(scenarioId) >= MAX_CAPTURES) {
            throw new BehaviourValidationException("CAPTURE_LIMIT",
                    "A scenario can hold at most " + MAX_CAPTURES + " captures");
        }
        Instant observedAt = request.observedAt() == null ? Instant.now() : request.observedAt();
        scenarioRepository.insertCapture(scenarioId, new ScenarioJdbcRepository.CaptureRow(
                request.kind(), request.source(),
                request.httpMethod() == null ? null : request.httpMethod().trim().toUpperCase(Locale.ROOT),
                trimToNull(request.path()), request.requestHeaders(), request.requestBody(),
                request.responseStatus(), request.responseBody(), request.durationMs(),
                request.outcome(), trimToNull(request.notes()), observedAt));
        scenarioRepository.markCaptured(scenarioId, Instant.now());
        return detailOf(projectId, scenarioId);
    }

    @Transactional
    public ScenarioDtos.ScenarioDetail recordTestEvidence(UUID userId, UUID projectId, UUID scenarioId,
                                                          ScenarioDtos.RecordTestEvidence request) {
        requireReadyProject(userId, projectId);
        requireScenario(projectId, scenarioId);
        if (request.testNodeId() != null) {
            CodeNodeSummary node = graphRepository.findNode(projectId, request.testNodeId())
                    .orElseThrow(() -> new ResourceNotFoundException("Test node not found"));
            if (!"METHOD".equals(node.kind()) || !node.test()) {
                throw new BehaviourValidationException("TEST_NODE_INVALID",
                        "testNodeId must reference a test method node");
            }
        }
        if (scenarioRepository.countTestEvidence(scenarioId) >= MAX_TEST_EVIDENCE) {
            throw new BehaviourValidationException("TEST_EVIDENCE_LIMIT",
                    "A scenario can hold at most " + MAX_TEST_EVIDENCE + " test results");
        }
        Instant executedAt = request.executedAt() == null ? Instant.now() : request.executedAt();
        scenarioRepository.insertTestEvidence(projectId, scenarioId, request.testNodeId(),
                new ScenarioJdbcRepository.TestEvidenceRow(
                        request.testName().trim(), trimToNull(request.suite()), request.status(),
                        request.durationMs(), request.source(), trimToNull(request.evidenceUrl()),
                        executedAt));
        scenarioRepository.markCaptured(scenarioId, Instant.now());
        return detailOf(projectId, scenarioId);
    }

    @Transactional
    public ScenarioDtos.ScenarioDetail createInvariant(UUID userId, UUID projectId, UUID scenarioId,
                                                       ScenarioDtos.CreateInvariant request) {
        requireReadyProject(userId, projectId);
        requireScenario(projectId, scenarioId);
        if (scenarioRepository.countInvariants(scenarioId) >= MAX_INVARIANTS) {
            throw new BehaviourValidationException("INVARIANT_LIMIT",
                    "A scenario can hold at most " + MAX_INVARIANTS + " invariants");
        }
        scenarioRepository.insertInvariant(projectId, scenarioId,
                new ScenarioJdbcRepository.InvariantRow(
                        request.name().trim(), request.statement().trim(), request.severity()));
        return detailOf(projectId, scenarioId);
    }

    @Transactional
    public ScenarioDtos.ScenarioDetail linkNode(UUID userId, UUID projectId, UUID scenarioId,
                                                ScenarioDtos.LinkNode request) {
        requireReadyProject(userId, projectId);
        requireScenario(projectId, scenarioId);
        if (request.relation() == LinkRelation.ENTRY_POINT) {
            requireEntryNode(projectId, request.nodeId());
        } else if (graphRepository.findNode(projectId, request.nodeId()).isEmpty()) {
            throw new ResourceNotFoundException("Graph node not found");
        }
        if (scenarioRepository.countLinks(scenarioId) >= MAX_LINKS) {
            throw new BehaviourValidationException("LINK_LIMIT",
                    "A scenario can hold at most " + MAX_LINKS + " graph links");
        }
        scenarioRepository.insertLink(scenarioId, new ScenarioJdbcRepository.LinkRow(
                request.nodeId(), request.relation(), trimToNull(request.evidence())));
        if (request.relation() == LinkRelation.ENTRY_POINT) {
            scenarioRepository.setEntryNodeIfEmpty(scenarioId, request.nodeId(), Instant.now());
        }
        return detailOf(projectId, scenarioId);
    }

    private void validateCapture(ScenarioDtos.RecordCapture request) {
        if (request.kind() == CaptureKind.API_EXCHANGE) {
            String method = request.httpMethod();
            if (method == null || !HTTP_METHODS.contains(method.trim().toUpperCase(Locale.ROOT))) {
                throw new BehaviourValidationException("INVALID_CAPTURE",
                        "API exchange captures require a supported httpMethod");
            }
            if (request.path() == null || !request.path().trim().startsWith("/")) {
                throw new BehaviourValidationException("INVALID_CAPTURE",
                        "API exchange captures require a path starting with /");
            }
        } else if (request.kind() == CaptureKind.EVENT) {
            if (isBlank(request.path()) && isBlank(request.notes())) {
                throw new BehaviourValidationException("INVALID_CAPTURE",
                        "Event captures require a path or notes");
            }
        } else if (isBlank(request.notes()) && isBlank(request.responseBody())) {
            throw new BehaviourValidationException("INVALID_CAPTURE",
                    "Test observation captures require notes or a response body");
        }
        Map<String, String> headers = request.requestHeaders();
        if (headers != null) {
            if (headers.size() > MAX_HEADERS) {
                throw new BehaviourValidationException("INVALID_CAPTURE",
                        "At most " + MAX_HEADERS + " request headers can be recorded");
            }
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (isBlank(header.getKey()) || header.getKey().length() > 100) {
                    throw new BehaviourValidationException("INVALID_CAPTURE",
                            "Header names must be 1-100 characters");
                }
                if (header.getValue() != null && header.getValue().length() > 1000) {
                    throw new BehaviourValidationException("INVALID_CAPTURE",
                            "Header values must be at most 1000 characters");
                }
            }
        }
    }

    private void requireEntryNode(UUID projectId, UUID nodeId) {
        CodeNodeSummary node = graphRepository.findNode(projectId, nodeId)
                .orElseThrow(() -> new ResourceNotFoundException("Graph node not found"));
        if (!ENTRY_NODE_KINDS.contains(node.kind())) {
            throw new BehaviourValidationException("ENTRY_NODE_INVALID",
                    "Entry node must be a callable, type or API endpoint node");
        }
    }

    private ScenarioDtos.ScenarioDetail detailOf(UUID projectId, UUID scenarioId) {
        ScenarioDtos.ScenarioSummary summary = scenarioRepository.findSummary(projectId, scenarioId)
                .orElseThrow(() -> new ResourceNotFoundException("Scenario not found"));
        return new ScenarioDtos.ScenarioDetail(
                summary,
                scenarioRepository.listCaptures(scenarioId),
                scenarioRepository.listTestEvidence(scenarioId),
                scenarioRepository.listInvariants(scenarioId),
                scenarioRepository.listLinks(scenarioId)
        );
    }

    private ScenarioDtos.ScenarioSummary requireScenario(UUID projectId, UUID scenarioId) {
        return scenarioRepository.findSummary(projectId, scenarioId)
                .orElseThrow(() -> new ResourceNotFoundException("Scenario not found"));
    }

    private RepositoryProject requireReadyProject(UUID userId, UUID projectId) {
        RepositoryProject project = projectRepository.findByIdAndUserId(projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found"));
        if (project.getStatus() != RepositoryProject.Status.READY) {
            throw new RepositoryStateException("REPOSITORY_NOT_READY",
                    "Repository graph is not ready for scenario capture");
        }
        return project;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
