package com.devmind.ai.execution;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Containers are labelled and removed per run, but a crashed application can
 * leave orphans behind. The sweep runs once after startup and only touches
 * containers and networks carrying the waskel.managed label.
 */
@Component
@ConditionalOnProperty(prefix = "devmind.execution", name = "enabled", havingValue = "true")
public class SandboxSweeper {
    private final CliDockerSandbox sandbox;

    public SandboxSweeper(CliDockerSandbox sandbox) {
        this.sandbox = sandbox;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void sweepOnStartup() {
        sandbox.sweepManagedResources();
    }
}
