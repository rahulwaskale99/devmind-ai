package com.devmind.ai.execution;

/**
 * Boundary around the container runtime. Implementations must treat the
 * executed workload as untrusted: fixed hardening flags, explicit timeouts and
 * per-run cleanup are part of the contract.
 */
public interface ExecutionSandbox {
    boolean isAvailable();

    SandboxResult run(SandboxTask task);

    SandboxContainer start(SandboxTask task);

    boolean isRunning(SandboxContainer container);

    String logs(SandboxContainer container, int tailLines);

    void remove(SandboxContainer container);

    SandboxNetwork createInternalNetwork(String name);

    void removeNetwork(SandboxNetwork network);

    void removeRunContainers(String runId);
}
