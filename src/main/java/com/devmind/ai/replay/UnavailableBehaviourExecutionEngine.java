package com.devmind.ai.replay;

import com.devmind.ai.repository.RepositoryStateException;
import org.springframework.stereotype.Component;

@Component
public class UnavailableBehaviourExecutionEngine implements BehaviourExecutionEngine {
    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        throw new RepositoryStateException("EXECUTION_NOT_AVAILABLE",
                "This build records and compares evidence only; it does not execute repository code");
    }
}
