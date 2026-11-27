package com.devmind.ai.chat;

import com.devmind.ai.ai.TokenEstimator;
import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.retrieval.RetrievalService;
import com.devmind.ai.retrieval.RetrievedChunk;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class ChatService {
    private final UsageService usageService;
    private final RetrievalService retrievalService;
    private final ContextAssembler contextAssembler;
    private final RagPromptBuilder promptBuilder;
    private final ChatModel chatModel;
    private final ConversationService conversationService;

    public ChatService(UsageService usageService, RetrievalService retrievalService,
                       ContextAssembler contextAssembler, RagPromptBuilder promptBuilder, ChatModel chatModel,
                       ConversationService conversationService) {
        this.usageService = usageService;
        this.retrievalService = retrievalService;
        this.contextAssembler = contextAssembler;
        this.promptBuilder = promptBuilder;
        this.chatModel = chatModel;
        this.conversationService = conversationService;
    }

    public ChatDtos.ChatResponse ask(UUID userId, ChatDtos.ChatRequest request) {
        String question = request.question().strip();
        List<Message> history = request.conversationId() == null
                ? List.of()
                : conversationService.recentHistory(userId, request.conversationId());
        UUID usageEventId = usageService.reserveChatRequest(userId);
        List<RetrievedChunk> retrieved = retrievalService.retrieve(userId, question);
        ContextAssembler.AssembledContext context = contextAssembler.assemble(retrieved);

        String answer;
        String model;
        int promptTokens = 0;
        int completionTokens = 0;
        if (context.chunks().isEmpty()) {
            answer = "I could not find relevant information in the indexed documents.";
            model = "retrieval-empty-v1";
        } else {
            Prompt prompt = promptBuilder.build(question, context, history);
            ChatResponse response = chatModel.call(prompt);
            Generation generation = response == null ? null : response.getResult();
            if (generation == null || generation.getOutput() == null || generation.getOutput().getText().isBlank()) {
                throw new AiProviderException("AI provider returned an empty answer");
            }
            answer = generation.getOutput().getText().strip();
            model = response.getMetadata().getModel() == null
                    ? chatModel.getClass().getSimpleName()
                    : response.getMetadata().getModel();
            Usage usage = response.getMetadata().getUsage();
            promptTokens = usage != null && usage.getPromptTokens() != null && usage.getPromptTokens() > 0
                    ? usage.getPromptTokens() : TokenEstimator.estimate(prompt.getContents());
            completionTokens = usage != null && usage.getCompletionTokens() != null
                    && usage.getCompletionTokens() > 0
                    ? usage.getCompletionTokens() : TokenEstimator.estimate(answer);
        }

        ConversationService.StoredAnswer stored = conversationService.saveAnswer(
                userId, request.conversationId(), question, answer, model, promptTokens, completionTokens,
                context.chunks());
        usageService.recordTokens(usageEventId, promptTokens, completionTokens);
        return new ChatDtos.ChatResponse(
                stored.conversationId(),
                stored.messageId(),
                answer,
                model,
                context.chunks().stream().map(ChatDtos.CitationResponse::from).toList(),
                new ChatDtos.UsageResponse(promptTokens, completionTokens, promptTokens + completionTokens)
        );
    }
}
