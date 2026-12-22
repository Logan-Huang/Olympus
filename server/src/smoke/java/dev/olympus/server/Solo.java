package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/**
 * Moves a body by a skill it has not been given as a job. For the job table it is idle, so the watch for holes would come
 * for it as well and two would steer one body. In play every skill is a job, and there the watch stays on.
 */
final class Solo {
    private Solo() {}

    static Skill.Outcome tick(Skill skill, EntityPlayerMPFake p) {
        HoleWatch.clear();
        return skill.tick(p);
    }
}
