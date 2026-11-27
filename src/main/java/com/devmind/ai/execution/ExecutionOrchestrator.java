package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.replay.Comparison;
import com.devmind.ai.replay.ReplayJdbcRepository;
import com.devmind.ai.replay.ReplaySourceJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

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

/**
 * Runs a replay plan inside isolated containers: baseline and candidate are
 * built independently, selected tests are executed per scenario, and API
 * scenarios are replayed against a containerised instance on an internal
 * network. Every step and outcome is persisted; nothing is inferred.
 */
@Service
public class ExecutionOrchestrator {
    private static final Logger log = LoggerFactory.getLogger(ExecutionOrchestrator.class);
    private static final int MAX_BODY_CHARACTERS = 64_000;
    private static final int OUTPUT_TAIL = 1500;

    private final ExecutionJdbcRepository executionRepository;
    private final ExecutionPlanRepository planRepository;
    private final ReplaySourceJdbcRepository sourceRepository;
    private final ReplayJdbcRepository replayRepository;
    private final ExecutionWorkspaceFactory workspaceFactory;
    private final ObjectProvider<ExecutionSandbox> sandboxProvider;
    private final ExecutionProperties properties;

    public ExecutionOrchestrator(ExecutionJdbcRepository executionRepository,
                                 ExecutionPlanRepository planRepository,
                                 ReplaySourceJdbcRepository sourceRepository,
                                 ReplayJdbcRepository replayRepository,
                                 ExecutionWorkspaceFactory workspaceFactory,
                                 ObjectProvider<ExecutionSandbox> sandboxProvider,
                                 ExecutionProperties properties) {
        this.executionRepository = executionRepository;
        this.planRepository = planRepository;
        this.sourceRepository = sourceRepository;
        this.replayRepository = replayRepository;
        this.workspaceFactory = workspaceFactory;
        this.sandboxProvider = sandboxProvider;
        this.properties = properties;
    }

