package com.devmind.ai.execution;

import com.devmind.ai.behaviour.Outcome;
import com.devmind.ai.replay.Comparison;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionComparisonsTest {
    @Test
    void passingSidesWithEqualBodiesAreUnchanged() {
        var result = ExecutionComparisons.compare(Outcome.PASSED, Outcome.PASSED, 200, 200,
                "{\"total\":10}", "{\"total\":10}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.UNCHANGED);
    }

    @Test
    void bodyDifferenceTurnsUnchangedIntoChangedWithoutFailingTheOutcome() {
        var result = ExecutionComparisons.compare(Outcome.PASSED, Outcome.PASSED, 200, 200,
                "{\"total\":10}", "{\"total\":11}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.CHANGED);
        assertThat(result.detail()).contains("total");
    }

    @Test
    void exclusionsSuppressConfiguredFields() {
        var result = ExecutionComparisons.compare(Outcome.PASSED, Outcome.PASSED, 200, 200,
                "{\"total\":10,\"servedAt\":\"a\"}", "{\"total\":10,\"servedAt\":\"b\"}",
                List.of("servedAt"));

        assertThat(result.comparison()).isEqualTo(Comparison.UNCHANGED);
    }

    @Test
    void candidateFailureIsANewFailure() {
        var result = ExecutionComparisons.compare(Outcome.PASSED, Outcome.FAILED, 200, 500,
                "{\"total\":10}", "{\"error\":\"boom\"}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.NEW_FAILURE);
        assertThat(result.detail()).contains("200").contains("500");
    }

    @Test
    void baselineFailureNowPassingIsAFix() {
        var result = ExecutionComparisons.compare(Outcome.FAILED, Outcome.PASSED, 500, 200,
                null, "{\"total\":10}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.FIXED);
    }

    @Test
    void statusChangeWithoutOutcomeChangeCountsAsChangedBehaviour() {
        var result = ExecutionComparisons.compare(Outcome.FAILED, Outcome.FAILED, 400, 404,
                "{\"error\":\"bad\"}", "{\"error\":\"missing\"}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.CHANGED);
    }

    @Test
    void skippedOrUnknownOutcomesStayUnknown() {
        var result = ExecutionComparisons.compare(Outcome.SKIPPED, Outcome.PASSED, null, 200,
                null, "{}", List.of());

        assertThat(result.comparison()).isEqualTo(Comparison.UNKNOWN);
    }
}
