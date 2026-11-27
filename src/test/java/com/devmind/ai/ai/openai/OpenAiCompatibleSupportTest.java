package com.devmind.ai.ai.openai;

import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.config.AiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiCompatibleSupportTest {
    private final OpenAiCompatibleSupport support = new OpenAiCompatibleSupport(new AiProperties.OpenAI(
            "http://localhost:9999", "", "embedding", "chat", Duration.ofMillis(100),
            Duration.ofMillis(100), 3, Duration.ofMillis(1), 100));

    @Test
    void retriesTransientFailuresWithinBound() {
        AtomicInteger attempts = new AtomicInteger();

        String result = support.execute(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw new ResourceAccessException("timeout");
            }
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(attempts).hasValue(3);
    }

    @Test
    void stopsAfterConfiguredAttempts() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> support.execute(() -> {
            attempts.incrementAndGet();
            throw new ResourceAccessException("timeout");
        })).isInstanceOf(AiProviderException.class);

        assertThat(attempts).hasValue(3);
    }
}
