package com.devmind.ai.replay;

import com.devmind.ai.config.RepositoryProperties;
import com.devmind.ai.repository.ExtractedFile;
import com.devmind.ai.repository.ExtractedRepository;
import com.devmind.ai.repository.InvalidRepositoryException;
import com.devmind.ai.repository.SecureZipExtractor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/**
 * Validates a replay source snapshot before it is persisted. Snapshots are
 * untrusted archives; extraction reuses the same bounded, path-safe extractor
 * as repository ingestion.
 */
@Component
public class SourceSnapshotValidator {
    private final SecureZipExtractor zipExtractor;
    private final RepositoryProperties properties;

    public SourceSnapshotValidator(SecureZipExtractor zipExtractor, RepositoryProperties properties) {
        this.zipExtractor = zipExtractor;
        this.properties = properties;
    }

    public ValidatedSnapshot validate(String originalFilename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new InvalidRepositoryException("A non-empty ZIP snapshot is required");
        }
        if (content.length > properties.maxArchiveSize()) {
            throw new InvalidRepositoryException("ZIP snapshot exceeds the configured size limit");
        }
        if (content.length < 4 || content[0] != 'P' || content[1] != 'K' || content[2] != 3 || content[3] != 4) {
            throw new InvalidRepositoryException("Snapshot is not a ZIP archive");
        }
        String filename = cleanFilename(originalFilename);
        ExtractedRepository extracted;
        try (InputStream input = new ByteArrayInputStream(content)) {
            extracted = zipExtractor.extract(input);
        } catch (IOException ex) {
            throw new InvalidRepositoryException("ZIP snapshot could not be read");
        }
        Optional<ExtractedFile> rootPom = extracted.files().stream()
                .filter(file -> "pom.xml".equals(fileName(file.path())))
                .min(Comparator.comparingInt(file -> depth(file.path())));
        if (rootPom.isEmpty()) {
            throw new InvalidRepositoryException("Snapshot must contain a Maven pom.xml");
        }
        return new ValidatedSnapshot(filename, sha256(content), content.length,
                extracted.files().size(), rootPom.get().path(), projectRoot(rootPom.get().path()));
    }

    private String cleanFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return "snapshot.zip";
        }
        String basename = originalFilename.replace('\\', '/');
        basename = basename.substring(basename.lastIndexOf('/') + 1);
        if (!basename.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new InvalidRepositoryException("Only ZIP snapshots are supported");
        }
        return basename.length() > 255 ? basename.substring(basename.length() - 255) : basename;
    }

    private String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private int depth(String path) {
        int count = 0;
        for (int index = 0; index < path.length(); index++) {
            if (path.charAt(index) == '/') {
                count++;
            }
        }
        return count;
    }

    private String projectRoot(String pomPath) {
        int slash = pomPath.lastIndexOf('/');
        return slash < 0 ? "" : pomPath.substring(0, slash);
    }

    private String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    public record ValidatedSnapshot(
            String originalFilename,
            String sha256,
            long sizeBytes,
            int fileCount,
            String rootPomPath,
            String projectRoot
    ) {
    }
}
