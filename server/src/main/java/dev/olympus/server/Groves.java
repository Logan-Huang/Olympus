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

    /** @param before in the pack when the last grove was begun, @param groves felled so far. One that gave nothing was the last. */
    static boolean another(int due, int load, int before, int groves) {
        return groves < MOST && load > before && due - load >= SupplyPlan.TREE;
    }

    /** Times that somebody turns back to the same trees within one load. */
    static final int SPILLS = 4;

    /**
     * One log that rolled out of sight ends the job at the trees, but the trees still stand. Loads of four and twenty logs came
     * home from a full wood, because everything close by was struck off as felled.
     * @param bare whether no free trunk was left there, @param spills times that this has been answered with yes in this load
     */
    static boolean same(int due, int load, int before, boolean bare, int spills) {
        return !bare && spills < SPILLS && load > before && due - load >= SupplyPlan.TREE;
    }

    /** Whether a tree so far from the felled grove belongs to another one that is worth the walk. */
    static boolean next(int dx, int dz) { return !same(dx, dz) && dx * dx + dz * dz <= NEXT * NEXT; }

    /** Whether it belongs to that grove itself. */
    static boolean same(int dx, int dz) { return dx * dx + dz * dz <= FELLED * FELLED; }
}
