package com.devmind.ai.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Structural response-body comparison. Configurable exclusions accept either a
 * field name (matched at any depth) or a full dot path from the root; array
 * indexes are rendered as {@code items[0]}.
 */
public final class JsonBodyDiffs {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_DIFFERENCES = 25;

    private JsonBodyDiffs() {
    }

    public static List<String> differences(String baseline, String candidate, List<String> exclusions) {
        String left = normalize(baseline);
        String right = normalize(candidate);
        if (left == null && right == null) {
            return List.of();
        }
        JsonNode leftNode = parse(left);
        JsonNode rightNode = parse(right);
        if (leftNode == null || rightNode == null) {
            return left != null && left.equals(right) ? List.of() : List.of("body");
        }
        TreeSet<String> diffs = new TreeSet<>();
        walk("", leftNode, rightNode, exclusions == null ? List.of() : exclusions, diffs);
        List<String> result = new ArrayList<>(diffs);
        if (result.size() > MAX_DIFFERENCES) {
            result = new ArrayList<>(result.subList(0, MAX_DIFFERENCES));
            result.add("…");
        }
        return result;
    }

    private static void walk(String path, JsonNode left, JsonNode right, List<String> exclusions,
                             TreeSet<String> diffs) {
        if (diffs.size() > MAX_DIFFERENCES) {
            return;
        }
        if (left == null || right == null) {
            if (left != right) {
                diffs.add(path.isEmpty() ? "body" : path);
            }
            return;
        }
        if (left.isObject() && right.isObject()) {
            TreeSet<String> fields = new TreeSet<>();
            Iterator<Map.Entry<String, JsonNode>> iterator = left.fields();
            iterator.forEachRemaining(entry -> fields.add(entry.getKey()));
            iterator = right.fields();
            iterator.forEachRemaining(entry -> fields.add(entry.getKey()));
            for (String field : fields) {
                String childPath = path.isEmpty() ? field : path + "." + field;
                if (isExcluded(childPath, field, exclusions)) {
                    continue;
                }
                walk(childPath, left.get(field), right.get(field), exclusions, diffs);
            }
            return;
        }
        if (left.isArray() && right.isArray()) {
            int size = Math.max(left.size(), right.size());
            for (int index = 0; index < size; index++) {
                JsonNode leftItem = index < left.size() ? left.get(index) : null;
                JsonNode rightItem = index < right.size() ? right.get(index) : null;
                walk(path + "[" + index + "]", leftItem, rightItem, exclusions, diffs);
            }
            return;
        }
        if (!left.equals(right)) {
            diffs.add(path.isEmpty() ? "body" : path);
        }
    }

    private static boolean isExcluded(String path, String leaf, List<String> exclusions) {
        for (String exclusion : exclusions) {
            if (exclusion == null || exclusion.isBlank()) {
                continue;
            }
            String cleaned = exclusion.trim();
            if (cleaned.equals(path) || cleaned.equals(leaf)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String body) {
        if (body == null) {
            return null;
        }
        String trimmed = body.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static JsonNode parse(String body) {
        if (body == null) {
            return null;
        }
        try {
            return MAPPER.readTree(body);
        } catch (Exception ex) {
            return null;
        }
    }
}
