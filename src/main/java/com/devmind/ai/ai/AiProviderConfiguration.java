package com.devmind.ai.ai;

import com.devmind.ai.ai.local.LocalChatModel;
import com.devmind.ai.ai.local.LocalEmbeddingModel;
import com.devmind.ai.ai.openai.OpenAiCompatibleChatModel;
import com.devmind.ai.ai.openai.OpenAiCompatibleEmbeddingModel;
import com.devmind.ai.ai.openai.OpenAiCompatibleSupport;
import com.devmind.ai.config.AiProperties;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

@Configuration
public class AiProviderConfiguration {
    @Bean
    OpenAiCompatibleSupport openAiCompatibleSupport(AiProperties properties) {
        return new OpenAiCompatibleSupport(properties.openai());
    }

    @Bean
    EmbeddingModel embeddingModel(AiProperties properties, OpenAiCompatibleSupport support) {
        if (properties.localEmbeddingDimensions() != VectorDimensions.PG_VECTOR) {
            throw new IllegalStateException("local-embedding-dimensions must match the pgvector schema dimension of 1536");
        }
        return switch (properties.provider().toLowerCase(Locale.ROOT)) {
            case "local" -> new LocalEmbeddingModel(VectorDimensions.PG_VECTOR);
            case "openai" -> openAiEmbeddingModel(properties, support);
            default -> throw new IllegalStateException("Unsupported AI provider");
        };
    }

    @Bean
    ChatModel chatModel(AiProperties properties, OpenAiCompatibleSupport support) {
        return switch (properties.provider().toLowerCase(Locale.ROOT)) {
            case "local" -> new LocalChatModel();
            case "openai" -> openAiChatModel(properties, support);
            default -> throw new IllegalStateException("Unsupported AI provider");
        };
    }

    private OpenAiCompatibleEmbeddingModel openAiEmbeddingModel(AiProperties properties,
                                                                 OpenAiCompatibleSupport support) {
        AiProperties.OpenAI openAI = requireApiKey(properties.openai());
        return new OpenAiCompatibleEmbeddingModel(support, openAI.embeddingModel());
    }

    private OpenAiCompatibleChatModel openAiChatModel(AiProperties properties, OpenAiCompatibleSupport support) {
        AiProperties.OpenAI openAI = requireApiKey(properties.openai());
        return new OpenAiCompatibleChatModel(support, openAI.chatModel(), openAI.maxOutputTokens());
    }

    private AiProperties.OpenAI requireApiKey(AiProperties.OpenAI openAI) {
        if (openAI.apiKey() == null || openAI.apiKey().isBlank()) {
            throw new IllegalStateException("OPENAI_API_KEY is required when AI_PROVIDER=openai");
        }
        return openAI;
    }
}
