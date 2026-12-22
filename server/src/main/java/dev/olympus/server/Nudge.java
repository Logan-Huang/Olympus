package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * A short, straight step onto the middle of a seen floor cell next to the worker, for when the navigator stalls
 * on an awkward edge such as the corner of a stair. Jumps, up to three times, when the body bumps a one-block lip.
 * At most 40 ticks.
 */
final class Nudge implements Skill {
    private final BlockPos feet;
    private int ticks;
    private int jumps, jumpedAt = -100;
    private String detail;

    Nudge(BlockPos feet) {
        this.feet = feet.immutable();
        detail = "stepping clear to " + feet.toShortString();
    }

    /** The nearest seen, lava-free floor cell within two blocks that is not the cell the worker is in. */
    static Nudge unstick(EntityPlayerMPFake p, StrongholdView view) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (var cell : view.floors) {
            if (Math.abs(cell.getY() - p.getBlockY()) > 1 || view.nearLava(cell) || cell.equals(p.blockPosition())) continue;
            double d = Math.hypot(cell.getX() + 0.5 - p.getX(), cell.getZ() + 0.5 - p.getZ());
            if (d < 0.6 || d > 2.0) continue;
            double cost = d + (cell.getY() == p.getBlockY() ? 0 : 0.75);
            if (cost < nearest) {
                nearest = cost;
                best = cell;
            }
        }
        return best == null ? null : new Nudge(best);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        var goal = Vec3.atBottomCenterOf(feet);
        double d = Math.hypot(goal.x - p.getX(), goal.z - p.getZ());
        if (p.onGround() && d <= 0.25 && Math.abs(p.getY() - feet.getY()) < 0.6) {
            input.stopMovement();
            return Outcome.SUCCESS;
        }
        if (++ticks > 40 || p.isInLiquid() || p.isOnFire()) {
            input.stopMovement();
            detail = "could not step clear to " + feet.toShortString();
            return Outcome.FAILED;
        }
        input.lookAt(new Vec3(goal.x, p.getEyeY(), goal.z));
        p.setYHeadRot(p.getYRot());
        // Keep the landing aligned while airborne instead of circling the target.
        input.setForward(d < 0.14 ? 0f : d < 0.6 ? 0.3f : 0.6f);
        if (p.horizontalCollision && p.onGround() && jumps < 3 && ticks - jumpedAt > 8 && feet.getY() >= p.getBlockY()) {
            jumps++;
            jumpedAt = ticks;
            input.start(ActionType.JUMP, Action.once());
        }
        return Outcome.RUNNING;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
}
