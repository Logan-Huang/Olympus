package dev.olympus.server;

/**
 * Whether somebody who is asked for something lays its own piece before it brings that. At r7-n57a one with sixteen boards turned round twelve blocks before a cell
 * for a mate 24 blocks away, came back for the same cell, and turned round again a few steps before it. That cell and the ones behind it were laid 1,480 ticks after
 * they were free, and the house waited for them. In nine lodges of the 26th 53 cells were given up like that, and laid 360 ticks later on average.
 */
final class LayThenGive {
    /** Ticks at its place for what shows from there, before the mate gets its share. */
    static final int HERE = 60;

    private LayThenGive() {}

    /**
     * On the way. The nearer of the two comes first, as long as no more hangs on what the mate is going to lay, and one that is half as far off in any case.
     * @param own blocks to its own cell, @param away blocks to the mate
     * @param mine cells of the wall that wait for its own, @param theirs those that wait for the one of the mate
     */
    static boolean first(double own, double away, int mine, int theirs) { return 2 * own <= away || own < away && mine >= theirs; }

    /** At its place, that many ticks after the first look there. */
    static boolean here(int since) { return since < HERE; }
}
