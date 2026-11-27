package com.devmind.ai.repository;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyAlgorithmsTest {
    private static final UUID A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-4000-8000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-4000-8000-00000000000c");
    private static final UUID D = UUID.fromString("00000000-0000-4000-8000-00000000000d");

    @Test
    void findsStronglyConnectedComponent() {
        List<Set<UUID>> cycles = DependencyAlgorithms.cycles(List.of(
                link(A, B), link(B, C), link(C, A), link(D, B)));

        assertThat(cycles).hasSize(1);
        assertThat(cycles.get(0)).containsExactlyInAnyOrder(A, B, C);
    }

    @Test
    void detectsSelfDependency() {
        List<Set<UUID>> cycles = DependencyAlgorithms.cycles(List.of(link(A, A), link(A, B)));

        assertThat(cycles).hasSize(1);
        assertThat(cycles.get(0)).containsExactly(A);
    }

    @Test
    void ignoresAcyclicGraph() {
        List<Set<UUID>> cycles = DependencyAlgorithms.cycles(List.of(
                link(A, B), link(B, C), link(A, C), link(C, D)));

        assertThat(cycles).isEmpty();
    }

    @Test
    void prefersPathsWithFewerEdges() {
        List<List<UUID>> paths = DependencyAlgorithms.shortestPaths(List.of(
                link(A, B), link(B, C), link(A, C), link(C, D)), A, D, 6, 3);

        assertThat(paths).containsExactly(List.of(A, C, D));
    }

    @Test
    void findsMultipleShortestPaths() {
        List<List<UUID>> paths = DependencyAlgorithms.shortestPaths(List.of(
                link(A, B), link(B, D), link(A, C), link(C, D)), A, D, 6, 3);

        assertThat(paths).containsExactlyInAnyOrder(List.of(A, B, D), List.of(A, C, D));
    }

    @Test
    void respectsDepthAndPathLimits() {
        assertThat(DependencyAlgorithms.shortestPaths(List.of(link(A, B), link(B, C)), A, C, 1, 3))
                .isEmpty();
        assertThat(DependencyAlgorithms.shortestPaths(List.of(
                link(A, B), link(B, C), link(A, C), link(A, D), link(D, C)), A, C, 6, 1))
                .hasSize(1);
    }

    private static DependencyAlgorithms.Link link(UUID source, UUID target) {
        return new DependencyAlgorithms.Link(source, target);
    }
}
