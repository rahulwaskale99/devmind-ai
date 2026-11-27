package com.devmind.ai.execution;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Host-side scratch directory for one execution run. The source tree is mounted
 * read-only into containers; builds happen in a separate writable work copy so
 * the stored snapshot is never modified.
 */
public record ExecutionWorkspace(Path root, Path sourceDir, Path workDir, Path dependencyCache)
        implements AutoCloseable {

    @Override
    public void close() {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    throw new SandboxException("Could not delete workspace path " + path, ex);
                }
            });
        } catch (IOException ex) {
            throw new SandboxException("Could not clean workspace " + root, ex);
        }
        if (Files.exists(root)) {
            throw new SandboxException("Workspace still exists after cleanup: " + root);
        }
    }
}
