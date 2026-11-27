package com.devmind.ai.documents;

import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.config.IngestionProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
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
        when(chunkRepository.findPendingChunks(documentId)).thenReturn(List.of(pending), List.of());
        when(embeddingModel.embed(anyList())).thenReturn(List.of(new float[1536]));
        when(chunkRepository.updateEmbedding(pending.id(), new float[1536])).thenReturn(1);

        service.processDocument(documentId);

        assertThat(document.getStatus()).isEqualTo(Document.Status.READY);
        verify(documentRepository).save(document);
    }

    @Test
    void marksDocumentFailedWhenProviderFails() {
        when(chunkRepository.findPendingChunks(documentId))
                .thenReturn(List.of(new ChunkJdbcRepository.PendingChunk(UUID.randomUUID(), "JWT auth")));
        when(embeddingModel.embed(anyList())).thenThrow(new AiProviderException("provider unavailable"));

        service.processDocument(documentId);

        assertThat(document.getStatus()).isEqualTo(Document.Status.FAILED);
        assertThat(document.getErrorCode()).isEqualTo("INGESTION_FAILED");
        verify(documentRepository).save(document);
    }
}
