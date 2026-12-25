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

    /** The place for a house, and what it was chosen for: ground that is level, level a little further away, or a slope. */
    record Place(Origin origin, String ground) {}

    /**
     * The levelest footprint near a point at about the owner's height, with a working margin of four blocks clear of ground
     * where the crew may not build. Without one, level ground up to twice as far away: a few steps more for the owner are
     * little against a hill to dig off first. Without that either, the plot on the slope with the least earth to move,
     * since straight ahead at the height of the owner's feet a house may stand deep in the hill.
     *
     * @return null when too little of the ground is mapped, or none of it will do
     */
    static Place near(DistrictLayout.Chart chart, int standX, int standY, int standZ, int aheadX, int aheadZ, int w, int l,
                      List<Area> buildings, Allowed allowed) {
        var search = new Search(chart, standX, standY, standZ, aheadX, aheadZ, w, l, buildings, allowed);
        search.within(Long.MAX_VALUE);
        return search.place();
    }

    /**
     * The same search a little at a time, so that the game goes on in between: strip by strip it first reads the map and then
     * weighs the plots. One pass for an order: 49 strips of columns more than the house is wide, and 49 strips of 49 plots. From
     * one plot to the next only two rows change.
     */
    static final class Search {
        private static final int FAR = 2 * REACH;
        private final int standX, standY, standZ, west, north, w, l;
        private final List<Area> buildings;
        private final Allowed allowed;
        private final Footprint ground;
        private final Origin[] best = new Origin[3];
        private final double[] scores = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        private int strip;
        private long spent, longest;
        private int turns;

        Search(DistrictLayout.Chart chart, int standX, int standY, int standZ, int aheadX, int aheadZ, int w, int l,
               List<Area> buildings, Allowed allowed) {
            this.standX = standX;
            this.standY = standY;
            this.standZ = standZ;
            this.w = w;
            this.l = l;
            this.buildings = buildings;
            this.allowed = allowed;
            west = aheadX - FAR - (w - 1) / 2;
            north = aheadZ - FAR - (l - 1) / 2;
            ground = new Footprint(chart, west, north, 2 * FAR + w, 2 * FAR + l);
        }

        /** Goes on for about so many nanoseconds, by one strip at least. True once every plot has been looked at. */
        boolean within(long nanos) {
            long began = System.nanoTime(), used = 0;
            while (strip <= 2 * FAR && (used < nanos || used == 0)) {
                if (ground.read()) weigh(west + strip++);
                used = Math.max(1, System.nanoTime() - began);
            }
            turns++;
            spent += used;
            longest = Math.max(longest, used);
            return strip > 2 * FAR;
        }

        Place place() {
            for (int kind = 0; kind < 3; kind++) if (best[kind] != null) return new Place(best[kind], List.of("level", "further", "slope").get(kind));
            return null;
        }

        /** What it took, for the log. */
        String cost() { return "micros=" + spent / 1000 + " longest=" + longest / 1000 + " turns=" + turns; }

        /** Every plot whose west side is here. */
        private void weigh(int x0) {
            ground.clear();
            for (int z = north; z < north + l - 1; z++) ground.row(x0, w, z, 1);
            for (int z0 = north; z0 <= north + 2 * FAR; z0++) {
                ground.row(x0, w, z0 + l - 1, 1);
                int dx = x0 - west - FAR, dz = z0 - north - FAR, away = dx * dx + dz * dz;
                // Leave the owner a step of room outside the footprint.
                boolean onOwner = standX >= x0 - 1 && standX <= x0 + w && standZ >= z0 - 1 && standZ <= z0 + l;
                // Most of the footprint must be on the map. Trees and unseen columns are unknown.
                if (away <= FAR * FAR && !onOwner && ground.wet == 0 && ground.known * 10 >= w * l * 7) {
                    int relief = ground.measure();
                    if (relief <= 2 * RISE && !StudioSite.away(ground.middle, standY)) {
                        double score = ground.moved / (double) ground.known * 6 + Math.sqrt(away) * 0.5 + (w * l - ground.known) * 0.2;
                        int free = -1;
                        for (int kind = 0; kind < 3; kind++) {
                            boolean slope = kind == 2;
                            double worth = slope ? score : score + relief * 4.0;
                            if (!slope && relief > MAX_RELIEF || kind != 1 && away > REACH * REACH || worth >= scores[kind]) continue;
                            if (free < 0) free = free(x0, z0, w, l, buildings, allowed) ? 1 : 0;
                            if (free == 0) break;
                            scores[kind] = worth;
                            // The bottom layer replaces the surface block, like the founding house floor.
                            best[kind] = new Origin(x0, ground.middle - 1, z0);
                        }
                    }
                }
                ground.row(x0, w, z0, -1);
            }
        }
    }

    /** Exactly this footprint: where its bottom layer lies, or why nothing can stand there. Both null where nobody has looked yet. */
    record Spot(Origin origin, String trouble) {}

    static Spot here(DistrictLayout.Chart chart, int standY, int aheadX, int aheadZ, int w, int l, List<Area> buildings, Allowed allowed) {
        int x0 = aheadX - (w - 1) / 2, z0 = aheadZ - (l - 1) / 2;
        if (overlaps(buildings, x0, z0, w, l)) return new Spot(null, "another building stands there or right beside it");
        if (!free(x0, z0, w, l, List.of(), allowed)) return new Spot(null, "that ground is protected");
        var ground = new Footprint(chart, x0, z0, w, l);
        while (!ground.read()) {}
        for (int z = z0; z < z0 + l; z++) ground.row(x0, w, z, 1);
        if (ground.wet > 0) return new Spot(null, "there is water or lava");
        if (ground.known * 10 < w * l * 7) return new Spot(null, null);
        if (ground.measure() > 2 * RISE || away(ground.middle, standY)) return new Spot(null, "the ground there is too steep");
        return new Spot(new Origin(x0, ground.middle - 1, z0), null);
    }

    private static boolean free(int x0, int z0, int w, int l, List<Area> buildings, Allowed allowed) {
        return !overlaps(buildings, x0, z0, w, l) && allowed.at(x0 - 4, z0 - 4) && allowed.at(x0 + w + 3, z0 - 4)
                && allowed.at(x0 - 4, z0 + l + 3) && allowed.at(x0 + w + 3, z0 + l + 3);
    }

    /** The ground under a footprint that moves over the map row by row: how many of its columns stand at which height. */
    private static final class Footprint {
        private final DistrictLayout.Chart chart;
        private final int west, north, length;
        /** Every column within reach, read from the shared map once. Neighbouring plots share nearly all of them. */
        private final int[] feet;
        private int read, low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        private int[] count;
        int known, wet, middle, moved;

        Footprint(DistrictLayout.Chart chart, int west, int north, int width, int length) {
            this.chart = chart;
            this.west = west;
            this.north = north;
            this.length = length;
            feet = new int[width * length];
        }

        /** Reads one more strip of the map. True when there was none left to read. */
        boolean read() {
            if (read == feet.length) {
                if (count == null) count = new int[low > high ? 0 : high - low + 1];
                return true;
            }
            for (int end = read + length; read < end; read++) {
                int at = feet[read] = chart.feet(west + read / length, north + read % length);
                if (at <= DistrictLayout.UNKNOWN) continue;
                low = Math.min(low, at);
                high = Math.max(high, at);
            }
            return false;
        }

        void clear() {
            java.util.Arrays.fill(count, 0);
            known = wet = 0;
        }

        /** Adds one row of columns, or takes it away again. */
        void row(int x0, int w, int z, int sign) {
            for (int i = (x0 - west) * length + z - north, end = i + w * length; i < end; i += length) {
                int at = feet[i];
                if (at > DistrictLayout.UNKNOWN) {
                    known += sign;
                    count[at - low] += sign;
                } else if (at != DistrictLayout.UNKNOWN) wet += sign;
            }
        }

        /** The height between the lowest and the highest column. Also finds the middle height and the earth above and below it. */
        int measure() {
            int first = 0, last = count.length - 1, at = 0;
            while (count[first] == 0) first++;
            while (count[last] == 0) last--;
            for (int below = count[at]; below <= known / 2; below += count[at]) at++;
            moved = 0;
            for (int h = first; h <= last; h++) moved += count[h] * Math.abs(h - at);
            middle = low + at;
            return last - first;
        }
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
