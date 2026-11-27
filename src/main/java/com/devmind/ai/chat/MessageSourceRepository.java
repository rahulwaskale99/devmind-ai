package com.devmind.ai.chat;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface MessageSourceRepository extends JpaRepository<MessageSource, UUID> {
    @Query("""
            select source from MessageSource source
            join Message message on message.id = source.messageId
            where message.conversationId = :conversationId
            order by message.createdAt asc, source.citation asc
            """)
    List<MessageSource> findByConversationIdOrderByMessageCreatedAtAscCitationAsc(UUID conversationId);
}
