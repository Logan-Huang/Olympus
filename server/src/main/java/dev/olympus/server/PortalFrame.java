package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure geometry for a standard Nether portal: four wide, five tall, corners optional, ten obsidian.
 * The bottom row is set into the ground so the lit portal is flush with the floor and a portal trip
 * can step straight in and out. Local coordinates: u runs along the frame, v up from the ground row,
 * n out of the frame toward the builder. Every cell a plan relies on must have been seen.
 */
final class PortalFrame {
    private PortalFrame() {}

    enum Seen { SOLID, AIR, FLUID, OTHER, UNKNOWN }

    /** What the builder has seen at a world cell, or null when it has not looked yet this tick. */
    interface Known { Seen at(int x, int y, int z); }

    enum Verdict { OK, PENDING, UNKNOWN, BLOCKED }

    static final int OBSIDIAN = 10;
    /** Two scaffold blocks to stand on and two top corners that carry the lintel. */
    static final int FILLER = 4;

    /** The ground cell under the left frame column, the frame direction (ux, uz) and the front (nx, nz). */
    record Site(int x, int y, int z, int ux, int uz, int nx, int nz) {
        int[] at(int u, int v, int n) { return new int[]{x + u * ux + n * nx, y + v, z + u * uz + n * nz}; }
    }

    enum Kind { DIG, OBSIDIAN, FILLER, RAISE, LIGHT, LOWER }

    /** UP clicks the support's top, ALONG its +u side and BACK its -u side. */
    enum Face { UP, ALONG, BACK }

    /** A placement names its support cell and face. A dig, raise or lower names only its cell. */
    record Step(Kind kind, int u, int v, int n, int su, int sv, int sn, Face face, boolean high) {
        static Step dig(int u, int v, int n, boolean high) { return new Step(Kind.DIG, u, v, n, u, v, n, Face.UP, high); }
        static Step raise(int u, int v, int n) { return new Step(Kind.RAISE, u, v, n, u, v - 1, n, Face.UP, true); }
        static Step lower(int u, int v, int n) { return new Step(Kind.LOWER, u, v, n, u, v, n, Face.UP, true); }
        static Step put(Kind kind, int u, int v, int n, Face face, boolean high) {
            int su = face == Face.ALONG ? u - 1 : face == Face.BACK ? u + 1 : u;
            int sv = face == Face.UP ? v - 1 : v;
            return new Step(kind, u, v, n, su, sv, n, face, high);
        }
    }

    /** The low stance stands in front of the left interior column, the high one on two scaffold blocks behind it. */
    static final int LOW_U = 1, LOW_N = 1, HIGH_U = 1, HIGH_N = 2;

    /**
     * From the low stance: open and fill the ground row. From the scaffold: both columns bottom up,
     * the two top corners, the lintel from those corners' inner faces, then light and climb down.
     */
    static final List<Step> STEPS = List.of(
            Step.dig(1, 0, 0, false), Step.dig(2, 0, 0, false),
            Step.put(Kind.OBSIDIAN, 1, 0, 0, Face.UP, false), Step.put(Kind.OBSIDIAN, 2, 0, 0, Face.UP, false),
            Step.raise(HIGH_U, 1, HIGH_N), Step.raise(HIGH_U, 2, HIGH_N),
            Step.put(Kind.OBSIDIAN, 0, 1, 0, Face.UP, true), Step.put(Kind.OBSIDIAN, 3, 1, 0, Face.UP, true),
            Step.put(Kind.OBSIDIAN, 0, 2, 0, Face.UP, true), Step.put(Kind.OBSIDIAN, 3, 2, 0, Face.UP, true),
            Step.put(Kind.OBSIDIAN, 0, 3, 0, Face.UP, true), Step.put(Kind.OBSIDIAN, 3, 3, 0, Face.UP, true),
            Step.put(Kind.FILLER, 0, 4, 0, Face.UP, true), Step.put(Kind.FILLER, 3, 4, 0, Face.UP, true),
            Step.put(Kind.OBSIDIAN, 1, 4, 0, Face.ALONG, true), Step.put(Kind.OBSIDIAN, 2, 4, 0, Face.BACK, true),
            Step.put(Kind.LIGHT, 1, 1, 0, Face.UP, true),
            Step.lower(HIGH_U, 2, HIGH_N), Step.lower(HIGH_U, 1, HIGH_N));

    /** Interior cells that a lit portal fills. */
    static List<int[]> interior() {
        var cells = new ArrayList<int[]>();
        for (int u = 1; u <= 2; u++) for (int v = 1; v <= 3; v++) cells.add(new int[]{u, v, 0});
        return cells;
    }

    private static final List<int[]> SOLID = solid();
    private static final List<int[]> AIR = air();

    private static List<int[]> solid() {
        var cells = new ArrayList<int[]>();
        for (int u = 0; u <= 3; u++) cells.add(new int[]{u, 0, 0});
        cells.add(new int[]{1, 0, 1});
        cells.add(new int[]{2, 0, 1});
        cells.add(new int[]{HIGH_U, 0, HIGH_N});
        return List.copyOf(cells);
    }

