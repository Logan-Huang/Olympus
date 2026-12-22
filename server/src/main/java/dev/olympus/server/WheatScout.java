package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;

/** Look for a level patch on the team's observed map. The gardener still
 * has to walk there and see every cell before using a hoe. */
final class WheatScout {
    private static final int SIDE = 45;
    private final TerraceGuide.MapView view;
    private final Point start;
    private int cursor;
    private int best = Integer.MAX_VALUE;
    private Point lead;

    WheatScout(TerraceGuide.MapView view, Point start) {
        this.view = view;
        this.start = start;
    }

    Point lead() { return lead; }

    boolean ready(java.util.function.Predicate<Point> outsideTown) {
        for (int i = 0; i < 24 && cursor < SIDE * SIDE; i++, cursor++) {
            int dx = cursor % SIDE - SIDE / 2, dz = cursor / SIDE - SIDE / 2;
            int x = start.x() + dx, z = start.z() + dz;
            var center = view.seen(x,z);
            if (center == null) continue;
            int y = TerraceGuide.feet(center);
            if (y < -64 || y > 320 || y < start.y()-4 || y > start.y()+4
                    || Math.abs(x) >= 30_000_000 || Math.abs(z) >= 30_000_000) continue;
            int score = dx * dx + dz * dz + 24 * Math.abs(y - start.y());
            if (score < 9 || score >= best) continue;
            int gaps = 0;
            for (var tile : GardenLayout.RAIN_BED) {
                var sample = view.seen(x + tile.right(), z + tile.forward());
                if (sample == null) gaps++;
                else if (TerraceGuide.feet(sample) != y || sample.block().equals("coarse_dirt")
                        || sample.block().equals("bush")) { gaps = 9; break; }
            }
            score += gaps * 60;
            if (gaps > 3 || score >= best) continue;
            var pos = new Point(x,y,z);
            if (!outsideTown.test(pos)) continue;
            lead = pos;
            best = score;
        }
        return cursor == SIDE * SIDE;
    }
}
