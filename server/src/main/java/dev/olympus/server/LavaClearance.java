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
