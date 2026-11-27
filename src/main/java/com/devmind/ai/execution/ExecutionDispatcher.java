package com.devmind.ai.execution;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class ExecutionDispatcher {
    private final ExecutionOrchestrator orchestrator;

    public ExecutionDispatcher(ExecutionOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Async("executionExecutor")
    public void dispatch(UUID runId) {
        orchestrator.executeRun(runId);
    }
}
