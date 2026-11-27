package com.devmind.ai.execution;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pure builder for hardened {@code docker run} invocations. Kept free of
 * process handling so the security flags can be asserted in unit tests.
 */
public final class DockerArguments {
    public static final String MANAGED_LABEL = "waskel.managed=true";

    private DockerArguments() {
    }

    public static List<String> run(ExecutionProperties properties, SandboxTask task, boolean detached) {
        List<String> args = new ArrayList<>();
        args.add(properties.dockerCommand());
        args.add("run");
        args.add("--rm");
        if (detached) {
            args.add("--detach");
        }
        args.add("--name");
        args.add(task.name());
        args.add("--label");
        args.add(MANAGED_LABEL);
        args.add("--label");
        args.add("waskel.run=" + task.runId());
        args.add("--user");
        args.add(properties.containerUser());
        args.add("--init");
        args.add("--cap-drop");
        args.add("ALL");
        args.add("--security-opt");
        args.add("no-new-privileges");
        args.add("--read-only");
        args.add("--tmpfs");
        args.add("/tmp:rw,noexec,nosuid,size=" + properties.tmpfsMegabytes() + "m");
        args.add("--network");
        args.add(task.network());
        args.add("--pids-limit");
        args.add(Integer.toString(properties.pidsLimit()));
        args.add("--cpus");
        args.add(properties.cpus());
        args.add("--memory");
        args.add(properties.memory());
        args.add("--memory-swap");
        args.add(properties.memory());
        for (SandboxMount mount : task.mounts()) {
            args.add("--mount");
            args.add(mountArgument(mount));
        }
        for (Map.Entry<String, String> entry : task.env().entrySet()) {
            args.add("--env");
            args.add(entry.getKey() + "=" + entry.getValue());
        }
        args.add("--entrypoint");
        args.add(task.entrypoint());
        args.add(task.image());
        args.addAll(task.command());
        return List.copyOf(args);
    }

    static String mountArgument(SandboxMount mount) {
        Path host = mount.hostPath();
        String source = host.toString();
        if (source.indexOf(',') >= 0) {
            throw new SandboxException("Mount paths must not contain commas");
        }
        String argument = "type=bind,source=" + source + ",target=" + mount.containerPath();
        return mount.readOnly() ? argument + ",readonly" : argument;
    }
}
