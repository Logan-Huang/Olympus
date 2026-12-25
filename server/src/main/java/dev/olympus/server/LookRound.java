package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Stand still and see whether somebody built here, before the first cut. */
final class LookRound implements Skill {
    /** One look takes 25 ticks. */
    private static final int LIMIT = 200;
    private final Handiwork others;
    private int ticks;

    LookRound(Handiwork others) { this.others = others; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        others.look(p);
        return others.ready(p) ? Outcome.SUCCESS : ++ticks > LIMIT ? Outcome.FAILED : Outcome.RUNNING;
    }

    @Override public String detail() { return "looking whether somebody built here"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
