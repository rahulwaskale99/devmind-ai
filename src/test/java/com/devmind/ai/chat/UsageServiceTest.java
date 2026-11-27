package com.devmind.ai.chat;

import com.devmind.ai.common.RateLimitExceededException;
import com.devmind.ai.config.ChatProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UsageServiceTest {
    @Mock JdbcTemplate jdbcTemplate;
    @Mock UsageEventRepository usageEventRepository;
    @Mock Connection connection;
    @Mock PreparedStatement statement;

    private UsageService service;

    @BeforeEach
    void setUp() {
        service = new UsageService(jdbcTemplate, usageEventRepository, new ChatProperties(2));
    }

    @Test
    void reservesRequestAfterExecutingAdvisoryLockWithoutReadingVoidResult() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID usageEventId = UUID.randomUUID();
        UsageEvent usageEvent = new UsageEvent(userId);
        ReflectionTestUtils.setField(usageEvent, "id", usageEventId);
        when(jdbcTemplate.execute(ArgumentMatchers.<ConnectionCallback<Void>>any())).thenAnswer(invocation -> {
            ConnectionCallback<Void> callback = invocation.getArgument(0);
            return callback.doInConnection(connection);
        });
        when(connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")).thenReturn(statement);
        when(usageEventRepository.countByUserIdAndCreatedAtGreaterThanEqual(eq(userId), any(Instant.class)))
                .thenReturn(1L);
        when(usageEventRepository.saveAndFlush(any(UsageEvent.class))).thenReturn(usageEvent);

        assertThat(service.reserveChatRequest(userId)).isEqualTo(usageEventId);

        verify(statement).setLong(1, userId.getMostSignificantBits());
        verify(statement).execute();
        verify(statement, never()).executeQuery();
        verify(statement).close();
        verify(usageEventRepository).saveAndFlush(any(UsageEvent.class));
    }

    @Test
    void rejectsRequestWhenRollingDailyLimitIsReached() {
        UUID userId = UUID.randomUUID();
        when(jdbcTemplate.execute(ArgumentMatchers.<ConnectionCallback<Void>>any())).thenReturn(null);
        when(usageEventRepository.countByUserIdAndCreatedAtGreaterThanEqual(eq(userId), any(Instant.class)))
                .thenReturn(2L);

        assertThatThrownBy(() -> service.reserveChatRequest(userId))
                .isInstanceOf(RateLimitExceededException.class);

        verify(usageEventRepository, never()).saveAndFlush(any(UsageEvent.class));
    }
}
