package dev.olympus.server;

import java.util.List;

/**
 * Where "build a house near me" puts an owner's Studio design. Uses only the shared surface map the crew
 * has recorded (DistrictLayout.Chart). Prefers the levelest observed footprint within 12 blocks of the
 * point in front of the owner, away from the owner's own column, water and recorded buildings.
 * Pure integer geometry, so it is unit tested without a game.
 */
final class StudioSite {
    static final int REACH = 12, MAX_RELIEF = 4;
    /** Ground further above or below the asked-for place than this is another place, such as the top of a cliff. */
    static final int RISE = 10;
    /** Any height. */
    static final int ANY = Integer.MIN_VALUE;

    /** A recorded building's footprint. */
    record Area(int x, int z, int width, int depth) {}

    /** The bottom layer of the footprint: its north-west corner and the Y of the surface block it replaces. */
    record Origin(int x, int y, int z) {}

    private StudioSite() {}

    /** The columns of one search, each read from the shared map once. Neighbouring footprints share nearly all of them. */
    private static DistrictLayout.Chart sheet(DistrictLayout.Chart chart, int x0, int z0, int w, int l) {
        int[] feet = new int[w * l];
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) feet[x * l + z] = chart.feet(x0 + x, z0 + z);
        return (x, z) -> feet[(x - x0) * l + z - z0];
    }

    /** The best w x l footprint near (aheadX, aheadZ), or null when too little of the ground is known. */
    static Origin pick(DistrictLayout.Chart chart, int standX, int standZ, int aheadX, int aheadZ, int w, int l,
                       List<Area> buildings) {
        return pick(chart, standX, ANY, standZ, aheadX, aheadZ, w, l, buildings, (x, z) -> true);
    }

    /**
     * As above, at about the owner's height, and with a working margin of four blocks clear of ground where the
     * crew may not build.
     */
    static Origin pick(DistrictLayout.Chart chart, int standX, int standY, int standZ, int aheadX, int aheadZ, int w, int l,
                       List<Area> buildings, Allowed allowed) {
        Origin best = null;
        double bestScore = Double.MAX_VALUE;
        int[] heights = new int[w * l];
        var map = sheet(chart, aheadX - REACH - (w - 1) / 2, aheadZ - REACH - (l - 1) / 2, 2 * REACH + w, 2 * REACH + l);
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            if (dx * dx + dz * dz > REACH * REACH) continue;
            int x0 = aheadX + dx - (w - 1) / 2, z0 = aheadZ + dz - (l - 1) / 2;
            // Leave the owner a step of room outside the footprint.
            if (standX >= x0 - 1 && standX <= x0 + w && standZ >= z0 - 1 && standZ <= z0 + l) continue;
            if (overlaps(buildings, x0, z0, w, l) || !allowed.at(x0 - 4, z0 - 4) || !allowed.at(x0 + w + 3, z0 - 4)
                    || !allowed.at(x0 - 4, z0 + l + 3) || !allowed.at(x0 + w + 3, z0 + l + 3)) continue;
            int known = 0, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            boolean wet = false;
            for (int x = 0; x < w && !wet; x++) for (int z = 0; z < l; z++) {
                int feet = map.feet(x0 + x, z0 + z);
                if (feet == DistrictLayout.WATER || feet == DistrictLayout.HAZARD) { wet = true; break; }
                if (feet == DistrictLayout.UNKNOWN) continue;
                heights[known++] = feet;
                min = Math.min(min, feet);
                max = Math.max(max, feet);
            }
            // Most of the footprint must be on the map. Trees and unseen columns are unknown.
            if (wet || known * 10 < w * l * 7 || max - min > MAX_RELIEF) continue;
            java.util.Arrays.sort(heights, 0, known);
            int level = heights[known / 2];
            if (away(level, standY)) continue;
            int moved = 0;
            for (int i = 0; i < known; i++) moved += Math.abs(heights[i] - level);
            double score = (max - min) * 4.0 + moved / (double) known * 6 + Math.sqrt(dx * dx + dz * dz) * 0.5
                    + (w * l - known) * 0.2;
            if (score < bestScore) {
                bestScore = score;
                // The bottom layer replaces the surface block, like the founding house floor.
                best = new Origin(x0, level - 1, z0);
            }
        }
        return best;
    }

    /** A column the crew may build on. */
    interface Allowed { boolean at(int x, int z); }

    /**
     * The levelest mapped square of this size within reach of a point, for a house whose first place had no room.
     * Skips the surroundings of places already tried. Returns the middle of the square with its standing height,
     * or null when the crew has not mapped any level ground there.
     */
    static Origin level(DistrictLayout.Chart chart, int x, int y, int z, int size, int reach, List<Origin> tried,
                        List<Area> buildings, Allowed allowed) {
        Origin best = null;
        double bestScore = Double.MAX_VALUE;
        int half = size / 2;
        var map = sheet(chart, x - reach - half, z - reach - half, 2 * reach + size, 2 * reach + size);
        // From the point outwards. Distance alone rules out every further ring once it outweighs the best square.
        for (int ring = 0; ring <= reach && ring * AWAY < bestScore; ring += 2) {
            for (int dx = -ring; dx <= ring; dx += 2) for (int dz = -ring; dz <= ring; dz += Math.abs(dx) == ring ? 2 : 2 * ring) {
                double far = Math.sqrt(dx * dx + dz * dz) * AWAY;
                if (dx * dx + dz * dz > reach * reach || far >= bestScore) continue;
                int cx = x + dx, cz = z + dz;
                if (tried.stream().anyMatch(t -> Math.hypot(t.x() - cx, t.z() - cz) < 10)
                        || overlaps(buildings, cx - half, cz - half, size, size)) continue;
                var ground = Ground.of(map, cx - half, cz - half, size);
                if (ground == null || away(ground.middle, y)) continue;
                double score = ground.relief * 4.0 + ground.moved / (double) ground.known * 6 + far
                        + (size * size - ground.known) * 0.2;
                if (score < bestScore && allowed.at(cx - half, cz - half) && allowed.at(cx + half, cz - half)
                        && allowed.at(cx - half, cz + half) && allowed.at(cx + half, cz + half)) {
                    bestScore = score;
                    best = new Origin(cx, ground.middle, cz);
                }
            }
        }
        return best;
    }

    /** What a block of distance costs against level ground. */
    private static final double AWAY = 0.3;

    /** A dry square, mostly mapped and nearly level: its median height, and how much earth lies above and below that. */
    private record Ground(int known, int relief, int middle, int moved) {
        static Ground of(DistrictLayout.Chart map, int x0, int z0, int size) {
            int known = 0, base = 0, min = 0, max = 0;
            // No accepted square spans more than MAX_RELIEF, so all its heights lie this close to the first one.
            int[] count = new int[2 * MAX_RELIEF + 1];
            for (int i = 0; i < size * size; i++) {
                int feet = map.feet(x0 + i % size, z0 + i / size);
                if (feet == DistrictLayout.WATER || feet == DistrictLayout.HAZARD) return null;
                if (feet == DistrictLayout.UNKNOWN) continue;
                if (known++ == 0) base = min = max = feet;
                min = Math.min(min, feet);
                max = Math.max(max, feet);
                if (max - min > MAX_RELIEF) return null;
                count[feet - base + MAX_RELIEF]++;
            }
            if (known * 10 < size * size * 7) return null;
            int middle = 0, moved = 0;
            for (int below = count[0]; below <= known / 2; below += count[middle]) middle++;
            for (int h = 0; h < count.length; h++) moved += count[h] * Math.abs(h - middle);
            return new Ground(known, max - min, middle + base - MAX_RELIEF, moved);
        }
    }

    /**
     * Builders in the order in which the ground round them suits a crew of three: first the one with two colleagues
     * near, and rather towards the asked place. Someone alone on a mountain is a poor sign that the others get there.
     */
    static <T> List<T> company(List<T> builders, T asked, java.util.function.ToDoubleBiFunction<T, T> distance) {
        var costs = new java.util.IdentityHashMap<T, Double>();
        for (var b : builders) costs.put(b, distance.applyAsDouble(b, asked) * 0.5 + builders.stream().filter(o -> o != b)
                .mapToDouble(o -> distance.applyAsDouble(b, o)).sorted().limit(2).sum());
        return builders.stream().sorted(java.util.Comparator.comparingDouble(costs::get)).toList();
    }

    private static boolean away(int height, int asked) { return asked != ANY && Math.abs(height - asked) > RISE; }

    private static boolean overlaps(List<Area> buildings, int x0, int z0, int w, int l) {
        for (var b : buildings)
            if (x0 <= b.x() + b.width() + 1 && x0 + w >= b.x() - 2 && z0 <= b.z() + b.depth() + 1 && z0 + l >= b.z() - 2)
                return true;
        return false;
    }
}
