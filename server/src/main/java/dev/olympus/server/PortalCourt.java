package dev.olympus.server;

import dev.olympus.server.PortalFrame.Site;
import dev.olympus.server.TrekPlan.Spot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The ground around a finished house where its Nether portal may stand. Pure. The house itself never contains
 * obsidian: it is finished and safe to live in first, and the portal goes up beside it, clear of the walls, the
 * eaves and the path to the front door.
 */
record PortalCourt(int x, int y, int z, int width, int depth, Integer doorX, Integer doorZ, int misses) {
    /** Blocks between the walls and the nearest part of the frame or its step: past the eaves and a garden bed. */
    static final int GAP = 3;
    static final int REACH = 24, MISSES = 3;
    private static final int LANE = 2, PATH = 14;
    /** Beside the wall first, then further out where the ground near the house is uneven. */
    private static final int[] RINGS = {7, 12, 18};

    PortalCourt {
        if (Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || Math.abs((long) y) > 2048
                || width < 1 || depth < 1 || width > 512 || depth > 512 || misses < 0 || misses > MISSES
                || (doorX == null) != (doorZ == null)
                || doorX != null && (Math.abs((long) doorX - x) > 1024 || Math.abs((long) doorZ - z) > 1024))
            throw new IllegalArgumentException("Bad portal court");
    }

    PortalCourt(int x, int y, int z, int width, int depth, Integer doorX, Integer doorZ) {
        this(x, y, z, width, depth, doorX, doorZ, 0);
    }

    static PortalCourt of(Settlement.Building house) {
        return new PortalCourt(house.x(), house.y(), house.z(), house.width(), house.depth(), house.doorX(), house.doorZ());
    }

    boolean same(PortalCourt other) { return x == other.x && z == other.z; }

    PortalCourt missed() { return new PortalCourt(x, y, z, width, depth, doorX, doorZ, misses + 1); }

    double centerX() { return x + width / 2.0; }
    double centerZ() { return z + depth / 2.0; }

    /** Which way the front door looks, as a step, or null when no door is recorded. */
    int[] front() {
        if (doorX == null) return null;
        int west = Math.abs(doorX - x), east = Math.abs(x + width - 1 - doorX);
        int north = Math.abs(doorZ - z), south = Math.abs(z + depth - 1 - doorZ);
        int least = Math.min(Math.min(west, east), Math.min(north, south));
        return least == north ? new int[]{0, -1} : least == south ? new int[]{0, 1}
                : least == west ? new int[]{-1, 0} : new int[]{1, 0};
    }

    /** Blocks from the footprint. Zero or less is inside. */
    private int gap(int px, int pz) {
        return Math.max(Math.max(x - px, px - (x + width - 1)), Math.max(z - pz, pz - (z + depth - 1)));
    }

    private boolean path(int px, int pz) {
        var front = front();
        if (front == null) return false;
        int ahead = (px - doorX) * front[0] + (pz - doorZ) * front[1];
        int aside = Math.abs((px - doorX) * front[1]) + Math.abs((pz - doorZ) * front[0]);
        return ahead >= 0 && ahead <= PATH && aside <= LANE;
    }

    /** The whole frame, its step and its scaffold lie in the court. */
    boolean clear(Site site) {
        for (int u = 0; u <= 3; u++) for (int n = 0; n <= 2; n++) {
            var at = site.at(u, 0, n);
            int gap = gap(at[0], at[2]);
            if (gap <= GAP || gap > REACH || path(at[0], at[2])) return false;
        }
        return true;
    }

    /** The clear sites, those that look the same way as the front door first. */
    List<Site> arrange(List<Site> around) {
        var front = front();
        return around.stream().filter(this::clear).sorted(Comparator.comparingInt(site ->
                front == null || site.nx() == front[0] && site.nz() == front[1] ? 0 : 1)).toList();
    }

    /** Places to stand and look for level ground: the sides of the house, then the corners, then the back. */
    List<Spot> stands() {
        var front = front();
        int fx = front == null ? 0 : front[0], fz = front == null ? -1 : front[1];
        var stands = new ArrayList<Spot>();
        for (int ring : RINGS) {
            double out = (fx != 0 ? width : depth) / 2.0 + ring, side = (fx != 0 ? depth : width) / 2.0 + ring;
            for (var step : new double[][]{{0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 0}, {-1, 1}, {-1, -1}}) {
                // Along the front's own axis, and a quarter turn from it.
                stands.add(new Spot(centerX() + step[0] * out * fx - step[1] * side * fz,
                        centerZ() + step[0] * out * fz + step[1] * side * fx));
            }
        }
        return stands;
    }
}
