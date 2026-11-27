package com.devmind.ai.replay;

import com.devmind.ai.config.RepositoryProperties;
import com.devmind.ai.repository.InvalidRepositoryException;
import com.devmind.ai.repository.SecureZipExtractor;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceSnapshotValidatorTest {
    private final RepositoryProperties properties = new RepositoryProperties(
            26_214_400, 52_428_800, 1_048_576, 5_000, 2_000, 1_024, 5, 8);
    private final SourceSnapshotValidator validator =
            new SourceSnapshotValidator(new SecureZipExtractor(properties), properties);

    @Test
    void acceptsArchiveWithRootPomAndReturnsProjectRoot() throws IOException {
        byte[] archive = zip(Map.of(
                "limits-service/pom.xml", "<project/>",
                "limits-service/src/main/java/com/acme/Limit.java", "package com.acme; class Limit {}"));

        SourceSnapshotValidator.ValidatedSnapshot snapshot = validator.validate("limits.zip", archive);

        assertThat(snapshot.originalFilename()).isEqualTo("limits.zip");
        assertThat(snapshot.rootPomPath()).isEqualTo("limits-service/pom.xml");
        assertThat(snapshot.projectRoot()).isEqualTo("limits-service");
        assertThat(snapshot.fileCount()).isEqualTo(2);
        assertThat(snapshot.sha256()).hasSize(64);
    }

    @Test
    void acceptsPomAtArchiveRoot() throws IOException {
        byte[] archive = zip(Map.of("pom.xml", "<project/>"));

        SourceSnapshotValidator.ValidatedSnapshot snapshot = validator.validate("root.zip", archive);

        assertThat(snapshot.projectRoot()).isEmpty();
    }

    @Test
    void rejectsArchiveWithoutPom() throws IOException {
        byte[] archive = zip(Map.of("docs-service/README.md", "# Docs"));

        assertThatThrownBy(() -> validator.validate("docs.zip", archive))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("pom.xml");
    }

    @Test
    void rejectsNonZipPayload() {
        assertThatThrownBy(() -> validator.validate("fake.zip", "not a zip".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("not a ZIP");
    }

    @Test
    void rejectsEmptyPayloadAndUnsupportedName() throws IOException {
        assertThatThrownBy(() -> validator.validate("empty.zip", new byte[0]))
                .isInstanceOf(InvalidRepositoryException.class);

        byte[] archive = zip(Map.of("pom.xml", "<project/>"));
        assertThatThrownBy(() -> validator.validate("archive.tar", archive))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("ZIP");
    }

    private static byte[] zip(Map<String, String> entries) throws IOException {
        Map<String, String> ordered = new LinkedHashMap<>(entries);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : ordered.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
