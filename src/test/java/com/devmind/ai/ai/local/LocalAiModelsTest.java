package com.devmind.ai.ai.local;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import static org.assertj.core.api.Assertions.assertThat;

class LocalAiModelsTest {
    private final LocalEmbeddingModel embeddingModel = new LocalEmbeddingModel(1536);
    private final LocalChatModel chatModel = new LocalChatModel();

    @Test
    void embeddingsAreDeterministicNormalizedAndSemantic() {
        float[] first = embeddingModel.embed("JWT authentication validates bearer tokens");
        float[] same = embeddingModel.embed("JWT authentication validates bearer tokens");
        float[] related = embeddingModel.embed("JWT authentication validates access tokens");
        float[] unrelated = embeddingModel.embed("banana fruit salad recipe");

        assertThat(first).containsExactly(same);
        assertThat(dot(first, first)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(dot(first, related)).isGreaterThan(dot(first, unrelated));
    }

    @Test
    void extractiveChatUsesOnlyRelevantCitedPassage() {
        Prompt prompt = new Prompt(
                new SystemMessage("Use only context"),
                new UserMessage("Question:\nHow does JWT authentication work?\n\nContext:\n"
                        + "[1] Source: security.md (chunk 0)\n"
                        + "JWT authentication validates the signature and expiration of bearer tokens.\n\n"
                        + "[2] Source: database.md (chunk 0)\n"
                        + "PostgreSQL stores vector embeddings for similarity search.\n\n")
        );

        var response = chatModel.call(prompt);

        assertThat(response.getResult().getOutput().getText()).contains("JWT authentication", "[1]").doesNotContain("[2]");
        assertThat(response.getMetadata().getModel()).isEqualTo(LocalChatModel.MODEL_NAME);
        assertThat(response.getMetadata().getUsage().getTotalTokens()).isPositive();
    }

    private double dot(float[] left, float[] right) {
        double value = 0;
        for (int i = 0; i < left.length; i++) {
            value += left[i] * right[i];
        }
        return value;
    }
}
