package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.replay.Comparison;
import com.devmind.ai.replay.ReplayComparisons;

import java.util.List;

/**
 * Compares two executed results. HTTP status and response-body differences are
 * only considered when both sides actually executed; missing executions stay
 * UNKNOWN.
 */
public final class ExecutionComparisons {
    private ExecutionComparisons() {
    }

    public static Result compare(Outcome baseline, Outcome candidate,
                                 Integer baselineStatus, Integer candidateStatus,
                                 String baselineBody, String candidateBody,
                                 List<String> exclusions) {
        Comparison outcomeComparison = ReplayComparisons.compare(baseline, candidate);
        if (outcomeComparison == Comparison.UNKNOWN) {
            return new Result(Comparison.UNKNOWN, "One or both executions produced no comparable outcome.");
        }
        if (baselineStatus == null && candidateStatus == null) {
            return new Result(outcomeComparison, null);
        }
        List<String> bodyDiffs = JsonBodyDiffs.differences(baselineBody, candidateBody, exclusions);
        StringBuilder detail = new StringBuilder();
        if (baselineStatus != null || candidateStatus != null) {
            detail.append("HTTP ").append(value(baselineStatus)).append(" → ").append(value(candidateStatus));
        }
        if (!bodyDiffs.isEmpty()) {
            if (detail.length() > 0) {
                detail.append("; ");
            }
            detail.append("body fields differ: ").append(String.join(", ", bodyDiffs));
        }
        boolean statusChanged = baselineStatus != null && candidateStatus != null
                && !baselineStatus.equals(candidateStatus);
        boolean changed = outcomeComparison == Comparison.UNCHANGED
                && (statusChanged || !bodyDiffs.isEmpty());
        if (changed) {
            return new Result(Comparison.CHANGED, detail.toString());
        }
        return new Result(outcomeComparison, detail.length() == 0 ? null : detail.toString());
    }

    private static String value(Integer status) {
        return status == null ? "n/a" : status.toString();
    }

    public record Result(Comparison comparison, String detail) {
    }
}
