package com.devmind.ai.replay;

import com.devmind.ai.behaviour.Outcome;

/**
 * Derives a comparison only from recorded evidence. Nothing is inferred from the
 * absence of data: missing values stay UNKNOWN.
 */
public final class ReplayComparisons {
    private ReplayComparisons() {
    }

    public static Comparison compare(Outcome baseline, Outcome candidate) {
        if (baseline == null || candidate == null) {
            return Comparison.UNKNOWN;
        }
        if (baseline == Outcome.UNKNOWN || candidate == Outcome.UNKNOWN
                || baseline == Outcome.SKIPPED || candidate == Outcome.SKIPPED) {
            return Comparison.UNKNOWN;
        }
        if (candidate == Outcome.PASSED && baseline != Outcome.PASSED) {
            return Comparison.FIXED;
        }
        if (baseline == Outcome.PASSED && candidate != Outcome.PASSED) {
            return Comparison.NEW_FAILURE;
        }
        if (baseline == candidate) {
            return Comparison.UNCHANGED;
        }
        return Comparison.CHANGED;
    }
}
