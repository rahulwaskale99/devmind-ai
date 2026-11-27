package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionPropertiesTest {
    @Test
    void enabledExecutionRequiresAReadableMavenCache(@TempDir Path base) {
        assertThatThrownBy(() -> properties(true, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maven-cache-directory is required");
        assertThatThrownBy(() -> properties(true, "relative-cache"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("absolute readable directory");
        assertThatThrownBy(() -> properties(true, base.resolve("missing").toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("absolute readable directory");
        assertThatCode(() -> properties(true, base.toString())).doesNotThrowAnyException();
    }

    @Test
    void disabledExecutionDoesNotRequireACache() {
        assertThatCode(() -> properties(false, "")).doesNotThrowAnyException();
    }

    private ExecutionProperties properties(boolean enabled, String cacheDirectory) {
        return new ExecutionProperties(enabled, "docker", "maven:3.9-eclipse-temurin-21",
                cacheDirectory, "curlimages/curl:8.10.1", "1000:1000", "1.0", "768m",
                256, 128, Duration.ofMinutes(10), Duration.ofMinutes(2), Duration.ofSeconds(90),
                Duration.ofMinutes(5), 20000);
    }
}