    public void executeRun(UUID runId) {
        ExecutionDtos.RunSummary run = executionRepository.findRunById(runId).orElse(null);
        if (run == null) {
            return;
        }
        ExecutionSandbox sandbox = sandboxProvider.getIfAvailable();
        if (sandbox == null) {
            executionRepository.markFinished(runId, RunStatus.FAILED, EvaluationStatus.NOT_EVALUATED,
                    "EXECUTION_DISABLED", "No isolated execution engine is configured in this deployment", Instant.now());
            return;
        }
        executionRepository.markRunning(runId, Instant.now());
        log.info("Execution run {} started for plan {} with profile {}", runId, run.planId(), run.profile());

        SandboxNetwork network = null;
        boolean containersCleaned = false;
        SideOutcome baseline = null;
        SideOutcome candidate = null;
        ExecutionPlanRepository.PlanExecution plan = null;
        try {
            plan = planRepository.load(run.planId());
            if (plan.scenarios().isEmpty()) {
                throw new RunFailure("NO_SCENARIOS", "The replay plan has no scenarios to execute");
            }
            ReplaySourceJdbcRepository.StoredSource baselineSource = sourceRepository
                    .findContent(plan.baselineVersionId())
                    .orElseThrow(() -> new RunFailure("SOURCE_UNAVAILABLE",
                            "Baseline version has no stored source snapshot"));
            ReplaySourceJdbcRepository.StoredSource candidateSource = sourceRepository
                    .findContent(plan.candidateVersionId())
                    .orElseThrow(() -> new RunFailure("SOURCE_UNAVAILABLE",
                            "Candidate version has no stored source snapshot"));
            network = sandbox.createInternalNetwork(SandboxNetwork.internal(runId).name());
            baseline = executeSide(run, sandbox, network, plan, ExecutionSide.BASELINE,
                    plan.baselineVersionId(), baselineSource);
            candidate = executeSide(run, sandbox, network, plan, ExecutionSide.CANDIDATE,
                    plan.candidateVersionId(), candidateSource);
            persistComparisons(run, plan, baseline, candidate);
            try {
                sandbox.removeRunContainers(runId.toString());
                containersCleaned = true;
                if (network != null) {
                    sandbox.removeNetwork(network);
                    network = null;
                }
            } catch (RuntimeException ex) {
                throw new RunCleanupException(ex);
            }
            RunStatus status = runStatus(baseline, candidate);
            EvaluationStatus evaluation = evaluationStatus(run.profile(), plan, baseline, candidate);
            String errorCode = runErrorCode(baseline, candidate);
            executionRepository.markFinished(runId, status, evaluation, errorCode,
                    errorCode == null ? null : errorMessage(baseline, candidate), Instant.now());
            log.info("Execution run {} finished with status {} ({})", runId, status, evaluation);
        } catch (RunCleanupException ex) {
            log.error("Execution run {} failed final cleanup: {}", runId, ex.getMessage());
            executionRepository.markFinished(runId, RunStatus.FAILED,
                    failureEvaluation(run.profile(), plan, baseline, candidate),
                    "CLEANUP_FAILED", ex.getMessage(), Instant.now());
        } catch (SideCleanupException ex) {
            if (ex.outcome.side() == ExecutionSide.BASELINE) {
                baseline = ex.outcome;
            } else {
                candidate = ex.outcome;
            }
            log.error("Execution run {} failed cleanup: {}", runId, ex.getMessage());
            executionRepository.markFinished(runId, RunStatus.FAILED,
                    failureEvaluation(run.profile(), plan, baseline, candidate),
                    "CLEANUP_FAILED", ex.getMessage(), Instant.now());
        } catch (RunFailure ex) {
            log.warn("Execution run {} aborted: {} - {}", runId, ex.code, ex.getMessage());
            executionRepository.markFinished(runId, RunStatus.FAILED, EvaluationStatus.NOT_EVALUATED,
                    ex.code, ex.getMessage(), Instant.now());
        } catch (RuntimeException ex) {
            log.error("Execution run {} failed unexpectedly", runId, ex);
            executionRepository.markFinished(runId, RunStatus.FAILED,
                    failureEvaluation(run.profile(), plan, baseline, candidate),
                    "EXECUTION_FAILED", "Unexpected execution failure: " + ex.getMessage(), Instant.now());
        } finally {
            if (!containersCleaned) {
                try {
                    sandbox.removeRunContainers(runId.toString());
                } catch (RuntimeException ex) {
                    log.warn("Could not remove containers for run {}: {}", runId, ex.getMessage());
                }
            }
            if (network != null) {
                try {
                    sandbox.removeNetwork(network);
                } catch (RuntimeException ex) {
                    log.warn("Could not remove network for run {}: {}", runId, ex.getMessage());
                }
            }
        }
    }

