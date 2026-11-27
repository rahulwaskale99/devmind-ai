package com.devmind.ai.execution;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One container invocation inside an execution run. Callers only supply
 * allowlisted images, entrypoints and arguments; the sandbox adds the
 * resource limits, read-only rootfs and labelling.
 */
public record SandboxTask(
        UUID runId,
        String name,
        String image,
        String network,
        List<SandboxMount> mounts,
        Map<String, String> env,
        String entrypoint,
        List<String> command,
        Duration timeout
) {
    public SandboxTask {
        if (runId == null) {
            throw new IllegalArgumentException("runId is required");
        }
        if (name == null || !name.matches("waskel-[a-z0-9][a-z0-9_.-]{0,55}")) {
            throw new IllegalArgumentException("Container name must be a waskel-prefixed docker name");
        }
        if (image == null || image.isBlank()) {
            throw new IllegalArgumentException("Container image is required");
        }
        if (network == null || !(network.equals("none") || network.matches(
                "waskel-net-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))) {
            throw new IllegalArgumentException("Container network must be none or a WASKEL internal network");
        }
        if (entrypoint == null || entrypoint.isBlank()) {
            throw new IllegalArgumentException("Container entrypoint is required");
        }
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("Container timeout must be positive");
        }
        mounts = mounts == null ? List.of() : List.copyOf(mounts);
        env = env == null ? Map.of() : Map.copyOf(env);
        command = command == null ? List.of() : List.copyOf(command);
    }
}
