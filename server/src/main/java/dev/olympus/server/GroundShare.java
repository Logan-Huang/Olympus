package dev.olympus.server;

import it.unimi.dsi.fastutil.ints.IntList;

/**
 * How many of a crew clear the ground of a house while the others already fetch its blocks. With all of them at the ground
 * they walked round each other between a few cells, and then went for the same wood at the same moment. The split follows
 * from the work that is left and is asked again for every cell, so nobody keeps one job.
 */
final class GroundShare {
    /** Ticks for one cell by hand with the way to it, and for one load with the way there and back. */
    static final int CELL = 40, LOAD = 2_000;
    static final int LEAST = 3;
    /** Ticks from setting out for the first stones until they are home and burnt. From then on the wall needs the ground. */
    static final int SPAN = 2_500;
    /** With the span gone, whatever ground is left goes in so many ticks. */
    static final int REST = 600;
    /** Others who stay at the ground when somebody with a pickaxe leaves for the rock. */
    static final int STAY = 2;
    /** Blocks from the plot, and below it, within which somebody counts as being there. */
    static final int BESIDE = 12;

    /** Those of a crew who are at the plot, and how many of them have a cell of its ground in hand. */
    record Hands(int there, int digging) {}

    /**
     * Whether somebody is at the plot. Whoever still comes up from a mine digs nothing yet, also with a cell of the ground in hand. In a world with ten minutes
     * of life 14 of 25 were not there yet some 2,200 ticks after the order.
     * @param away blocks beside the plot, zero on it, @param below blocks under its floor
     */
    static boolean there(int away, int below) { return away <= BESIDE && below <= BESIDE; }

    private GroundShare() {}

    /**
     * Others who have to clear before somebody goes for a load. Anybody can dig earth, but nobody else brings a stone. At four lodges on
     * a slope six or seven had made a pickaxe by tick 1,700 and cleared the hill with it, and the first stones came 3,000 ticks later.
     * @param open cells that can be cut now, @param buried those under them, @param digs has a pickaxe, and the house needs one more at the rock
     * @param left ticks until the wall needs the ground, see {@link #left}
     */
    static int others(int crew, int open, int buried, int loads, int left, boolean digs) {
        int share = clearing(crew, open, buried, loads, left);
        return digs ? Math.min(STAY, share) : share;
    }

    /**
     * Cells that somebody has seen, and those under them in the same columns, which nobody can see before the upper ones are gone. The crew
     * counted only the skin of a hill and sent three to clear it. That there is ground under ground is an assumption out of what the crew
     * has seen, as a player makes it, and must stay one: nobody looks into the world for this. One pass over both lists.
     * @param top height of the highest seen cell in each column, below zero where there is none, @param unseen indices of cells nobody has seen
     */
    static int buried(int[] top, IntList unseen) {
        int buried = 0;
        for (int i = 0; i < unseen.size(); i++) {
            int cell = unseen.getInt(i);
            if (cell / top.length < top[cell % top.length]) buried++;
        }
        return buried;
    }

    /**
     * A cell of the house that lies in the ground by the same assumption, so nobody walks there with a board. A crew with iron tools had boards 100 ticks
     * after the order and nobody had seen the plot yet. Each of 26 to 35 looks whether such a cell was free found ground.
     * It ends by itself: with nothing left to dig in the column, and also when nobody has dug anywhere for a while, somebody goes and looks all the same.
     * @param top height of the highest ground in its column that is still to be dug, below zero where there is none, @param idle ticks since the ground became less
     * @param seen somebody has seen the cell itself, @param open somebody has seen that nothing lies right on it, as under a tree or a ledge
     */
    static boolean under(int top, int height, int idle, boolean seen, boolean open) { return top > height && idle < DUG && !seen && !open; }

    /** Ticks without a cell of ground less after which nobody waits for it any more. */
    static final int DUG = 400;

    /**
     * Ticks until the wall needs the ground. It was the whole span at any time, so the crew took people from the ground as fast as the cells
     * went, and at a lodge of the 25th a third of them were left after that span and some after two.
     * @param age ticks since the order
     */
    static int left(int age) { return Math.max(REST, SPAN - age); }

    /** @param loads trips for raw material that nobody is out for yet, @param left ticks until the wall needs the ground */
    static int clearing(int crew, int open, int buried, int loads, int left) {
        if (open <= 0) return 0;
        if (loads <= 0) return crew;
        double ground = (double) (open + buried) * CELL, fetching = (double) loads * LOAD;
        // At a lodge of the 25th one to five of 25 dug at a hill of a thousand cells while the first stones came, and then the wall waited
        // for the ground. As long as something is missing half of the crew is enough for it.
        int share = Math.min(Math.ceilDiv(crew, 2), (int) Math.ceil(Math.max(crew * ground / (ground + fetching), ground / left)));
        // Cells next to each other are one builder's work.
        return Math.min(crew, Math.max(LEAST, Math.min(share, Math.ceilDiv(open, CrewBalance.CELLS))));
    }
}
