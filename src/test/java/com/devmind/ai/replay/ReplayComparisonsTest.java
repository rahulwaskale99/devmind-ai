package com.devmind.ai.replay;

import com.devmind.ai.behaviour.Outcome;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReplayComparisonsTest {
    @Test
    void staysUnknownWithoutEvidence() {
        assertThat(ReplayComparisons.compare(null, Outcome.PASSED)).isEqualTo(Comparison.UNKNOWN);
        assertThat(ReplayComparisons.compare(Outcome.PASSED, null)).isEqualTo(Comparison.UNKNOWN);
        assertThat(ReplayComparisons.compare(Outcome.UNKNOWN, Outcome.FAILED)).isEqualTo(Comparison.UNKNOWN);
        assertThat(ReplayComparisons.compare(Outcome.PASSED, Outcome.SKIPPED)).isEqualTo(Comparison.UNKNOWN);
        assertThat(ReplayComparisons.compare(Outcome.SKIPPED, Outcome.PASSED)).isEqualTo(Comparison.UNKNOWN);
    }

    @Test
    void classifiesRegressionsAndFixes() {
        assertThat(ReplayComparisons.compare(Outcome.PASSED, Outcome.FAILED))
                .isEqualTo(Comparison.NEW_FAILURE);
        assertThat(ReplayComparisons.compare(Outcome.PASSED, Outcome.ERROR))
                .isEqualTo(Comparison.NEW_FAILURE);
        assertThat(ReplayComparisons.compare(Outcome.FAILED, Outcome.PASSED))
                .isEqualTo(Comparison.FIXED);
        assertThat(ReplayComparisons.compare(Outcome.FAILED, Outcome.FAILED))
                .isEqualTo(Comparison.UNCHANGED);
        assertThat(ReplayComparisons.compare(Outcome.PASSED, Outcome.PASSED))
                .isEqualTo(Comparison.UNCHANGED);
        assertThat(ReplayComparisons.compare(Outcome.FAILED, Outcome.ERROR))
                .isEqualTo(Comparison.CHANGED);
    }
}
