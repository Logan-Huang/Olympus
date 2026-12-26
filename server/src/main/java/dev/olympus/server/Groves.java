package dev.olympus.server;

/**
 * When somebody who fells for a building site goes on to the next grove. The walk there costs a hundred ticks, another
 * trip costs the whole way twice. At the lodge of the 24th nearly every load of thirty-two logs came home with twenty-one.
 */
final class Groves {
    private Groves() {}

    /** Groves for one load. After that it goes home with what there is. */
    static final int MOST = 3;
    /** {@link Gather} has seen to everything closer than this, and nobody walks further than that for the rest of a load. */
    private static final int FELLED = 24, NEXT = 48;

    /** A paid tree earns a fresh chance at the next one. Looking again at
     * empty ground or recovering a borrowed lift log earns nothing. */
    static final class Misses {
        private int deferred;

        boolean retry(boolean standing, int cut) {
            return ++deferred <= (standing ? 6 : 2) + cut / 8;
        }

        void rescan(int before, int collected) {
            if (collected > before) deferred = 0;
        }
    }

    /** @param before in the pack when the last grove was begun, @param groves felled so far. One that gave nothing was the last. */
    static boolean another(int due, int load, int before, int groves) {
        return groves < MOST && load > before && due - load >= SupplyPlan.TREE;
    }

    /** Whether a tree so far from the felled grove belongs to another one that is worth the walk. */
    static boolean next(int dx, int dz) {
        int far = dx * dx + dz * dz;
        return far > FELLED * FELLED && far <= NEXT * NEXT;
    }
}
