package dev.olympus.server;

import java.util.function.BooleanSupplier;

/**
 * The house has all its blocks, and somebody still looks for one of them. Three cottages stood complete for 1,150 to 2,200
 * ticks with their scaffold up, because one of the crew dug for an iron ingot. Pure.
 */
enum TripCall {
    /** Not over yet, or in the middle of something that does not break off well. */
    GO_ON,
    /** Near the site: put it aside and help to take the scaffold down. */
    HELP,
    /** Further out: this shift is over, and the crew does without this one. */
    LEAVE;

    /**
     * @param complete every block of the plan is in
     * @param material under way for a block of the plan, and not for soil to climb with while tidying up
     * @param safe the present step can be broken off right here. Whoever is asked stops for it, a walk begins to settle anew, so
     *             nobody is asked who is not under way for a block
     * @param away blocks from the site, or endless in another world
     */
    static TripCall of(boolean complete, boolean material, BooleanSupplier safe, double away) {
        if (!complete || !material || !safe.getAsBoolean()) return GO_ON;
        return away > CrewStock.YARD ? LEAVE : HELP;
    }

    /**
     * Nobody needs this temporary block any more. A cottage was signed off 1,471 ticks after its last block, because somebody went round
     * on the finished roof for the earth to such a face, and the block that was to be clicked on it had been laid long ago.
     * @param stands the block for which it was meant is in
     * @param fetching still out for the earth
     * @param few only the last blocks are left. Before that the next one to climb needs the earth in any case
     */
    static boolean spent(boolean stands, boolean fetching, boolean few) { return stands && (!fetching || few); }
}
