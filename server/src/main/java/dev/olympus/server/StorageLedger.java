package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Session-local recollections, newest first. The current open menu always outranks a recollection. */
final class StorageLedger {
    record Chest(String dimension, int x, int y, int z, long observedAt, Map<String, Integer> items) {
        Chest { items = Map.copyOf(items); }
    }
    private record Location(String dimension, int x, int y, int z) {}

    private final LinkedHashMap<Location, Chest> chests = new LinkedHashMap<>();

    void observe(String dimension, int x, int y, int z, List<Stack> slots) {
        var counts = new HashMap<String, Integer>();
        for (var stack : slots) {
            if (stack.count() > 0 && !stack.id().isEmpty() && !stack.id().contains(":")) {
                counts.merge(stack.id(), stack.count(), Integer::sum);
            }
        }
        var key = new Location(dimension, x, y, z);
        chests.putLast(key, new Chest(dimension, x, y, z, System.currentTimeMillis(), counts));
        if (chests.size() > 128) chests.pollFirstEntry();
    }

    List<Chest> snapshot() { return List.copyOf(chests.reversed().values()); }
}
