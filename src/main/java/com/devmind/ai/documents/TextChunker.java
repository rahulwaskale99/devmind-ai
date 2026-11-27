package com.devmind.ai.documents;

import com.devmind.ai.config.IngestionProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TextChunker {
    private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6}\\s+.+$");

    private final int chunkSize;
    private final int overlap;

    public TextChunker(IngestionProperties properties) {
        this.chunkSize = properties.chunkSize();
        this.overlap = properties.chunkOverlap();
    }

    public List<TextChunk> chunk(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').strip();
        TreeMap<Integer, String> headings = headings(normalized);
        List<TextChunk> chunks = new ArrayList<>();
        int start = 0;
        while (start < normalized.length()) {
            int end = Math.min(start + chunkSize, normalized.length());
            if (end < normalized.length()) {
                int preferredBreak = preferredBreak(normalized, start, end);
                if (preferredBreak > start + chunkSize / 2) {
                    end = preferredBreak;
                }
            }
            String content = normalized.substring(start, end).strip();
            if (!content.isEmpty()) {
                Map.Entry<Integer, String> heading = headings.floorEntry(start);
                chunks.add(new TextChunk(content, heading == null ? null : heading.getValue(), start));
            }
            if (end >= normalized.length()) {
                break;
            }
            start = Math.max(start + 1, end - overlap);
        }
        return List.copyOf(chunks);
    }

    private TreeMap<Integer, String> headings(String text) {
        TreeMap<Integer, String> headings = new TreeMap<>();
        Matcher matcher = HEADING.matcher(text);
        while (matcher.find()) {
            headings.put(matcher.start(), matcher.group().strip());
        }
        return headings;
    }

    private int preferredBreak(String text, int start, int end) {
        int minimum = start + chunkSize / 2;
        int paragraph = text.lastIndexOf("\n\n", end - 2);
        if (paragraph >= minimum) {
            return paragraph + 2;
        }
        int line = text.lastIndexOf('\n', end - 1);
        if (line >= minimum) {
            return line + 1;
        }
        int space = text.lastIndexOf(' ', end - 1);
        return space >= minimum ? space + 1 : end;
    }
}
