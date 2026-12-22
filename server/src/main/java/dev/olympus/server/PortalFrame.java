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
    /** One scaffold block, the body on it and the jump that put it there. */
    static final int HEADROOM = 4;
    record Cast(int rx, int ry, int rz, int sx, int sy, int sz, int covered) {}

    /**
     * Water poured on a rim spreads at most seven cells. Prefer the rim that covers the most seen sources
     * within five. The stance is never beside any seen lava, so the builder pours from a dry scaffold.
     */
    static Cast cast(Known known, List<int[]> lava, int ground, int fromX, int fromZ) {
        return cast(known, lava, ground, fromX, fromZ, HEADROOM);
    }

    /** @param head open cells asked for over the stance. Under a low roof the builder trims the rest itself. */
    static Cast cast(Known known, List<int[]> lava, int ground, int fromX, int fromZ, int head) {
        return cast(known, lava, ground, fromX, fromZ, head, (x, z) -> true);
    }

    /** More lava in reach than this is no reason to walk further. */
    private static final int PLENTY = 24;

    /** @param open false for a spot already found to be out of reach */
    static Cast cast(Known known, List<int[]> lava, int ground, int fromX, int fromZ, int head, Standing open) {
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
                for (var s : POURING) {
                    int sx = rx + s[0], sz = rz + s[1];
                    if (sx == source[0] && sz == source[2] || !between(known, rx, ground, rz, s) 
                            || !open.at(sx, sz) || !dryStance(known, lava, sx, ground, sz, head)) continue;
                    double distance = Math.hypot(sx - fromX, sz - fromZ);
                    int pays = Math.min(covered, PLENTY), sofar = best == null ? -1 : Math.min(best.covered(), PLENTY);
                    if (pays > sofar || pays == sofar && distance < bestDistance) {
                        best = new Cast(rx, ground, rz, sx, ground, sz, covered);
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    interface Standing { boolean at(int x, int z); }

    /** A block of a cooled sheet to open, the block to work from and climb out on, and the blocks to take from inside. */
    record Pit(int x, int z, int ledgeX, int ledgeZ, List<int[]> take, int sure) {}

    /**
     * The hole that gives the most. Its four sides must hold, or lava would run in, and so must the far side of every block
     * taken from it. A side under rock cannot be seen: such a block counts for half, and the miner watches for lava there.
     */
    static Pit pit(Known known, List<int[]> sheet, Standing cooled, int ground, int rimX, int rimZ, Standing open) {
        Pit best = null;
        double most = 0;
        for (var cell : sheet) {
            int x = cell[0], z = cell[1];
            if (!open.at(x, z) || known.at(x, ground + 1, z) != Seen.AIR || known.at(x, ground + 2, z) != Seen.AIR) continue;
            boolean holds = true;
            for (var s : FOUR) holds &= cooled.at(x + s[0], z + s[1]) || known.at(x + s[0], ground, z + s[1]) instanceof Seen side
                    && (side == Seen.SOLID || side == Seen.UNKNOWN);
            if (!holds) continue;
            for (var s : FOUR) {
                int ex = x + s[0], ez = z + s[1], wx = x - s[0], wz = z - s[1];
                if (!firm(known, cooled, ex, ground, ez) || !firm(known, cooled, wx, ground, wz)
                        || known.at(ex, ground + 1, ez) != Seen.AIR || known.at(ex, ground + 2, ez) != Seen.AIR) continue;
                boolean dry = true;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    dry &= known.at(ex + dx, ground, ez + dz) != Seen.FLUID;
                if (!dry) continue;
                var take = new ArrayList<int[]>();
                double worth = 0;
                int sure = 0;
                // Sides first. The corners come into view behind them.
                for (int corner = 0; corner <= 1; corner++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) != corner + 1 || dx * s[0] + dz * s[1] > 0) continue;
                    int bx = x + dx, bz = z + dz;
                    boolean hidden = !cooled.at(bx, bz);
                    if (hidden && known.at(bx, ground, bz) != Seen.UNKNOWN) continue;
                    boolean runs = false, blind = hidden;
                    for (var f : FOUR) {
                        if (cooled.at(bx + f[0], bz + f[1])) continue;
                        var beyond = known.at(bx + f[0], ground, bz + f[1]);
                        runs |= beyond == Seen.FLUID;
                        blind |= beyond == Seen.UNKNOWN;
                    }
                    if (runs) continue;
                    take.add(new int[]{bx, bz});
                    worth += hidden ? 0.2 : blind ? 0.5 : 1;
                    if (!hidden) sure++;
                }
                // The far end first, and out on the near side: what is taken must not be the way back.
                worth += 0.05 * Math.hypot(x - rimX, z - rimZ);
                if (Math.hypot(ex - rimX, ez - rimZ) > Math.hypot(x - rimX, z - rimZ)) worth -= 1.5;
                if (sure >= 2 && worth > most) {
                    most = worth;
                    best = new Pit(x, z, ex, ez, List.copyOf(take), sure);
                }
            }
        }
        return best;
    }

    private static boolean firm(Known known, Standing cooled, int x, int y, int z) {
        return cooled.at(x, z) || known.at(x, y, z) == Seen.SOLID;
    }

    /**
     * Where to stand to mine a block of a cooled lava sheet: the cell next to it nearest to the rim, and nearer to the
     * rim than the block. Taking the farthest block first, nothing is ever cut from the way back.
     */
    static int[] inside(int rimX, int rimZ, int x, int z, Standing safe) {
        int[] best = null;
        double nearest = Math.hypot(x - rimX, z - rimZ) - 0.01;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            double off = Math.hypot(x + dx - rimX, z + dz - rimZ);
            if (dx == 0 && dz == 0 || off >= nearest || !safe.at(x + dx, z + dz)) continue;
            nearest = off;
            best = new int[]{x + dx, z + dz};
        }
        return best;
    }

    /** An open hole in the way across a cooled sheet, and the cell to fill it from. */
    record Span(int fromX, int fromZ, int x, int z) {}

    /**
     * The first hole to fill so that obsidian left on the far side can be walked to. Floors in view cost one, a hole four.
     * No hole is filled with lava beside it at the same level. Null when nothing is left, or no way there needs a stone.
     */
    static Span causeway(Known known, Standing floor, Standing wanted, Standing open, int x, int z, int ground) {
        record Way(int x, int z, int cost, Span first) {}
        var queue = new java.util.PriorityQueue<Way>(java.util.Comparator.comparingInt(Way::cost).thenComparingInt(Way::x).thenComparingInt(Way::z));
        var done = new java.util.HashSet<Long>();
        queue.add(new Way(x, z, 0, null));
        while (!queue.isEmpty()) {
            var at = queue.remove();
            if (!done.add((long) at.x() << 32 ^ at.z() & 0xffffffffL)) continue;
            if (at.first() != null && wanted.at(at.x(), at.z())) return at.first();
            for (var s : FOUR) {
                int nx = at.x() + s[0], nz = at.z() + s[1];
                if (Math.abs(nx - x) > 9 || Math.abs(nz - z) > 9) continue;
                if (floor.at(nx, nz)) {
                    queue.add(new Way(nx, nz, at.cost() + 1, at.first()));
                    continue;
                }
                if (!open.at(nx, nz)) continue;
                boolean dry = true;
                for (int y = 0; y <= 2; y++) dry &= known.at(nx, ground + y, nz) == Seen.AIR;
                for (var f : FOUR) dry &= known.at(nx + f[0], ground, nz + f[1]) != Seen.FLUID;
                if (dry) queue.add(new Way(nx, nz, at.cost() + 4, at.first() != null ? at.first() : new Span(at.x(), at.z(), nx, nz)));
            }
        }
        return null;
    }

    private static final int[][] FOUR = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Where to stand from the rim. A shore may be only one block wide, so two blocks back will do. */
    private static final int[][] POURING = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1},
            {2, 0}, {-2, 0}, {0, 2}, {0, -2}};

    /** Nothing seen between the raised eyes and the top of the rim. */
    private static boolean between(Known known, int rx, int ground, int rz, int[] s) {
        if (Math.abs(s[0]) + Math.abs(s[1]) < 2) return true;
        for (int v = 1; v <= 2; v++) {
            if (s[0] != 0 && known.at(rx + Integer.signum(s[0]), ground + v, rz) != Seen.AIR) return false;
            if (s[1] != 0 && known.at(rx, ground + v, rz + Integer.signum(s[1])) != Seen.AIR) return false;
        }
        return true;
    }

    /** Seen solid footing, a seen column for one scaffold block, the body and a jump, and no seen lava beside it. */
    static boolean dryStance(Known known, List<int[]> lava, int x, int ground, int z) {
        return dryStance(known, lava, x, ground, z, HEADROOM);
    }

    private static boolean dryStance(Known known, List<int[]> lava, int x, int ground, int z, int head) {
        if (known.at(x, ground, z) != Seen.SOLID) return false;
        for (int v = 1; v <= head; v++) if (known.at(x, ground + v, z) != Seen.AIR) return false;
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
