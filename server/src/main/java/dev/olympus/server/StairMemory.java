package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Shared footfalls between the ends of recorded mining trails. No terrain
 * lookups. A route only proposes a direction to the ordinary sighted walker. */
final class StairMemory {
    private static final int CAPACITY = 16384;
    private record Footfall(BlockPos at, int tick) {}
    private final Map<Agent, Footfall> standing = new HashMap<>();
    private final LinkedHashMap<BlockPos, Set<BlockPos>> exits = new LinkedHashMap<>();

    void observe(Agent agent, BlockPos here, int tick) {
        var prior = standing.get(agent);
        if (prior != null && here.equals(prior.at()) && tick - prior.tick() < 6) return;
        standing.put(agent, new Footfall(here.immutable(), tick));
        if (prior == null || tick - prior.tick() > 18 || !MineRoutes.adjacent(prior.at(), here)) return;
        if (here.getY() >= prior.at().getY()) link(prior.at(), here);
        if (here.getY() <= prior.at().getY()) link(here, prior.at());
    }

    private void link(BlockPos from, BlockPos to) {
        exits.computeIfAbsent(from.immutable(), k -> new LinkedHashSet<>()).add(to.immutable());
        if (exits.size() > CAPACITY) exits.pollFirstEntry();
    }

    void blocked(BlockPos from, BlockPos to) {
        var known = exits.get(from);
        if (known != null) known.remove(to);
    }

    /** Prefer a real flight to a single raised dead end. At most 192
     * recorded cells are inspected per search, once per covered landing. */
    ArrayDeque<BlockPos> climb(BlockPos here, Set<BlockPos> visited) {
        var path = new ArrayDeque<BlockPos>();
        if (!exits.containsKey(here)) return path;
        var back = new HashMap<BlockPos, BlockPos>();
        back.put(here, here);
        var open = new ArrayDeque<BlockPos>();
        open.add(here);
        while (!open.isEmpty() && back.size() < 192) {
            var at = open.removeFirst();
            for (var next : exits.getOrDefault(at, Set.of())) {
                if (visited.contains(next) || back.putIfAbsent(next, at) != null) continue;
                if (next.getY() >= here.getY() + 3) {
                    for (var step = next; !step.equals(here); step = back.get(step)) path.addFirst(step);
                    return path;
                }
                open.addLast(next);
            }
        }
        return path;
    }
}
