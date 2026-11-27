package com.waskel.limits;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DailyLimitServiceTest {
    @Test
    void keepsDailyLimitAtOneThousand() {
        assertEquals(1000, DailyLimitService.dailyLimit());
    }
}
