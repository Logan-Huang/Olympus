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
    static final int FELLED = 24, NEXT = 48;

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

    /** Blocks from home from which on the way there and back costs more than the search for another tree. */
    static final int FAR = 2 * NEXT;

    /**
     * Whether somebody so far out goes on to the next tree that the crew has seen, instead of home. A block of way takes six ticks. So it looks as long as the
     * way home would take without a new log, and half as long once it has half of its load. At a house on a snow plain 37 trips over 300 blocks brought ten logs
     * each: most had turned round at the first spot that a mate had felled before them.
     * @param home blocks to there, @param idle ticks since the last log, or since it reached the first tree
     */
    static boolean onward(int due, int load, double home, int idle) {
        return home >= FAR && due - load >= SupplyPlan.TREE && idle <= home * (2 * load >= due ? 3 : 6);
    }

    /** Blocks from home from which on somebody looks about for another tree that nobody has seen yet. */
    static final int OUT = NEXT + NEXT / 2;

    /**
     * Whether somebody who has cut the last tree in view, and nobody knows of another, walks on and looks for one. Close to home that is a waste, see
     * {@link Gather#strays}. Far out one tree is a poor load: in the lab one went home over 87 blocks with four of 45 logs, and the next spruce stood 28 blocks
     * further on. Half as long as for a tree that is known, since there may be none.
     * @param home blocks from the last tree to there, @param idle ticks since the last log
     */
    static boolean ranges(int due, int load, double home, int idle) { return load > 0 && home >= OUT && due - load >= SupplyPlan.TREE && idle <= home * 3; }

    /**
     * Whether that tree lies near enough to the way home. Another trip would cost the whole way twice, so up to once of it more is a gain. With half of it
     * somebody 126 blocks out went home with one tree, and the next one 54 blocks away was five blocks too far.
     * @param on blocks to it, @param back from there to the house, @param home to the house from here
     */
    static boolean onTheWay(double on, double back, double home) { return on + back - home <= home; }

    /** Ticks that somebody still looks about who has reached a grove and found nothing free in it. */
    static final int VAIN = 600;

    /** The search has gone on for so long by now that no more than {@link #VAIN} are left of it. At two lodges of the 25th it went on for 1,200 and found
     * nothing. A land without any tree in sight is another matter and gets the whole time. */
    static int after(int vain, int patience) { return Math.max(vain, patience - VAIN); }

    /** Whether a search was given up for the ticks that a way took which led nowhere. That says something about the way and nothing about the trees. */
    static boolean astray(int vain, int lost, int patience) { return vain > patience && vain - lost <= patience; }

    /** Whether a tree so far from the felled grove belongs to another one that is worth the walk. */
    static boolean next(int dx, int dz) { return !same(dx, dz) && dx * dx + dz * dz <= NEXT * NEXT; }

    /** Whether it belongs to that grove itself. */
    static boolean same(int dx, int dz) { return dx * dx + dz * dz <= FELLED * FELLED; }
}
