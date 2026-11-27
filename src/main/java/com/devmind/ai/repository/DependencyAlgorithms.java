package com.devmind.ai.repository;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Deterministic graph algorithms over evidence-backed edges. No edge is invented here;
 * callers pass in edges that were loaded from code_edges.
 */
public final class DependencyAlgorithms {
    private DependencyAlgorithms() {
    }

    public record Link(UUID source, UUID target) {
    }

    public static List<List<UUID>> shortestPaths(List<Link> links, UUID source, UUID target,
                                                 int maxEdges, int maxPaths) {
        List<List<UUID>> paths = new ArrayList<>();
        if (source.equals(target) || maxEdges < 1 || maxPaths < 1) {
            return paths;
        }
        Map<UUID, List<UUID>> adjacency = new LinkedHashMap<>();
        for (Link link : links) {
            adjacency.computeIfAbsent(link.source(), key -> new ArrayList<>())
                    .add(link.target());
        }
        Deque<List<UUID>> queue = new ArrayDeque<>();
        queue.add(List.of(source));
        int foundDepth = -1;
        while (!queue.isEmpty() && paths.size() < maxPaths) {
            List<UUID> path = queue.removeFirst();
            int depth = path.size() - 1;
            if (foundDepth >= 0 && depth > foundDepth) {
                break;
            }
            if (foundDepth >= 0 && depth >= foundDepth) {
                continue;
            }
            if (depth >= maxEdges) {
                continue;
            }
            UUID last = path.get(path.size() - 1);
            for (UUID next : adjacency.getOrDefault(last, List.of())) {
                if (path.contains(next)) {
                    continue;
                }
                List<UUID> extended = new ArrayList<>(path);
                extended.add(next);
                if (next.equals(target)) {
                    foundDepth = depth + 1;
                    paths.add(List.copyOf(extended));
                    if (paths.size() >= maxPaths) {
                        break;
                    }
                } else {
                    queue.addLast(extended);
                }
            }
        }
        return paths;
    }

    public static List<Set<UUID>> cycles(List<Link> links) {
        Map<UUID, List<UUID>> adjacency = new LinkedHashMap<>();
        Map<UUID, List<UUID>> reverse = new LinkedHashMap<>();
        Set<UUID> nodes = new LinkedHashSet<>();
        for (Link link : links) {
            nodes.add(link.source());
            nodes.add(link.target());
            adjacency.computeIfAbsent(link.source(), key -> new ArrayList<>()).add(link.target());
            reverse.computeIfAbsent(link.target(), key -> new ArrayList<>()).add(link.source());
        }
        List<UUID> finishOrder = new ArrayList<>();
        Set<UUID> visited = new LinkedHashSet<>();
        for (UUID node : nodes) {
            if (visited.contains(node)) {
                continue;
            }
            Deque<Frame> stack = new ArrayDeque<>();
            visited.add(node);
            stack.push(new Frame(node, 0));
            while (!stack.isEmpty()) {
                Frame frame = stack.peek();
                List<UUID> neighbours = adjacency.getOrDefault(frame.node(), List.of());
                if (frame.index() < neighbours.size()) {
                    UUID next = neighbours.get(frame.index());
                    stack.pop();
                    stack.push(new Frame(frame.node(), frame.index() + 1));
                    if (visited.add(next)) {
                        stack.push(new Frame(next, 0));
                    }
                } else {
                    stack.pop();
                    finishOrder.add(frame.node());
                }
            }
        }

        List<Set<UUID>> components = new ArrayList<>();
        Set<UUID> assigned = new LinkedHashSet<>();
        for (int i = finishOrder.size() - 1; i >= 0; i--) {
            UUID node = finishOrder.get(i);
            if (!assigned.add(node)) {
                continue;
            }
            Set<UUID> component = new LinkedHashSet<>();
            Deque<UUID> stack = new ArrayDeque<>();
            stack.push(node);
            component.add(node);
            while (!stack.isEmpty()) {
                UUID current = stack.pop();
                for (UUID previous : reverse.getOrDefault(current, List.of())) {
                    if (assigned.add(previous)) {
                        component.add(previous);
                        stack.push(previous);
                    }
                }
            }
            components.add(component);
        }

        List<Set<UUID>> cycles = new ArrayList<>();
        for (Set<UUID> component : components) {
            if (component.size() > 1) {
                cycles.add(component);
            } else {
                UUID only = component.iterator().next();
                if (adjacency.getOrDefault(only, List.of()).contains(only)) {
                    cycles.add(component);
                }
            }
        }
        return cycles;
    }

    private record Frame(UUID node, int index) {
    }
}
