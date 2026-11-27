package com.devmind.ai.replay;

import com.devmind.ai.behaviour.BehaviourValidationException;
import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.common.ResourceNotFoundException;
import com.devmind.ai.execution.ExecutionAvailability;
import com.devmind.ai.repository.InvalidRepositoryException;
import com.devmind.ai.repository.RepositoryProject;
import com.devmind.ai.repository.RepositoryProjectRepository;
import com.devmind.ai.repository.RepositoryStateException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class ReplayService {
    private static final String NOT_EXECUTED =
            "Phase 2 records and compares evidence captured by a user or imported from an external system; "
                    + "it does not execute repository code.";
    private static final String EVIDENCE_ONLY =
            "Comparisons are derived only from recorded baseline and candidate evidence. "
                    + "Missing evidence stays UNKNOWN and is never inferred.";

    private final RepositoryProjectRepository projectRepository;
    private final ReplayJdbcRepository replayRepository;
    private final ReplaySourceJdbcRepository sourceRepository;
    private final SourceSnapshotValidator sourceValidator;
    private final ExecutionAvailability executionAvailability;

    public ReplayService(RepositoryProjectRepository projectRepository,
                         ReplayJdbcRepository replayRepository,
                         ReplaySourceJdbcRepository sourceRepository,
                         SourceSnapshotValidator sourceValidator,
                         ExecutionAvailability executionAvailability) {
        this.projectRepository = projectRepository;
        this.replayRepository = replayRepository;
        this.sourceRepository = sourceRepository;
        this.sourceValidator = sourceValidator;
        this.executionAvailability = executionAvailability;
    }

    public ReplayDtos.VersionResponse createVersion(UUID userId, UUID projectId,
                                                    ReplayDtos.CreateVersion request) {
        requireReadyProject(userId, projectId);
        String name = request.name().trim();
        if (name.isEmpty()) {
            throw new BehaviourValidationException("INVALID_REPLAY_VERSION", "Version name is required");
        }
        UUID id = UUID.randomUUID();
        replayRepository.insertVersion(id, projectId, request.role(), name,
                trimToNull(request.commitRef()), trimToNull(request.description()), Instant.now());
        return replayRepository.findVersion(projectId, id)
                .orElseThrow(() -> new ResourceNotFoundException("Replay version not found"));
    }

    public List<ReplayDtos.VersionResponse> listVersions(UUID userId, UUID projectId) {
        requireReadyProject(userId, projectId);
        return replayRepository.listVersions(projectId);
    }

    @Transactional
    public ReplayDtos.VersionSourceResponse attachSource(UUID userId, UUID projectId, UUID versionId,
                                                         MultipartFile archive) {
        requireReadyProject(userId, projectId);
        replayRepository.findVersion(projectId, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Replay version not found"));
        byte[] content;
        try {
            content = archive == null ? new byte[0] : archive.getBytes();
        } catch (IOException ex) {
            throw new InvalidRepositoryException("ZIP snapshot could not be read");
        }
        SourceSnapshotValidator.ValidatedSnapshot validated = sourceValidator.validate(
                archive == null ? null : archive.getOriginalFilename(), content);
        sourceRepository.upsert(versionId, validated.originalFilename(), validated.sha256(),
                validated.sizeBytes(), content, Instant.now());
        return sourceRepository.findMetadata(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Replay source snapshot not stored"));
    }

    public ReplayDtos.VersionSourceResponse versionSource(UUID userId, UUID projectId, UUID versionId) {
        requireReadyProject(userId, projectId);
        replayRepository.findVersion(projectId, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Replay version not found"));
        return sourceRepository.findMetadata(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Replay version has no source snapshot"));
    }

    @Transactional
    public ReplayDtos.PlanResponse createPlan(UUID userId, UUID projectId, ReplayDtos.CreatePlan request) {
        requireReadyProject(userId, projectId);
        if (request.baselineVersionId().equals(request.candidateVersionId())) {
            throw new BehaviourValidationException("INVALID_REPLAY_PLAN",
                    "Baseline and candidate must be different versions");
        }
        ReplayDtos.VersionResponse baseline = replayRepository
                .findVersion(projectId, request.baselineVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Baseline version not found"));
        ReplayDtos.VersionResponse candidate = replayRepository
                .findVersion(projectId, request.candidateVersionId())
                .orElseThrow(() -> new ResourceNotFoundException("Candidate version not found"));
        if (baseline.role() != ReplayVersionRole.BASELINE || candidate.role() != ReplayVersionRole.CANDIDATE) {
            throw new BehaviourValidationException("INVALID_REPLAY_PLAN",
                    "baselineVersionId must reference a BASELINE version and candidateVersionId a CANDIDATE version");
        }
        List<ReplayJdbcRepository.CapturableScenario> scenarios =
                replayRepository.capturableScenarios(projectId);
        if (scenarios.isEmpty()) {
            throw new BehaviourValidationException("REPLAY_PLAN_EMPTY",
                    "At least one scenario with captured evidence is required to create a replay plan");
        }
        UUID planId = UUID.randomUUID();
        Instant now = Instant.now();
        replayRepository.insertPlan(planId, projectId, baseline.id(), candidate.id(),
                trimToNull(request.notes()), userId, now);
        for (ReplayJdbcRepository.CapturableScenario scenario : scenarios) {
            replayRepository.insertPlanScenario(planId, scenario, now);
        }
        return requirePlan(projectId, planId);
    }

    public List<ReplayDtos.PlanResponse> listPlans(UUID userId, UUID projectId) {
        requireReadyProject(userId, projectId);
        return replayRepository.listPlans(projectId);
    }

    public ReplayDtos.PlanDetail planDetail(UUID userId, UUID projectId, UUID planId) {
        requireReadyProject(userId, projectId);
        ReplayDtos.PlanResponse plan = requirePlan(projectId, planId);
        return new ReplayDtos.PlanDetail(plan, replayRepository.listPlanScenarios(planId));
    }

    @Transactional
    public ReplayDtos.PlanScenario recordCandidate(UUID userId, UUID projectId, UUID planId,
                                                   UUID scenarioId, ReplayDtos.RecordCandidate request) {
        requireReadyProject(userId, projectId);
        requirePlan(projectId, planId);
        ReplayDtos.PlanScenario item = replayRepository.listPlanScenarios(planId).stream()
                .filter(scenario -> scenario.scenarioId().equals(scenarioId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Plan scenario not found"));
        Comparison comparison = ReplayComparisons.compare(item.baselineOutcome(), request.outcome());
        Instant observedAt = request.observedAt() == null ? Instant.now() : request.observedAt();
        String notes = trimToNull(request.notes());
        int updated = replayRepository.updateCandidate(planId, scenarioId, request.outcome(),
                comparison, observedAt, notes);
        if (updated == 0) {
            throw new ResourceNotFoundException("Plan scenario not found");
        }
        replayRepository.markRecorded(planId, Instant.now());
        return new ReplayDtos.PlanScenario(
                item.scenarioId(),
                item.scenarioName(),
                item.baselineOutcome(),
                request.outcome(),
                comparison,
                "RECORDED",
                item.baselineCapturedAt(),
                observedAt,
                notes != null ? notes : item.notes()
        );
    }

    public ReplayDtos.ChangeReplayReport report(UUID userId, UUID projectId, UUID planId) {
        requireReadyProject(userId, projectId);
        ReplayDtos.PlanResponse plan = requirePlan(projectId, planId);
        List<ReplayDtos.PlanScenario> scenarios = replayRepository.listPlanScenarios(planId);
        int unchanged = 0;
        int changed = 0;
        int newFailures = 0;
        int fixed = 0;
        int unknown = 0;
        List<ReplayDtos.Finding> findings = new ArrayList<>();
        for (ReplayDtos.PlanScenario scenario : scenarios) {
            switch (scenario.comparison()) {
                case UNCHANGED -> unchanged++;
                case CHANGED -> {
                    changed++;
                    findings.add(finding("CHANGED_BEHAVIOUR", "MEDIUM",
                            "Behaviour changed: " + scenario.scenarioName(),
                            "Baseline " + scenario.baselineOutcome() + ", candidate "
                                    + scenario.candidateOutcome() + ".", scenario.scenarioId()));
                }
                case NEW_FAILURE -> {
                    newFailures++;
                    findings.add(finding("NEW_FAILURE", "HIGH",
                            "New failure: " + scenario.scenarioName(),
                            "Baseline passed but the candidate evidence reports "
                                    + scenario.candidateOutcome() + ".", scenario.scenarioId()));
                }
                case FIXED -> {
                    fixed++;
                    findings.add(finding("FIXED", "INFO",
                            "Failure no longer observed: " + scenario.scenarioName(),
                            "Baseline " + scenario.baselineOutcome() + ", candidate "
                                    + scenario.candidateOutcome() + ".", scenario.scenarioId()));
                }
                default -> {
                    unknown++;
                    findings.add(finding("AWAITING_EVIDENCE", "LOW",
                            "No candidate evidence: " + scenario.scenarioName(),
                            "Record a candidate outcome before drawing a conclusion for this scenario.",
                            scenario.scenarioId()));
                }
            }
        }
        boolean executionAvailable = executionAvailability.isAvailable();
        List<String> limitations = new ArrayList<>();
        limitations.add(EVIDENCE_ONLY);
        if (executionAvailable) {
            limitations.add("Isolated execution is enabled. This report stays evidence-based; start a replay run "
                    + "and read its certificate for comparisons produced by real executions.");
        } else {
            limitations.add(NOT_EXECUTED);
            limitations.add("No isolated execution engine is available in this deployment; "
                    + "executionStatus is NOT_EVALUATED.");
        }
        if (unknown > 0) {
            limitations.add(unknown + " scenario(s) have no recorded candidate outcome.");
        }
        ReplayDtos.ReportSummary summary = new ReplayDtos.ReportSummary(
                scenarios.size(), unchanged, changed, newFailures, fixed, unknown);
        return new ReplayDtos.ChangeReplayReport(
                plan.id(),
                plan.status(),
                executionAvailable,
                executionAvailable ? "AVAILABLE" : "NOT_EVALUATED",
                plan.baseline(),
                plan.candidate(),
                summary,
                scenarios,
                findings,
                limitations
        );
    }

    private ReplayDtos.PlanResponse requirePlan(UUID projectId, UUID planId) {
        return replayRepository.findPlan(projectId, planId)
                .orElseThrow(() -> new ResourceNotFoundException("Replay plan not found"));
    }

    private RepositoryProject requireReadyProject(UUID userId, UUID projectId) {
        RepositoryProject project = projectRepository.findByIdAndUserId(projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found"));
        if (project.getStatus() != RepositoryProject.Status.READY) {
            throw new RepositoryStateException("REPOSITORY_NOT_READY",
                    "Repository graph is not ready for replay planning");
        }
        return project;
    }

    private ReplayDtos.Finding finding(String kind, String severity, String title,
                                       String detail, UUID scenarioId) {
        return new ReplayDtos.Finding(kind, severity, title, detail, scenarioId);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
