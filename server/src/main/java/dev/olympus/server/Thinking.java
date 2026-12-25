package dev.olympus.server;

/**
 * Shares out the planning of one server tick. Somebody alone may think as much as they like. When a whole crew sets off at
 * once everybody gets a part of it, and at least one cell. A plan then takes a few ticks longer, which nobody stands still
 * for. Server thread only. Pure.
 */
final class Thinking {
    /** Cells expanded in one tick by all walkers together, at most four new looks each. More than this only when so many walk that each has one. */
    static final int TOGETHER = 72;
    /** Looks in one tick by all walkers together at up to fourteen blocks of open ground. Such a look takes some 200 rays. */
    static final int FAR = 8;
    private final int together, far;
    private int tick = Integer.MIN_VALUE, asked, before, looks;

    Thinking() { this(TOGETHER, FAR); }

    Thinking(int together, int far) {
        this.together = together;
        this.far = far;
    }

    /** @param wanted cells somebody would expand in this tick if nobody else did */
    int share(int now, int wanted) {
        turn(now);
        asked++;
        int crew = Math.max(asked, before);
        // What does not go into equal parts goes to others in each tick.
        int over = Math.floorMod(asked + now, crew) < together % crew ? 1 : 0;
        return Math.clamp(together / crew + over, 1, wanted);
    }

    /** Whoever is refused asks again in the next tick, and goes on over the ground right ahead in the meantime. */
    boolean far(int now) {
        turn(now);
        return looks++ < far;
    }

    private void turn(int now) {
        if (now == tick) return;
        before = now == tick + 1 ? asked : 0;
        asked = looks = 0;
        tick = now;
    }
}
