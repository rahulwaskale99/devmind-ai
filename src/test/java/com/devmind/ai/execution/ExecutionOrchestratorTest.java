package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.behaviour.ScenarioType;
import com.devmind.ai.config.RepositoryProperties;
import com.devmind.ai.replay.Comparison;
import com.devmind.ai.replay.ReplayJdbcRepository;
import com.devmind.ai.replay.ReplaySourceJdbcRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionOrchestratorTest {
    private final ExecutionJdbcRepository executions = mock(ExecutionJdbcRepository.class);
    private final ExecutionPlanRepository plans = mock(ExecutionPlanRepository.class);
    private final ReplaySourceJdbcRepository sources = mock(ReplaySourceJdbcRepository.class);
    private final ReplayJdbcRepository replay = mock(ReplayJdbcRepository.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ExecutionSandbox> provider = mock(ObjectProvider.class);

    private final UUID planId = UUID.randomUUID();
    private final UUID baselineVersion = UUID.randomUUID();
    private final UUID candidateVersion = UUID.randomUUID();
    private final UUID scenarioId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    private FakeSandbox sandbox;
    private ExecutionOrchestrator orchestrator;

    @BeforeEach
    void setUp(@TempDir Path base) throws IOException {
        sandbox = new FakeSandbox();
        Path trustedCache = Files.createDirectory(base.resolve("trusted-m2"));
        ExecutionProperties properties = new ExecutionProperties(true, "docker",
                "maven:3.9-eclipse-temurin-21", trustedCache.toString(), "curlimages/curl:8.10.1", "1000:1000",
                "1.0", "768m", 256, 128, Duration.ofMinutes(10), Duration.ofMinutes(2),
                Duration.ofSeconds(90), Duration.ofMinutes(5), 20000);
        ExecutionWorkspaceFactory factory = new ExecutionWorkspaceFactory(
                new RepositoryProperties(26214400, 52428800, 1048576, 5000, 2000, 1024, 5, 8), base);
        orchestrator = new ExecutionOrchestrator(executions, plans, sources, replay,
                factory, provider, properties);

        when(provider.getIfAvailable()).thenReturn(sandbox);
        when(executions.findRunById(runId)).thenReturn(Optional.of(run(ExecutionProfile.FULL, List.of())));
        when(plans.load(planId)).thenReturn(plan());
        when(sources.findContent(baselineVersion)).thenReturn(Optional.of(source()));
        when(sources.findContent(candidateVersion)).thenReturn(Optional.of(source()));
    }

    @Test
    void executesBothSidesIndependentlyAndRecordsComparisonsAndCleanup() {
        orchestrator.executeRun(runId);

        verify(executions).markRunning(eq(runId), any());
        verify(executions).upsertScenarioResult(eq(runId), eq(scenarioId), eq(ExecutionSide.BASELINE),
                eq(Outcome.PASSED), eq(Comparison.UNCHANGED), eq(200), any(), any(), any(), any(), any());
        verify(executions).upsertScenarioResult(eq(runId), eq(scenarioId), eq(ExecutionSide.CANDIDATE),
                eq(Outcome.PASSED), eq(Comparison.UNCHANGED), eq(200), any(), any(), any(), any(), any());
        verify(executions).insertInvariantResult(eq(runId), eq(scenarioId), any(), eq(ExecutionSide.CANDIDATE),
                eq("UNVERIFIED"), any(), any());
        verify(replay).updateExecutedCandidate(eq(planId), eq(scenarioId), eq(Outcome.PASSED),
                eq(Comparison.UNCHANGED), any());
        verify(replay).markRecorded(eq(planId), any());
        verify(executions).markFinished(eq(runId), eq(RunStatus.COMPLETED), eq(EvaluationStatus.EXECUTED),
                eq(null), eq(null), any());

        assertThat(sandbox.phases).contains(
                "b/build", "b/app", "b/curl", "c/build", "c/app", "c/curl");
        assertThat(sandbox.removedContainers).hasSize(2);
        assertThat(sandbox.removedNetworks).hasSize(1);
        assertThat(sandbox.cleanedRunIds).containsExactly(runId.toString(), runId.toString(), runId.toString());
    }

    @Test
    void buildsAndTestsHaveNoNetworkAndUseIsolatedCaches() {
        when(plans.load(planId)).thenReturn(plan(List.of(
                new ExecutionPlanRepository.TestSelector(UUID.randomUUID(), "works",
                        "com.example.AppTest#works"))));

        orchestrator.executeRun(runId);

        List<SandboxTask> builds = sandbox.tasks.stream()
                .filter(task -> task.name().endsWith("-build"))
                .toList();
        assertThat(builds).hasSize(2);
        assertThat(builds).extracting(SandboxTask::network).containsOnly("none");
        assertThat(builds).allSatisfy(task -> assertThat(task.mounts())
                .filteredOn(mount -> mount.containerPath().equals(ExecutionScripts.MAVEN_CACHE_DIR))
                .singleElement()
                .satisfies(mount -> assertThat(mount.readOnly()).isTrue()));
        assertThat(builds).extracting(task -> task.mounts().stream()
                .filter(mount -> mount.containerPath().equals(ExecutionScripts.MAVEN_REPO_DIR))
                .findFirst().orElseThrow().hostPath())
                .doesNotHaveDuplicates();
        assertThat(sandbox.tasks.stream().filter(task -> task.name().endsWith("-test")))
                .extracting(SandboxTask::network)
                .containsExactly("none", "none");
    }

    @Test
    void responseBodyDifferenceIsReportedAsChangedBehaviour() {
        sandbox.candidateBody = "{\"total\":99}";

        orchestrator.executeRun(runId);

        verify(replay).updateExecutedCandidate(eq(planId), eq(scenarioId), eq(Outcome.PASSED),
                eq(Comparison.CHANGED), any());
        verify(executions).markFinished(eq(runId), eq(RunStatus.COMPLETED), eq(EvaluationStatus.EXECUTED),
                eq(null), eq(null), any());
    }

    @Test
    void excludedFieldsDoNotCountAsBehaviourChange() {
        when(executions.findRunById(runId)).thenReturn(Optional.of(run(ExecutionProfile.FULL,
                List.of("total"))));
        sandbox.candidateBody = "{\"total\":99}";

        orchestrator.executeRun(runId);

        verify(replay).updateExecutedCandidate(eq(planId), eq(scenarioId), eq(Outcome.PASSED),
                eq(Comparison.UNCHANGED), any());
    }

    @Test
    void baselineBuildFailureAbortsComparisonAndIsReportedNotEvaluated() {
        sandbox.failBaselineBuild = true;

        orchestrator.executeRun(runId);

        verify(executions).markFinished(eq(runId), eq(RunStatus.FAILED), eq(EvaluationStatus.NOT_EVALUATED),
                eq("BUILD_FAILED"), any(), any());
        verify(replay, never()).updateExecutedCandidate(any(), any(), any(), any(), any());
        assertThat(sandbox.phases).contains("b/build", "c/build");
    }

    @Test
    void candidateBuildFailureLeavesRunPartiallyEvaluated() {
        sandbox.failCandidateBuild = true;

        orchestrator.executeRun(runId);

        verify(executions).markFinished(eq(runId), eq(RunStatus.COMPLETED), eq(EvaluationStatus.PARTIAL),
                eq("BUILD_FAILED"), any(), any());
        verify(replay, never()).updateExecutedCandidate(any(), any(), any(), any(), any());
    }

    @Test
    void serveFailureMarksScenariosSkippedWithServeErrorAndPartialEvaluation() {
        sandbox.failServe = true;

        orchestrator.executeRun(runId);

        verify(executions).upsertScenarioResult(eq(runId), eq(scenarioId), eq(ExecutionSide.CANDIDATE),
                eq(Outcome.SKIPPED), eq(Comparison.UNKNOWN), eq(null), any(), any(), any(),
                eq("SERVE_FAILED"), any());
        verify(executions).markFinished(eq(runId), eq(RunStatus.COMPLETED), eq(EvaluationStatus.PARTIAL),
                eq(null), eq(null), any());
    }

    @Test
    void containerCleanupFailureIsRecordedAndFailsTheRun() {
        sandbox.failContainerRemoval = true;

        orchestrator.executeRun(runId);

        verify(executions).insertStep(eq(runId), eq(ExecutionSide.BASELINE), eq(baselineVersion),
                eq(ExecutionPhase.CLEANUP), eq(StepStatus.FAILED), eq(null), any(),
                eq("Application container removal failed: remove failed"), eq(null), any());
        verify(executions).markFinished(eq(runId), eq(RunStatus.FAILED), eq(EvaluationStatus.PARTIAL),
                eq("CLEANUP_FAILED"), any(), any());
        assertThat(sandbox.cleanedRunIds).containsExactly(runId.toString(), runId.toString());
        assertThat(sandbox.removedNetworks).hasSize(1);
    }

    @Test
    void untrackedStartTimeoutCannotProduceSuccessfulSideCleanup() {
        sandbox.failCandidateStart = true;
        sandbox.failCandidateSideSweep = true;

        orchestrator.executeRun(runId);

        verify(executions).insertStep(eq(runId), eq(ExecutionSide.CANDIDATE), eq(candidateVersion),
                eq(ExecutionPhase.SERVE), eq(StepStatus.FAILED), eq(null), any(),
                eq("Application container failed to start: timed out starting sandbox container"),
                eq(null), any());
        verify(executions).insertStep(eq(runId), eq(ExecutionSide.CANDIDATE), eq(candidateVersion),
                eq(ExecutionPhase.CLEANUP), eq(StepStatus.FAILED), eq(null), any(),
                eq("Run container cleanup failed: sweep failed"), eq(null), any());
        verify(executions, never()).insertStep(eq(runId), eq(ExecutionSide.CANDIDATE), eq(candidateVersion),
                eq(ExecutionPhase.CLEANUP), eq(StepStatus.PASSED), eq(null), any(), any(), eq(null), any());
        verify(executions).markFinished(eq(runId), eq(RunStatus.FAILED), eq(EvaluationStatus.PARTIAL),
                eq("CLEANUP_FAILED"), any(), any());
        assertThat(sandbox.removedContainers).hasSize(1);
        assertThat(sandbox.cleanedRunIds).hasSize(3);
        assertThat(sandbox.removedNetworks).hasSize(1);
    }

    @Test
    void readinessFailureStillRemovesTheStartedContainer() {
        sandbox.failReadiness = true;

        orchestrator.executeRun(runId);

        assertThat(sandbox.removedContainers).hasSize(2);
        verify(executions).markFinished(eq(runId), eq(RunStatus.COMPLETED), eq(EvaluationStatus.PARTIAL),
                eq(null), eq(null), any());
    }

    @Test
    void runCleanupFailureFailsTheRunAndRetriesTheSweep() {
        sandbox.failRunCleanup = true;

        orchestrator.executeRun(runId);

        verify(executions).markFinished(eq(runId), eq(RunStatus.FAILED), eq(EvaluationStatus.EXECUTED),
                eq("CLEANUP_FAILED"), any(), any());
        assertThat(sandbox.cleanedRunIds).hasSize(4);
        assertThat(sandbox.removedNetworks).hasSize(1);
    }

    @Test
    void requestTimeoutMarksRunTimedOut() {
        sandbox.timeoutRequests = true;

        orchestrator.executeRun(runId);

        verify(executions).markFinished(eq(runId), eq(RunStatus.TIMED_OUT), eq(EvaluationStatus.PARTIAL),
                eq(null), eq(null), any());
    }

    private ExecutionDtos.RunSummary run(ExecutionProfile profile, List<String> exclusions) {
        return new ExecutionDtos.RunSummary(runId, planId, RunStatus.QUEUED, EvaluationStatus.NOT_EVALUATED,
                profile, null, null, null, exclusions, null, null, Instant.now());
    }

    private ExecutionPlanRepository.PlanExecution plan() {
        return plan(List.of());
    }

    private ExecutionPlanRepository.PlanExecution plan(List<ExecutionPlanRepository.TestSelector> tests) {
        ExecutionPlanRepository.PlannedScenario scenario = new ExecutionPlanRepository.PlannedScenario(
                scenarioId, "Checkout total", ScenarioType.API_REQUEST, "GET", "/inventory", null,
                tests,
                List.of(new ExecutionPlanRepository.InvariantRef(scenarioId, UUID.randomUUID(),
                        "Total is never negative", "Total must be >= 0")));
        return new ExecutionPlanRepository.PlanExecution(planId, UUID.randomUUID(), baselineVersion,
                candidateVersion, List.of(scenario));
    }

    private ReplaySourceJdbcRepository.StoredSource source() {
        return new ReplaySourceJdbcRepository.StoredSource(baselineVersion, "source.zip", 128,
                "0123456789abcdef0123456789abcdef", zip());
    }

    private byte[] zip() {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
                zip.putNextEntry(new ZipEntry("pom.xml"));
                zip.write("<project/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return buffer.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private final class FakeSandbox implements ExecutionSandbox {
        private final List<String> phases = new ArrayList<>();
        private final List<SandboxTask> tasks = new ArrayList<>();
        private final List<SandboxContainer> removedContainers = new ArrayList<>();
        private final List<SandboxNetwork> removedNetworks = new ArrayList<>();
        private final List<String> cleanedRunIds = new ArrayList<>();
        private final Map<String, SandboxResult> overrides = new LinkedHashMap<>();
        private boolean failBaselineBuild;
        private boolean failCandidateBuild;
        private boolean failServe;
        private boolean failReadiness;
        private boolean failContainerRemoval;
        private boolean failRunCleanup;
        private boolean failCandidateStart;
        private boolean failCandidateSideSweep;
        private int sideSweeps;
        private boolean timeoutRequests;
        private String candidateBody = "{\"total\":42}";

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public SandboxResult run(SandboxTask task) {
            tasks.add(task);
            String script = task.command().get(1);
            boolean baseline = task.name().contains("-b-");
            if (script.contains("-DskipTests package")) {
                phases.add(side(baseline) + "/build");
                boolean fail = baseline ? failBaselineBuild : failCandidateBuild;
                return fail
                        ? new SandboxResult(false, 1, "BUILD FAILURE", 10)
                        : new SandboxResult(false, 0, "BUILD SUCCESS", 10);
            }
            if (script.contains(" test -Dtest=")) {
                phases.add(side(baseline) + "/test");
                return new SandboxResult(false, 0, "TESTS PASSED", 10);
            }
            if (script.contains("curl ")) {
                phases.add(side(baseline) + "/curl");
                if (timeoutRequests) {
                    return new SandboxResult(true, -1, "curl: (28) operation timed out", 100);
                }
                String body = baseline ? "{\"total\":42}" : candidateBody;
                return new SandboxResult(false, 0,
                        body + "\nWASKEL_STATUS:200\nWASKEL_TIME:0.050\n", 50);
            }
            return overrides.getOrDefault(script, new SandboxResult(false, 0, "ok", 1));
        }

        @Override
        public SandboxContainer start(SandboxTask task) {
            tasks.add(task);
            boolean baseline = task.name().contains("-b-");
            phases.add(side(baseline) + "/app");
            if (failServe) {
                throw new SandboxException("container exited immediately");
            }
            if (!baseline && failCandidateStart) {
                throw new SandboxException("timed out starting sandbox container");
            }
            return new SandboxContainer(UUID.randomUUID().toString(), task.name());
        }

        @Override
        public boolean isRunning(SandboxContainer container) {
            return !failServe && !failReadiness;
        }

        @Override
        public String logs(SandboxContainer container, int tailLines) {
            return "fake container log";
        }

        @Override
        public void remove(SandboxContainer container) {
            if (failContainerRemoval) {
                throw new SandboxException("remove failed");
            }
            removedContainers.add(container);
        }

        @Override
        public SandboxNetwork createInternalNetwork(String name) {
            return new SandboxNetwork(name);
        }

        @Override
        public void removeNetwork(SandboxNetwork network) {
            removedNetworks.add(network);
        }

        @Override
        public void removeRunContainers(String runId) {
            cleanedRunIds.add(runId);
            sideSweeps++;
            if (failCandidateSideSweep && sideSweeps == 2) {
                throw new SandboxException("sweep failed");
            }
            if (failRunCleanup && sideSweeps > 2) {
                throw new SandboxException("run cleanup failed");
            }
        }

        private String side(boolean baseline) {
            return baseline ? "b" : "c";
        }
    }
}
