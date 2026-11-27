package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestSelectorsTest {
    @Test
    void reducesMethodQualifiedNamesToSurefireSelectors() {
        assertThat(TestSelectors.toSurefire("com.example.order.OrderServiceTest#appliesDiscount(java.lang.String)"))
                .contains("OrderServiceTest#appliesDiscount");
    }

    @Test
    void rejectsNamesWithoutMethodParts() {
        assertThat(TestSelectors.toSurefire("com.example.OrderServiceTest")).isEmpty();
        assertThat(TestSelectors.toSurefire("com.example.OrderServiceTest#")).isEmpty();
        assertThat(TestSelectors.toSurefire(null)).isEmpty();
    }

    @Test
    void rejectsSelectorsWithShellCharacters() {
        assertThat(TestSelectors.toSurefire("com.example.FooTest#works; rm -rf /")).isEmpty();
        assertThat(TestSelectors.toSurefire("com.example.FooTest#it's")).isEmpty();
        assertThat(TestSelectors.toSurefire("com.example.FooTest#a|b")).isEmpty();
    }

    @Test
    void ignoresParameterListsIncludingGenerics() {
        assertThat(TestSelectors.toSurefire("com.example.FooTest#works(java.util.List<java.lang.String>)"))
                .contains("FooTest#works");
    }
}
