package com.devmind.ai.common;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * pgjdbc cannot bind {@link Instant} directly; timestamptz parameters must be
 * sent as {@link OffsetDateTime}.
 */
public final class SqlTime {
    private SqlTime() {
    }

    public static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
