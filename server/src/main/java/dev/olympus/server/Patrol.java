package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

import java.util.SplittableRandom;

/**
 * A short night watch around home: walk to a few points on a ring, stop and look around at each.
 * Hostile mobs are left to the usual combat reflexes. Uses only ordinary walking and looking.
 */
final class Patrol implements Skill {
    private final BlockPos center;
    private final int radius;
    private final int legs;
    private final SplittableRandom random;
    private final Gaze.Axis yaw = new Gaze.Axis(), pitch = new Gaze.Axis();
    private Walk walk;
    private double bearing;
    private int done, misses, watching, glance;
    private float lookYaw, lookPitch;

    Patrol(BlockPos center, int radius, int legs, long seed) {
        this.center = center.immutable();
        this.radius = radius;
        this.legs = legs;
        this.random = new SplittableRandom(seed);
        this.bearing = random.nextDouble() * Math.PI * 2;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (watching > 0) {
            watching--;
            watch(player);
            return Outcome.RUNNING;
        }
        if (done >= legs) return Outcome.SUCCESS;
        if (walk == null) {
            bearing += Math.PI * (0.45 + random.nextDouble() * 0.5);
            int reach = Math.max(3, radius - random.nextInt(Math.max(1, radius / 2)));
            walk = new Walk(center.offset((int) Math.round(Math.cos(bearing) * reach), 0,
                    (int) Math.round(Math.sin(bearing) * reach)), 1.8);
        }
        var outcome = walk.tick(player);
        if (outcome == Outcome.RUNNING) return outcome;
        walk.stop(player);
        walk = null;
        if (outcome == Outcome.FAILED && ++misses > 2) return done > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        if (outcome == Outcome.SUCCESS) done++;
        watching = 50 + random.nextInt(70);
        glance = 0;
        return Outcome.RUNNING;
    }

    /** Scan the surroundings slowly, as a guard would. */
    private void watch(EntityPlayerMPFake player) {
        if (--glance <= 0) {
            lookYaw = Mth.wrapDegrees(player.getYRot() + (random.nextFloat() * 2 - 1) * 110);
            lookPitch = -4 + random.nextFloat() * 14;
            glance = 25 + random.nextInt(35);
        }
        float y = yaw.step(player.getYRot(), lookYaw, 8f, true);
        float p = pitch.step(player.getXRot(), lookPitch, 5f, false);
        if (y == player.getYRot() && p == player.getXRot()) return;
        Survival.inputs(player).look(y, p);
        player.setYHeadRot(player.getYRot());
    }

    @Override public String detail() { return "keeping watch near home " + done + "/" + legs; }
    @Override public String skillName() { return "patrol"; }

    /** A guard leaves the round at once for what comes near, and goes on from wherever that ended. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        stop(player);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (walk != null) walk.stop(player);
        walk = null;
    }
}
