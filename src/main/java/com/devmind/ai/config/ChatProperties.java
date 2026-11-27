package com.devmind.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "devmind.chat")
public record ChatProperties(@DefaultValue("50") int dailyRequestLimit) {
    public ChatProperties {
        if (dailyRequestLimit <= 0) {
            throw new IllegalArgumentException("daily-request-limit must be positive");
        }
    }
}
