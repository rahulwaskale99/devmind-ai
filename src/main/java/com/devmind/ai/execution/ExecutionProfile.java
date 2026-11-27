package com.devmind.ai.execution;

public enum ExecutionProfile {
    BUILD_ONLY(false, false),
    BUILD_AND_TESTS(true, false),
    FULL(true, true);

    private final boolean runsTests;
    private final boolean replaysRequests;

    ExecutionProfile(boolean runsTests, boolean replaysRequests) {
        this.runsTests = runsTests;
        this.replaysRequests = replaysRequests;
    }

    public boolean runsTests() {
        return runsTests;
    }

    public boolean replaysRequests() {
        return replaysRequests;
    }
}
