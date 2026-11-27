package com.devmind.ai.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
    Optional<Conversation> findByIdAndUserId(UUID id, UUID userId);

    org.springframework.data.domain.Page<Conversation> findByUserId(UUID userId,
            org.springframework.data.domain.Pageable pageable);
}
