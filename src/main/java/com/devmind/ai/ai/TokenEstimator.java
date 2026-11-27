package com.devmind.ai.ai;

public final class TokenEstimator {
    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return (text.length() + 3) / 4;
    }
}
