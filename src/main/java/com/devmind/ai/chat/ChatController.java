package com.devmind.ai.chat;

import com.devmind.ai.auth.UserPrincipal;
import com.devmind.ai.common.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Validated
public class ChatController {
    private final ChatService chatService;
    private final ConversationService conversationService;

    public ChatController(ChatService chatService, ConversationService conversationService) {
        this.chatService = chatService;
        this.conversationService = conversationService;
    }

    @PostMapping("/chat")
    public ChatDtos.ChatResponse chat(@AuthenticationPrincipal UserPrincipal principal,
                                      @Valid @RequestBody ChatDtos.ChatRequest request) {
        return chatService.ask(principal.id(), request);
    }

    @GetMapping("/conversations")
    public PageResponse<ChatDtos.ConversationSummary> conversations(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return conversationService.list(principal.id(),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "updatedAt")));
    }

    @GetMapping("/conversations/{conversationId}")
    public ChatDtos.ConversationDetail conversation(@AuthenticationPrincipal UserPrincipal principal,
                                                    @PathVariable UUID conversationId) {
        return conversationService.get(principal.id(), conversationId);
    }
}
