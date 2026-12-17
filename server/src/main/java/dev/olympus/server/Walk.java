package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** A walk to a previously witnessed destination. Wait for momentum to settle before handing off. */
final class Walk implements Skill {
    private final Vec3 goal;
    private final double radius;
    private final Navigator navigator = new Navigator();
    private String detail;
    private int ticks;
    private int still;

    Walk(BlockPos destination, double radius) {
        this.goal = Vec3.atBottomCenterOf(destination);
        this.radius = radius;
        detail = "walking to " + destination.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 500) {
            detail = "walk timed out";
            return Outcome.FAILED;
        }
        var result = navigator.tick(player, goal, radius);
        if (result == Navigator.Result.ARRIVED) {
            if (player.getDeltaMovement().horizontalDistance() < 0.025 && ++still >= 3) return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        still = 0;
        if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
        detail += " " + result;
        return Outcome.FAILED;
    }

    @Override public void stop(EntityPlayerMPFake player) { navigator.stop(player); }
    @Override public String detail() { return detail; }
}
