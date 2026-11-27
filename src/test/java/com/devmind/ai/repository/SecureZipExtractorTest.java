package com.devmind.ai.repository;

import com.devmind.ai.config.RepositoryProperties;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecureZipExtractorTest {
    private final SecureZipExtractor extractor = new SecureZipExtractor(
            new RepositoryProperties(1048576, 2097152, 1024 * 1024, 100, 50, 1024, 5, 8));

    @Test
    void extractsOnlySupportedTextFilesWithTestFlags() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("repo/src/main/java/com/acme/A.java", "package com.acme;\nclass A {\n}\n");
        entries.put("repo/src/test/java/com/acme/ATest.java", "package com.acme;\nclass ATest {\n}\n");
        entries.put("repo/target/ignored/Generated.java", "class Generated {}\n");
        entries.put("repo/logo.png", "binary");

        ExtractedRepository result = extractor.extract(new ByteArrayInputStream(
                RepositoryTestFixtures.zip(entries)));

        assertThat(result.javaFileCount()).isEqualTo(2);
        assertThat(result.files()).extracting(ExtractedFile::path)
                .containsExactly(
                        "repo/src/main/java/com/acme/A.java",
                        "repo/src/test/java/com/acme/ATest.java"
                );
        assertThat(result.files().get(0).test()).isFalse();
        assertThat(result.files().get(1).test()).isTrue();
        assertThat(result.files().get(0).lineCount()).isEqualTo(3);
    }

    @Test
    void rejectsPathTraversalEntries() throws IOException {
        byte[] zip = RepositoryTestFixtures.zip(Map.of("../evil.java", "class Evil {}\n"));

        assertThatThrownBy(() -> extractor.extract(new ByteArrayInputStream(zip)))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("traversal");
    }

    @Test
    void rejectsAbsoluteEntryPaths() throws IOException {
        byte[] zip = RepositoryTestFixtures.zip(Map.of("/tmp/evil.java", "class Evil {}\n"));

        assertThatThrownBy(() -> extractor.extract(new ByteArrayInputStream(zip)))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("absolute");
    }

    @Test
    void rejectsFilesAboveThePerFileLimit() throws IOException {
        SecureZipExtractor small = new SecureZipExtractor(
                new RepositoryProperties(4096, 4096, 32, 100, 50, 1024, 5, 8));
        String content = "class Huge {\n" + "// padding\n".repeat(20) + "}\n";

        assertThatThrownBy(() -> small.extract(new ByteArrayInputStream(
                RepositoryTestFixtures.zip(Map.of("repo/Huge.java", content)))))
                .isInstanceOf(InvalidRepositoryException.class)
                .hasMessageContaining("per-file size limit");
    }
}
