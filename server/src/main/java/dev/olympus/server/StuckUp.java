package dev.olympus.server;

/**
 * How long somebody has looked for a way down from a house without finding one. Twelve of twenty health have to be left after a drop.
 * Somebody with twelve and nothing to eat does not heal, so for that one no drop was ever small enough: at a cottage one stood
 * in the last gap of the gable from tick 17,200 to the end, and the crew waited for the place. After ten seconds of looking seven
 * are enough. It is a fall like any other, with its damage.
 */
final class StuckUp {
    /** Health that has to be left, first and after the wait. */
    static final int LEFT = 12, LAST = 7;
    private static final int PATIENCE = 200;
    /** With food in the pack a meal and the healing come first. */
    private static final int MEAL = 1_200;
    /** So long without a look means that this one has been down meanwhile. */
    private static final int AGAIN = 300;

    private int since = Integer.MIN_VALUE, last;

    /** @param food something to eat in the pack, or fed well enough to heal @param threat a monster in sight */
    int left(boolean food, boolean threat, int now) {
        if (since == Integer.MIN_VALUE || now - last > AGAIN) since = now;
        last = now;
        return !threat && now - since >= (food ? MEAL : PATIENCE) ? LAST : LEFT;
    }
}