    private SideOutcome executeSide(ExecutionDtos.RunSummary run, ExecutionSandbox sandbox,
                                    SandboxNetwork network, ExecutionPlanRepository.PlanExecution plan,
                                    ExecutionSide side, UUID versionId,
                                    ReplaySourceJdbcRepository.StoredSource source) {
        Map<UUID, Attempt> attempts = new LinkedHashMap<>();
        Instant sideStart = Instant.now();
        ExecutionWorkspace workspace;
        try {
            workspace = workspaceFactory.prepare(run.id(), versionId, source.content());
        } catch (RuntimeException ex) {
            step(run, side, versionId, ExecutionPhase.PREPARE, StepStatus.FAILED, null,
                    elapsed(sideStart), ex.getMessage(), null);
            return new SideOutcome(side, false, false, attempts, "WORKSPACE_FAILED", ex.getMessage());
        }
        List<SandboxContainer> sideContainers = new ArrayList<>();
        boolean built = false;
        boolean timedOut = false;
        String failureCode = null;
        String failureDetail = null;
        try {
            step(run, side, versionId, ExecutionPhase.PREPARE, StepStatus.PASSED, null,
                    elapsed(sideStart), "Snapshot " + shortSha(source.sha256())
                            + " extracted into an isolated workspace", null);

            Instant buildStart = Instant.now();
            SandboxResult build = sandbox.run(task(run, side, "build", properties.buildImage(),
                    "none", buildMounts(workspace), ExecutionScripts.build(firstSelector(plan)),
                    properties.buildTimeout()));
            StepStatus buildStatus = stepStatus(build);
            step(run, side, versionId, ExecutionPhase.BUILD, buildStatus, build.exitCode(),
                    elapsed(buildStart), "mvn -o -DskipTests package", build.output());
            if (buildStatus != StepStatus.PASSED) {
                timedOut = buildStatus == StepStatus.TIMED_OUT;
                failureCode = timedOut ? "BUILD_TIMED_OUT" : "BUILD_FAILED";
                failureDetail = "Build " + (timedOut ? "timed out" : "failed")
                        + " with exit code " + build.exitCode();
            } else {
                built = true;
                if (run.profile().runsTests()) {
                    timedOut |= runTests(run, sandbox, side, versionId, plan, workspace, attempts);
                }
                if (run.profile().replaysRequests()) {
                    serveAndReplay(run, sandbox, network, plan, side, versionId, workspace, attempts,
                            sideContainers);
                }
            }
        } finally {
            Instant cleanupStart = Instant.now();
            String cleanupFailure = null;
            for (SandboxContainer container : sideContainers) {
                try {
                    sandbox.remove(container);
                } catch (RuntimeException ex) {
                    cleanupFailure = appendCleanupFailure(cleanupFailure,
                            "Application container removal failed: " + tail(ex.getMessage()));
                }
            }
            try {
                workspace.close();
            } catch (RuntimeException ex) {
                cleanupFailure = appendCleanupFailure(cleanupFailure,
                        "Workspace cleanup failed: " + tail(ex.getMessage()));
            }
            try {
                sandbox.removeRunContainers(run.id().toString());
            } catch (RuntimeException ex) {
                cleanupFailure = appendCleanupFailure(cleanupFailure,
                        "Run container cleanup failed: " + tail(ex.getMessage()));
            }
            if (cleanupFailure == null) {
                step(run, side, versionId, ExecutionPhase.CLEANUP, StepStatus.PASSED, null,
                        elapsed(cleanupStart), "No run containers remain; workspace deleted", null);
            } else {
                step(run, side, versionId, ExecutionPhase.CLEANUP, StepStatus.FAILED, null,
                        elapsed(cleanupStart), cleanupFailure, null);
                throw new SideCleanupException(new SideOutcome(side, built, timedOut, attempts,
                        failureCode, failureDetail), cleanupFailure);
            }
        }
        return new SideOutcome(side, built, timedOut, attempts, failureCode, failureDetail);
    }

    private String appendCleanupFailure(String existing, String failure) {
        return existing == null ? failure : existing + "; " + failure;
    }

    private String firstSelector(ExecutionPlanRepository.PlanExecution plan) {
        return plan.scenarios().stream()
                .flatMap(scenario -> scenario.tests().stream())
                .map(ExecutionPlanRepository.TestSelector::qualifiedName)
                .map(TestSelectors::toSurefire)
                .flatMap(Optional::stream)
                .findFirst()
                .orElse(null);
    }

