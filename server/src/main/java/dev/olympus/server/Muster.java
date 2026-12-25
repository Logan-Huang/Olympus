package dev.olympus.server;

/**
 * The start of a site. Whoever lacks material waits a moment for the rest of the crew, which may have it in the pack.
 * Only one builder at a time looks for a place to stand, and one whose turn has not come yet lacks nothing. The whole crew
 * once stood still for this, with full packs. Pure.
 */
final class Muster {
    /** Ticks from the first look for material. */
    static final int WAIT = 100;

    private int until;

    /** @param job whether the builder has a block to lay. @param searching whether it only waits for its turn to look for one */
    static boolean lacks(boolean job, boolean searching) { return job || !searching; }

    /**
     * Whether to wait for the others before anybody sets out. The first who asks starts the clock. Once everybody is there
     * the plan knows every pack, and there is nothing left to wait for.
     * @param crew builders of this site, @param here those of them who have reported
     */
    boolean waits(int crew, int here, int now) {
        if (until == 0) until = now + WAIT;
        return here < crew && now < until;
    }
}
