package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Bearings only. A stone-coloured patch may actually be gravel or a structure.
 * Only a subsequent eye survey can identify a mineable face or a cave. */
final class OutcropChart {
    private static final int STONE = 11, DEEPSLATE = 59;
    record Patch(int x, int y, int z, int area, int relief) {}
    record Visit(int x, int z, int tick) {}
    record Route(int bearing, List<Visit> recent) {
        int penalty(int x, int z) {
            int cost = 0;
            for (var v : recent) {
                long dx = (long) x - v.x, dz = (long) z - v.z;
                long d = dx * dx + dz * dz;
                if (d < 25) cost += d < 9 ? 48 : 16;
            }
            return cost;
        }
    }
    private final Map<Long, Patch> patches = new HashMap<>();
    private final Map<UUID, ArrayDeque<Visit>> history = new HashMap<>();
    private static long key(int x, int z) { return (long) x << 32 | (z & 0xffffffffL); }

    void forget(int cx, int cz) { patches.remove(key(cx, cz)); }

    void update(int cx, int cz, byte[] pixels) {
        int count = 0, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE, top = 0;
        for (int i = 0; i < 256; i++) {
            int colour = (pixels[2*i] & 255) >> 1;
            if (colour != STONE && colour != DEEPSLATE) continue;
            int height = ((pixels[2*i] & 1) << 8 | pixels[2*i+1] & 255) - 65;
            if (height > max) { max = height; top = i; }
            min = Math.min(min, height);
            count++;
        }
        if (count < 4) forget(cx, cz);
        else patches.put(key(cx, cz), new Patch(cx * 16 + (top & 15), max, cz * 16 + (top >> 4), count, max - min));
    }

    Route route(UUID worker, int x, int y, int z, int tick, Predicate<Patch> allowed) {
        var seen = history.computeIfAbsent(worker, ignored -> new ArrayDeque<>());
        while (!seen.isEmpty() && tick - seen.getFirst().tick > 3200) seen.removeFirst();
        if (seen.size() == 24) seen.removeFirst();
        seen.addLast(new Visit(x, z, tick));
        var recent = List.copyOf(seen);
        var path = new Route(Math.floorMod(worker.hashCode() + 107 * (seen.size() / 6), 360), recent);
        int best = Integer.MAX_VALUE;
        // Bound the query to a six-chunk radius even if the surface archive is full.
        for (int cx = (x - 96) >> 4; cx <= (x + 96) >> 4; ++cx) {
            for (int cz = (z - 96) >> 4; cz <= (z + 96) >> 4; ++cz) {
                var patch = patches.get(key(cx, cz));
                if (patch == null || Math.abs(patch.y - y) > 38) continue;
                int dx = patch.x - x, dz = patch.z - z, distance = dx * dx + dz * dz;
                if (distance < 25 || distance > 96 * 96 || path.penalty(patch.x, patch.z) > 0) continue;
                // A varied slope is more useful than a flat beach of the same colour.
                int score = distance - Math.min(30, patch.area) * 45 - Math.min(5, patch.relief) * 950;
                if (score >= best || !allowed.test(patch)) continue;
                best = score;
                path = new Route((int) Math.round(Math.toDegrees(Math.atan2(-dx, dz))), recent);
            }
        }
        return path;
    }
}
