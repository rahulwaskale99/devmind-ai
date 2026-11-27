package com.devmind.ai.execution;

import com.devmind.ai.config.RepositoryProperties;
import com.devmind.ai.repository.InvalidRepositoryException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionWorkspaceFactoryTest {
    private final ExecutionWorkspaceFactory factory =
            new ExecutionWorkspaceFactory(new RepositoryProperties(
                    26214400, 52428800, 1048576, 5000, 2000, 1024, 5, 8));

    @Test
    void extractsEveryEntryAndSeparatesSourceFromWritableWorkDir() throws IOException {
        byte[] archive = zip(Map.of(
                "pom.xml", "<project/>",
                "src/main/java/com/example/App.java", "class App {}",
                "src/main/resources/data.csv", "a,b\n1,2\n"));

        try (ExecutionWorkspace workspace = factory.prepare(UUID.randomUUID(), UUID.randomUUID(), archive)) {
            assertThat(workspace.sourceDir().resolve("pom.xml")).hasContent("<project/>");
            assertThat(workspace.sourceDir().resolve("src/main/resources/data.csv")).exists();
            assertThat(workspace.workDir()).isEmptyDirectory();
            assertThat(workspace.dependencyCache()).isEmptyDirectory();
            assertThat(workspace.dependencyCache()).startsWith(workspace.root());
            assertThat(workspace.root()).exists();
            if (Files.getFileStore(workspace.root()).supportsFileAttributeView("posix")) {
                var ownerOnly = PosixFilePermissions.fromString("rwx------");
                var ownerReadWrite = PosixFilePermissions.fromString("rw-------");
                assertThat(Files.getPosixFilePermissions(workspace.root())).isEqualTo(ownerOnly);
                assertThat(Files.getPosixFilePermissions(workspace.workDir())).isEqualTo(ownerOnly);
                assertThat(Files.getPosixFilePermissions(workspace.dependencyCache())).isEqualTo(ownerOnly);
                assertThat(Files.getPosixFilePermissions(workspace.sourceDir().resolve("pom.xml")))
                        .isEqualTo(ownerReadWrite);
            }

            Files.writeString(workspace.workDir().resolve("build.log"), "work output");
            assertThat(workspace.sourceDir().resolve("build.log")).doesNotExist();
        }
    }

    @Test
    void rejectsArchivesWithoutRootPom() throws IOException {
        byte[] archive = zip(Map.of("src/main/java/App.java", "class App {}"));

        assertThatThrownBy(() -> factory.prepare(UUID.randomUUID(), UUID.randomUUID(), archive))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("pom.xml");
    }

    @Test
    void rejectsPathTraversalEntries() throws IOException {
        byte[] archive = zip(Map.of("pom.xml", "<project/>", "../escape.txt", "nope"));

        assertThatThrownBy(() -> factory.prepare(UUID.randomUUID(), UUID.randomUUID(), archive))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("traversal");
    }

    @Test
    void removesScratchDirectoryAfterClose() throws IOException {
        byte[] archive = zip(Map.of("pom.xml", "<project/>"));
        ExecutionWorkspace workspace = factory.prepare(UUID.randomUUID(), UUID.randomUUID(), archive);
        Path root = workspace.root();

        workspace.close();

        assertThat(root).doesNotExist();
    }

    @Test
    void leavesNoWorkspaceBehindWhenPreparationFails(@TempDir Path base) throws IOException {
        ExecutionWorkspaceFactory isolated = new ExecutionWorkspaceFactory(
                new RepositoryProperties(26214400, 52428800, 1048576, 5000, 2000, 1024, 5, 8), base);
        byte[] archive = zip(Map.of("src/main/java/App.java", "class App {}"));

        assertThatThrownBy(() -> isolated.prepare(UUID.randomUUID(), UUID.randomUUID(), archive))
                .isInstanceOf(InvalidRepositoryException.class);
        try (var listing = Files.list(base)) {
            assertThat(listing).isEmpty();
        }
    }

    private byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
