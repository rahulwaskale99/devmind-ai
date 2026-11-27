package com.devmind.ai.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ChatDtos {
    private ChatDtos() {
    }

    public record ChatRequest(
            @NotBlank @Size(max = 2000) String question,
            UUID conversationId
    ) {
    }

    public record ChatResponse(
            UUID conversationId,
            UUID messageId,
            String answer,
            String model,
            List<CitationResponse> sources,
            UsageResponse usage
    ) {
    }

    public record CitationResponse(
            int citation,
            UUID documentId,
            UUID chunkId,
            String filename,
            String heading,
            int chunkIndex,
            double score,
            String excerpt
    ) {
        static CitationResponse from(CitedChunk citedChunk) {
            return from(citedChunk.citation(), citedChunk.chunk());
        }

        static CitationResponse from(int citation, com.devmind.ai.retrieval.RetrievedChunk chunk) {
            return new CitationResponse(citation, chunk.documentId(), chunk.chunkId(), chunk.filename(),
                    chunk.heading(), chunk.chunkIndex(), chunk.score(), shortExcerpt(chunk.content()));
        }

        static CitationResponse from(MessageSource source) {
            return new CitationResponse(source.getCitation(), source.getDocumentId(), source.getChunkId(),
                    source.getFilename(), source.getHeading(), source.getChunkIndex(), source.getScore(),
                    source.getExcerpt());
        }
    }

    public record UsageResponse(int promptTokens, int completionTokens, int totalTokens) {
    }

    public record ConversationSummary(UUID id, String title, Instant updatedAt) {
        static ConversationSummary from(Conversation conversation) {
            return new ConversationSummary(conversation.getId(), conversation.getTitle(), conversation.getUpdatedAt());
        }
    }

    public record MessageResponse(
            UUID id,
            String role,
            String content,
            String model,
            Instant createdAt,
            List<CitationResponse> sources
    ) {
        static MessageResponse from(Message message, List<MessageSource> sources) {
            return new MessageResponse(message.getId(), message.getRole().name(), message.getContent(),
                    message.getModel(), message.getCreatedAt(),
                    sources.stream().map(ChatDtos.CitationResponse::from).toList());
        }
    }

    public record ConversationDetail(UUID id, String title, List<MessageResponse> messages) {
    }

    private static String shortExcerpt(String content) {
        return content.length() <= 500 ? content : content.substring(0, 500);
    }
}
