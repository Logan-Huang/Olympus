package dev.olympus.server;

import java.util.function.IntFunction;

/** How far the eyes follow water toward a goal, block by block, and why they come to no bank. Pure, unit tested. */
final class WaterLine {
    enum Seen {
        WATER("no bank near enough to the goal"), BANK("a bank"), WALL("land without a place to climb out"), CLOSED("water not to be entered"),
        HIDDEN("water out of sight"), UNLOADED("no loaded ground");

        final String why;
        Seen(String why) { this.why = why; }
    }

    /**
     * @param at blocks from the walker to what ended the look
     * @param afloat whether there was nothing but water as far as the goal and just behind it, so the goal lies in the water
     */
    record End(Seen seen, int at, boolean afloat) {}

    private WaterLine() {}

    /** The last block of a look to a goal on land: its bank is there, or up to two blocks behind it. */
    static int near(double total) { return (int) Math.ceil(total + 2) - 1; }

    /**
     * The last block of a look to a goal in the water. A bank counts there as long as it lies nearer to the goal than the one that the walker
     * stands on, so nobody swims to and fro between two banks.
     * @param turn how far the look goes past the goal to one side, in radians
     */
    static int beyond(double total, double turn) { return Math.max(near(total), (int) Math.ceil(2 * total * Math.cos(turn) - 1) - 1); }

    /**
     * @param start the block where the water begins
     * @param near see {@link #near}
     * @param last no look goes farther than this one
     */
    static End follow(int start, int near, int last, IntFunction<Seen> look) {
        for (int k = start + 1; k <= last; k++) {
            var seen = look.apply(k);
            if (seen != Seen.WATER) return new End(seen, k, k > near);
        }
        return new End(Seen.WATER, last, last >= near);
    }
}
