package com.devmind.ai.execution;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Answers whether isolated execution can actually run right now: explicitly
 * enabled in configuration and backed by a reachable container runtime.
 */
@Component
public class ExecutionAvailability {
    private static final long CACHE_MILLIS = 30_000;

    private final ExecutionProperties properties;
    private final ObjectProvider<ExecutionSandbox> sandboxProvider;

    private volatile boolean cachedAvailability;
    private volatile long checkedAt;

    public ExecutionAvailability(ExecutionProperties properties,
                                 ObjectProvider<ExecutionSandbox> sandboxProvider) {
        this.properties = properties;
        this.sandboxProvider = sandboxProvider;
    }

    public boolean isAvailable() {
        if (!properties.enabled()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - checkedAt < CACHE_MILLIS) {
            return cachedAvailability;
        }
        ExecutionSandbox sandbox = sandboxProvider.getIfAvailable();
        cachedAvailability = sandbox != null && sandbox.isAvailable();
        checkedAt = now;
        return cachedAvailability;
    }
}
