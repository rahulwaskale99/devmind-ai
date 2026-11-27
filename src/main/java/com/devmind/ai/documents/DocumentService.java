package com.devmind.ai.documents;

import com.devmind.ai.common.DuplicateDocumentException;
import com.devmind.ai.common.InvalidDocumentException;
import com.devmind.ai.common.PageResponse;
import com.devmind.ai.common.ResourceNotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class DocumentService {
    private final DocumentRepository documentRepository;
    private final DocumentParsingService parsingService;
    private final TextChunker textChunker;
    private final ChunkJdbcRepository chunkRepository;
    private final ApplicationEventPublisher eventPublisher;

    public DocumentService(DocumentRepository documentRepository, DocumentParsingService parsingService,
                           TextChunker textChunker, ChunkJdbcRepository chunkRepository,
                           ApplicationEventPublisher eventPublisher) {
        this.documentRepository = documentRepository;
        this.parsingService = parsingService;
        this.textChunker = textChunker;
        this.chunkRepository = chunkRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public DocumentResponse upload(UUID userId, MultipartFile file) {
        DocumentParsingService.ParsedDocument parsed = parsingService.parse(file);
        String hash = sha256(parsed.text());
        documentRepository.findByUserIdAndContentSha256(userId, hash).ifPresent(existing -> {
            throw new DuplicateDocumentException(existing.getId());
        });
        List<TextChunk> chunks = textChunker.chunk(parsed.text());
        if (chunks.isEmpty()) {
            throw new InvalidDocumentException("The document did not produce any text chunks");
        }
        Document document = new Document(
                userId, parsed.filename(), parsed.effectiveContentType(), hash, chunks.size());
        documentRepository.saveAndFlush(document);
        chunkRepository.insertChunks(document.getId(), userId, chunks);
        eventPublisher.publishEvent(new DocumentUploadedEvent(document.getId()));
        return DocumentResponse.from(document);
    }

    @Transactional(readOnly = true)
    public DocumentResponse get(UUID userId, UUID documentId) {
        return DocumentResponse.from(requireDocument(userId, documentId));
    }

    @Transactional(readOnly = true)
    public PageResponse<DocumentResponse> list(UUID userId, Pageable pageable) {
        Page<Document> page = documentRepository.findByUserId(userId, pageable);
        return PageResponse.from(page, DocumentResponse::from);
    }

    @Transactional
    public void delete(UUID userId, UUID documentId) {
        documentRepository.delete(requireDocument(userId, documentId));
    }

    @Transactional
    public DocumentResponse retry(UUID userId, UUID documentId) {
        Document document = requireDocument(userId, documentId);
        if (document.getStatus() != Document.Status.FAILED) {
            throw new InvalidDocumentException("Only failed documents can be retried");
        }
        document.markProcessing();
        Document saved = documentRepository.saveAndFlush(document);
        eventPublisher.publishEvent(new DocumentUploadedEvent(saved.getId()));
        return DocumentResponse.from(saved);
    }

    private Document requireDocument(UUID userId, UUID documentId) {
        return documentRepository.findByIdAndUserId(documentId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
