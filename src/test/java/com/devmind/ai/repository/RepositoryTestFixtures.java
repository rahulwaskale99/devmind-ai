package com.devmind.ai.repository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class RepositoryTestFixtures {
    private RepositoryTestFixtures() {
    }

    static List<StoredRepositoryFile> storedPaymentService() throws IOException {
        Path root = fixtureRoot();
        List<StoredRepositoryFile> files = new ArrayList<>();
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).sorted(Comparator.naturalOrder()).toList()) {
                String relative = "payment-service/" + root.relativize(path).toString().replace('\\', '/');
                String content = Files.readString(path, StandardCharsets.UTF_8);
                files.add(new StoredRepositoryFile(
                        UUID.randomUUID(),
                        relative,
                        language(relative),
                        relative.contains("/src/test/"),
                        (int) content.lines().count(),
                        content
                ));
            }
        }
        return files;
    }

    static byte[] paymentServiceZip() throws IOException {
        Path root = fixtureRoot();
        Map<String, String> entries = new LinkedHashMap<>();
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).sorted(Comparator.naturalOrder()).toList()) {
                String relative = "payment-service/" + root.relativize(path).toString().replace('\\', '/');
                entries.put(relative, Files.readString(path, StandardCharsets.UTF_8));
            }
        }
        return zip(entries);
    }

    static byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    static String language(String path) {
        int dot = path.lastIndexOf('.');
        String extension = dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (extension) {
            case "java" -> "java";
            case "xml" -> "xml";
            case "yml", "yaml" -> "yaml";
            case "properties" -> "properties";
            case "md" -> "markdown";
            default -> "text";
        };
    }

    private static Path fixtureRoot() throws IOException {
        try {
            return Path.of(RepositoryTestFixtures.class.getClassLoader()
                    .getResource("fixtures/payment-service").toURI());
        } catch (URISyntaxException ex) {
            throw new IOException("Fixture directory is not a file path", ex);
        }
    }
}