    private boolean runTests(ExecutionDtos.RunSummary run, ExecutionSandbox sandbox, ExecutionSide side,
                             UUID versionId, ExecutionPlanRepository.PlanExecution plan,
                             ExecutionWorkspace workspace, Map<UUID, Attempt> attempts) {
        boolean timedOut = false;
        List<SandboxMount> mounts = List.of(
                new SandboxMount(workspace.workDir(), ExecutionScripts.WORK_DIR, false),
                new SandboxMount(workspace.dependencyCache(), ExecutionScripts.MAVEN_REPO_DIR, false));
        for (ExecutionPlanRepository.PlannedScenario scenario : plan.scenarios()) {
            for (ExecutionPlanRepository.TestSelector selector : scenario.tests()) {
                Optional<String> surefire = TestSelectors.toSurefire(selector.qualifiedName());
                if (surefire.isEmpty()) {
                    step(run, side, versionId, ExecutionPhase.TEST, StepStatus.SKIPPED, null, null,
                            "Linked test cannot be reduced to a safe Surefire selector: " + selector.nodeName(),
                            null);
                    continue;
                }
                Instant start = Instant.now();
                SandboxResult result = sandbox.run(task(run, side, "test", properties.buildImage(),
                        "none", mounts, ExecutionScripts.test(surefire.get()), properties.testTimeout()));
                StepStatus status = stepStatus(result);
                timedOut |= status == StepStatus.TIMED_OUT;
                step(run, side, versionId, ExecutionPhase.TEST, status, result.exitCode(),
                        elapsed(start), "mvn test -Dtest=" + surefire.get() + " (" + scenario.name() + ")",
                        result.output());
                Attempt attempt = switch (status) {
                    case PASSED -> Attempt.passed(elapsed(start), "Test " + surefire.get() + " passed");
                    case FAILED -> Attempt.failed(elapsed(start), "Test " + surefire.get()
                            + " failed with exit code " + result.exitCode());
                    case TIMED_OUT -> Attempt.error(elapsed(start), "TEST_TIMED_OUT",
                            "Test " + surefire.get() + " timed out");
                    case SKIPPED -> Attempt.skipped("TEST_SKIPPED",
                            "Link a test method to execute this scenario");
                };
                attempts.merge(scenario.id(), attempt, Attempt::merge);
            }
        }
        return timedOut;
    }

    private void serveAndReplay(ExecutionDtos.RunSummary run, ExecutionSandbox sandbox,
                                SandboxNetwork network, ExecutionPlanRepository.PlanExecution plan,
                                ExecutionSide side, UUID versionId, ExecutionWorkspace workspace,
                                Map<UUID, Attempt> attempts, List<SandboxContainer> startedContainers) {
        List<ExecutionPlanRepository.PlannedScenario> httpScenarios = plan.scenarios().stream()
                .filter(ExecutionPlanRepository.PlannedScenario::httpExecutable)
                .toList();
        if (httpScenarios.isEmpty()) {
            return;
        }
        String appName = containerName(run, side, "app");
        SandboxContainer app;
        try {
            Instant start = Instant.now();
            app = sandbox.start(task(run, side, "app", properties.buildImage(), network.name(),
                    List.of(new SandboxMount(workspace.workDir(), ExecutionScripts.WORK_DIR, true)),
                    ExecutionScripts.serve(), properties.startupTimeout()));
            startedContainers.add(app);
            if (!awaitRunning(sandbox, app)) {
                throw new SandboxException("Application container exited during startup:\n"
                        + sandbox.logs(app, 40));
            }
            step(run, side, versionId, ExecutionPhase.SERVE, StepStatus.PASSED, null,
                    elapsed(start), "Application started on the internal network as " + appName, null);
        } catch (RuntimeException ex) {
            step(run, side, versionId, ExecutionPhase.SERVE, StepStatus.FAILED, null, null,
                    "Application container failed to start: " + tail(ex.getMessage()), null);
            for (ExecutionPlanRepository.PlannedScenario scenario : httpScenarios) {
                attempts.merge(scenario.id(), Attempt.skipped(
                        "SERVE_FAILED", "Application container failed to start"), Attempt::merge);
            }
            return;
        }

        for (ExecutionPlanRepository.PlannedScenario scenario : httpScenarios) {
            Optional<String> method = HttpTargets.method(scenario.httpMethod());
            Optional<String> path = HttpTargets.path(scenario.path());
            if (method.isEmpty() || path.isEmpty()) {
                attempts.merge(scenario.id(), Attempt.skipped(
                        "INVALID_HTTP_SCENARIO", "HTTP method or path is not replayable"), Attempt::merge);
                continue;
            }
            String body = scenario.requestBody();
            if (body != null && body.length() > MAX_BODY_CHARACTERS) {
                attempts.merge(scenario.id(), Attempt.skipped(
                        "REQUEST_BODY_TOO_LARGE", "Request body exceeds " + MAX_BODY_CHARACTERS + " characters"),
                        Attempt::merge);
                continue;
            }
            Path requestDir = null;
            if (body != null && !body.isBlank()) {
                requestDir = workspace.root().resolve("requests").resolve(scenario.id().toString());
                try {
                    Files.createDirectories(requestDir);
                    Files.writeString(requestDir.resolve("body.json"), body, StandardCharsets.UTF_8);
                } catch (IOException ex) {
                    attempts.merge(scenario.id(), Attempt.skipped(
                            "REQUEST_BODY_UNWRITABLE", "Request body could not be staged: " + ex.getMessage()),
                            Attempt::merge);
                    continue;
                }
            }
            Attempt attempt = replayRequest(run, sandbox, network, side, versionId,
                    scenario, method.get(), path.get(), requestDir, appName);
            attempts.merge(scenario.id(), attempt, Attempt::merge);
        }
    }

