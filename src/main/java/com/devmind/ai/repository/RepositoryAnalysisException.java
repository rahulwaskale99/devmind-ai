package com.devmind.ai.repository;

public class RepositoryAnalysisException extends RuntimeException {
    private final String code;

    public RepositoryAnalysisException(String code, String message) {
        super(message);
        this.code = code;
    }

    public RepositoryAnalysisException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
