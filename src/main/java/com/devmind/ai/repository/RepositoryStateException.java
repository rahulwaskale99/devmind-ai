package com.devmind.ai.repository;

public class RepositoryStateException extends RuntimeException {
    private final String code;

    public RepositoryStateException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
