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

    /** A recorded building's footprint. */
    record Area(int x, int z, int width, int depth) {}

    /** The bottom layer of the footprint: its north-west corner and the Y of the surface block it replaces. */
    record Origin(int x, int y, int z) {}

    private StudioSite() {}

    /** The best w x l footprint near (aheadX, aheadZ), or null when too little of the ground is known. */
    static Origin pick(DistrictLayout.Chart chart, int standX, int standZ, int aheadX, int aheadZ, int w, int l,
                       List<Area> buildings) {
        Origin best = null;
        double bestScore = Double.MAX_VALUE;
        int[] heights = new int[w * l];
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            if (dx * dx + dz * dz > REACH * REACH) continue;
            int x0 = aheadX + dx - (w - 1) / 2, z0 = aheadZ + dz - (l - 1) / 2;
            // Leave the owner a step of room outside the footprint.
            if (standX >= x0 - 1 && standX <= x0 + w && standZ >= z0 - 1 && standZ <= z0 + l) continue;
            if (overlaps(buildings, x0, z0, w, l)) continue;
            int known = 0, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            boolean wet = false;
            for (int x = 0; x < w && !wet; x++) for (int z = 0; z < l; z++) {
                int feet = chart.feet(x0 + x, z0 + z);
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

    private static boolean overlaps(List<Area> buildings, int x0, int z0, int w, int l) {
        for (var b : buildings)
            if (x0 <= b.x() + b.width() + 1 && x0 + w >= b.x() - 2 && z0 <= b.z() + b.depth() + 1 && z0 + l >= b.z() - 2)
                return true;
        return false;
    }
}
