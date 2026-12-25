package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** The walk out to a creeper that a teammate has called out. Once it is in view the fight takes over. */
final class CreeperSortie {
    /** Near enough to see it, and still out of its sight for a moment. */
    private static final double CLOSE = 9, CHARGED = 17;
    /** Ticks on the spot for the fight to take over before the call counts as answered. */
    private static final int WAIT = 40;
    private Walk walk;
    private int waited;
    private BlockPos goal;

    /** One tick on the way. False when there is no way or nothing to be seen where it was. */
    boolean tick(EntityPlayerMPFake p, CreeperAlarm.Sight call) {
        var at = BlockPos.containing(call.at());
        if (goal == null || !goal.closerThan(at, 6)) {
            stop(p);
            goal = at;
            waited = 0;
            walk = new Walk(at, call.charged() ? CHARGED : CLOSE);
        }
        var outcome = walk.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return true;
        if (outcome == Skill.Outcome.SUCCESS && ++waited < WAIT) {
            Survival.inputs(p).stopMovement();
            Navigator.face(p, call.at().add(0, 1, 0), 45);
            return true;
        }
        stop(p);
        return false;
    }

    void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
        goal = null;
    }
}
