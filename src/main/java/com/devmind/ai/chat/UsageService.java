package com.devmind.ai.chat;

import com.devmind.ai.config.ChatProperties;
import com.devmind.ai.common.RateLimitExceededException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class UsageService {
    private final JdbcTemplate jdbcTemplate;
    private final UsageEventRepository usageEventRepository;
    private final int dailyRequestLimit;

    public UsageService(JdbcTemplate jdbcTemplate, UsageEventRepository usageEventRepository,
                        ChatProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.usageEventRepository = usageEventRepository;
        this.dailyRequestLimit = properties.dailyRequestLimit();
    }

    @Transactional
    public UUID reserveChatRequest(UUID userId) {
        jdbcTemplate.queryForObject("SELECT pg_advisory_xact_lock(?)", Long.class,
                userId.getMostSignificantBits());
        Instant cutoff = Instant.now().minus(1, ChronoUnit.DAYS);
        long used = usageEventRepository.countByUserIdAndCreatedAtGreaterThanEqual(userId, cutoff);
        if (used >= dailyRequestLimit) {
            throw new RateLimitExceededException("Daily chat request limit exceeded");
        }
        return usageEventRepository.saveAndFlush(new UsageEvent(userId)).getId();
    }

    @Transactional
    public void recordTokens(UUID usageEventId, int promptTokens, int completionTokens) {
        UsageEvent event = usageEventRepository.findById(usageEventId)
                .orElseThrow(() -> new IllegalStateException("Usage reservation no longer exists"));
        event.recordTokens(promptTokens, completionTokens);
        usageEventRepository.save(event);
    }
}
