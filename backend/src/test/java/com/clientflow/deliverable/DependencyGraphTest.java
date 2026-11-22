package com.clientflow.deliverable;

import com.clientflow.deliverable.DependencyGraph.Edge;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyGraphTest {
    final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
    final Map<UUID, String> nodes = Map.of(a, "A", b, "B", c, "C");

    Optional<List<String>> order(Edge... edges) {
        return DependencyGraph.order(nodes, List.of(edges), Comparator.<String>naturalOrder());
    }

    @Test
    void dependenciesComeFirst() {
        assertThat(order(new Edge(a, c), new Edge(c, b)).orElseThrow()).containsExactly("B", "C", "A");
    }

    @Test
    void tiesUsePreference() {
        assertThat(order().orElseThrow()).containsExactly("A", "B", "C");
    }

    @Test
    void longCycleIsDetected() {
        assertThat(order(new Edge(a, b), new Edge(b, c), new Edge(c, a))).isEmpty();
    }

    @Test
    void edgeToHiddenNodeIsIgnored() {
        assertThat(order(new Edge(a, UUID.randomUUID())).orElseThrow()).hasSize(3);
    }

    @Test
    void deepChainDoesNotOverflow() {
        var many = new HashMap<UUID, String>();
        var edges = new ArrayList<Edge>();
        for (int i = 0; i < 20_000; i++) {
            many.put(new UUID(1, i), "n" + i);
            if (i > 0) edges.add(new Edge(new UUID(1, i), new UUID(1, i - 1)));
        }
        assertThat(DependencyGraph.order(many, edges, Comparator.<String>naturalOrder()).orElseThrow()).hasSize(20_000);
    }
}
