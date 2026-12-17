package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Only server-thread inputs. A success requires observing the requested postcondition. */
interface Skill {
    enum Outcome { RUNNING, SUCCESS, FAILED }

    Outcome tick(EntityPlayerMPFake player);

    String detail();

    /** Opt in only where there is a safe checkpoint and no pending interaction to replay. */
    default boolean yieldForRetreat(EntityPlayerMPFake player) { return false; }

    default String skillName() {
        String name = getClass().getSimpleName();
        return name.isEmpty() ? "follow" : name.toLowerCase(java.util.Locale.ROOT);
    }

    /** Release inputs, unfinished interactions and reservations, even on failure. */
    void stop(EntityPlayerMPFake player);
}
