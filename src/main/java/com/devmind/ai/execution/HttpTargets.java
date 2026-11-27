package com.devmind.ai.execution;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Allowlist for replay request targets. Scenario payloads can only contribute a
 * method, a path and a body; anything that could escape the shell or address a
 * different host is rejected.
 */
public final class HttpTargets {
    public static final Set<String> METHODS = Set.of(
            "GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
    private static final String SAFE_PATH = "^[A-Za-z0-9/_.~%!$&()*+,;=:@?-]+$";

    private HttpTargets() {
    }

    public static Optional<String> method(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return METHODS.contains(normalized) ? Optional.of(normalized) : Optional.empty();
    }

    public static Optional<String> path(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String trimmed = value.trim();
        if (!trimmed.startsWith("/") || trimmed.contains("//") || !trimmed.matches(SAFE_PATH)) {
            return Optional.empty();
        }
        return Optional.of(trimmed);
    }
}
