package dev.olympus.server;

/**
 * Pure rules for crossing End terrain one block at a time. A missed step over the void is death,
 * so every move needs a known solid support before the agent's weight leaves the current block.
 * Cells come from what the agent can see; an unseen cell is {@link Cell#UNKNOWN} and never stood on.
 */
final class VoidSafety {
    /** At or below this feet height a fall in the End is treated as lethal, even above solid ground. */
    static final int LETHAL_Y = 0;
    /** A known floor at most this far below the next cell is a safe drop: fall damage starts above three. */
    static final int MAX_DROP = 3;
    /** Never pillar more than this in one move sequence. A tall climb is a planning error. */
    static final int MAX_RISE = 24;
    /** Stop pushing toward an edge here; residual sneaking speed coasts to about 0.65 of a block. */
    static final double LEAN = 0.56;
    /** A player is 0.6 wide. Keep part of the box over the support. */
    static final double HALF_WIDTH = 0.3;

    enum Cell { SOLID, AIR, UNKNOWN }

    enum Step {
        /** At the goal feet cell. */
        ARRIVED,
        /** Next cell is clear with a known floor at the same height. */
        WALK,
        /** Next cell has a known floor one block higher and the headroom to jump onto it. */
        UP,
        /** Next cell has a known floor one to three blocks lower. */
        DOWN,
        /** Next cell is clear with no floor: place an owned block under it first. */
        BRIDGE,
        /** Raise this column by one block, jumping and placing underfoot. */
        PILLAR,
        /** Break a solid block that obstructs the next feet or head cell, or the cell above the head. */
        CUT,
        /** Break the agent's own block underfoot to step down its own pillar onto the next own block. */
        DESCEND,
        /** Something on the route has not been seen. Look again before moving. */
        LOOK,
        /** No safe move exists. Hold position. */
        REFUSE
    }

    /** Observed state of nearby cells and which blocks the agent itself placed. */
    interface Known {
        Cell at(int x, int y, int z);

        boolean own(int x, int y, int z);
    }

    /** One step. {@code dx,dz} is the horizontal direction; {@code cut} is the block to break, relative to the feet. */
    record Move(Step step, int dx, int dz, int drop, int cutX, int cutY, int cutZ, String reason) {
        static Move of(Step step, String reason) { return new Move(step, 0, 0, 0, 0, 0, 0, reason); }

        static Move toward(Step step, int dx, int dz, String reason) {
            return new Move(step, dx, dz, 0, 0, 0, 0, reason);
        }

        static Move cut(int dx, int dz, int x, int y, int z, String reason) {
            return new Move(Step.CUT, dx, dz, 0, x, y, z, reason);
        }
    }

    private VoidSafety() {}

    static boolean lethal(double feetY) { return feetY <= LETHAL_Y; }

