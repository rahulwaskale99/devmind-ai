package com.devmind.ai.execution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Docker CLI driver. No docker-java dependency and no access to the host Docker
 * socket from executed code: the Spring process shells out with a fixed set of
 * hardened flags, and workload containers never mount the socket.
 */
@Component
@ConditionalOnProperty(prefix = "devmind.execution", name = "enabled", havingValue = "true")
public class CliDockerSandbox implements ExecutionSandbox {
    private static final Logger log = LoggerFactory.getLogger(CliDockerSandbox.class);
    private static final Pattern CONTAINER_ID = Pattern.compile("[0-9a-f]{12,64}");
    private static final Duration ADMIN_TIMEOUT = Duration.ofSeconds(30);
    private static final int OUTPUT_TAIL = 4000;

    private final ExecutionProperties properties;

    public CliDockerSandbox(ExecutionProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean isAvailable() {
        SandboxResult result = execute(List.of(
                properties.dockerCommand(), "version", "--format", "{{.Server.Version}}"), ADMIN_TIMEOUT);
        return !result.timedOut() && result.exitCode() == 0;
    }

    @Override
    public SandboxResult run(SandboxTask task) {
        long started = System.nanoTime();
        SandboxResult result = executeWithTimeout(
                DockerArguments.run(properties, task, false), task.timeout(),
                () -> cleanupAfterTimeout(task.runId().toString()));
        if (result.timedOut()) {
            log.warn("Sandbox task {} timed out after {}", task.name(), task.timeout());
        }
        return new SandboxResult(result.timedOut(), result.exitCode(), result.output(),
                elapsedMillis(started));
    }

    @Override
    public SandboxContainer start(SandboxTask task) {
        long started = System.nanoTime();
        SandboxResult result = executeWithTimeout(
                DockerArguments.run(properties, task, true), properties.startupTimeout(),
                () -> cleanupAfterTimeout(task.runId().toString()));
        if (result.timedOut()) {
            removeRunContainers(task.runId().toString());
            throw new SandboxException("Timed out starting sandbox container " + task.name());
        }
        if (result.exitCode() != 0) {
            throw new SandboxException("Sandbox container " + task.name() + " failed to start: "
                    + tail(result.output()));
        }
        Matcher matcher = CONTAINER_ID.matcher(result.output());
        String id = null;
        while (matcher.find()) {
            id = matcher.group();
        }
        if (id == null) {
            throw new SandboxException("Sandbox container " + task.name() + " returned no container id");
        }
        log.info("Started sandbox container {} ({}) in {} ms", task.name(), id, elapsedMillis(started));
        return new SandboxContainer(id, task.name());
    }

    @Override
    public boolean isRunning(SandboxContainer container) {
        SandboxResult result = execute(List.of(properties.dockerCommand(), "inspect",
                "--format", "{{.State.Running}}", container.id()), ADMIN_TIMEOUT);
        return !result.timedOut() && result.exitCode() == 0
                && result.output().trim().equalsIgnoreCase("true");
    }

    @Override
    public String logs(SandboxContainer container, int tailLines) {
        SandboxResult result = execute(List.of(properties.dockerCommand(), "logs",
                "--tail", Integer.toString(tailLines), container.id()), ADMIN_TIMEOUT);
        return tail(result.output());
    }

    @Override
    public void remove(SandboxContainer container) {
        if (container == null) {
            return;
        }
        SandboxResult result = execute(
                List.of(properties.dockerCommand(), "rm", "--force", container.id()), ADMIN_TIMEOUT);
        if (result.timedOut()) {
            throw new SandboxException("Timed out removing container " + container.id());
        }
        if (result.exitCode() != 0 && !missingResource(result.output(), "container")) {
            throw new SandboxException("Could not remove container " + container.id() + ": "
                    + tail(result.output()));
        }
    }

    @Override
    public SandboxNetwork createInternalNetwork(String name) {
        SandboxResult result = execute(List.of(
                properties.dockerCommand(), "network", "create",
                "--driver", "bridge", "--internal",
                "--label", "waskel.managed=true", name), ADMIN_TIMEOUT);
        if (result.timedOut() || result.exitCode() != 0) {
            throw new SandboxException("Could not create sandbox network " + name + ": " + tail(result.output()));
        }
        return new SandboxNetwork(name);
    }

    @Override
    public void removeNetwork(SandboxNetwork network) {
        if (network == null) {
            return;
        }
        SandboxResult result = execute(List.of(properties.dockerCommand(), "network", "rm", network.name()),
                ADMIN_TIMEOUT);
        if (result.timedOut()) {
            throw new SandboxException("Timed out removing network " + network.name());
        }
        if (result.exitCode() != 0 && !missingResource(result.output(), "network")) {
            throw new SandboxException("Could not remove network " + network.name() + ": " + tail(result.output()));
        }
    }

    @Override
    public void removeRunContainers(String runId) {
        SandboxResult listed = execute(List.of(properties.dockerCommand(), "ps", "--all", "--quiet",
                "--filter", "label=waskel.managed=true", "--filter", "label=waskel.run=" + runId),
                ADMIN_TIMEOUT);
        if (listed.timedOut() || listed.exitCode() != 0) {
            throw new SandboxException("Could not list containers for run " + runId + ": " + tail(listed.output()));
        }
        for (String id : ids(listed.output())) {
            SandboxResult removed = execute(List.of(properties.dockerCommand(), "rm", "--force", id), ADMIN_TIMEOUT);
            if (removed.timedOut() || (removed.exitCode() != 0 && !missingResource(removed.output(), "container"))) {
                throw new SandboxException("Could not remove container " + id + " for run " + runId + ": "
                        + tail(removed.output()));
            }
        }
        SandboxResult remaining = execute(List.of(properties.dockerCommand(), "ps", "--all", "--quiet",
                "--filter", "label=waskel.managed=true", "--filter", "label=waskel.run=" + runId),
                ADMIN_TIMEOUT);
        if (remaining.timedOut() || remaining.exitCode() != 0 || !ids(remaining.output()).isEmpty()) {
            throw new SandboxException("Containers remain for run " + runId + ": " + tail(remaining.output()));
        }
    }

    private void cleanupAfterTimeout(String runId) {
        try {
            removeRunContainers(runId);
        } catch (SandboxException ex) {
            log.warn("Container cleanup after timeout for run {} failed: {}", runId, ex.getMessage());
        }
    }

    private static boolean missingResource(String output, String resource) {
        String normalized = output.toLowerCase(Locale.ROOT);
        return normalized.contains("no such " + resource) || normalized.contains("not found");
    }

    /**
     * Removes containers and networks left behind by a crashed application
     * instance. Called once at startup.
     */
    public void sweepManagedResources() {
        try {
            SandboxResult containers = execute(List.of(properties.dockerCommand(), "ps", "--all", "--quiet",
                    "--filter", "label=waskel.managed=true"), ADMIN_TIMEOUT);
            List<String> ids = ids(containers.output());
            if (!ids.isEmpty()) {
                List<String> command = new ArrayList<>(List.of(properties.dockerCommand(), "rm", "--force"));
                command.addAll(ids);
                execute(command, Duration.ofSeconds(60));
                log.info("Swept {} stale sandbox containers", ids.size());
            }
            SandboxResult networks = execute(List.of(properties.dockerCommand(), "network", "ls", "--quiet",
                    "--filter", "label=waskel.managed=true"), ADMIN_TIMEOUT);
            for (String network : ids(networks.output())) {
                execute(List.of(properties.dockerCommand(), "network", "rm", network), ADMIN_TIMEOUT);
            }
        } catch (SandboxException ex) {
            log.warn("Sandbox startup sweep failed: {}", ex.getMessage());
        }
    }

    private SandboxResult execute(List<String> args, Duration timeout) {
        return executeWithTimeout(args, timeout, () -> {
        });
    }

    private SandboxResult executeWithTimeout(List<String> args, Duration timeout, Runnable onTimeout) {
        ProcessBuilder builder = new ProcessBuilder(args).redirectErrorStream(true);
        Process process;
        try {
            process = builder.start();
        } catch (IOException ex) {
            throw new SandboxException("Could not launch docker command", ex);
        }
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> capture(process.getInputStream(), output));
        boolean finished;
        try {
            finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new SandboxException("Interrupted while waiting for docker command", ex);
        }
        if (!finished) {
            process.destroyForcibly();
            try {
                process.waitFor(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            reader.join(10_000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (!finished) {
            onTimeout.run();
        }
        int exitCode = finished ? process.exitValue() : -1;
        return new SandboxResult(!finished, exitCode, output.toString(), 0);
    }

    private void capture(InputStream stream, StringBuilder output) {
        byte[] buffer = new byte[8192];
        int read;
        boolean truncated = false;
        try (stream) {
            while ((read = stream.read(buffer)) != -1) {
                if (output.length() >= properties.maxLogCharacters()) {
                    truncated = true;
                    continue;
                }
                output.append(new String(buffer, 0, read, java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            log.debug("Sandbox output stream closed: {}", ex.getMessage());
        }
        if (truncated) {
            output.append("\n[log truncated at ").append(properties.maxLogCharacters()).append(" characters]\n");
        }
    }

    private List<String> ids(String output) {
        return Arrays.stream(output.split("\\R"))
                .map(String::trim)
                .filter(line -> CONTAINER_ID.matcher(line).matches() || line.matches("[a-z0-9_.-]{1,64}"))
                .filter(line -> !line.isEmpty())
                .toList();
    }

    private String tail(String output) {
        if (output == null) {
            return "";
        }
        return output.length() <= OUTPUT_TAIL ? output : output.substring(output.length() - OUTPUT_TAIL);
    }

    private long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }
}
