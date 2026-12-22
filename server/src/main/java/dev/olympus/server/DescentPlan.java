package dev.olympus.server;

/**
 * Pure rules for one downward stair step: clear the head, body and foot cells ahead, then stand one lower.
 * Every input is something the digger saw. Unseen means not yet looked at, never assumed safe.
 */
final class DescentPlan {
    enum Seen { AIR, ROCK, SOFT, BRICK, WATER, LAVA, HARD, UNSEEN }

    enum Step { MINE_TOP, MINE_MID, MINE_LOW, STEP, DROP, LOOK, SEAL, TURN, ARRIVED }

    // Try each side once. A thick aquifer earns at most two further
    // branches, and only by gaining real depth between blocked landings.
    static boolean branch(int attempts, int firstBlockedY, int y) {
        return attempts < 4 || attempts < 6 && firstBlockedY - y >= 4 * (attempts - 3);
    }

    /** The longest fall into an opening that costs no health. */
    static final int SAFE_DROP = 3;

    private DescentPlan() {}

    static boolean fluid(Seen seen) { return seen == Seen.WATER || seen == Seen.LAVA; }

    static boolean mineable(Seen seen, boolean breach) {
        return seen == Seen.ROCK || seen == Seen.SOFT || breach && seen == Seen.BRICK;
    }

    static boolean solid(Seen seen) {
        return seen == Seen.ROCK || seen == Seen.SOFT || seen == Seen.BRICK || seen == Seen.HARD;
    }

    /**
     * The next action for the step ahead.
     *
     * @param top    the cell ahead at head height, which the head passes through
     * @param mid    the cell ahead at foot height
     * @param low    the cell ahead and one down, the new foot cell
     * @param floor  the cell under {@code low}, the new tread
     * @param drop   for an open tread, blocks from {@code low} down to the first seen floor; negative if unseen
     * @param landing what that first floor is
     * @param hazard a fluid was seen touching any cell this step has opened
     * @param breach stronghold masonry may be cut
     */
    static Step next(Seen top, Seen mid, Seen low, Seen floor, int drop, Seen landing, boolean hazard, boolean breach) {
        if (hazard) return Step.SEAL;
        if (fluid(top) || fluid(mid) || fluid(low)) return Step.TURN;
        if (!breach && (top == Seen.BRICK || mid == Seen.BRICK || low == Seen.BRICK || floor == Seen.BRICK))
            return Step.ARRIVED;
        // Cut in order: each cell's face only shows once the one above it is open.
        Seen[] cells = {top, mid, low};
        Step[] cuts = {Step.MINE_TOP, Step.MINE_MID, Step.MINE_LOW};
        for (int i = 0; i < 3; i++) {
            if (cells[i] == Seen.AIR) continue;
            if (cells[i] == Seen.UNSEEN) return Step.LOOK;
            return mineable(cells[i], breach) ? cuts[i] : Step.TURN;
        }
        if (floor == Seen.UNSEEN) return Step.LOOK;
        if (fluid(floor)) return Step.SEAL;
        if (solid(floor)) return Step.STEP;
        // An open tread: only a short, seen drop onto something solid is taken.
        if (drop < 0 || landing == Seen.UNSEEN) return Step.LOOK;
        if (drop <= SAFE_DROP && solid(landing)) return Step.DROP;
        return Step.TURN;
    }

    /**
     * The next action for one level step of a drift: clear the head and foot cells ahead and walk onto a seen,
     * solid floor. Masonry anywhere ahead means the stronghold. An open or wet floor is never crossed.
     */
    static Step level(Seen top, Seen mid, Seen floor, boolean hazard) {
        if (hazard) return Step.SEAL;
        if (fluid(top) || fluid(mid)) return Step.TURN;
        if (top == Seen.BRICK || mid == Seen.BRICK || floor == Seen.BRICK) return Step.ARRIVED;
        Seen[] cells = {top, mid};
        Step[] cuts = {Step.MINE_TOP, Step.MINE_MID};
        for (int i = 0; i < 2; i++) {
            if (cells[i] == Seen.AIR) continue;
            if (cells[i] == Seen.UNSEEN) return Step.LOOK;
            return mineable(cells[i], false) ? cuts[i] : Step.TURN;
        }
        if (floor == Seen.UNSEEN) return Step.LOOK;
        return solid(floor) ? Step.STEP : Step.TURN;
    }

    enum Rise { CUT_ROOF, CUT_FEET, CUT_HEAD, CLIMB, LOOK, SEAL, TURN, TOP }

    /**
     * The next action for one uphill tread cut into a bank ahead.
     *
     * @param roof   the cell two above the current feet, cleared so the jump has headroom
     * @param feet   the cell ahead and one up, the new foot cell
     * @param head   the cell ahead and two up, the new head cell
     * @param base   the cell ahead at the current foot height, the new tread
     * @param hazard a fluid was seen touching any cell this tread has opened
     */
    static Rise climb(Seen roof, Seen feet, Seen head, Seen base, boolean hazard) {
        if (hazard) return Rise.SEAL;
        if (fluid(roof) || fluid(feet) || fluid(head) || fluid(base)) return Rise.TURN;
        if (base == Seen.UNSEEN) return Rise.LOOK;
        // Nothing to climb onto: the ground ahead is no higher than this tread.
        if (base == Seen.AIR) return Rise.TOP;
        if (!solid(base)) return Rise.TURN;
        Seen[] cells = {roof, feet, head};
        Rise[] cuts = {Rise.CUT_ROOF, Rise.CUT_FEET, Rise.CUT_HEAD};
        for (int i = 0; i < 3; i++) {
            if (cells[i] == Seen.AIR) continue;
            if (cells[i] == Seen.UNSEEN) return Rise.LOOK;
            return mineable(cells[i], false) ? cuts[i] : Rise.TURN;
        }
        return Rise.CLIMB;
    }

    /** The cardinal heading nearest a bearing, as {dx, dz}. */
    static int[] cardinal(double bx, double bz) {
        return Math.abs(bx) >= Math.abs(bz) ? new int[]{(int) Math.signum(bx), 0} : new int[]{0, (int) Math.signum(bz)};
    }

    /** Clockwise from the current heading, as {dx, dz}. */
    static int[] turn(int dx, int dz) { return new int[]{-dz, dx}; }

    /** A square spiral keeps the stair over the eye's point: turn after {@code run} treads. */
    static boolean turnAfter(int treads, int run) { return run > 0 && treads > 0 && treads % run == 0; }
}
