package com.devmind.ai.repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

final class TempSourceWorkspace implements AutoCloseable {
    private final Path root;

    private TempSourceWorkspace(Path root) {
        this.root = root;
    }

    static TempSourceWorkspace create(List<StoredRepositoryFile> files) {
        try {
            Path root = Files.createTempDirectory("devmind-repository-");
            setOwnerOnlyPermissions(root);
            TempSourceWorkspace workspace = new TempSourceWorkspace(root);
            for (StoredRepositoryFile file : files) {
                if ("java".equals(file.language())) {
                    workspace.write(file);
                }
            }
            return workspace;
        } catch (IOException ex) {
            throw new RepositoryAnalysisException("SOURCE_WORKSPACE_FAILED",
                    "Could not prepare a temporary source workspace", ex);
        }
    }

    Path root() {
        return root;
    }

    Path resolve(String relativePath) {
        Path resolved = root.resolve(relativePath).normalize();
        if (!resolved.startsWith(root)) {
            throw new RepositoryAnalysisException("UNSAFE_SOURCE_PATH",
                    "Repository contains an unsafe source path");
        }
        return resolved;
    }

    private void write(StoredRepositoryFile file) throws IOException {
        Path target = resolve(file.path());
        Files.createDirectories(target.getParent());
        Files.writeString(target, file.content(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static void setOwnerOnlyPermissions(Path directory) {
        try {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows ACLs already restrict the per-user temporary directory.
        }
    }

    @Override
    public void close() {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // Best-effort cleanup; content was already persisted before analysis.
        }
    }
}