    private Attempt replayRequest(ExecutionDtos.RunSummary run, ExecutionSandbox sandbox,
                                  SandboxNetwork network, ExecutionSide side, UUID versionId,
                                  ExecutionPlanRepository.PlannedScenario scenario, String method,
                                  String path, Path requestDir, String appHost) {
        List<SandboxMount> mounts = requestDir == null
                ? List.of()
                : List.of(new SandboxMount(requestDir, ExecutionScripts.REQUEST_DIR, true));
        Instant start = Instant.now();
        SandboxResult result = sandbox.run(new SandboxTask(run.id(),
                containerName(run, side, "curl"), properties.requestImage(), network.name(),
                mounts, Map.of(), "sh",
                List.of("-c", ExecutionScripts.request(method, path, appHost, requestDir != null)),
                properties.requestTimeout()));
        long duration = elapsed(start);
        Optional<CurlResponse> response = CurlResponse.parse(result.output());
        if (!response.isPresent()) {
            String detail = result.timedOut()
                    ? "Request timed out after " + properties.requestTimeout().toSeconds() + "s"
                    : "Request did not complete: " + tail(result.output());
            step(run, side, versionId, ExecutionPhase.REQUEST,
                    result.timedOut() ? StepStatus.TIMED_OUT : StepStatus.FAILED,
                    result.exitCode(), duration, method + " " + path + " -> no HTTP response", result.output());
            return result.timedOut()
                    ? Attempt.error(duration, "REQUEST_TIMED_OUT", detail)
                    : Attempt.error(duration, "REQUEST_FAILED", detail);
        }
        CurlResponse curl = response.get();
        boolean successful = curl.httpStatus() >= 200 && curl.httpStatus() < 400;
        String detail = method + " " + path + " -> HTTP " + curl.httpStatus();
        step(run, side, versionId, ExecutionPhase.REQUEST, StepStatus.PASSED, result.exitCode(),
                curl.durationMs() == null ? duration : curl.durationMs(), detail, result.output());
        return successful
                ? Attempt.http(Outcome.PASSED, curl.httpStatus(), curl.body(),
                        curl.durationMs() == null ? duration : curl.durationMs(), detail)
                : Attempt.http(Outcome.FAILED, curl.httpStatus(), curl.body(),
                        curl.durationMs() == null ? duration : curl.durationMs(), detail);
    }

