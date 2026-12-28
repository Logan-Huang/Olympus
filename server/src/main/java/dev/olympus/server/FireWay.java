package dev.olympus.server;

/**
 * Whether somebody who is on the way to the furnaces gets there. Others stay away for them, since one is enough for what is done. At an order of the 26th one stood
 * at the edge of a pond for 1,110 ticks with such an errand and never moved a block. Fifteen pieces lay done, the wall waited for four panes, and everybody else
 * was refused. Twenty seconds after the end of that errand somebody fetched fourteen in 170 ticks. Pure.
 */
final class FireWay {
    /** Blocks that somebody comes nearer in so many ticks. A walk makes that in twenty. */
    static final int NEARER = 4, PATIENCE = 60;
    /** Blocks within which a body has not left its place. */
    static final int PLACE = 2;

    private Object goal;
    private double least;
    private int since;

    /** Once a tick. @param goal where the way leads, null for none, @param away blocks that are left */
    void at(Object goal, double away, int now) {
        if (goal != null && goal.equals(this.goal) && away > least - NEARER) return;
        this.goal = goal;
        least = away;
        since = now;
    }

    /** It has come nearer a moment ago, or has only just set out. */
    boolean comes(int now) { return goal == null || now - since <= PATIENCE; }

    /**
     * Whether a mate on the way there is a reason for this one to stay.
     * @param comes see {@link #comes}, @param stands the wall stands still for it. Then whoever is there first goes
     * @param mate blocks that the mate has left, @param own those of this one
     */
    static boolean ahead(boolean comes, boolean stands, double mate, double own) { return comes && (!stands || mate < own); }

    /** The body got nowhere from where the way began, so the next furnace is no nearer either. */
    static boolean rooted(double moved) { return moved < PLACE; }
}
