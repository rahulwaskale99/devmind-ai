package com.devmind.ai.chat;

import com.devmind.ai.config.RetrievalProperties;
import com.devmind.ai.retrieval.RetrievedChunk;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class ContextAssembler {
    private final int maximumCharacters;

    public ContextAssembler(RetrievalProperties properties) {
        this.maximumCharacters = properties.maximumContextCharacters();
    }

    public AssembledContext assemble(List<RetrievedChunk> chunks) {
        StringBuilder context = new StringBuilder();
        List<CitedChunk> included = new ArrayList<>();
        int remaining = maximumCharacters;
        for (RetrievedChunk chunk : chunks) {
            String header = "[" + (included.size() + 1) + "] Source: " + chunk.filename()
                    + " (chunk " + chunk.chunkIndex() + ")\n";
            if (chunk.heading() != null && !chunk.heading().isBlank()) {
                header += "Heading: " + chunk.heading() + "\n";
            }
            if (remaining <= header.length() + 20) {
                break;
            }
            int contentLimit = remaining - header.length() - 2;
            String content = truncate(chunk.content(), contentLimit);
            context.append(header).append(content).append("\n\n");
            included.add(new CitedChunk(included.size() + 1, chunk));
            remaining -= header.length() + content.length() + 2;
        }
        return new AssembledContext(context.toString(), List.copyOf(included));
    }

    private String truncate(String content, int limit) {
        if (content.length() <= limit) {
            return content;
        }
        String truncated = content.substring(0, limit);
        int lastSpace = truncated.lastIndexOf(' ');
        return lastSpace > limit / 2 ? truncated.substring(0, lastSpace) : truncated;
    }

    public record AssembledContext(String text, List<CitedChunk> chunks) {
    }
}