    private void persistComparisons(ExecutionDtos.RunSummary run,
                                    ExecutionPlanRepository.PlanExecution plan,
                                    SideOutcome baseline, SideOutcome candidate) {
        Instant now = Instant.now();
        boolean planAdvanced = false;
        for (ExecutionPlanRepository.PlannedScenario scenario : plan.scenarios()) {
            Attempt base = baseline.attempts().get(scenario.id());
            Attempt cand = candidate.attempts().get(scenario.id());
            if (base == null && cand == null) {
                continue;
            }
            if (base == null || cand == null) {
                Attempt only = base != null ? base : cand;
                ExecutionSide side = base != null ? ExecutionSide.BASELINE : ExecutionSide.CANDIDATE;
                executionRepository.upsertScenarioResult(run.id(), scenario.id(), side, only.outcome(),
                        Comparison.UNKNOWN, only.status(), only.body(), only.durationMs(),
                        only.detail(), only.errorCode(), now);
                writeInvariants(run, scenario, side, now);
                continue;
            }
            ExecutionComparisons.Result comparison = ExecutionComparisons.compare(
                    base.outcome(), cand.outcome(), base.status(), cand.status(),
                    base.body(), cand.body(), run.jsonFieldExclusions());
            executionRepository.upsertScenarioResult(run.id(), scenario.id(), ExecutionSide.BASELINE,
                    base.outcome(), comparison.comparison(), base.status(), base.body(),
                    base.durationMs(), combine(comparison.detail(), base.detail()), base.errorCode(), now);
            executionRepository.upsertScenarioResult(run.id(), scenario.id(), ExecutionSide.CANDIDATE,
                    cand.outcome(), comparison.comparison(), cand.status(), cand.body(),
                    cand.durationMs(), combine(comparison.detail(), cand.detail()), cand.errorCode(), now);
            writeInvariants(run, scenario, ExecutionSide.BASELINE, now);
            writeInvariants(run, scenario, ExecutionSide.CANDIDATE, now);
            if (cand.outcome() == Outcome.PASSED || cand.outcome() == Outcome.FAILED
                    || cand.outcome() == Outcome.ERROR) {
                replayRepository.updateExecutedCandidate(plan.planId(), scenario.id(),
                        cand.outcome(), comparison.comparison(), now);
                planAdvanced = true;
            }
        }
        if (planAdvanced) {
            replayRepository.markRecorded(plan.planId(), now);
        }
    }

    private void writeInvariants(ExecutionDtos.RunSummary run,
                                 ExecutionPlanRepository.PlannedScenario scenario,
                                 ExecutionSide side, Instant now) {
        for (ExecutionPlanRepository.InvariantRef invariant : scenario.invariants()) {
            executionRepository.insertInvariantResult(run.id(), scenario.id(), invariant.id(), side,
                    "UNVERIFIED",
                    "Invariant is a declarative statement; execution does not evaluate it automatically",
                    now);
        }
    }

    private RunStatus runStatus(SideOutcome baseline, SideOutcome candidate) {
        if (!baseline.built()) {
            return baseline.timedOut() ? RunStatus.TIMED_OUT : RunStatus.FAILED;
        }
        if (candidate.timedOut() || baseline.timedOut()
                || hasTimeoutAttempt(baseline) || hasTimeoutAttempt(candidate)) {
            return RunStatus.TIMED_OUT;
        }
        return RunStatus.COMPLETED;
    }

    private boolean hasTimeoutAttempt(SideOutcome side) {
        return side.attempts().values().stream()
                .anyMatch(attempt -> attempt.errorCode() != null && attempt.errorCode().endsWith("_TIMED_OUT"));
    }

    private EvaluationStatus failureEvaluation(ExecutionProfile profile,
                                                 ExecutionPlanRepository.PlanExecution plan,
                                                 SideOutcome baseline, SideOutcome candidate) {
        if (plan == null || baseline == null || !baseline.built()) {
            return EvaluationStatus.NOT_EVALUATED;
        }
        if (candidate == null || !candidate.built()) {
            return EvaluationStatus.PARTIAL;
        }
        return evaluationStatus(profile, plan, baseline, candidate);
    }

    private EvaluationStatus evaluationStatus(ExecutionProfile profile,
                                              ExecutionPlanRepository.PlanExecution plan,
                                              SideOutcome baseline, SideOutcome candidate) {
        if (!baseline.built() || !candidate.built()) {
            return baseline.built() ? EvaluationStatus.PARTIAL : EvaluationStatus.NOT_EVALUATED;
        }
        int expected = expectedExecutions(profile, plan);
        int attempted = (int) plan.scenarios().stream()
                .map(scenario -> candidate.attempts().get(scenario.id()))
                .filter(attempt -> attempt != null && attempt.attempted())
                .count();
        boolean timedOut = hasTimeoutAttempt(baseline) || hasTimeoutAttempt(candidate);
        return attempted >= expected && !timedOut
                ? EvaluationStatus.EXECUTED
                : EvaluationStatus.PARTIAL;
    }

