package com.devmind.ai.execution;

import com.devmind.ai.config.RepositoryProperties;
import com.devmind.ai.repository.InvalidRepositoryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Materialises a stored snapshot into a fresh scratch directory. Unlike the
 * analysis extractor this keeps every archive entry so builds see the exact
 * source tree, while still enforcing the same path-safety and size bounds.
 */
@Component
public class ExecutionWorkspaceFactory {
    private static final Logger log = LoggerFactory.getLogger(ExecutionWorkspaceFactory.class);

    private final RepositoryProperties repositoryProperties;
    private final Path baseDirectory;

    @Autowired
    public ExecutionWorkspaceFactory(RepositoryProperties repositoryProperties) {
        this(repositoryProperties, null);
    }

    ExecutionWorkspaceFactory(RepositoryProperties repositoryProperties, Path baseDirectory) {
        this.repositoryProperties = repositoryProperties;
        this.baseDirectory = baseDirectory;
    }

    public ExecutionWorkspace prepare(UUID runId, UUID versionId, byte[] archive) {
        Path root;
        try {
            root = baseDirectory == null
                    ? Files.createTempDirectory("waskel-" + runId + "-")
                    : Files.createTempDirectory(baseDirectory, "waskel-" + runId + "-");
        } catch (IOException ex) {
            throw new SandboxException("Could not create execution workspace", ex);
        }
        Path source = root.resolve("source");
        Path work = root.resolve("work");
        Path dependencyCache = root.resolve("m2");
        try {
            Files.createDirectories(source);
            Files.createDirectories(work);
            Files.createDirectories(dependencyCache);
            extract(archive, source);
            if (!Files.isRegularFile(source.resolve("pom.xml"))) {
                throw new InvalidRepositoryException("Execution source requires a pom.xml at the archive root");
            }
            makeWritable(work);
            makeWritable(dependencyCache);
            makeReadableTree(root, source);
            log.debug("Prepared workspace {} for version {}", root, versionId);
            return new ExecutionWorkspace(root, source, work, dependencyCache);
        } catch (IOException | RuntimeException ex) {
            try {
                delete(root);
            } catch (RuntimeException cleanupFailure) {
                throw new SandboxException("Could not prepare execution workspace and cleanup failed: "
                        + cleanupFailure.getMessage(), ex);
            }
            if (ex instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new SandboxException("Could not prepare execution workspace", ex);
        }
    }

    public void delete(Path directory) {
        if (directory == null) {
            return;
        }
        try (var walk = Files.walk(directory)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    throw new SandboxException("Could not delete workspace path " + path, ex);
                }
            });
        } catch (IOException ex) {
            throw new SandboxException("Could not clean workspace " + directory, ex);
        }
        if (Files.exists(directory)) {
            throw new SandboxException("Workspace still exists after cleanup: " + directory);
        }
    }

    private void extract(byte[] archive, Path target) throws IOException {
        int entries = 0;
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > repositoryProperties.maxEntries()) {
                    throw new InvalidRepositoryException("Archive contains too many entries");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String path = safePath(entry.getName());
                byte[] bytes = readBounded(zip, total);
                total += bytes.length;
                Path file = target.resolve(path).normalize();
                if (!file.startsWith(target)) {
                    throw new InvalidRepositoryException("Archive contains a path traversal entry");
                }
                Files.createDirectories(file.getParent());
                Files.write(file, bytes);
                zip.closeEntry();
            }
        }
        if (entries == 0) {
            throw new InvalidRepositoryException("Archive is empty");
        }
    }

    private byte[] readBounded(InputStream input, long alreadyRead) throws IOException {
        long limit = Math.min(repositoryProperties.maxFileSize(),
                repositoryProperties.maxUncompressedSize() - alreadyRead);
        if (limit <= 0) {
            throw new InvalidRepositoryException("Archive expands beyond the uncompressed size limit");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int read;
        long fileBytes = 0;
        while ((read = input.read(buffer)) != -1) {
            fileBytes += read;
            if (fileBytes > repositoryProperties.maxFileSize() || fileBytes > limit) {
                throw new InvalidRepositoryException("Archive entry exceeds the configured size limit");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private String safePath(String entryName) {
        if (entryName == null || entryName.isBlank()) {
            throw new InvalidRepositoryException("Archive contains an entry with an empty path");
        }
        String path = entryName.replace('\\', '/');
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*") || path.indexOf('\0') >= 0) {
            throw new InvalidRepositoryException("Archive contains an absolute entry path");
        }
        if (path.length() > repositoryProperties.maxPathLength()) {
            throw new InvalidRepositoryException("Archive contains an entry path that is too long");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment)) {
                throw new InvalidRepositoryException("Archive contains an invalid entry path");
            }
            if ("..".equals(segment)) {
                throw new InvalidRepositoryException("Archive contains a path traversal entry");
            }
        }
        return path;
    }

    private void makeWritable(Path directory) {
        try {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException ex) {
            log.debug("Workspace permissions left to the host filesystem defaults: {}", ex.getMessage());
        } catch (IOException ex) {
            throw new SandboxException("Could not secure workspace permissions", ex);
        }
    }

    private void makeReadableTree(Path root, Path source) throws IOException {
        try {
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
            try (var walk = Files.walk(source)) {
                for (Path path : walk.toList()) {
                    Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(
                            Files.isDirectory(path) ? "rwx------" : "rw-------"));
                }
            }
        } catch (UnsupportedOperationException ex) {
            log.debug("Source permissions left to the host filesystem defaults: {}", ex.getMessage());
        }
    }
}
