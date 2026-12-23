package dev.olympus.server;

/**
 * How far to back off from lava that has just been seen. Lava keeps spreading after it is opened: on level
 * ground 3 blocks from its source in the Overworld and 7 in the Nether. Pure rules, no world reads.
 */
final class LavaClearance {
    private LavaClearance() {}

    static int blocks(boolean nether) { return nether ? 8 : 5; }

    /**
     * The index of the tread to back off to, walking back at most 12 treads from {@code at}, given each
     * tread's squared distance from the lava: the first at least {@code clearance} blocks away, else the
     * farthest one that is further than {@code here}, else -1.
     * Stop the search at any intervening approach to the spill.
     */
    /**
     * Treads to back up. A cave full of water or a cliff on every side does not get better six treads further on, so from the
     * fifth time without getting any deeper it is a long way.
     */
    static int retrace(int rounds, int usual) { return rounds < 5 ? usual : rounds < 7 ? 32 : 96; }

    /** The last step before {@code at} that lies this far away, however long the way back to it is, or the first of all. */
    static int before(double[] away, int at, int clearance) {
        for (int i = Math.min(at, away.length) - 1; i > 0; i--) if (away[i] >= (double) clearance * clearance) return i;
        return 0;
    }

    static int retreat(double[] away, int at, double here, int clearance) {
        int best = -1;
        double far = here;
        for (int i = Math.min(at, away.length) - 1; i >= Math.max(0, at - 12); i--) {
            // A sample can spill behind the miner. A distant dry point on
            // the other side is not an escape route through the spill.
            if (here > 0 && (away[i] <= 1 || away[i] < here)) break;
            if (away[i] >= (double) clearance * clearance) return i;
            if (away[i] > far) { best = i; far = away[i]; }
        }
        return best;
    }
}
