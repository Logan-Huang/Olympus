package dev.olympus.server;

import java.util.function.BooleanSupplier;

/**
 * No house counts as finished with somebody of the crew shut in. Whoever is about to end the work looks where all of them
 * stand, since an idle one has its turn only now and then, and waits for them. Not for ever: one who cannot get out does not
 * keep the house open.
 */
final class ComeOut {
    /** Ticks between two looks, and how long it waits at most for the same people. */
    static final int LOOK = 10, PATIENCE = 600;

    private int next = Integer.MIN_VALUE, until;
    private boolean inside, waiting;

    /** @param anybody goes over the crew once and has everybody asked who is shut in */
    boolean waits(int now, BooleanSupplier anybody) {
        if (now < next) return inside;
        next = now + LOOK;
        inside = anybody.getAsBoolean();
        if (inside && !waiting) until = now + PATIENCE;
        waiting = inside;
        if (inside && now >= until) inside = false;
        return inside;
    }
}
