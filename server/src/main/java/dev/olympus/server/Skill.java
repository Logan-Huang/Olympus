package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** Only server-thread inputs. A success requires observing the requested postcondition. */
interface Skill {
    enum Outcome { RUNNING, SUCCESS, FAILED }

    Outcome tick(EntityPlayerMPFake player);

    String detail();

    /** Release inputs, unfinished interactions and reservations, even on failure. */
    void stop(EntityPlayerMPFake player);
}
