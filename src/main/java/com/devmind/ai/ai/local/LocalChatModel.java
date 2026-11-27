package com.devmind.ai.ai.local;

import com.devmind.ai.ai.TokenEstimator;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LocalChatModel implements ChatModel {
    public static final String MODEL_NAME = "local-extractive-v1";
    private static final String CONTEXT_MARKER = "\n\nContext:\n";
    private static final Pattern CONTEXT_BLOCK = Pattern.compile("(?m)^\\[(\\d+)] Source: [^\\r\\n]+\\r?\\n");
    private static final Pattern TOKENS = Pattern.compile("[\\p{L}\\p{N}_-]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "do", "does", "for", "from", "how", "i",
            "in", "is", "it", "of", "on", "or", "the", "this", "to", "what", "when", "where", "which", "with"
    );

    @Override
    public ChatResponse call(Prompt prompt) {
        String userText = prompt.getInstructions().stream()
                .filter(UserMessage.class::isInstance)
                .map(Message::getText)
                .reduce((first, second) -> second)
                .orElse("");
        int markerIndex = userText.indexOf(CONTEXT_MARKER);
        String question = markerIndex >= 0 ? userText.substring(0, markerIndex) : userText;
        String context = markerIndex >= 0 ? userText.substring(markerIndex + CONTEXT_MARKER.length()) : "";
        String answer = extractAnswer(question, context);

        int promptTokens = prompt.getInstructions().stream().mapToInt(message -> TokenEstimator.estimate(message.getText())).sum();
        int completionTokens = TokenEstimator.estimate(answer);
        DefaultUsage usage = new DefaultUsage(promptTokens, completionTokens);
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .model(MODEL_NAME)
                .usage(usage)
                .build();
        Generation generation = new Generation(
                new AssistantMessage(answer),
                ChatGenerationMetadata.builder().finishReason("stop").build()
        );
        return new ChatResponse(List.of(generation), metadata);
    }

    private String extractAnswer(String question, String context) {
        Set<String> queryTerms = queryTerms(question);
        if (queryTerms.isEmpty() || context.isBlank()) {
            return "I could not find enough relevant information in the indexed documents.";
        }
        List<ContextBlock> blocks = parseBlocks(context);
        List<Candidate> candidates = new ArrayList<>();
        for (ContextBlock block : blocks) {
            String[] sentences = block.content().split("(?<=[.!?])\\s+");
            for (String sentence : sentences) {
                String trimmed = sentence.strip();
                if (trimmed.length() < 20) {
                    continue;
                }
                int score = score(trimmed, queryTerms);
                if (score > 0) {
                    candidates.add(new Candidate(block.citation(), score, trimmed));
                }
            }
        }
        candidates.sort(Comparator.comparingInt(Candidate::score).reversed());
        List<Candidate> selected = new ArrayList<>(candidates.stream().limit(4).toList());
        if (selected.isEmpty()) {
            return "I could not find enough relevant information in the indexed documents.";
        }
        selected.sort(Comparator.comparingInt(Candidate::citation));
        StringBuilder answer = new StringBuilder("Based on the retrieved engineering context:");
        Set<String> seen = new LinkedHashSet<>();
        for (Candidate candidate : selected) {
            if (seen.add(candidate.text())) {
                answer.append("\n- ").append(candidate.text()).append(" [").append(candidate.citation()).append("]");
            }
        }
        return answer.toString();
    }

    private List<ContextBlock> parseBlocks(String context) {
        List<ContextBlock> blocks = new ArrayList<>();
        Matcher matcher = CONTEXT_BLOCK.matcher(context);
        int citation = -1;
        int start = -1;
        while (matcher.find()) {
            if (citation >= 0) {
                blocks.add(new ContextBlock(citation, context.substring(start, matcher.start()).strip()));
            }
            citation = Integer.parseInt(matcher.group(1));
            start = matcher.end();
        }
        if (citation >= 0) {
            blocks.add(new ContextBlock(citation, context.substring(start).strip()));
        }
        return blocks;
    }

    private Set<String> queryTerms(String question) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = TOKENS.matcher(question.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (!STOP_WORDS.contains(token)) {
                terms.add(token);
            }
        }
        return terms;
    }

    private int score(String sentence, Set<String> queryTerms) {
        Matcher matcher = TOKENS.matcher(sentence.toLowerCase(Locale.ROOT));
        int score = 0;
        while (matcher.find()) {
            if (queryTerms.contains(matcher.group())) {
                score++;
            }
        }
        return score;
    }

    private record ContextBlock(int citation, String content) {
    }

    private record Candidate(int citation, int score, String text) {
    }
}
