package com.devmind.ai.chat;

import com.devmind.ai.common.PageResponse;
import com.devmind.ai.common.ResourceNotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ConversationService {
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final MessageSourceRepository messageSourceRepository;

    public ConversationService(ConversationRepository conversationRepository, MessageRepository messageRepository,
                               MessageSourceRepository messageSourceRepository) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.messageSourceRepository = messageSourceRepository;
    }

    @Transactional(readOnly = true)
    public List<Message> recentHistory(UUID userId, UUID conversationId) {
        requireConversation(userId, conversationId);
        List<Message> messages = new ArrayList<>(
                messageRepository.findTop6ByConversationIdOrderByCreatedAtDescIdDesc(conversationId));
        Collections.reverse(messages);
        return messages;
    }

    @Transactional
    public StoredAnswer saveAnswer(UUID userId, UUID conversationId, String question, String answer,
                                   String model, int promptTokens, int completionTokens,
                                   List<CitedChunk> sources) {
        Conversation conversation;
        if (conversationId == null) {
            conversation = conversationRepository.saveAndFlush(new Conversation(userId, title(question)));
        } else {
            conversation = requireConversation(userId, conversationId);
            conversation.touch();
            conversationRepository.save(conversation);
        }
        messageRepository.save(new Message(conversation.getId(), Message.Role.USER, question));
        Message assistantMessage = messageRepository.saveAndFlush(new Message(
                conversation.getId(), Message.Role.ASSISTANT, answer, model, promptTokens, completionTokens));
        for (CitedChunk source : sources) {
            messageSourceRepository.save(new MessageSource(
                    assistantMessage.getId(), source.citation(), source.chunk().documentId(), source.chunk().chunkId(),
                    source.chunk().filename(), source.chunk().heading(), source.chunk().chunkIndex(),
                    source.chunk().score(), excerpt(source.chunk().content())));
        }
        return new StoredAnswer(conversation.getId(), assistantMessage.getId());
    }

    @Transactional(readOnly = true)
    public PageResponse<ChatDtos.ConversationSummary> list(UUID userId, Pageable pageable) {
        Page<Conversation> page = conversationRepository.findByUserId(userId, pageable);
        return PageResponse.from(page, ChatDtos.ConversationSummary::from);
    }

    @Transactional(readOnly = true)
    public ChatDtos.ConversationDetail get(UUID userId, UUID conversationId) {
        Conversation conversation = requireConversation(userId, conversationId);
        List<Message> messages = messageRepository.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
        Map<UUID, List<MessageSource>> sourcesByMessage = new LinkedHashMap<>();
        for (MessageSource source : messageSourceRepository
                .findByConversationIdOrderByMessageCreatedAtAscCitationAsc(conversationId)) {
            sourcesByMessage.computeIfAbsent(source.getMessageId(), ignored -> new ArrayList<>()).add(source);
        }
        List<ChatDtos.MessageResponse> response = messages.stream()
                .map(message -> ChatDtos.MessageResponse.from(message,
                        sourcesByMessage.getOrDefault(message.getId(), List.of())))
                .toList();
        return new ChatDtos.ConversationDetail(conversation.getId(), conversation.getTitle(), response);
    }

    private Conversation requireConversation(UUID userId, UUID conversationId) {
        return conversationRepository.findByIdAndUserId(conversationId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
    }

    private String title(String question) {
        String normalized = question.strip().replaceAll("\\s+", " ");
        return normalized.length() <= 120 ? normalized : normalized.substring(0, 120);
    }

    private String excerpt(String content) {
        return content.length() <= 500 ? content : content.substring(0, 500);
    }

    public record StoredAnswer(UUID conversationId, UUID messageId) {
    }
}
