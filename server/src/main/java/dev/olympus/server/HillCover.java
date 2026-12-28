package dev.olympus.server;

import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/** The highest ground that is still to be dug in each column of a plot, counted once a second, and how long the crew has dug nothing. */
final class HillCover {
    private static final int EVERY = 20;
    private int[] tops;
    private int at, left, less;

    boolean due(int now) { return tops == null || now - at >= EVERY; }

    /** @param tops height of the highest cell of each column, below zero where there is none, @param left how many cells there are in all */
    void count(int[] tops, int left, int now) {
        // More of it comes to light under what is dug, so any change is work.
        if (this.tops == null || left != this.left) less = now;
        this.tops = tops;
        this.left = left;
        at = now;
    }

    /** Ticks since the ground last changed. */
    int idle(int now) { return now - less; }

    /**
     * The highest ground in this column now. A floor cell is free in the tick in which the last block over it goes, and not a second later.
     * @param lies whether there is still a block at this height, @param next looks for the highest one again, once for each that has gone
     */
    int top(int column, IntPredicate lies, IntSupplier next) {
        int top = tops[column];
        return top < 0 || lies.test(top) ? top : (tops[column] = next.getAsInt());
    }
}
