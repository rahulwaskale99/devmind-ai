package com.devmind.ai.repository;

public class InvalidRepositoryException extends RuntimeException {
    public InvalidRepositoryException(String message) {
        super(message);
    }
}
