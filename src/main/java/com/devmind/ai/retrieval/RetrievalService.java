package com.devmind.ai.retrieval;

import com.devmind.ai.config.RetrievalProperties;
import com.devmind.ai.documents.ChunkJdbcRepository;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class RetrievalService {
    private final EmbeddingModel embeddingModel;
    private final ChunkJdbcRepository searchRepository;
    private final RetrievalProperties properties;

    public RetrievalService(EmbeddingModel embeddingModel, ChunkJdbcRepository searchRepository,
                            RetrievalProperties properties) {
        this.embeddingModel = embeddingModel;
        this.searchRepository = searchRepository;
        this.properties = properties;
    }

    public List<RetrievedChunk> retrieve(UUID userId, String question) {
        float[] queryEmbedding = embeddingModel.embed(question);
        return searchRepository.search(userId, queryEmbedding, properties.topK()).stream()
                .filter(chunk -> Double.isFinite(chunk.score()) && chunk.score() >= properties.minimumScore())
                .toList();
    }
}
