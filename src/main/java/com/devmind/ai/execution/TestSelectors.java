package com.devmind.ai.execution;

import java.util.Optional;

/**
 * Converts graph method qualified names ({@code com.example.FooTest#reservesStock(String)})
 * into the strict, shell-safe Surefire selector {@code FooTest#reservesStock}.
 * Anything that cannot be reduced safely is rejected rather than guessed.
 */
public final class TestSelectors {
    private static final String SAFE = "^[A-Za-z_$][A-Za-z0-9_$.]*#[A-Za-z_$][A-Za-z0-9_$]*$";

    private TestSelectors() {
    }

    public static Optional<String> toSurefire(String qualifiedName) {
        if (qualifiedName == null) {
            return Optional.empty();
        }
        int hash = qualifiedName.indexOf('#');
        if (hash <= 0 || hash == qualifiedName.length() - 1) {
            return Optional.empty();
        }
        String type = qualifiedName.substring(0, hash);
        String signature = qualifiedName.substring(hash + 1);
        int parenthesis = signature.indexOf('(');
        if (parenthesis >= 0) {
            signature = signature.substring(0, parenthesis);
        }
        String simpleType = type.substring(type.lastIndexOf('.') + 1);
        String selector = simpleType + "#" + signature;
        return selector.matches(SAFE) ? Optional.of(selector) : Optional.empty();
    }
}
