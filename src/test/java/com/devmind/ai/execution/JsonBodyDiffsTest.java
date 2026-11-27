package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonBodyDiffsTest {
    @Test
    void identicalBodiesProduceNoDifferences() {
        assertThat(JsonBodyDiffs.differences("{\"a\":1,\"b\":[1,2]}", "{\"a\":1,\"b\":[1,2]}", List.of()))
                .isEmpty();
    }

    @Test
    void reportsNestedFieldPaths() {
        List<String> diffs = JsonBodyDiffs.differences(
                "{\"data\":{\"total\":42,\"items\":[{\"id\":1}]}}",
                "{\"data\":{\"total\":55,\"items\":[{\"id\":2}]}}",
                List.of());

        assertThat(diffs).contains("data.total", "data.items[0].id");
    }

    @Test
    void exclusionsMatchFieldNamesAnywhereAndFullPaths() {
        List<String> diffs = JsonBodyDiffs.differences(
                "{\"meta\":{\"timestamp\":1},\"data\":{\"updatedAt\":\"a\",\"total\":1}}",
                "{\"meta\":{\"timestamp\":2},\"data\":{\"updatedAt\":\"b\",\"total\":2}}",
                List.of("timestamp", "data.updatedAt"));

        assertThat(diffs).containsExactly("data.total");
    }

    @Test
    void nonJsonBodiesFallBackToTextComparison() {
        assertThat(JsonBodyDiffs.differences("ok", "ok", List.of())).isEmpty();
        assertThat(JsonBodyDiffs.differences("ok", "failed", List.of())).containsExactly("body");
    }

    @Test
    void nullAndEmptyBodiesAreEquivalent() {
        assertThat(JsonBodyDiffs.differences(null, "  ", List.of())).isEmpty();
        assertThat(JsonBodyDiffs.differences(null, "{\"a\":1}", List.of())).containsExactly("body");
    }

    @Test
    void missingAndPresentFieldsDiffer() {
        assertThat(JsonBodyDiffs.differences("{\"a\":1}", "{\"a\":1,\"b\":2}", List.of()))
                .containsExactly("b");
    }
}
