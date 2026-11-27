package com.devmind.ai.execution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * Host-side scratch directory for one execution run. The source tree is mounted
 * read-only into containers; builds happen in a separate writable work copy so
 * the stored snapshot is never modified.
 */
public record ExecutionWorkspace(Path root, Path sourceDir, Path workDir) implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ExecutionWorkspace.class);

    @Override
    public void close() {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    log.debug("Could not delete workspace path {}: {}", path, ex.getMessage());
                }
            });
        } catch (IOException ex) {
            log.debug("Could not clean workspace {}: {}", root, ex.getMessage());
        }
    }
}
