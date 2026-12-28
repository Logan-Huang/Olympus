package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Shared bearings derived from explored surface tiles. No world handle or block lookup. */
final class GroveChart {
    static final int LEAVES = 64, LOGS = 65, RANGE = 96;
    static final int SUPPLY_RANGE = 432;
    final OutcropChart outcrops = new OutcropChart();
    record Crown(int x, int y, int z, int leaves, int logs) {}
    private final Map<Long, Crown> crowns = new HashMap<>();
    private final Map<Long, Integer> rest = new HashMap<>();
    private final Map<Long, Integer> searched = new HashMap<>();
    private static long key(int x, int z) { return (long) x << 32 | (z & 0xffffffffL); }

    void restore(LiveSurface.Tile verifiedTile) {
        update(verifiedTile.x(), verifiedTile.z(), java.util.Base64.getDecoder().decode(verifiedTile.pixels()));
    }

    void forget(int chunkX, int chunkZ) {
        outcrops.forget(chunkX, chunkZ);
        forgetTrees(chunkX, chunkZ);
    }

    private void forgetTrees(int chunkX, int chunkZ) {
        long id = key(chunkX, chunkZ);
        crowns.remove(id);
        rest.remove(id);
        searched.remove(id);
    }

    /** Exactly one bearing for a tile, pinned to an actual canopy pixel near the group centre. */
    void update(int chunkX, int chunkZ, byte[] pixels) {
        outcrops.update(chunkX, chunkZ, pixels);
        int leaves = 0, logs = 0, x = 0, z = 0;
        for (int i = 0; i < 256; i++) {
            int colour = (pixels[i * 2] & 255) >> 1;
            if (colour == LEAVES) {
                leaves++;
                x += i & 15;
                z += i >> 4;
            } else if (colour == LOGS) logs++;
        }
        // Isolated posts, roofs and single decaying leaves do not justify a trip.
        if (leaves < 6 && (leaves < 3 || logs == 0)) {
            forgetTrees(chunkX, chunkZ);
            return;
        }
        int nearest = -1, score = Integer.MAX_VALUE;
        for (int i = 0; i < 256; i++) {
            if (((pixels[i * 2] & 255) >> 1) != LEAVES) continue;
            int dx = (i & 15) * leaves - x, dz = (i >> 4) * leaves - z;
            int distance = dx * dx + dz * dz;
            if (distance < score) { nearest = i; score = distance; }
        }
        int height = ((pixels[nearest * 2] & 1) << 8 | pixels[nearest * 2 + 1] & 255) - 65;
        crowns.put(key(chunkX, chunkZ), new Crown(chunkX * 16 + (nearest & 15), height,
                chunkZ * 16 + (nearest >> 4), leaves, logs));
    }

    /** Bounded team dispatch. A scout doesn't walk to a treetop coordinate.
     * The next visible landing and a fresh trunk survey are still required. */
    Crown choose(int x, int y, int z, int tick, Predicate<Crown> permitted) {
        return choose(x,y,z,tick,permitted,RANGE);
    }

    Crown choose(int x, int y, int z, int tick, Predicate<Crown> permitted, int range) {
        var choice = locate(x, y, z, tick, permitted, true, Math.clamp(range,1,SUPPLY_RANGE));
        // A single crown often spans a chunk edge. Don't send a second worker
        // to another fragment of the same patch just across the boundary.
        if (choice != null) pause(rest, choice.x, choice.z, 16, tick + 2400);
        return choice;
    }

    /** A blocked approach is not a harvest. Rest just this dispatch tile,
     * leaving neighbors and the chat map available from another direction. */
    void stalled(Crown crown, int tick) {
        if (present(crown)) rest.merge(key(crown.x >> 4, crown.z >> 4), tick + 4800, Math::max);
    }

    String directions(int x, int y, int z, int tick, Predicate<Crown> permitted) {
        var c = locate(x, y, z, tick, permitted, false, RANGE);
        if (c == null) return "I don't see a nearby wooded spot on our map yet.";
        int dx = c.x - x, dz = c.z - z;
        int sector = Math.floorMod((int) Math.round(Math.atan2(dx, -dz) / (Math.PI / 4)), 8);
        String bearing = new String[]{"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"}[sector];
        var distance = Math.round(Math.hypot(dx, dz));
        return "Our map shows trees " + (distance < 3 ? "right by me" : "about " + distance + " blocks " + bearing + " of me")
                + ", near X " + c.x + ", Z " + c.z + ". I'll need a closer look to see which trunks are still there.";
    }

