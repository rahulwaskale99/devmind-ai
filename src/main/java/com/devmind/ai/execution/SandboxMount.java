package com.devmind.ai.execution;

import java.nio.file.Path;

public record SandboxMount(Path hostPath, String containerPath, boolean readOnly) {
    public SandboxMount {
        if (!hostPath.isAbsolute()) {
            throw new IllegalArgumentException("Sandbox mounts require absolute host paths");
        }
        if (containerPath == null || !containerPath.startsWith("/")) {
            throw new IllegalArgumentException("Sandbox mounts require absolute container paths");
        }
    }
}