    private String runErrorCode(SideOutcome baseline, SideOutcome candidate) {
        if (!baseline.built()) {
            return baseline.failureCode() == null ? "BASELINE_BUILD_FAILED" : baseline.failureCode();
        }
        if (!candidate.built()) {
            return candidate.failureCode() == null ? "CANDIDATE_BUILD_FAILED" : candidate.failureCode();
        }
        return null;
    }

    private String errorMessage(SideOutcome baseline, SideOutcome candidate) {
        return !baseline.built() ? baseline.failureDetail() : candidate.failureDetail();
    }

    private int expectedExecutions(ExecutionProfile profile, ExecutionPlanRepository.PlanExecution plan) {
        int expected = 0;
        for (ExecutionPlanRepository.PlannedScenario scenario : plan.scenarios()) {
            boolean executable = (profile.runsTests() && !scenario.tests().isEmpty())
                    || (profile.replaysRequests() && scenario.httpExecutable());
            if (executable) {
                expected++;
            }
        }
        return expected;
    }

    private List<SandboxMount> buildMounts(ExecutionWorkspace workspace) {
        Path trustedCache = Path.of(properties.mavenCacheDirectory()).toAbsolutePath().normalize();
        return List.of(
                new SandboxMount(workspace.sourceDir(), ExecutionScripts.SOURCE_DIR, true),
                new SandboxMount(workspace.workDir(), ExecutionScripts.WORK_DIR, false),
                new SandboxMount(workspace.dependencyCache(), ExecutionScripts.MAVEN_REPO_DIR, false),
                new SandboxMount(trustedCache, ExecutionScripts.MAVEN_CACHE_DIR, true));
    }

