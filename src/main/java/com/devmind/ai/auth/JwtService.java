package com.devmind.ai.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtService {
    private final SecretKey key;
    private final long tokenTtlSeconds;

    public JwtService(SecurityProperties properties) {
        byte[] secretBytes = properties.jwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("JWT secret must contain at least 32 bytes");
        }
        if (properties.tokenTtl().isZero() || properties.tokenTtl().isNegative()) {
            throw new IllegalStateException("JWT token TTL must be positive");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.tokenTtlSeconds = properties.tokenTtl().toSeconds();
    }

    public IssuedToken issue(UUID userId, String email) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(tokenTtlSeconds);
        String token = Jwts.builder()
                .subject(userId.toString())
                .claim("email", email)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key)
                .compact();
        return new IssuedToken(token, expiresAt);
    }

    public TokenClaims parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return new TokenClaims(UUID.fromString(claims.getSubject()), claims.get("email", String.class));
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException(ex);
        }
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }

    public record TokenClaims(UUID userId, String email) {
    }

    public static class InvalidTokenException extends RuntimeException {
        public InvalidTokenException(Throwable cause) {
            super(cause);
        }
    }
}
