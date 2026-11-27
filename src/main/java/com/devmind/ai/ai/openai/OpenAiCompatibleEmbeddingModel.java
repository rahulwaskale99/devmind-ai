package com.devmind.ai.ai.openai;

import com.devmind.ai.ai.VectorDimensions;
import com.devmind.ai.common.AiProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public class OpenAiCompatibleEmbeddingModel implements EmbeddingModel {
    private final OpenAiCompatibleSupport support;
    private final String model;

    public OpenAiCompatibleEmbeddingModel(OpenAiCompatibleSupport support, String model) {
        this.support = support;
        this.model = model;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<String> inputs = request.getInstructions();
        JsonNode response = support.postJson("/embeddings", Map.of("model", model, "input", inputs));
        JsonNode data = response.path("data");
        if (!data.isArray() || data.size() != inputs.size()) {
            throw new AiProviderException("AI provider returned an invalid embedding response");
        }
        List<Embedding> embeddings = new ArrayList<>(data.size());
        for (JsonNode item : data) {
            int index = item.path("index").asInt(-1);
            float[] vector = toVector(item.path("embedding"));
            embeddings.add(new Embedding(vector, index));
        }
        embeddings.sort(Comparator.comparingInt(Embedding::getIndex));
        for (int i = 0; i < embeddings.size(); i++) {
            if (embeddings.get(i).getIndex() != i) {
                throw new AiProviderException("AI provider returned embeddings out of order");
            }
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(Document document) {
        return embed(document.getText());
    }

    @Override
    public int dimensions() {
        return VectorDimensions.PG_VECTOR;
    }

    private float[] toVector(JsonNode values) {
        if (!values.isArray() || values.size() != VectorDimensions.PG_VECTOR) {
            throw new AiProviderException("AI provider returned an unexpected embedding dimension");
        }
        float[] vector = new float[values.size()];
        for (int i = 0; i < values.size(); i++) {
            JsonNode value = values.get(i);
            if (!value.isNumber()) {
                throw new AiProviderException("AI provider returned a non-numeric embedding");
            }
            vector[i] = value.floatValue();
            if (!Float.isFinite(vector[i])) {
                throw new AiProviderException("AI provider returned a non-finite embedding");
            }
        }
        return vector;
    }
}