    /**
     * The next single move from standing feet {@code (x,y,z)} toward goal feet {@code (gx,gy,gz)}.
     * Movement is cardinal and travels the longer horizontal axis first. Gaps are bridged level at the
     * current height and the agent rises only in the goal column, by pillaring, which also works from a
     * bridge. It descends only down its own pillar, or by a short drop onto a floor it has already seen.
     * Allowed to cut, it cuts through stubs at level instead of climbing them unless the goal is higher.
     */
    static Move next(int x, int y, int z, int gx, int gy, int gz, Known known, boolean mayCut) {
        if (x == gx && y == gy && z == gz) return Move.of(Step.ARRIVED, "at goal");
        if (known.at(x, y - 1, z) != Cell.SOLID) return Move.of(Step.REFUSE, "support underfoot not seen");
        if (lethal(y) || lethal(gy)) return Move.of(Step.REFUSE, "goal or position at void height");
        if (x == gx && z == gz) {
            if (gy > y) return rise(x, y, z, known, mayCut, 0, 0);
            if (known.own(x, y - 1, z) && known.at(x, y - 2, z) == Cell.SOLID)
                return Move.of(Step.DESCEND, "down own pillar");
            return Move.of(Step.REFUSE, "no own pillar to descend");
        }
        // Standing on an own pillar above a lower goal: climb down it before walking off its top.
        if (gy < y && known.own(x, y - 1, z) && known.at(x, y - 2, z) == Cell.SOLID)
            return Move.of(Step.DESCEND, "down own pillar first");
        int ax = Math.abs(gx - x), az = Math.abs(gz - z);
        int dx = ax >= az ? Integer.signum(gx - x) : 0;
        int dz = ax >= az ? 0 : Integer.signum(gz - z);
        int nx = x + dx, nz = z + dz;
        var feet = known.at(nx, y, nz);
        var head = known.at(nx, y + 1, nz);
        if (feet == Cell.UNKNOWN || head == Cell.UNKNOWN) return Move.of(Step.LOOK, "next cell not seen");
        if (feet == Cell.SOLID) {
            // Toward a goal no higher than here, cut through a stub rather than climb onto it. A climb would
            // leave the agent bridging above the floor it wants.
            if (mayCut && gy <= y) return head == Cell.SOLID ? Move.cut(dx, dz, dx, 1, dz, "clear head height")
                    : Move.cut(dx, dz, dx, 0, dz, "cut through at level");
            if (head == Cell.AIR && known.at(nx, y + 2, nz) == Cell.AIR && known.at(x, y + 2, z) == Cell.AIR)
                return Move.toward(Step.UP, dx, dz, "step up");
            if (!mayCut) return Move.of(Step.REFUSE, "blocked");
            return head == Cell.SOLID ? Move.cut(dx, dz, dx, 1, dz, "clear head height")
                    : Move.cut(dx, dz, dx, 0, dz, "clear the step");
        }
        if (head == Cell.SOLID) return mayCut ? Move.cut(dx, dz, dx, 1, dz, "clear head height")
                : Move.of(Step.REFUSE, "blocked at head height");
        var floor = known.at(nx, y - 1, nz);
        if (floor == Cell.SOLID) return Move.toward(Step.WALK, dx, dz, "walk");
        if (floor == Cell.UNKNOWN) return Move.of(Step.LOOK, "floor ahead not seen");
        // Gap. A visible floor a little lower is a safe step down, but never below a lower goal.
        {
            for (int d = 2; d <= MAX_DROP + 1; d++) {
                var below = known.at(nx, y - d, nz);
                if (below == Cell.UNKNOWN) break;
                if (below == Cell.SOLID) {
                    int landing = y - d + 1;
                    if (lethal(landing) || gy <= y && landing < gy) break;
                    // A falling player drifts forward. Only drop where the cell beyond also has a floor or a wall.
                    if (known.at(nx + dx, landing - 1, nz + dz) != Cell.SOLID
                            && known.at(nx + dx, landing, nz + dz) != Cell.SOLID) break;
                    return new Move(Step.DOWN, dx, dz, d - 1, 0, 0, 0, "step down");
                }
            }
        }
        return Move.toward(Step.BRIDGE, dx, dz, "bridge the gap");
    }

    private static Move rise(int x, int y, int z, Known known, boolean mayCut, int dx, int dz) {
        var above = known.at(x, y + 2, z);
        if (above == Cell.UNKNOWN) return Move.of(Step.LOOK, "headroom not seen");
        if (above == Cell.SOLID) return mayCut ? Move.cut(dx, dz, 0, 2, 0, "clear overhead") : Move.of(Step.REFUSE, "ceiling");
        if (known.at(x, y + 1, z) != Cell.AIR) return Move.of(Step.REFUSE, "head cell occupied");
        return Move.toward(Step.PILLAR, dx, dz, "pillar up");
    }

    /**
     * Whether the player's footprint at {@code (px,pz)} still rests on at least one known solid cell
     * directly beneath the feet. A player stopped here stays up even if inputs are released.
     */
    static boolean supported(double px, double pz, int feetY, Known known) {
        int minX = (int) Math.floor(px - HALF_WIDTH + 1e-4), maxX = (int) Math.floor(px + HALF_WIDTH - 1e-4);
        int minZ = (int) Math.floor(pz - HALF_WIDTH + 1e-4), maxZ = (int) Math.floor(pz + HALF_WIDTH - 1e-4);
        for (int bx = minX; bx <= maxX; bx++)
            for (int bz = minZ; bz <= maxZ; bz++)
                if (known.at(bx, feetY - 1, bz) == Cell.SOLID) return true;
        return false;
    }

    /** How far past the anchor center a sneaking bridger leans before placing. Inside the sneak edge limit. */
    static boolean leanReady(double progress) { return progress >= 0.60 && progress <= 0.81; }
}
