package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** A shared notebook of visible Overworld sources. Reports are walking directions, never permission to harvest. */
final class ForageMap {
    record Patch(String item, int x, int y, int z, int seen) {
        double distance(int fromX, int fromZ) { return Math.hypot(x - fromX, z - fromZ); }
    }
    private static final List<String> MOSS = List.of("moss_block", "moss_carpet", "azalea", "flowering_azalea",
            "azalea_leaves", "flowering_azalea_leaves");
    private static final List<String> TULIPS = List.of("red_tulip", "pink_tulip", "white_tulip", "orange_tulip");
    private static final List<String> TIMBER = CraftPlan.woods().stream()
            .filter(wood -> StudioTimber.log(wood).endsWith("_log"))
            .flatMap(wood -> java.util.stream.Stream.of(wood + "_log", wood + "_leaves")).toList();
    private static final List<String> BADLANDS = List.of("terracotta", "orange_terracotta", "yellow_terracotta",
            "red_terracotta", "white_terracotta", "light_gray_terracotta", "brown_terracotta", "red_sand");
    static final int FIRST_ROUND = 256;
    private final Map<String, LinkedHashMap<Long, Patch>> seen = new HashMap<>();
    private final Map<String, LinkedHashMap<Long, Integer>> missed = new HashMap<>();
    private final Map<String, Integer> bearings = new HashMap<>();
    /** Scouts that have set out for an item since somebody last came back with it. */
    private final Map<String, Integer> departures = new HashMap<>();

    private static long region(int x, int z) {
        return (long) (x >> 3) << 32 | Integer.toUnsignedLong(z >> 3);
    }

    /** One place for everything that is seen in the same square, or the next leaf of the crown would open again what was given up. */
    static BlockPos square(int x, int z) { return new BlockPos((x >> 3 << 3) + 4, 0, (z >> 3 << 3) + 4); }

    void remember(String item, int x, int y, int z, int tick) {
        var patches = seen.computeIfAbsent(item, key -> new LinkedHashMap<>());
        long key = region(x, z);
        var last = patches.get(key);
        if (last != null && tick - last.seen() < 100) return;
        patches.putLast(key, new Patch(item, x, y, z, tick));
        if (patches.size() > 24) patches.pollFirstEntry();
    }

    private static List<String> area(String item) {
        if (item.equals("timber")) return TIMBER;
        if (MOSS.contains(item)) return MOSS;
        if (TULIPS.contains(item)) return TULIPS;
        if (BADLANDS.contains(item)) return BADLANDS;
        if (item.endsWith("_leaves") && !item.endsWith("_poplar_leaves")) return List.of(item, item.replace("_leaves", "_log"));
        if (item.endsWith("_log")) return List.of(item, item.replace("_log", "_leaves"));
        if (item.equals("clay_ball")) return List.of(item, "sand");
        var source = WildSource.of(item);
        return source == null || source.blocks().isEmpty() ? List.of(item) : source.blocks();
    }

    /** Has anybody of the crew seen some of this not too far from here? */
    boolean sighted(String item, int x, int z, int limit, int tick) { return lead(item, x, z, x, z, limit, tick) != null; }

    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick) {
        return lead(item, x, z, homeX, homeZ, limit, tick, p -> false);
    }

    /** @param closed places to leave alone, asked for each of at most 24 reports of every name in the area */
    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick, Predicate<Patch> closed) {
        var checked = missed.get(item);
        int keep = item.endsWith("_wool") || item.equals("leather") || item.equals("ink_sac") ? 3600 : 36000;
        Patch best = null;
        double lowest = Double.POSITIVE_INFINITY;
        for (var name : area(item)) {
            var reports = seen.get(name);
            if (reports == null) continue;
            for (var entry : reports.entrySet()) {
                if (checked != null && checked.getOrDefault(entry.getKey(), 0) > tick) continue;
                var p = entry.getValue();
                int age = tick - p.seen();
                if (age < 0 || age > keep || p.distance(homeX, homeZ) > limit || closed.test(p)) continue;
                double score = p.distance(x, z) + age / 200.0 + (name.equals(item) ? 0 : 640);
                if (score < lowest) { best = p; lowest = score; }
            }
        }
        // Send one general scout per witnessed patch. Exact-species requests have independent leads.
        if (best != null && item.equals("timber")) checked(item, best, tick);
        return best;
    }

    void checked(String item, Patch patch, int tick) {
        var areas = missed.computeIfAbsent(item, key -> new LinkedHashMap<>());
        areas.putLast(region(patch.x(), patch.z()), tick + 2400);
        if (areas.size() > 24) areas.pollFirstEntry();
    }

    int heading(String item, int initial) { return bearings.getOrDefault(item, Math.floorMod(initial, 4)); }

    /** Reserve the next direction only once the scout really departs. Cancelled plans spend no bearings. */
    void departed(String item, int heading) {
        bearings.put(item, Math.floorMod(heading + 1, 4));
        departures.merge(item, 1, Integer::sum);
    }

    /** How far a crew's scout walks into country without a report: once in all four directions before anybody goes twice as far. */
    int reach(String item) { return FIRST_ROUND << Math.min(4, departures.getOrDefault(item, 0) / 4); }

    void found(String item) { departures.remove(item); }
}
