package com.devmind.ai.repository;

import com.devmind.ai.config.RepositoryProperties;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class SecureZipExtractor {
    private static final Set<String> IGNORED_SEGMENTS = Set.of(
            ".git", ".gradle", ".idea", ".settings", ".vscode", "__MACOSX",
            "target", "build", "out", "node_modules"
    );
    private static final Map<String, String> LANGUAGE_BY_EXTENSION = Map.ofEntries(
            Map.entry("java", "java"),
            Map.entry("xml", "xml"),
            Map.entry("yml", "yaml"),
            Map.entry("yaml", "yaml"),
            Map.entry("properties", "properties"),
            Map.entry("sql", "sql"),
            Map.entry("json", "json"),
            Map.entry("gradle", "gradle"),
            Map.entry("kts", "kotlin"),
            Map.entry("md", "markdown"),
            Map.entry("txt", "text")
    );

    private final RepositoryProperties properties;

    public SecureZipExtractor(RepositoryProperties properties) {
        this.properties = properties;
    }

    public ExtractedRepository extract(InputStream archive) {
        List<ExtractedFile> files = new ArrayList<>();
        Map<String, Boolean> seenPaths = new HashMap<>();
        long totalUncompressed = 0;
        int entries = 0;
        int javaFiles = 0;

        try (ZipInputStream zip = new ZipInputStream(archive, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > properties.maxEntries()) {
                    throw new InvalidRepositoryException("Archive contains too many entries");
                }
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                String path = normalizePath(entry.getName());
                boolean ignored = isIgnored(path);
                String extension = extensionOf(path);
                String language = LANGUAGE_BY_EXTENSION.get(extension);
                if (ignored || language == null) {
                    totalUncompressed = drain(zip, totalUncompressed);
                    zip.closeEntry();
                    continue;
                }
                if (seenPaths.putIfAbsent(path, Boolean.TRUE) != null) {
                    throw new InvalidRepositoryException("Archive contains duplicate path: " + path);
                }
                if (entry.getSize() > properties.maxFileSize()) {
                    throw new InvalidRepositoryException("File exceeds the per-file size limit: " + path);
                }
                byte[] bytes = readBounded(zip, path, totalUncompressed);
                totalUncompressed += bytes.length;
                String content = decodeUtf8(bytes, path);
                boolean test = isTestPath(path);
                if ("java".equals(language)) {
                    javaFiles++;
                    if (javaFiles > properties.maxJavaFiles()) {
                        throw new InvalidRepositoryException("Archive contains too many Java files");
                    }
                }
                files.add(new ExtractedFile(
                        path,
                        language,
                        content,
                        bytes.length,
                        countLines(content),
                        sha256(bytes),
                        test
                ));
                zip.closeEntry();
            }
        } catch (IOException ex) {
            throw new InvalidRepositoryException("Archive is not a readable ZIP file");
        }

        if (files.isEmpty()) {
            throw new InvalidRepositoryException("Archive contains no supported source or configuration files");
        }
        return new ExtractedRepository(List.copyOf(files), javaFiles);
    }

    private String normalizePath(String entryName) {
        if (entryName == null || entryName.isBlank()) {
            throw new InvalidRepositoryException("Archive contains an entry with an empty path");
        }
        String path = entryName.replace('\\', '/');
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.startsWith("/") || path.startsWith("//") || path.matches("^[A-Za-z]:.*")) {
            throw new InvalidRepositoryException("Archive contains an absolute entry path");
        }
        if (path.indexOf('\0') >= 0) {
            throw new InvalidRepositoryException("Archive contains an invalid entry path");
        }
        if (path.length() > properties.maxPathLength()) {
            throw new InvalidRepositoryException("Archive contains an entry path that is too long");
        }
        String[] segments = path.split("/", -1);
        for (String segment : segments) {
            if (segment.isEmpty() || ".".equals(segment)) {
                throw new InvalidRepositoryException("Archive contains an invalid entry path");
            }
            if ("..".equals(segment)) {
                throw new InvalidRepositoryException("Archive contains a path traversal entry");
            }
        }
        return path;
    }

    private boolean isIgnored(String path) {
        String[] segments = path.split("/");
        for (String segment : segments) {
            if (segment.startsWith(".") || IGNORED_SEGMENTS.contains(segment.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean isTestPath(String path) {
        String normalized = path.startsWith("src/test/") ? path : "/" + path;
        return normalized.startsWith("src/test/") || normalized.contains("/src/test/");
    }

    private String extensionOf(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash || dot == path.length() - 1) {
            return "";
        }
        return path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private long drain(InputStream input, long totalUncompressed) throws IOException {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            totalUncompressed += read;
            if (totalUncompressed > properties.maxUncompressedSize()) {
                throw new InvalidRepositoryException("Archive expands beyond the uncompressed size limit");
            }
        }
        return totalUncompressed;
    }

    private byte[] readBounded(InputStream input, String path, long alreadyRead) throws IOException {
        long limit = Math.min(properties.maxFileSize(), properties.maxUncompressedSize() - alreadyRead);
        if (limit <= 0) {
            throw new InvalidRepositoryException("Archive expands beyond the uncompressed size limit");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(limit, 65536));
        byte[] buffer = new byte[8192];
        long fileBytes = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            fileBytes += read;
            if (fileBytes > properties.maxFileSize()) {
                throw new InvalidRepositoryException("File exceeds the per-file size limit: " + path);
            }
            if (fileBytes > limit) {
                throw new InvalidRepositoryException("Archive expands beyond the uncompressed size limit");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private String decodeUtf8(byte[] bytes, String path) {
        try {
            String content = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            if (content.indexOf('\0') >= 0) {
                throw new InvalidRepositoryException("Binary content is not supported: " + path);
            }
            return content;
        } catch (CharacterCodingException ex) {
            throw new InvalidRepositoryException("Source file is not valid UTF-8: " + path);
        }
    }

    private int countLines(String content) {
        if (content.isEmpty()) {
            return 0;
        }
        return (int) content.lines().count();
    }

    private String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
