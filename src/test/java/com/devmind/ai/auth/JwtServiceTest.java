package com.devmind.ai.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {
    private final JwtService service = new JwtService(new SecurityProperties(
            "test-secret-that-is-longer-than-thirty-two-bytes", Duration.ofHours(1)));

    @Test
    void issuesAndParsesToken() {
        UUID userId = UUID.randomUUID();
        JwtService.IssuedToken issued = service.issue(userId, "engineer@example.com");

        JwtService.TokenClaims claims = service.parse(issued.token());

        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.email()).isEqualTo("engineer@example.com");
    }

    @Test
    void rejectsTamperedToken() {
        String token = service.issue(UUID.randomUUID(), "engineer@example.com").token();

        assertThatThrownBy(() -> service.parse(token + "tampered"))
                .isInstanceOf(JwtService.InvalidTokenException.class);
    }
}