    /** Gives the JVM a grace period so an immediately-crashing process is detected. */
    private boolean awaitRunning(ExecutionSandbox sandbox, SandboxContainer container) {
        for (int attempt = 0; attempt < 6; attempt++) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
            if (!sandbox.isRunning(container)) {
                return false;
            }
        }
        return sandbox.isRunning(container);
    }

    private SandboxTask task(ExecutionDtos.RunSummary run, ExecutionSide side, String suffix,
                             String image, String network, List<SandboxMount> mounts,
                             String script, Duration timeout) {
        Map<String, String> env = Map.of(
                "HOME", ExecutionScripts.WORK_DIR,
                "MAVEN_CONFIG", ExecutionScripts.WORK_DIR + "/.m2",
                // /tmp is a noexec tmpfs, so jansi must extract its native library elsewhere.
                "MAVEN_OPTS", "-Djansi.tmpdir=" + ExecutionScripts.JANSI_DIR,
                "TMPDIR", "/tmp");
        return new SandboxTask(run.id(), containerName(run, side, suffix), image, network,
                mounts, env, "sh", List.of("-c", script), timeout);
    }

    private String containerName(ExecutionDtos.RunSummary run, ExecutionSide side, String suffix) {
        String shortId = run.id().toString().replace("-", "").substring(0, 12);
        return "waskel-" + shortId + "-" + (side == ExecutionSide.BASELINE ? "b" : "c") + "-" + suffix;
    }

    private void step(ExecutionDtos.RunSummary run, ExecutionSide side, UUID versionId,
                      ExecutionPhase phase, StepStatus status, Integer exitCode, Long durationMs,
                      String detail, String log) {
        executionRepository.insertStep(run.id(), side, versionId, phase, status, exitCode,
                durationMs, detail, log, Instant.now());
    }

    private StepStatus stepStatus(SandboxResult result) {
        if (result.timedOut()) {
            return StepStatus.TIMED_OUT;
        }
        return result.exitCode() == 0 ? StepStatus.PASSED : StepStatus.FAILED;
    }

    private long elapsed(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }

    private String shortSha(String sha) {
        return sha == null ? "unknown" : sha.substring(0, Math.min(12, sha.length()));
    }

    private String tail(String output) {
        if (output == null || output.isBlank()) {
            return "no output";
        }
        return output.length() <= OUTPUT_TAIL ? output : output.substring(output.length() - OUTPUT_TAIL);
    }

    private String combine(String comparisonDetail, String attemptDetail) {
        if (comparisonDetail == null) {
            return attemptDetail;
        }
        if (attemptDetail == null) {
            return comparisonDetail;
        }
        return comparisonDetail + " | " + attemptDetail;
    }

    private record SideOutcome(ExecutionSide side, boolean built, boolean timedOut,
                               Map<UUID, Attempt> attempts, String failureCode, String failureDetail) {
    }

    private static final class RunCleanupException extends RuntimeException {
        private RunCleanupException(Throwable cause) {
            super(cause.getMessage(), cause);
        }
    }

    private static final class SideCleanupException extends RuntimeException {
        private final SideOutcome outcome;

        private SideCleanupException(SideOutcome outcome, String message) {
            super(message);
            this.outcome = outcome;
        }
    }

    private static final class Attempt {
        private final Outcome outcome;
        private final Integer status;
        private final String body;
        private final String detail;
        private final String errorCode;
        private final long durationMs;
        private final boolean attempted;

        private Attempt(Outcome outcome, Integer status, String body, String detail,
                        String errorCode, long durationMs, boolean attempted) {
            this.outcome = outcome;
            this.status = status;
            this.body = body;
            this.detail = detail;
            this.errorCode = errorCode;
            this.durationMs = durationMs;
            this.attempted = attempted;
        }

        static Attempt passed(long durationMs, String detail) {
            return new Attempt(Outcome.PASSED, null, null, detail, null, durationMs, true);
        }

        static Attempt failed(long durationMs, String detail) {
            return new Attempt(Outcome.FAILED, null, null, detail, null, durationMs, true);
        }

        static Attempt error(long durationMs, String errorCode, String detail) {
            return new Attempt(Outcome.ERROR, null, null, detail, errorCode, durationMs, true);
        }

        static Attempt http(Outcome outcome, Integer status, String body, long durationMs, String detail) {
            return new Attempt(outcome, status, body, detail, null, durationMs, true);
        }

        static Attempt skipped(String errorCode, String detail) {
            return new Attempt(Outcome.SKIPPED, null, null, detail, errorCode, 0, false);
        }

        Outcome outcome() {
            return outcome;
        }

        Integer status() {
            return status;
        }

        String body() {
            return body;
        }

        String detail() {
            return detail;
        }

        String errorCode() {
            return errorCode;
        }

        long durationMs() {
            return durationMs;
        }

        boolean attempted() {
            return attempted;
        }

        Attempt merge(Attempt other) {
            Attempt worse = rank(other.outcome) > rank(outcome) ? other : this;
            Attempt better = worse == this ? other : this;
            return new Attempt(worse.outcome,
                    worse.status != null ? worse.status : better.status,
                    worse.body != null ? worse.body : better.body,
                    combineDetails(worse.detail, better.detail),
                    worse.errorCode != null ? worse.errorCode : better.errorCode,
                    durationMs + other.durationMs,
                    attempted || other.attempted);
        }

        private static String combineDetails(String first, String second) {
            if (first == null) {
                return second;
            }
            if (second == null || first.equals(second)) {
                return first;
            }
            return first + " | " + second;
        }

        private static int rank(Outcome outcome) {
            return switch (outcome) {
                case ERROR -> 4;
                case FAILED -> 3;
                case SKIPPED, UNKNOWN -> 2;
                case PASSED -> 1;
            };
        }
    }

    private static final class RunFailure extends RuntimeException {
        private final String code;

        private RunFailure(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
