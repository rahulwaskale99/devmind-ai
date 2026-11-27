package com.waskel.limits;

public final class DailyLimitService {
    public static final int DAILY_LIMIT = 1000;

    private DailyLimitService() {
    }

    public static int dailyLimit() {
        return DAILY_LIMIT;
    }
}
