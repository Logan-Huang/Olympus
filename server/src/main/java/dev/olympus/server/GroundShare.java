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
    /** Others who stay at the ground when somebody with a pickaxe leaves for the rock. */
    static final int STAY = 2;

    private GroundShare() {}

    /**
     * Others who have to clear before somebody goes for a load. Anybody can dig earth, but nobody else brings a stone. At four lodges on
     * a slope six or seven had made a pickaxe by tick 1,700 and cleared the hill with it, and the first stones came 3,000 ticks later.
     * @param open cells that can be cut now, @param buried those under them, @param digs has a pickaxe, and the house needs one more at the rock
     */
    static int others(int crew, int open, int buried, int loads, boolean digs) {
        int share = clearing(crew, open, buried, loads);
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

    /** @param loads trips for raw material that nobody is out for yet */
    static int clearing(int crew, int open, int buried, int loads) {
        if (open <= 0) return 0;
        if (loads <= 0) return crew;
        double ground = (double) (open + buried) * CELL, fetching = (double) loads * LOAD;
        // At a lodge of the 25th one to five of 25 dug at a hill of a thousand cells while the first stones came, and then the wall waited
        // for the ground. As long as something is missing half of the crew is enough for it.
        int share = Math.min(Math.ceilDiv(crew, 2), (int) Math.ceil(Math.max(crew * ground / (ground + fetching), ground / SPAN)));
        // Cells next to each other are one builder's work.
        return Math.min(crew, Math.max(LEAST, Math.min(share, Math.ceilDiv(open, CrewBalance.CELLS))));
    }
}
