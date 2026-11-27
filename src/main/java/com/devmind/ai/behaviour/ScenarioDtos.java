package com.devmind.ai.behaviour;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ScenarioDtos {
    private ScenarioDtos() {
    }

    public record CreateScenario(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 2000) String description,
            @NotNull ScenarioType type,
            UUID entryNodeId
    ) {
    }

    public record RecordCapture(
            @NotNull CaptureKind kind,
            @NotNull CaptureSource source,
            @Size(max = 16) String httpMethod,
            @Size(max = 512) String path,
            Map<String, String> requestHeaders,
            @Size(max = 65536) String requestBody,
            @Min(100) @Max(599) Integer responseStatus,
            @Size(max = 65536) String responseBody,
            @Min(0) @Max(3_600_000) Integer durationMs,
            @NotNull Outcome outcome,
            @Size(max = 2000) String notes,
            Instant observedAt
    ) {
    }

    public record RecordTestEvidence(
            @NotBlank @Size(max = 512) String testName,
            @Size(max = 512) String suite,
            @NotNull Outcome status,
            @Min(0) @Max(3_600_000) Integer durationMs,
            @NotNull CaptureSource source,
            @Size(max = 1000) String evidenceUrl,
            Instant executedAt,
            UUID testNodeId
    ) {
    }

    public record CreateInvariant(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 2000) String statement,
            @NotNull InvariantSeverity severity
    ) {
    }

    public record LinkNode(
            @NotNull UUID nodeId,
            @NotNull LinkRelation relation,
            @Size(max = 1000) String evidence
    ) {
    }

    public record ScenarioSummary(
            UUID id,
            UUID projectId,
            String name,
            String description,
            ScenarioType type,
            ScenarioStatus status,
            UUID entryNodeId,
            String entryNodeName,
            int captureCount,
            int testEvidenceCount,
            int invariantCount,
            int linkedNodeCount,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ScenarioDetail(
            ScenarioSummary scenario,
            List<CaptureResponse> captures,
            List<TestEvidenceResponse> testEvidence,
            List<InvariantResponse> invariants,
            List<LinkedNode> links
    ) {
    }

    public record CaptureResponse(
            UUID id,
            CaptureKind kind,
            CaptureSource source,
            String httpMethod,
            String path,
            Map<String, String> requestHeaders,
            String requestBody,
            Integer responseStatus,
            String responseBody,
            Integer durationMs,
            Outcome outcome,
            String notes,
            Instant observedAt,
            Instant createdAt
    ) {
    }

    public record TestEvidenceResponse(
            UUID id,
            String testName,
            String suite,
            Outcome status,
            Integer durationMs,
            CaptureSource source,
            String evidenceUrl,
            Instant executedAt,
            UUID testNodeId,
            String testNodeName
    ) {
    }

    public record InvariantResponse(
            UUID id,
            String name,
            String statement,
            InvariantSeverity severity,
            String verificationStatus,
            Instant createdAt
    ) {
    }

    public record LinkedNode(
            UUID linkId,
            UUID nodeId,
            String nodeName,
            String nodeKind,
            String filePath,
            Integer startLine,
            LinkRelation relation,
            String evidence
    ) {
    }
}
