package com.devmind.ai.execution;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "devmind.execution")
public record ExecutionProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("docker") String dockerCommand,
        @DefaultValue("maven:3.9-eclipse-temurin-21") String buildImage,
        @DefaultValue("curlimages/curl:8.10.1") String requestImage,
        @DefaultValue("1000:1000") String containerUser,
        @DefaultValue("1.0") String cpus,
        @DefaultValue("768m") String memory,
        @DefaultValue("256") int pidsLimit,
        @DefaultValue("128") int tmpfsMegabytes,
        @DefaultValue("PT10M") Duration buildTimeout,
        @DefaultValue("PT2M") Duration testTimeout,
        @DefaultValue("PT90S") Duration requestTimeout,
        @DefaultValue("PT5M") Duration startupTimeout,
        @DefaultValue("200000") int maxLogCharacters
) {
    public ExecutionProperties {
        if (dockerCommand == null || dockerCommand.isBlank()) {
            throw new IllegalArgumentException("docker-command must not be blank");
        }
        if (!containerUser.matches("\\d+:\\d+")) {
            throw new IllegalArgumentException("container-user must be a uid:gid pair");
        }
        if (pidsLimit <= 0) {
            throw new IllegalArgumentException("pids-limit must be positive");
        }
        if (tmpfsMegabytes < 16) {
            throw new IllegalArgumentException("tmpfs-megabytes must be at least 16");
        }
        if (buildTimeout.isNegative() || buildTimeout.isZero()) {
            throw new IllegalArgumentException("build-timeout must be positive");
        }
        if (testTimeout.isNegative() || testTimeout.isZero()) {
            throw new IllegalArgumentException("test-timeout must be positive");
        }
        if (requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("request-timeout must be positive");
        }
        if (startupTimeout.isNegative() || startupTimeout.isZero()) {
            throw new IllegalArgumentException("startup-timeout must be positive");
        }
        if (maxLogCharacters < 1000) {
            throw new IllegalArgumentException("max-log-characters must be at least 1000");
        }
    }
}