    private static List<int[]> air() {
        var cells = new ArrayList<int[]>();
        // The frame and its interior, and the row in front that every click and the entrance pass through.
        for (int n = 0; n <= 1; n++) for (int u = 0; u <= 3; u++) for (int v = 1; v <= 4; v++) cells.add(new int[]{u, v, n});
        // Two scaffold blocks, the body above them and room to jump while raising the second.
        for (int v = 1; v <= 5; v++) cells.add(new int[]{HIGH_U, v, HIGH_N});
        return List.copyOf(cells);
    }

    /** Every listed cell is checked. A definite mismatch rejects the site before anything still unseen. */
    static Verdict check(Known known, Site site) {
        boolean unknown = false, pending = false;
        for (var cell : SOLID) {
            var seen = seen(known, site, cell);
            if (seen == null) pending = true;
            else if (seen == Seen.UNKNOWN) unknown = true;
            else if (seen != Seen.SOLID) return Verdict.BLOCKED;
        }
        for (var cell : AIR) {
            var seen = seen(known, site, cell);
            if (seen == null) pending = true;
            else if (seen == Seen.UNKNOWN) unknown = true;
            else if (seen != Seen.AIR) return Verdict.BLOCKED;
        }
        return pending ? Verdict.PENDING : unknown ? Verdict.UNKNOWN : Verdict.OK;
    }

    private static Seen seen(Known known, Site site, int[] local) {
        var at = site.at(local[0], local[1], local[2]);
        return known.at(at[0], at[1], at[2]);
    }

    private static final int[][] ORIENTATIONS = {{1, 0, 0, 1}, {-1, 0, 0, -1}, {0, -1, 1, 0}, {0, 1, -1, 0}};

    /** Candidate sites whose low stance lies within the radius on the builder's own ground level, nearest first. */
    static List<Site> around(int x, int ground, int z, int radius) {
        var sites = new ArrayList<Site>();
        for (var o : ORIENTATIONS) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                // Place the low stance at (x + dx, z + dz) and solve for the left ground corner.
                int sx = x + dx - LOW_U * o[0] - LOW_N * o[2];
                int sz = z + dz - LOW_U * o[1] - LOW_N * o[3];
                sites.add(new Site(sx, ground, sz, o[0], o[1], o[2], o[3]));
            }
        }
        sites.sort(Comparator.comparingInt(site -> {
            var low = site.at(LOW_U, 0, LOW_N);
            int dx = low[0] - x, dz = low[2] - z;
            return dx * dx + dz * dz;
        }));
        return sites;
    }

    /** A rim cell beside a lava source, where poured water runs over the pool, and a dry stance beside the rim. */
    record Cast(int rx, int ry, int rz, int sx, int sy, int sz, int covered) {}

    /**
     * Water poured on a rim spreads at most seven cells. Prefer the rim that covers the most seen sources
     * within five. The stance is never beside any seen lava, so the builder pours from a dry scaffold.
     */
    static Cast cast(Known known, List<int[]> lava, int ground, int fromX, int fromZ) {
        Cast best = null;
        double bestDistance = Double.MAX_VALUE;
        for (var source : lava) {
            if (source[1] != ground) continue;
            for (var r : FOUR) {
                int rx = source[0] + r[0], rz = source[2] + r[1];
                if (known.at(rx, ground, rz) != Seen.SOLID || known.at(rx, ground + 1, rz) != Seen.AIR
                        || known.at(rx, ground + 2, rz) != Seen.AIR) continue;
                int covered = 0;
                for (var other : lava) if (other[1] == ground && Math.abs(other[0] - rx) + Math.abs(other[2] - rz) <= 5) covered++;
                for (var s : FOUR) {
                    int sx = rx + s[0], sz = rz + s[1];
                    if (sx == source[0] && sz == source[2] || !dryStance(known, lava, sx, ground, sz)) continue;
                    double distance = Math.hypot(sx - fromX, sz - fromZ);
                    if (best == null || covered > best.covered() || covered == best.covered() && distance < bestDistance) {
                        best = new Cast(rx, ground, rz, sx, ground, sz, covered);
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static final int[][] FOUR = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Seen solid footing, a seen column for one scaffold block, the body and a jump, and no seen lava beside it. */
    static boolean dryStance(Known known, List<int[]> lava, int x, int ground, int z) {
        if (known.at(x, ground, z) != Seen.SOLID) return false;
        for (int v = 1; v <= 4; v++) if (known.at(x, ground + v, z) != Seen.AIR) return false;
        for (var other : lava) {
            if (Math.abs(other[0] - x) <= 1 && Math.abs(other[2] - z) <= 1 && other[1] >= ground - 1 && other[1] <= ground + 2)
                return false;
        }
        return true;
    }

    /**
     * Opening a cell is safe only when each side at its own level is seen solid or empty. A hole beside
     * lava would let the lava run in toward the miner. The cell above must not hold fluid either.
     */
    static boolean safeToOpen(Known known, int x, int y, int z) {
        for (var side : FOUR) {
            var seen = known.at(x + side[0], y, z + side[1]);
            if (seen != Seen.SOLID && seen != Seen.AIR) return false;
        }
        var above = known.at(x, y + 1, z);
        return above == Seen.AIR || above == Seen.SOLID;
    }
}
