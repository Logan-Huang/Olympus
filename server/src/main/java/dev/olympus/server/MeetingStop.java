package dev.olympus.server;

/**
 * Someone stands near with something to hand over. The other goes on with the cut or the menu at hand, stops at the
 * next step of a walk, and stands still until the item is over or the short wait is up. The job itself stays as it is.
 */
final class MeetingStop {
    /** How long a donor may ask, and how long the other stands still for it. */
    static final int ASK = 300, STAND = 90;

    private final int asked;
    private int stopped = -1;
    private boolean over;

    MeetingStop(int now) { asked = now; }

    /** True while the walk pauses. {@code walking} means feet on the ground, hands free and a step under way. */
    boolean hold(int now, boolean walking, boolean near) {
        if (over) return false;
        if (!near || (stopped < 0 ? now - asked > ASK : now - stopped > STAND)) {
            over = true;
            return false;
        }
        if (stopped < 0 && walking) stopped = now;
        return stopped >= 0;
    }

    boolean standing() { return stopped >= 0 && !over; }
    boolean over() { return over; }
    void end() { over = true; }
}
