package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;

/** Shortlist a vantage point from the crew's recent surface sightings. Only
 * SiteSurvey can decide whether a plot is clear or safe to prepare. */
final class TerraceGuide {
    interface MapView { LiveTerrain.Cell seen(int x, int z); }
    private final MapView terrain;
    private final Point home;
    private final int width, length;
    private static final int SIDE = 25;
    private int cursor, last = -1, best = Integer.MAX_VALUE;
    private Point lead;
    private int spanX, spanZ;

    TerraceGuide(MapView terrain, Point home, int width, int depth) {
        this.terrain = terrain;
        this.home = home;
        this.width = width;
        this.length = depth + 3;
    }

    Point lead() { return lead; }
    int spanX() { return spanX; }
    int spanZ() { return spanZ; }

    /** Approach the rise and the opposite slope separately. A survey from the
     * low side alone cannot see the ground behind the upper edge. */
    Point lookout(int worker) {
        if (lead == null) return null;
        Point result = lead;
        int bestScore = Integer.MIN_VALUE;
        for (int dx = 1 - spanX / 2; dx < (spanX - 1) / 2; dx++) {
            for (int dz = 1 - spanZ / 2; dz < (spanZ - 1) / 2; dz++) {
                int y = feet(terrain.seen(lead.x() + dx, lead.z() + dz));
                if (y == Integer.MIN_VALUE || Math.abs(y - lead.y()) > GroundPlan.MAX_RISE) continue;
                int side = spanX >= spanZ ? dx : dz;
                int score = (worker == 0 ? 1 : -1) * (24 * (y - lead.y()) + 2 * side)
                        - Math.abs(spanX >= spanZ ? dz : dx);
                if (score <= bestScore) continue;
                result = new Point(lead.x() + dx, y, lead.z() + dz);
                bestScore = score;
            }
        }
        return result;
    }

    // At most 12 small rectangles per tick across the entire crew.
    boolean ready(int tick) {
        if (last != tick) {
            last = tick;
            for (int i = 0; i < 12 && cursor < SIDE * SIDE * 2; i++, cursor++) {
                int x = home.x() + 2 * ((cursor / 2) % SIDE - SIDE / 2);
                int z = home.z() + 2 * ((cursor / 2) / SIDE - SIDE / 2);
                if (cursor % 2 == 0) compare(x,z,width,length);
                else compare(x,z,length,width);
            }
        }
        return cursor == SIDE * SIDE * 2;
    }

    static int feet(LiveTerrain.Cell cell) {
        if (cell == null) return Integer.MIN_VALUE;
        return switch (cell.block()) {
            case "grass_block", "dirt", "coarse_dirt" -> cell.y()+1;
            case "short_grass", "leaf_litter", "fern", "bush" -> cell.y();
            default -> Integer.MIN_VALUE;
        };
    }

    private void compare(int x, int z, int span, int depth) {
        int distance = Math.max(Math.abs(x-home.x()),Math.abs(z-home.z()));
        if (distance < 10 || span > 16 || depth > 16) return;
        int y = feet(terrain.seen(x,z));
        if (y == Integer.MIN_VALUE || y > 320 || Math.abs(y-home.y()) > 6) return;
        int low = y, high = y, unknown = 0;
        int score = distance + 4 * Math.abs(y-home.y());
        for (int i = 0; i < span; i++) for (int j = 0; j < depth; j++) {
            var sample = terrain.seen(x+i-span/2,z+j-depth/2);
            if (sample == null) {
                if (++unknown > span*depth/3) return;
                score += 6;
            } else {
                int height = feet(sample);
                if (height == Integer.MIN_VALUE) return;
                high = Math.max(high,height);
                low = Math.min(low,height);
                if (high-low > GroundPlan.MAX_RISE + 1) return;
                score += Math.abs(height-y);
            }
            if (score >= best) return;
        }
        score += 10 * (high-low);
        if (score < best) {
            lead = new Point(x,y,z);
            spanX = span;
            spanZ = depth;
            best = score;
        }
    }
}
