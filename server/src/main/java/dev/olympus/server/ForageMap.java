package dev.olympus.server;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private final Map<String, LinkedHashMap<Long, Patch>> seen = new HashMap<>();
    private final Map<String, LinkedHashMap<Long, Integer>> missed = new HashMap<>();
    private final Map<String, Integer> bearings = new HashMap<>();

    private static long region(int x, int z) {
        return (long) (x >> 3) << 32 | Integer.toUnsignedLong(z >> 3);
    }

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
        if (item.endsWith("_leaves")) return List.of(item, item.replace("_leaves", "_log"));
        if (item.endsWith("_log")) return List.of(item, item.replace("_log", "_leaves"));
        if (item.equals("clay_ball")) return List.of(item, "sand");
        return List.of(item);
    }

    Patch lead(String item, int x, int z, int homeX, int homeZ, int limit, int tick) {
        var checked = missed.get(item);
        int keep = item.equals("white_wool") || item.equals("leather") ? 3600 : 36000;
        Patch best = null;
        double lowest = Double.POSITIVE_INFINITY;
        for (var name : area(item)) {
            var reports = seen.get(name);
            if (reports == null) continue;
            for (var entry : reports.entrySet()) {
                if (checked != null && checked.getOrDefault(entry.getKey(), 0) > tick) continue;
                var p = entry.getValue();
                int age = tick - p.seen();
                if (age < 0 || age > keep || p.distance(homeX, homeZ) > limit) continue;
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
    void departed(String item, int heading) { bearings.put(item, Math.floorMod(heading + 1, 4)); }
}
