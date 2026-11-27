package com.devmind.ai.documents;

import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.config.IngestionProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IngestionServiceTest {
    @Mock DocumentRepository documentRepository;
    @Mock ChunkJdbcRepository chunkRepository;
    @Mock EmbeddingModel embeddingModel;

    private IngestionService service;
    private Document document;
    private UUID documentId;

    @BeforeEach
    void setUp() {
        service = new IngestionService(documentRepository, chunkRepository, embeddingModel,
                new IngestionProperties(100, 20, 32, 4096));
        documentId = UUID.randomUUID();
        document = new Document(UUID.randomUUID(), "security.md", "text/markdown", "hash", 1);
        ReflectionTestUtils.setField(document, "id", documentId);
        when(documentRepository.findById(documentId)).thenReturn(Optional.of(document));
    }

    @Test
    void embedsPendingChunksAndMarksReady() {
        ChunkJdbcRepository.PendingChunk pending = new ChunkJdbcRepository.PendingChunk(UUID.randomUUID(), "JWT auth");
        when(chunkRepository.findPendingChunks(documentId))
                .thenReturn(List.of(pending))
                .thenReturn(List.of());
        when(embeddingModel.embed(ArgumentMatchers.<String>anyList())).thenReturn(List.of(new float[1536]));
        when(chunkRepository.updateEmbedding(pending.id(), new float[1536])).thenReturn(1);
        when(documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.READY, null)).thenReturn(1);

        service.processDocument(documentId);

        verify(documentRepository).transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.READY, null);
        verify(documentRepository, never()).save(any());
    }

    @Test
    void marksDocumentFailedWhenProviderFails() {
        when(chunkRepository.findPendingChunks(documentId))
                .thenReturn(List.of(new ChunkJdbcRepository.PendingChunk(UUID.randomUUID(), "JWT auth")));
        when(embeddingModel.embed(ArgumentMatchers.<String>anyList())).thenThrow(new AiProviderException("provider unavailable"));
        when(documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.FAILED, "INGESTION_FAILED")).thenReturn(1);

        service.processDocument(documentId);

        verify(documentRepository).transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.FAILED, "INGESTION_FAILED");
        verify(documentRepository, never()).save(any());
    }

    @Test
    void doesNotResurrectDocumentDeletedDuringIngestion() {
        ChunkJdbcRepository.PendingChunk pending = new ChunkJdbcRepository.PendingChunk(UUID.randomUUID(), "JWT auth");
        when(chunkRepository.findPendingChunks(documentId))
                .thenReturn(List.of(pending))
                .thenReturn(List.of());
        when(embeddingModel.embed(ArgumentMatchers.<String>anyList())).thenReturn(List.of(new float[1536]));
        when(documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.READY, null)).thenReturn(0);

        service.processDocument(documentId);

        verify(documentRepository).transitionStatus(documentId, Document.Status.PROCESSING,
                Document.Status.READY, null);
        verify(documentRepository, never()).save(any());
    }
}
