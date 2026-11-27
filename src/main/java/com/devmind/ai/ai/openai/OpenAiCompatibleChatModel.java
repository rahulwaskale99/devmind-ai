package com.devmind.ai.ai.openai;

import com.devmind.ai.common.AiProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class OpenAiCompatibleChatModel implements ChatModel {
    private final OpenAiCompatibleSupport support;
    private final String model;
    private final int maxOutputTokens;

    public OpenAiCompatibleChatModel(OpenAiCompatibleSupport support, String model, int maxOutputTokens) {
        this.support = support;
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        List<Map<String, String>> messages = new ArrayList<>();
        for (Message message : prompt.getInstructions()) {
            messages.add(Map.of("role", role(message), "content", message.getText()));
        }
        JsonNode response = support.postJson("/chat/completions", Map.of(
                "model", model,
                "messages", messages,
                "temperature", 0.1,
                "max_tokens", maxOutputTokens,
                "stream", false
        ));
        JsonNode choice = response.path("choices").path(0);
        JsonNode content = choice.path("message").path("content");
        if (!content.isTextual() || content.asText().isBlank()) {
            throw new AiProviderException("AI provider returned an empty chat response");
        }
        String finishReason = choice.path("finish_reason").asText("stop");
        JsonNode usageNode = response.path("usage");
        DefaultUsage usage = new DefaultUsage(
                usageNode.hasNonNull("prompt_tokens") ? usageNode.get("prompt_tokens").asInt() : null,
                usageNode.hasNonNull("completion_tokens") ? usageNode.get("completion_tokens").asInt() : null
        );
        ChatGenerationMetadata generationMetadata = ChatGenerationMetadata.builder()
                .finishReason(finishReason)
                .build();
        ChatResponseMetadata responseMetadata = ChatResponseMetadata.builder()
                .model(model)
                .usage(usage)
                .build();
        return new ChatResponse(
                List.of(new Generation(new AssistantMessage(content.asText()), generationMetadata)),
                responseMetadata
        );
    }

    private String role(Message message) {
        if (message instanceof SystemMessage) {
            return "system";
        }
        if (message instanceof UserMessage) {
            return "user";
        }
        if (message instanceof AssistantMessage) {
            return "assistant";
        }
        throw new AiProviderException("Unsupported prompt message type");
    }
}
