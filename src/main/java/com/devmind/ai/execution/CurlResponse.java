package com.devmind.ai.execution;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the deterministic markers appended by the curl write-out format:
 * {@code WASKEL_STATUS:<code>} and {@code WASKEL_TIME:<seconds>}.
 */
public record CurlResponse(Integer httpStatus, Long durationMs, String body) {
    private static final Pattern MARKER = Pattern.compile(
            "WASKEL_STATUS:(\\d{3})\\s+WASKEL_TIME:([0-9.]+)");

    public static Optional<CurlResponse> parse(String output) {
        if (output == null) {
            return Optional.empty();
        }
        Matcher matcher = MARKER.matcher(output);
        int start = -1;
        int status = -1;
        long duration = 0;
        while (matcher.find()) {
            start = matcher.start();
            status = Integer.parseInt(matcher.group(1));
            duration = Math.round(Double.parseDouble(matcher.group(2)) * 1000);
        }
        if (start < 0) {
            return Optional.empty();
        }
        String body = output.substring(0, start).stripTrailing();
        return Optional.of(new CurlResponse(status, duration, body.isEmpty() ? null : body));
    }
}
