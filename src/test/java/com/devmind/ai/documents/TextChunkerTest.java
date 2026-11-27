package com.devmind.ai.documents;

import com.devmind.ai.config.IngestionProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextChunkerTest {
    private final TextChunker chunker = new TextChunker(new IngestionProperties(80, 20, 32, 1024));

    @Test
    void chunksRespectSizeAndCarryMarkdownHeading() {
        String text = "# Authentication\n" + "Spring Security validates JWT signatures and expiration. ".repeat(12);

        List<TextChunk> chunks = chunker.chunk(text);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.content().length()).isLessThanOrEqualTo(80));
        assertThat(chunks.get(0).heading()).isEqualTo("# Authentication");
        assertThat(chunks.stream().map(TextChunk::startOffset).toList()).isSorted();
    }

    @Test
    void rejectsOverlapThatWouldPreventProgress() {
        assertThatThrownBy(() -> new TextChunker(new IngestionProperties(100, 100, 32, 1024)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
