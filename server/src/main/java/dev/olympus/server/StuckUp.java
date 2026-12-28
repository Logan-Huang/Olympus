package dev.olympus.server;

/**
 * How long somebody has looked for a way down from a house without finding one. After ten seconds a drop need not heal by itself. Twelve
 * health have to be left, and somebody with twelve and nothing to eat does not heal, so for that one no drop was ever small enough: at a
 * cottage one stood in the last gap of the gable from tick 17,200 to the end, and the crew waited for the place. After a minute seven will do.
 */
final class StuckUp {
    /** Health that has to be left after a drop, first and after a minute. */
    static final int LEFT = 12, LAST = 7;
    /** Ticks after which food for a meal will do, and after which there is no other way any more. */
    static final int PATIENCE = 200, MINUTE = 1_200;
    /** So long without a look means that this one has been down meanwhile. */
    private static final int AGAIN = 300;

    /** Steps off that came to nothing in one place, and the ticks after which that place counts anew. */
    static final int REFUSED = 2, ELSEWHERE = 600;

    private int since = Integer.MIN_VALUE, last;
    /** The step it set out for last. */
    ShelfDescent leap;
    private long place = Long.MIN_VALUE;
    private int refused, refusedAt;

    /**
     * A step off this place came to nothing before the edge. At the lab the same one was tried 191 times with full health, up to the end. A look
     * over the edge that shows no ground does not count: eleven of 76 at the lodges found theirs with the third look and later.
     */
    void refused(long at, int now) {
        if (at != place) refused = 0;
        place = at;
        refused++;
        refusedAt = now;
    }

    /** Whether nobody need try from this place for now. Another one on the roof may do. */
    boolean barren(long at, int now) { return at == place && refused >= REFUSED && now - refusedAt < ELSEWHERE; }

    /** For how many ticks it has looked. To be asked at every look. */
    int waited(int now) {
        if (since == Integer.MIN_VALUE || now - last > AGAIN) since = now;
        last = now;
        return now - since;
    }

    /** The health that has to be left after so long. */
    static int left(int waited) { return waited >= MINUTE ? LAST : LEFT; }
}
