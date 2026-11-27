package com.devmind.ai.documents;

import com.devmind.ai.ai.VectorDimensions;
import com.devmind.ai.config.IngestionProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.UUID;

@Service
public class IngestionService {
    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final DocumentRepository documentRepository;
    private final ChunkJdbcRepository chunkRepository;
    private final EmbeddingModel embeddingModel;
    private final int batchSize;

    public IngestionService(DocumentRepository documentRepository, ChunkJdbcRepository chunkRepository,
                            EmbeddingModel embeddingModel, IngestionProperties properties) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.embeddingModel = embeddingModel;
        this.batchSize = properties.embeddingBatchSize();
    }

    @Async("ingestionExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleUploadedDocument(DocumentUploadedEvent event) {
        processDocument(event.documentId());
    }

    @Async("ingestionExecutor")
    public void processAsync(UUID documentId) {
        processDocument(documentId);
    }

    void processDocument(UUID documentId) {
        try {
            Document document = documentRepository.findById(documentId).orElse(null);
            if (document == null || document.getStatus() != Document.Status.PROCESSING) {
                return;
            }
            List<ChunkJdbcRepository.PendingChunk> pending = chunkRepository.findPendingChunks(documentId);
            if (pending.isEmpty()) {
                documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                        Document.Status.READY, null);
                return;
            }
            for (int offset = 0; offset < pending.size(); offset += batchSize) {
                List<ChunkJdbcRepository.PendingChunk> batch = pending.subList(offset, Math.min(offset + batchSize, pending.size()));
                List<String> texts = batch.stream().map(ChunkJdbcRepository.PendingChunk::content).toList();
                List<float[]> embeddings = embeddingModel.embed(texts);
                if (embeddings.size() != batch.size()) {
                    throw new IllegalStateException("Embedding provider returned an unexpected batch size");
                }
                for (int i = 0; i < batch.size(); i++) {
                    float[] embedding = embeddings.get(i);
                    if (embedding == null || embedding.length != VectorDimensions.PG_VECTOR) {
                        throw new IllegalStateException("Embedding provider returned an unexpected dimension");
                    }
                    chunkRepository.updateEmbedding(batch.get(i).id(), embedding);
                }
            }
            if (!chunkRepository.findPendingChunks(documentId).isEmpty()) {
                throw new IllegalStateException("Some chunks remain without embeddings");
            }
            int updated = documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                    Document.Status.READY, null);
            if (updated > 0) {
                log.info("Document {} indexed successfully", documentId);
            }
        } catch (Exception ex) {
            log.error("Document {} ingestion failed ({})", documentId, ex.getClass().getSimpleName());
            documentRepository.transitionStatus(documentId, Document.Status.PROCESSING,
                    Document.Status.FAILED, "INGESTION_FAILED");
        }
    }
}
