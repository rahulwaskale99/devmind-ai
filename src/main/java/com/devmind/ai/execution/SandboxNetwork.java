package com.devmind.ai.execution;

import java.util.UUID;

public record SandboxNetwork(String name) {
    public static SandboxNetwork internal(UUID runId) {
        return new SandboxNetwork("waskel-net-" + runId);
    }
}
