package com.devmind.ai.repository;

import com.devmind.ai.common.PageResponse;
import com.devmind.ai.common.ResourceNotFoundException;
import com.devmind.ai.config.RepositoryProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
public class RepositoryIngestionService {
    private final RepositoryProjectRepository projectRepository;
    private final RepositoryFileJdbcRepository fileRepository;
    private final SecureZipExtractor zipExtractor;
    private final RepositoryProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;

    public RepositoryIngestionService(RepositoryProjectRepository projectRepository,
                                      RepositoryFileJdbcRepository fileRepository,
                                      SecureZipExtractor zipExtractor,
                                      RepositoryProperties properties,
                                      TransactionTemplate transactionTemplate,
                                      ApplicationEventPublisher eventPublisher) {
        this.projectRepository = projectRepository;
        this.fileRepository = fileRepository;
        this.zipExtractor = zipExtractor;
        this.properties = properties;
        this.transactionTemplate = transactionTemplate;
        this.eventPublisher = eventPublisher;
    }

    public RepositoryResponse upload(UUID userId, MultipartFile archive) {
        String originalFilename = validateArchive(archive);
        String sha256 = archiveSha256(archive);
        ExtractedRepository extracted = extract(archive);
        if (extracted.javaFileCount() == 0) {
            throw new InvalidRepositoryException("Archive contains no Java source files");
        }

        RepositoryProject project = new RepositoryProject(
                userId,
                repositoryName(originalFilename),
                originalFilename,
                sha256,
                archive.getSize(),
                extracted.files().size(),
                extracted.javaFileCount()
        );
        transactionTemplate.executeWithoutResult(status -> {
            projectRepository.saveAndFlush(project);
            fileRepository.insertAll(project.getId(), extracted.files());
            eventPublisher.publishEvent(new RepositoryUploadedEvent(project.getId()));
        });
        return RepositoryResponse.from(project);
    }

    public PageResponse<RepositoryResponse> list(UUID userId, Pageable pageable) {
        Page<RepositoryProject> page = projectRepository.findByUserId(userId, pageable);
        return PageResponse.from(page, RepositoryResponse::from);
    }

    public RepositoryResponse get(UUID userId, UUID projectId) {
        return RepositoryResponse.from(requireProject(userId, projectId));
    }

    @Transactional
    public void delete(UUID userId, UUID projectId) {
        RepositoryProject project = requireProject(userId, projectId);
        projectRepository.delete(project);
    }

    @Transactional
    public RepositoryResponse retry(UUID userId, UUID projectId) {
        RepositoryProject project = requireProject(userId, projectId);
        if (project.getStatus() == RepositoryProject.Status.PROCESSING) {
            throw new RepositoryStateException("REPOSITORY_BUSY", "Repository analysis is already running");
        }
        int updated = projectRepository.restartAnalysis(
                projectId,
                RepositoryProject.Status.PROCESSING,
                RepositoryProject.Status.READY,
                RepositoryProject.Status.FAILED
        );
        if (updated == 0) {
            throw new RepositoryStateException("REPOSITORY_BUSY", "Repository analysis is already running");
        }
        eventPublisher.publishEvent(new RepositoryUploadedEvent(projectId));
        return RepositoryResponse.from(requireProject(userId, projectId));
    }

    private RepositoryProject requireProject(UUID userId, UUID projectId) {
        return projectRepository.findByIdAndUserId(projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found"));
    }

    private String validateArchive(MultipartFile archive) {
        if (archive == null || archive.isEmpty()) {
            throw new InvalidRepositoryException("A non-empty ZIP archive is required");
        }
        if (archive.getSize() > properties.maxArchiveSize()) {
            throw new InvalidRepositoryException("ZIP archive exceeds the configured size limit");
        }
        String filename = archive.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new InvalidRepositoryException("ZIP archive must have a filename");
        }
        String basename = filename.replace('\\', '/');
        basename = basename.substring(basename.lastIndexOf('/') + 1);
        if (!basename.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new InvalidRepositoryException("Only ZIP archives are supported");
        }
        try (InputStream input = archive.getInputStream()) {
            byte[] magic = input.readNBytes(4);
            if (magic.length < 4 || magic[0] != 'P' || magic[1] != 'K' || magic[2] != 3 || magic[3] != 4) {
                throw new InvalidRepositoryException("File is not a ZIP archive");
            }
        } catch (IOException ex) {
            throw new InvalidRepositoryException("ZIP archive could not be read");
        }
        return basename;
    }

    private ExtractedRepository extract(MultipartFile archive) {
        try (InputStream input = archive.getInputStream()) {
            return zipExtractor.extract(input);
        } catch (IOException ex) {
            throw new InvalidRepositoryException("ZIP archive could not be read");
        }
    }

    private String archiveSha256(MultipartFile archive) {
        try (InputStream input = archive.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException ex) {
            throw new InvalidRepositoryException("ZIP archive could not be read");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private String repositoryName(String filename) {
        String name = filename.substring(0, filename.length() - 4);
        name = name.replaceAll("\\p{Cntrl}", "_").trim();
        if (name.isEmpty()) {
            name = "repository";
        }
        return name.length() > 200 ? name.substring(0, 200) : name;
    }
}
