package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerArgumentsTest {
    private final ExecutionProperties properties = new ExecutionProperties(
            true, "docker", "maven:3.9-eclipse-temurin-21",
            Path.of(System.getProperty("java.io.tmpdir")).toString(), "curlimages/curl:8.10.1",
            "1000:1000", "1.0", "768m", 256, 128,
            Duration.ofMinutes(10), Duration.ofMinutes(2), Duration.ofSeconds(90),
            Duration.ofMinutes(5), 50000);

    private SandboxTask task(boolean readOnlyMount, String network) {
        return new SandboxTask(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "waskel-run-build", "maven:3.9-eclipse-temurin-21", network,
                List.of(new SandboxMount(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath(),
                        "/waskel/source", readOnlyMount)),
                Map.of("HOME", "/waskel/work"),
                "sh", List.of("-c", "mvn -B -f /waskel/work/pom.xml package"),
                Duration.ofMinutes(5));
    }

    @Test
    void hardenedFlagsAndOrderingAreAlwaysApplied() {
        List<String> args = DockerArguments.run(properties, task(true, "none"), false);

        assertThat(args).startsWith("docker", "run", "--rm", "--name", "waskel-run-build");
        assertThat(args).containsSubsequence("--label", "waskel.managed=true");
        assertThat(args).containsSubsequence("--label", "waskel.run=00000000-0000-0000-0000-000000000001");
        assertThat(args).containsSubsequence("--user", "1000:1000");
        assertThat(args).containsSubsequence("--cap-drop", "ALL");
        assertThat(args).containsSubsequence("--security-opt", "no-new-privileges");
        assertThat(args).contains("--read-only");
        assertThat(args).containsSubsequence("--tmpfs", "/tmp:rw,noexec,nosuid,size=128m");
        assertThat(args).containsSubsequence("--network", "none");
        assertThat(args).containsSubsequence("--pids-limit", "256");
        assertThat(args).containsSubsequence("--cpus", "1.0");
        assertThat(args).containsSubsequence("--memory", "768m");
        assertThat(args).containsSubsequence("--memory-swap", "768m");
        assertThat(args).containsSubsequence("--entrypoint", "sh");
        assertThat(args).containsSubsequence("maven:3.9-eclipse-temurin-21", "-c",
                "mvn -B -f /waskel/work/pom.xml package");
    }

    @Test
    void mountsCarryReadOnlyFlagOnlyWhenRequested() {
        List<String> readOnly = DockerArguments.run(properties, task(true, "none"), false);
        List<String> writable = DockerArguments.run(properties, task(false, "none"), false);

        assertThat(readOnly).anySatisfy(argument ->
                assertThat(argument).startsWith("type=bind,source=").endsWith(",readonly"));
        assertThat(writable).anySatisfy(argument -> {
            assertThat(argument).startsWith("type=bind,source=");
            assertThat(argument).doesNotEndWith(",readonly");
        });
    }

    @Test
    void detachedModeUsesDetachInsteadOfForegroundOnly() {
        List<String> args = DockerArguments.run(properties, task(true,
                "waskel-net-00000000-0000-0000-0000-000000000001"), true);

        assertThat(args).contains("--detach");
        assertThat(args).containsSubsequence("--network",
                "waskel-net-00000000-0000-0000-0000-000000000001");
    }

    @Test
    void containerNamesMustCarryTheWaskelPrefix() {
        assertThatThrownBy(() -> new SandboxTask(UUID.randomUUID(), "postgres", "alpine", "none",
                List.of(), Map.of(), "sh", List.of(), Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("waskel");
    }

    @Test
    void unrestrictedDockerNetworksAreRejected() {
        assertThatThrownBy(() -> task(true, "bridge"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("internal network");
        assertThatThrownBy(() -> task(true, "host"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("internal network");
    }

    @Test
    void mountPathsWithCommasAreRejected() {
        Path host = Path.of(System.getProperty("java.io.tmpdir"), "a,b").toAbsolutePath();
        assertThatThrownBy(() -> DockerArguments.mountArgument(new SandboxMount(host, "/waskel", true)))
                .isInstanceOf(SandboxException.class);
    }
}
