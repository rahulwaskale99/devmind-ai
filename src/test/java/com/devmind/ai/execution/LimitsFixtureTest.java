package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class LimitsFixtureTest {
    @Test
    void snapshotsIgnoreBuildOutput(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Path staleClass = root.resolve("target/classes/Stale.class");
        Files.createDirectories(staleClass.getParent());
        Files.writeString(staleClass, "stale bytecode");

        Set<String> entries = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(LimitsFixture.zip(root, LimitsFixture.Variant.BASELINE)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }

        assertThat(entries).containsExactly("pom.xml");
    }
}
