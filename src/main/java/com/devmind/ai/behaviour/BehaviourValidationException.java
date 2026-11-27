package com.devmind.ai.behaviour;

public class BehaviourValidationException extends RuntimeException {
    private final String code;

    public BehaviourValidationException(String message) {
        this("INVALID_SCENARIO", message);
    }

    public BehaviourValidationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
