package com.clientflow.deliverable;

import java.util.*;

/** Pure graph code with no Spring or SQL, so it can be unit tested by itself. */
final class DependencyGraph {

    /** {@code task} cannot start until {@code needs} is approved. */
    record Edge(UUID task, UUID needs) {}

    private DependencyGraph() {
    }

    /**
     * Kahn's topological sort. Among tasks that are ready, the one earliest in {@code tieBreak} goes first,
     * using a min-heap. O((V + E) log V).
     *
     * @return empty if the graph has a cycle
     */
    static <T> Optional<List<T>> order(Map<UUID, T> nodes, Collection<Edge> edges, Comparator<T> tieBreak) {
        var waitingFor = new HashMap<UUID, Integer>();
        var unlocks = new HashMap<UUID, List<UUID>>();
        for (Edge e : edges) {
            if (!nodes.containsKey(e.task()) || !nodes.containsKey(e.needs())) continue; // an end is hidden
            waitingFor.merge(e.task(), 1, Integer::sum);
            unlocks.computeIfAbsent(e.needs(), key -> new ArrayList<>()).add(e.task());
        }

        var ready = new PriorityQueue<UUID>((a, b) -> {
            int byPreference = tieBreak.compare(nodes.get(a), nodes.get(b));
            return byPreference != 0 ? byPreference : a.compareTo(b);
        });
        for (UUID id : nodes.keySet()) {
            if (!waitingFor.containsKey(id)) ready.add(id);
        }

        var result = new ArrayList<T>();
        while (!ready.isEmpty()) {
            UUID next = ready.poll();
            result.add(nodes.get(next));
            for (UUID task : unlocks.getOrDefault(next, List.of())) {
                if (waitingFor.merge(task, -1, Integer::sum) == 0) ready.add(task);
            }
        }
        return result.size() == nodes.size() ? Optional.of(result) : Optional.empty();
    }
}
