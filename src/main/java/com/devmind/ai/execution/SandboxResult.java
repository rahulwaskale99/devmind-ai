package com.devmind.ai.execution;

public record SandboxResult(
        boolean timedOut,
        int exitCode,
        String output,
        long durationMs
) {
}
