package com.devmind.ai.chat;

import com.devmind.ai.config.RetrievalProperties;
import com.devmind.ai.retrieval.RetrievedChunk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ContextAssemblerTest {
    private final ContextAssembler assembler = new ContextAssembler(new RetrievalProperties(5, 0.05, 180));

    @Test
    void neverExceedsContextBudgetAndCitationsMatchIncludedChunks() {
        RetrievedChunk chunk = new RetrievedChunk(UUID.randomUUID(), UUID.randomUUID(), "security.md",
                "JWT authentication content ".repeat(20), "Security", 0, 0.9);

        ContextAssembler.AssembledContext result = assembler.assemble(List.of(chunk));

        assertThat(result.text().length()).isLessThanOrEqualTo(180);
        assertThat(result.chunks()).hasSize(1);
        assertThat(result.chunks().get(0).citation()).isEqualTo(1);
        assertThat(result.text()).contains("[1] Source: security.md");
    }
}
