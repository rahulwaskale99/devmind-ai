package com.devmind.ai.execution;

import com.devmind.ai.behaviour.BehaviourValidationException;
import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.behaviour.ScenarioType;
import com.devmind.ai.common.ResourceNotFoundException;
import com.devmind.ai.replay.Comparison;
import com.devmind.ai.replay.ReplayDtos;
import com.devmind.ai.replay.ReplayJdbcRepository;
import com.devmind.ai.replay.ReplaySourceJdbcRepository;
import com.devmind.ai.repository.RepositoryProject;
import com.devmind.ai.repository.RepositoryProjectRepository;
import com.devmind.ai.repository.RepositoryStateException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ExecutionService {
    private final RepositoryProjectRepository projectRepository;
    private final ReplayJdbcRepository replayRepository;
    private final ReplaySourceJdbcRepository sourceRepository;
    private final ExecutionJdbcRepository executionRepository;
    private final ExecutionPlanRepository planRepository;
    private final ExecutionAvailability availability;
    private final ExecutionDispatcher dispatcher;
    private final ExecutionProperties properties;

    public ExecutionService(RepositoryProjectRepository projectRepository,
                            ReplayJdbcRepository replayRepository,
                            ReplaySourceJdbcRepository sourceRepository,
                            ExecutionJdbcRepository executionRepository,
                            ExecutionPlanRepository planRepository,
                            ExecutionAvailability availability,
                            ExecutionDispatcher dispatcher,
                            ExecutionProperties properties) {
        this.projectRepository = projectRepository;
        this.replayRepository = replayRepository;
        this.sourceRepository = sourceRepository;
        this.executionRepository = executionRepository;
        this.planRepository = planRepository;
        this.availability = availability;
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    public ExecutionDtos.RunSummary start(UUID userId, UUID projectId, UUID planId,
                                          ExecutionDtos.StartRun request) {
        requireReadyProject(userId, projectId);
        ReplayDtos.PlanResponse plan = requirePlan(projectId, planId);
        if (!availability.isAvailable()) {
            throw new RepositoryStateException("EXECUTION_DISABLED",
                    "Isolated execution is not enabled or the container runtime is unreachable");
        }
        requireSource(plan.baseline());
        requireSource(plan.candidate());
        if (executionRepository.hasActiveRun(planId)) {
            throw new RepositoryStateException("EXECUTION_RUN_CONFLICT",
                    "A run is already queued or running for this replay plan");
        }
        List<String> exclusions = normalizeExclusions(request.jsonFieldExclusions());
        UUID runId = UUID.randomUUID();
        executionRepository.insertRun(runId, projectId, planId, userId, request.profile(),
                environment(request.profile(), exclusions), String.join(",", exclusions), Instant.now());
        dispatcher.dispatch(runId);
        return executionRepository.findRun(projectId, planId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Execution run not found"));
    }

    public List<ExecutionDtos.RunSummary> list(UUID userId, UUID projectId, UUID planId) {
        requireReadyProject(userId, projectId);
        requirePlan(projectId, planId);
        return executionRepository.listRuns(planId);
    }

    public ExecutionDtos.RunDetail detail(UUID userId, UUID projectId, UUID planId, UUID runId) {
        requireReadyProject(userId, projectId);
        ExecutionDtos.RunSummary run = requireRun(projectId, planId, runId);
        return new ExecutionDtos.RunDetail(run,
                executionRepository.steps(runId),
                executionRepository.scenarioResults(runId),
                executionRepository.invariantResults(runId));
    }

    public ExecutionDtos.Certificate certificate(UUID userId, UUID projectId, UUID planId, UUID runId) {
        requireReadyProject(userId, projectId);
        ReplayDtos.PlanResponse plan = requirePlan(projectId, planId);
        ExecutionDtos.RunSummary run = requireRun(projectId, planId, runId);
        ExecutionPlanRepository.PlanExecution execution = planRepository.load(planId);
        List<ExecutionDtos.StepView> steps = executionRepository.steps(runId);
        List<ExecutionDtos.ScenarioResultView> results = executionRepository.scenarioResults(runId);
        List<ExecutionDtos.InvariantResultView> invariants = executionRepository.invariantResults(runId);

        Map<UUID, String> scenarioNames = new HashMap<>();
        execution.scenarios().forEach(scenario -> scenarioNames.put(scenario.id(), scenario.name()));

        List<ExecutionDtos.ScenarioResultView> candidateResults = results.stream()
                .filter(result -> result.side() == ExecutionSide.CANDIDATE)
                .toList();
        Map<UUID, ExecutionDtos.ScenarioResultView> candidateByScenario = new HashMap<>();
        candidateResults.forEach(result -> candidateByScenario.put(result.scenarioId(), result));
        Set<UUID> verifiedScenarioIds = new LinkedHashSet<>();
        candidateResults.stream()
                .filter(result -> result.outcome() == Outcome.PASSED || result.outcome() == Outcome.FAILED
                        || result.outcome() == Outcome.ERROR)
                .forEach(result -> verifiedScenarioIds.add(result.scenarioId()));

        List<String> executedScenarios = new ArrayList<>();
        List<String> behaviourDifferences = new ArrayList<>();
        List<String> newFailures = new ArrayList<>();
        List<String> fixes = new ArrayList<>();
        for (ExecutionDtos.ScenarioResultView result : candidateResults) {
            if (result.outcome() == Outcome.PASSED || result.outcome() == Outcome.FAILED
                    || result.outcome() == Outcome.ERROR) {
                executedScenarios.add(result.scenarioName() + " (" + result.outcome() + ")");
            }
            if (result.comparison() == Comparison.CHANGED) {
                behaviourDifferences.add(result.scenarioName() + ": "
                        + (result.detail() == null ? "behaviour differs between baseline and candidate" : result.detail()));
            } else if (result.comparison() == Comparison.NEW_FAILURE) {
                newFailures.add(result.scenarioName());
            } else if (result.comparison() == Comparison.FIXED) {
                fixes.add(result.scenarioName());
            }
        }

        List<String> unverifiedScenarios = new ArrayList<>();
        for (ExecutionPlanRepository.PlannedScenario scenario : execution.scenarios()) {
            if (verifiedScenarioIds.contains(scenario.id())) {
                continue;
            }
            ExecutionDtos.ScenarioResultView skipped = candidateByScenario.get(scenario.id());
            String reason = skipped != null && skipped.outcome() == Outcome.SKIPPED
                    ? (skipped.errorCode() == null ? "not executed" : skipped.errorCode() + ": " + skipped.detail())
                    : unverifiedReason(scenario, run);
            unverifiedScenarios.add(scenario.name() + ": " + reason);
        }

        List<ExecutionDtos.TestResult> testResults = steps.stream()
                .filter(step -> step.phase() == ExecutionPhase.TEST)
                .map(step -> new ExecutionDtos.TestResult(step.side(), step.status(), step.detail()))
                .toList();

        List<ExecutionDtos.InvariantCertificate> invariantCertificates = invariants.stream()
                .map(invariant -> new ExecutionDtos.InvariantCertificate(
                        invariant.side(),
                        scenarioNames.getOrDefault(invariant.scenarioId(), "unknown scenario"),
                        invariant.invariantName(),
                        invariant.status(),
                        invariant.detail()))
                .toList();

        List<String> executionErrors = steps.stream()
                .filter(step -> step.status() == StepStatus.FAILED || step.status() == StepStatus.TIMED_OUT)
                .filter(step -> step.phase() != ExecutionPhase.TEST || step.status() == StepStatus.TIMED_OUT)
                .map(step -> step.side() + " " + step.phase() + " " + step.status() + ": "
                        + (step.detail() == null ? "no detail" : step.detail()))
                .toList();

        List<String> limitations = limitations(run, unverifiedScenarios.size(),
                candidateResults.size(), invariants.size());

        return new ExecutionDtos.Certificate(
                run.id(),
                run.planId(),
                run.status(),
                run.evaluationStatus(),
                Instant.now(),
                versionRef(plan.baseline()),
                versionRef(plan.candidate()),
                sourceRef(plan.baseline().id()),
                sourceRef(plan.candidate().id()),
                run.environment(),
                results,
                testResults,
                executedScenarios,
                unverifiedScenarios,
                behaviourDifferences,
                newFailures,
                fixes,
                invariantCertificates,
                executionErrors,
                limitations
        );
    }

    private String unverifiedReason(ExecutionPlanRepository.PlannedScenario scenario,
                                    ExecutionDtos.RunSummary run) {
        if (run.status() == RunStatus.QUEUED || run.status() == RunStatus.RUNNING) {
            return "run still in progress";
        }
        boolean hasTests = !scenario.tests().isEmpty();
        boolean hasHttp = scenario.httpExecutable();
        if (!hasTests && !hasHttp) {
            return scenario.type() == ScenarioType.EVENT
                    ? "event scenarios have no automated executor; record evidence manually"
                    : "no linked test method or API exchange to execute";
        }
        return "not executed in this run; review the execution steps for build, serve or selection failures";
    }

    private List<String> limitations(ExecutionDtos.RunSummary run, int unverified, int resultCount,
                                     int invariantCount) {
        List<String> limitations = new ArrayList<>();
        limitations.add("Only scenarios actually executed in this run are compared; missing outcomes stay UNKNOWN.");
        if (run.environment() != null
                && ExecutionProperties.POLICY_VERSION.equals(run.environment().policyVersion())) {
            limitations.add("The recorded policy restricts build and test containers to no network access "
                    + "and a preloaded Maven cache; replay requests are confined to a per-run internal network.");
            limitations.add("Under that policy, the read-only source tree, trusted Maven cache and staged "
                    + "request bodies, plus temporary writable work and cache directories, are the only "
                    + "host mounts exposed to executed code; container and workspace cleanup failures fail "
                    + "the run and appear in its error details.");
        } else {
            limitations.add("This run predates immutable environment snapshots. Its original network, offline "
                    + "build, cache and host-path policy cannot be verified from the stored run metadata; "
                    + "current execution policy has not been applied retroactively.");
        }
        if (unverified > 0) {
            limitations.add(unverified + " scenario(s) remain unverified in this run.");
        }
        if (resultCount == 0) {
            limitations.add("No scenario result was produced; the certificate contains execution steps only.");
        }
        if (invariantCount > 0) {
            limitations.add("Business invariants are declarative statements and are not machine-evaluated; "
                    + "their results stay UNVERIFIED.");
        }
        if (run.errorCode() != null) {
            limitations.add("Run completed with " + run.errorCode() + ": " + run.errorMessage());
        }
        return limitations;
    }

    private ExecutionDtos.VersionRef versionRef(ReplayDtos.VersionResponse version) {
        return new ExecutionDtos.VersionRef(version.id(), version.role(), version.name(), version.commitRef());
    }

    private ExecutionDtos.SourceRef sourceRef(UUID versionId) {
        return sourceRepository.findMetadata(versionId)
                .map(source -> new ExecutionDtos.SourceRef(
                        source.originalFilename(), source.sizeBytes(), source.sha256()))
                .orElse(null);
    }

    private void requireSource(ReplayDtos.VersionResponse version) {
        if (sourceRepository.findMetadata(version.id()).isEmpty()) {
            throw new BehaviourValidationException("SOURCE_UNAVAILABLE",
                    "Version '" + version.name() + "' has no source snapshot; attach a ZIP before executing");
        }
    }

    private ExecutionDtos.ExecutionEnvironment environment(ExecutionProfile profile, List<String> exclusions) {
        return new ExecutionDtos.ExecutionEnvironment(
                profile.name(),
                properties.buildImage(),
                ExecutionProperties.NETWORK_MODE,
                properties.containerUser(),
                properties.cpus(),
                properties.memory(),
                properties.pidsLimit(),
                true,
                exclusions,
                true,
                true,
                ExecutionProperties.POLICY_VERSION);
    }

    private List<String> normalizeExclusions(List<String> exclusions) {
        if (exclusions == null) {
            return List.of();
        }
        return exclusions.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }

    private ExecutionDtos.RunSummary requireRun(UUID projectId, UUID planId, UUID runId) {
        return executionRepository.findRun(projectId, planId, runId)
                .orElseThrow(() -> new ResourceNotFoundException("Execution run not found"));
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
                    "Repository graph is not ready for execution");
        }
        return project;
    }
}
