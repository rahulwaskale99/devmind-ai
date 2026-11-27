package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.replay.Comparison;
import com.devmind.ai.replay.ReplayVersionRole;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ExecutionDtos {
    private ExecutionDtos() {
    }

    public record StartRun(
            @NotNull ExecutionProfile profile,
            @Size(max = 20) List<@Size(max = 200) String> jsonFieldExclusions
    ) {
    }

    public record RunSummary(
            UUID id,
            UUID planId,
            RunStatus status,
            EvaluationStatus evaluationStatus,
            ExecutionProfile profile,
            ExecutionEnvironment environment,
            String errorCode,
            String errorMessage,
            List<String> jsonFieldExclusions,
            Instant startedAt,
            Instant finishedAt,
            Instant createdAt
    ) {
    }

    public record StepView(
            ExecutionSide side,
            UUID versionId,
            ExecutionPhase phase,
            StepStatus status,
            Integer exitCode,
            Long durationMs,
            String detail,
            String log
    ) {
    }

    public record ScenarioResultView(
            UUID scenarioId,
            String scenarioName,
            ExecutionSide side,
            Outcome outcome,
            Comparison comparison,
            Integer httpStatus,
            String responseBody,
            Long durationMs,
            String detail,
            String errorCode
    ) {
    }

    public record InvariantResultView(
            UUID scenarioId,
            UUID invariantId,
            String invariantName,
            ExecutionSide side,
            String status,
            String detail
    ) {
    }

    public record RunDetail(
            RunSummary run,
            List<StepView> steps,
            List<ScenarioResultView> scenarioResults,
            List<InvariantResultView> invariantResults
    ) {
    }

    public record VersionRef(
            UUID id,
            ReplayVersionRole role,
            String name,
            String commitRef
    ) {
    }

    public record SourceRef(
            String originalFilename,
            long sizeBytes,
            String sha256
    ) {
    }

    public record ExecutionEnvironment(
            String profile,
            String image,
            String networkMode,
            String containerUser,
            String cpus,
            String memory,
            Integer pidsLimit,
            Boolean rootFilesystemReadOnly,
            List<String> jsonFieldExclusions,
            Boolean buildsOffline,
            Boolean dependencyCacheIsolated,
            String policyVersion
    ) {
    }

    public record TestResult(
            ExecutionSide side,
            StepStatus status,
            String detail
    ) {
    }

    public record InvariantCertificate(
            ExecutionSide side,
            String scenarioName,
            String invariantName,
            String status,
            String detail
    ) {
    }

    public record Certificate(
            UUID runId,
            UUID planId,
            RunStatus status,
            EvaluationStatus evaluationStatus,
            Instant generatedAt,
            VersionRef baseline,
            VersionRef candidate,
            SourceRef baselineSource,
            SourceRef candidateSource,
            ExecutionEnvironment environment,
            List<ScenarioResultView> scenarioResults,
            List<TestResult> testResults,
            List<String> executedScenarios,
            List<String> unverifiedScenarios,
            List<String> behaviourDifferences,
            List<String> newFailures,
            List<String> fixes,
            List<InvariantCertificate> invariants,
            List<String> executionErrors,
            List<String> limitations
    ) {
    }
}
