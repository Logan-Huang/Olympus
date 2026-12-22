package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Only server-thread inputs. A success requires observing the requested postcondition. */
interface Skill {
    enum Outcome { RUNNING, SUCCESS, FAILED }

    Outcome tick(EntityPlayerMPFake player);

    String detail();

    /** Zero-based stage in an explicit player request. */
    default int step() { return 0; }

    /** Opt in only where there is a safe checkpoint and no pending interaction to replay. */
    default boolean yieldForRetreat(EntityPlayerMPFake player) { return false; }

    /** After a retreat, some jobs can choose a fresh destination from the player's safe landing. */
    default boolean canResumeAway() { return false; }

    /**
     * The walk back to where a retreat began failed. A job that can start its current step again from here says so,
     * and goes on. Otherwise the job ends.
     */
    default boolean displaced(EntityPlayerMPFake player) { return false; }

    /** True while the job only waits in place, so the player may look around without moving. */
    default boolean loitering() { return false; }

    /** True while the job gets its body out of holes by itself, so that {@link HoleWatch} keeps out of it. */
    default boolean leavesHoles() { return false; }

    /** True on the tick this job's own portal contact has carried the player into another dimension. */
    default boolean crossed(EntityPlayerMPFake player) { return false; }

    default String skillName() {
        String name = getClass().getSimpleName();
        return name.isEmpty() ? "follow" : name.toLowerCase(java.util.Locale.ROOT);
    }

    /** Release inputs, unfinished interactions and reservations, even on failure. */
    void stop(EntityPlayerMPFake player);
}
