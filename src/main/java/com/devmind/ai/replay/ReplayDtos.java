package com.devmind.ai.replay;

import com.devmind.ai.behaviour.CaptureSource;
import com.devmind.ai.behaviour.Outcome;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReplayDtos {
    private ReplayDtos() {
    }

    public record CreateVersion(
            @NotNull ReplayVersionRole role,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 200) String commitRef,
            @Size(max = 2000) String description
    ) {
    }

    public record VersionResponse(
            UUID id,
            ReplayVersionRole role,
            String name,
            String commitRef,
            String description,
            Instant createdAt
    ) {
    }

    public record VersionSourceResponse(
            UUID versionId,
            String originalFilename,
            long sizeBytes,
            String sha256,
            Instant createdAt
    ) {
    }

    public record CreatePlan(
            @NotNull UUID baselineVersionId,
            @NotNull UUID candidateVersionId,
            @Size(max = 2000) String notes
    ) {
    }

    public record RecordCandidate(
            @NotNull Outcome outcome,
            @NotNull CaptureSource source,
            @Size(max = 2000) String notes,
            Instant observedAt
    ) {
    }

    public record PlanScenario(
            UUID scenarioId,
            String scenarioName,
            Outcome baselineOutcome,
            Outcome candidateOutcome,
            Comparison comparison,
            String evidenceSource,
            Instant baselineCapturedAt,
            Instant candidateRecordedAt,
            String notes
    ) {
    }

    public record PlanResponse(
            UUID id,
            UUID projectId,
            ReplayPlanStatus status,
            VersionResponse baseline,
            VersionResponse candidate,
            int scenarioCount,
            int recordedCount,
            String notes,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record PlanDetail(
            PlanResponse plan,
            List<PlanScenario> scenarios
    ) {
    }

    public record ReportSummary(
            int scenarios,
            int unchanged,
            int changed,
            int newFailures,
            int fixed,
            int unknown
    ) {
    }

    public record Finding(
            String kind,
            String severity,
            String title,
            String detail,
            UUID scenarioId
    ) {
    }

    public record ChangeReplayReport(
            UUID planId,
            ReplayPlanStatus status,
            boolean executionAvailable,
            String executionStatus,
            VersionResponse baseline,
            VersionResponse candidate,
            ReportSummary summary,
            List<PlanScenario> scenarios,
            List<Finding> findings,
            List<String> limitations
    ) {
    }
}
