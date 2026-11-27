package com.devmind.ai.execution;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds snapshots of the plain-Java limits-service fixture. Variants are
 * derived by replacing exact source snippets so every mutation stays visible.
 */
final class LimitsFixture {
    static final String SERVICE = "src/main/java/com/waskel/limits/DailyLimitService.java";
    static final String APP = "src/main/java/com/waskel/limits/LimitsApplication.java";
    static final String TEST = "src/test/java/com/waskel/limits/DailyLimitServiceTest.java";

    enum Variant {
        BASELINE,
        LIMIT_500,
        LIMIT_500_SLOW_TEST,
        COMPILE_ERROR,
        SERVER_NOT_STARTED
    }

    private LimitsFixture() {
    }

    static byte[] zip(Variant variant) throws IOException {
        return zip(fixtureRoot(), variant);
    }

    static byte[] zip(Path root, Variant variant) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        Path buildOutput = root.resolve("target");
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile)
                    .filter(path -> !path.startsWith(buildOutput))
                    .sorted(Comparator.naturalOrder()).toList()) {
                String relative = root.relativize(path).toString().replace('\\', '/');
                entries.put(relative, Files.readString(path, StandardCharsets.UTF_8));
            }
        }
        switch (variant) {
            case BASELINE -> {
            }
            case LIMIT_500, LIMIT_500_SLOW_TEST -> entries.put(SERVICE,
                    replace(entries.get(SERVICE), "DAILY_LIMIT = 1000;", "DAILY_LIMIT = 500;"));
            case COMPILE_ERROR -> entries.put(SERVICE,
                    replace(entries.get(SERVICE), "DAILY_LIMIT = 1000;", "DAILY_LIMIT = \"broken\";"));
            case SERVER_NOT_STARTED -> entries.put(APP,
                    replace(entries.get(APP), "server.start();", "// the server is intentionally not started"));
            default -> throw new IllegalStateException("Unhandled variant " + variant);
        }
        if (variant == Variant.LIMIT_500_SLOW_TEST) {
            entries.put(TEST, slowTest(entries.get(TEST)));
        }
        return zip(entries);
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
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

    static String randomSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String slowTest(String content) {
        return replace(content,
                "    void keepsDailyLimitAtOneThousand() {",
                "    void keepsDailyLimitAtOneThousand() throws InterruptedException {\n"
                        + "        Thread.sleep(120_000);");
    }

    private static String replace(String content, String target, String replacement) {
        if (!content.contains(target)) {
            throw new AssertionError("Fixture snippet not found: " + target);
        }
        return content.replace(target, replacement);
    }

    private static Path fixtureRoot() throws IOException {
        try {
            return Path.of(LimitsFixture.class.getClassLoader()
                    .getResource("fixtures/limits-service").toURI());
        } catch (URISyntaxException ex) {
            throw new IOException("Fixture directory is not a file path", ex);
        }
    }
}
