package com.devmind.ai.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.UUID;

public interface UsageEventRepository extends JpaRepository<UsageEvent, UUID> {
    long countByUserIdAndCreatedAtGreaterThanEqual(UUID userId, Instant cutoff);
}
