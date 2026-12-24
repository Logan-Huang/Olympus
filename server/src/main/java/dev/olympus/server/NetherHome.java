package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Back to a portal the crew remembers when the own steps are lost, for example after a restart: over open floor as long as
 * that leads anywhere, and a few steps through plain rock wherever it does not. Bounded by ticks and by steps dug.
 */
final class NetherHome implements Skill {
    private static final int LIMIT = 12_000, STEPS = 160, REFUSALS = 12;
    private final Claims claims;
    private final BlockPos goal;
    private final double radius;
    private final NetherWalk walk = new NetherWalk();
    /** The portal is often beside somebody's house. Next to that the ground may be dug on the way home, never the house itself. */
    private final Handiwork others = new Handiwork(3);
    private NetherStep step;
    private int ticks, made, dig, refused, turn, blocked;

    NetherHome(Claims claims, BlockPos goal, double radius) {
        this.claims = claims;
        this.goal = goal.immutable();
        this.radius = radius;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT || made > STEPS || refused > REFUSALS) return Outcome.FAILED;
        others.look(p);
        if (step != null) {
            var result = step.tick(p);
            if (result == Outcome.RUNNING) return result;
            step.stop(p);
            step = null;
            if (result == Outcome.SUCCESS) {
                made++;
                dig--;
                blocked = 0;
            } else {
                refused++;
                blocked++;
            }
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        int dx = goal.getX() - p.getBlockX(), dy = goal.getY() - p.getBlockY(), dz = goal.getZ() - p.getBlockZ();
        if (Math.hypot(dx, dz) <= radius && Math.abs(dy) <= 2) {
            walk.stop(p);
            return Outcome.SUCCESS;
        }
        if (dig <= 0) {
            switch (walk.toward(p, Vec3.atBottomCenterOf(goal), radius)) {
                case ARRIVED -> { return Outcome.SUCCESS; }
                case BLOCKED -> dig = 4;
                default -> { }
            }
            return Outcome.RUNNING;
        }
        var next = DriftPlan.next(dx, dy, dz, turn);
        // Beside it, and a wall between: straight on.
        var side = next != null ? next.side() : Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? DriftPlan.Side.EAST : DriftPlan.Side.WEST
                : dz > 0 ? DriftPlan.Side.SOUTH : DriftPlan.Side.NORTH;
        int rise = next != null ? next.rise() : 0;
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= 1) turn++;
        if (blocked > 0) {
            var others = DriftPlan.others(dx, dz, side);
            side = others.get((blocked - 1) % others.size());
        }
        step = new NetherStep(claims, p.blockPosition(), toward(side), rise).bridging().beside(others);
        return Outcome.RUNNING;
    }

    static Direction toward(DriftPlan.Side side) {
        for (var way : Direction.Plane.HORIZONTAL) if (way.getStepX() == side.x && way.getStepZ() == side.z) return way;
        throw new IllegalStateException("No such side");
    }

    @Override public String detail() { return "no safe way back to the portal at " + goal.toShortString() + " after " + made + " steps dug"; }
    @Override public boolean canResumeAway() { return true; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (step != null) step.stop(p);
        step = null;
        walk.stop(p);
    }
}
