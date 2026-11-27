package com.devmind.ai.replay;

import java.util.UUID;

/**
 * Contract for a future isolated execution engine. Phase 2 only defines the boundary;
 * no implementation executes repository code in this build.
 */
public interface BehaviourExecutionEngine {
    boolean isAvailable();

    ExecutionResult execute(ExecutionRequest request);

    record ExecutionRequest(
            UUID projectId,
            UUID planId,
            UUID scenarioId,
            String entryPoint,
            String httpMethod,
            String path,
            String requestBody
    ) {
    }

    record ExecutionResult(
            String outcome,
            Integer httpStatus,
            String responseBody,
            long durationMs,
            String engine
    ) {
    }
}
