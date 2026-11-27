package com.devmind.ai.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "devmind.security")
public record SecurityProperties(
        @DefaultValue("devmind-local-development-secret-change-before-production") String jwtSecret,
        @DefaultValue("24h") Duration tokenTtl
) {
}