    private Crown locate(int x, int y, int z, int tick, Predicate<Crown> permitted, boolean dispatch, int range) {
        Crown choice = null;
        double best = Double.POSITIVE_INFINITY;
        for (int cx = (x - range) >> 4; cx <= (x + range) >> 4; cx++) {
            for (int cz = (z - range) >> 4; cz <= (z + range) >> 4; cz++) {
                long id = key(cx, cz);
                var c = crowns.get(id);
                if (c == null || searched.getOrDefault(id, 0) > tick
                        || dispatch && rest.getOrDefault(id, 0) > tick) continue;
                int dx = c.x - x, dz = c.z - z, dy = Math.abs(c.y - y - 5);
                int distance = dx * dx + dz * dz;
                if (dispatch && (distance < 12 * 12 || dy > 24) || distance > range * range) continue;
                // A stump and a few decaying leaves are a last resort. Favor
                // well wooded slopes over a short trip straight up a cliff.
                double score = Math.sqrt(distance) + 2.5 * dy - Math.min(40, c.leaves * .4)
                        + (c.leaves < 9 ? 120 : c.leaves < 18 ? 12 : 0) - Math.min(c.logs, 4);
                // Prefer a stand that continues along this hillside. Check
                // at most four existing map tiles, never any world blocks.
                if (c.leaves >= 64 && score - 24 < best) {
                    score -= neighbor(cx - 1, cz, c, tick, dispatch) + neighbor(cx + 1, cz, c, tick, dispatch)
                            + neighbor(cx, cz - 1, c, tick, dispatch) + neighbor(cx, cz + 1, c, tick, dispatch);
                }
                if (score < best && permitted.test(c)) { choice = c; best = score; }
            }
        }
        return choice;
    }

    private int neighbor(int x, int z, Crown center, int tick, boolean dispatch) {
        long id = key(x, z);
        var c = crowns.get(id);
        if (c == null || c.leaves < 64 || Math.abs(c.y - center.y) > 6
                || searched.getOrDefault(id, 0) > tick || dispatch && rest.getOrDefault(id, 0) > tick) return 0;
        return 6;
    }

    /** Columns of leaves in a chunk, none for one without a tree. */
    int leaves(int chunkX, int chunkZ) {
        var crown = crowns.get(key(chunkX, chunkZ));
        return crown == null ? 0 : crown.leaves;
    }

    boolean present(Crown c) {
        var now = crowns.get(key(c.x >> 4, c.z >> 4));
        return now != null && Math.abs(now.y - c.y) < 10 && now.leaves >= Math.min(12, (c.leaves + 1) / 2);
    }

    void pickedUp(int x, int z, int tick) {
        long id = key(x >> 4, z >> 4);
        if (crowns.containsKey(id)) rest.put(id, Math.max(tick + 1200, rest.getOrDefault(id, 0)));
        pause(rest, x, z, 10, tick + 1200);
    }

    /** A failed local tree survey only expires a bearing. Actual visible trunks
     * are still checked on sight, even during the cooldown. */
    void searched(int x, int z, int tick) {
        pause(searched, x, z, 11, tick + 1800);
    }

    boolean searchedRecently(int x, int z, int tick) {
        return searched.getOrDefault(key(x >> 4, z >> 4), 0) > tick;
    }

    boolean unavailable(int x, int z, int tick) {
        return searchedRecently(x, z, tick) || rest.getOrDefault(key(x >> 4, z >> 4), 0) > tick;
    }

    private void pause(Map<Long, Integer> until, int x, int z, int radius, int expires) {
        for (int cx = (x - radius) >> 4; cx <= (x + radius) >> 4; ++cx)
            for (int cz = (z - radius) >> 4; cz <= (z + radius) >> 4; ++cz) {
                long id = key(cx, cz);
                var c = crowns.get(id);
                if (c == null) continue;
                int dx = x - c.x, dz = z - c.z;
                if (dx * dx + dz * dz <= radius * radius) until.merge(id, expires, Math::max);
            }
    }
}
