package dev.olympus.server;

/**
 * An order of about one tree. A tree is always cut whole, so a large oak for six logs keeps the wall waiting: at the cottage of the
 * 25th somebody had five of six in the pack, began one, and came home 2,900 ticks later with twenty-one more. Pure, unit tested.
 */
final class SmallOrder {
    private SmallOrder() {}

    /**
     * Whether so little is still wanted that a large tree comes after all others in sight. It has fourteen logs and more. At a lodge of the 26th two
     * with eleven to go took one each: 1,700 ticks in the crown, 900 for what fell, and no log at the site for the last forty blocks.
     */
    static boolean picky(int due, int have) { return due - have <= SupplyPlan.HOME; }

    /**
     * The same for whoever has no axe, however much is wanted. At the lodge of the 25th somebody cut and gathered the 27 logs of a large oak by hand in 5,300
     * ticks. The others of that wave took 140 a log and not 200.
     */
    static boolean picky(int due, int have, boolean axe) { return !axe || picky(due, have); }

    /** Whether to go home with what there is when only a large tree is left. With less than half of the order, or more than a tree to go, it is still
     * worth it. */
    static boolean enough(int due, int have) { return have > 0 && due - have <= SupplyPlan.TREE && have * 2 >= due; }

    /**
     * Whether so much is in the pack that a large tree is for somebody else, whatever was ordered. At a lodge of the 25th somebody with fifteen logs began
     * one, was called home in its crown, and came down 2,000 ticks later. The wall had no log in the meantime.
     */
    static boolean laden(int have) { return have >= SupplyPlan.HOME; }

    /** Ticks at the trees after which somebody goes home with what there is, and for each log of a long order. A log takes 88 on the average. */
    static final int LATE = 1500, PACE = 100;

    /** @param since ticks since the first tree of this trip was reached, however long the way there was, @param due logs of the order */
    static boolean late(int since, int have, int due) { return since > Math.max(LATE, PACE * due) && have >= SupplyPlan.FEW; }

    /** Logs of a tree that somebody fells on the way out, however much the wall waits: about 300 ticks, and no tree is left half for them. */
    static final int LAST = 3;

    /**
     * Whether a begun tree waits for whoever is free after the house, so that this pack comes home now. At a lodge of the 26th somebody was called with 18 logs,
     * came home 2,500 ticks later with 45, and for 800 of those the site had no log. Whoever has not been called stays for less than a tree. Whoever has been
     * called with all that it went for comes in any case: at the lodge r6-n51a nobody lacked a log at that moment, and 800 ticks later everybody did.
     * @param full it has all that it went for, @param lacks logs that the free cells take beyond what is at the site or on the way back
     */
    static boolean hurries(boolean called, boolean full, int brought, int lacks) {
        if (called && full) return true;
        return (called ? lacks > 0 : full && lacks >= SupplyPlan.TREE) && brought >= Math.min(lacks, SupplyPlan.HOME);
    }

    /** @param rest logs of the tree that show from where the worker stands */
    static boolean leaves(int rest) { return rest > LAST; }

    /**
     * The last logs come down first only where a pole in the trunk reaches them. At the lodge r6-n51a the last two hung on a limb, and a second pole went up
     * eleven blocks for them after the call: 980 ticks.
     * @param limb one of them takes a pole of its own
     */
    static boolean leaves(int rest, boolean limb) { return leaves(rest) || rest > 0 && limb; }

    /** Whether a sideways log so far from the foot of a tree is a limb of that tree. The widest ones end six blocks out. */
    static boolean limb(int dx, int dy, int dz) { return dy >= 2 && dy <= 24 && Math.max(Math.abs(dx), Math.abs(dz)) <= 6; }
}
