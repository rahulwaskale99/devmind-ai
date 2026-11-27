package com.devmind.ai.chat;

import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.retrieval.RetrievalService;
import com.devmind.ai.retrieval.RetrievedChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {
    @Mock UsageService usageService;
    @Mock RetrievalService retrievalService;
    @Mock ContextAssembler contextAssembler;
    @Mock RagPromptBuilder promptBuilder;
    @Mock ChatModel chatModel;
    @Mock ConversationService conversationService;

    private ChatService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID usageId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new ChatService(usageService, retrievalService, contextAssembler, promptBuilder,
                chatModel, conversationService);
        when(usageService.reserveChatRequest(userId)).thenReturn(usageId);
    }

    @Test
    void returnsCitedAnswerAndRecordsUsage() {
        RetrievedChunk chunk = new RetrievedChunk(UUID.randomUUID(), UUID.randomUUID(), "security.md",
                "JWT authentication validates bearer tokens.", "Security", 0, 0.9);
        CitedChunk cited = new CitedChunk(1, chunk);
        ContextAssembler.AssembledContext context = new ContextAssembler.AssembledContext("context", List.of(cited));
        Prompt prompt = new Prompt("prompt");
        ChatResponse modelResponse = new ChatResponse(List.of(new Generation(new AssistantMessage("Answer [1]"))),
                ChatResponseMetadata.builder().model("test-model").usage(new DefaultUsage(10, 5)).build());
        when(retrievalService.retrieve(userId, "How does auth work?")).thenReturn(List.of(chunk));
        when(contextAssembler.assemble(anyList())).thenReturn(context);
        when(promptBuilder.build(eq("How does auth work?"), eq(context), anyList())).thenReturn(prompt);
        when(chatModel.call(prompt)).thenReturn(modelResponse);
        when(conversationService.saveAnswer(eq(userId), any(), eq("How does auth work?"), eq("Answer [1]"),
                eq("test-model"), eq(10), eq(5), eq(List.of(cited))))
                .thenReturn(new ConversationService.StoredAnswer(UUID.randomUUID(), UUID.randomUUID()));

        ChatDtos.ChatResponse response = service.ask(userId,
                new ChatDtos.ChatRequest("How does auth work?", null));

        assertThat(response.answer()).isEqualTo("Answer [1]");
        assertThat(response.sources()).hasSize(1);
        assertThat(response.usage().totalTokens()).isEqualTo(15);
        verify(usageService).recordTokens(usageId, 10, 5);
    }

    @Test
    void doesNotCallModelWhenRetrievalIsEmpty() {
        ContextAssembler.AssembledContext context = new ContextAssembler.AssembledContext("", List.of());
        when(retrievalService.retrieve(userId, "unknown question")).thenReturn(List.of());
        when(contextAssembler.assemble(anyList())).thenReturn(context);
        when(conversationService.saveAnswer(eq(userId), any(), eq("unknown question"), any(), any(),
                eq(0), eq(0), eq(List.of())))
                .thenReturn(new ConversationService.StoredAnswer(UUID.randomUUID(), UUID.randomUUID()));

        ChatDtos.ChatResponse response = service.ask(userId, new ChatDtos.ChatRequest("unknown question", null));

        assertThat(response.model()).isEqualTo("retrieval-empty-v1");
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void rejectsEmptyModelResponse() {
        RetrievedChunk chunk = new RetrievedChunk(UUID.randomUUID(), UUID.randomUUID(), "security.md",
                "JWT authentication validates bearer tokens.", "Security", 0, 0.9);
        ContextAssembler.AssembledContext context = new ContextAssembler.AssembledContext("context",
                List.of(new CitedChunk(1, chunk)));
        Prompt prompt = new Prompt("prompt");
        when(retrievalService.retrieve(userId, "auth")).thenReturn(List.of(chunk));
        when(contextAssembler.assemble(anyList())).thenReturn(context);
        when(promptBuilder.build(eq("auth"), eq(context), anyList())).thenReturn(prompt);
        when(chatModel.call(prompt)).thenReturn(new ChatResponse(List.of()));

        assertThatThrownBy(() -> service.ask(userId, new ChatDtos.ChatRequest("auth", null)))
                .isInstanceOf(AiProviderException.class);
        verify(conversationService, never()).saveAnswer(
                any(), any(), any(), any(), any(), anyInt(), anyInt(), anyList());
    }
}
