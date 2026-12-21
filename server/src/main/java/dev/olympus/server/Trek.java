package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/**
 * A long walk in short witnessed legs. Each leg is an ordinary {@link Walk}; one that is refused swings aside before
 * the next. A place someone has stood is approached exactly, a bare column only roughly, at whatever height it has.
 */
final class Trek implements Skill {
    private static final double NEAR = 6, FINAL = 28;
    private final BlockPos goal;
    private final double radius;
    private final boolean exact;
    private final TrekPlan.Spot column;
    private Walk walk;
    private TrekPlan.Spot leg;
    private boolean last;
    private int ticks, limit, detour, idle, refused;
    private double best = Double.MAX_VALUE;
    private String detail = "";

    private Trek(BlockPos goal, double radius, boolean exact) {
        this.goal = goal.immutable();
        this.radius = radius;
        this.exact = exact;
        column = new TrekPlan.Spot(goal.getX() + 0.5, goal.getZ() + 0.5);
    }

    static Trek to(BlockPos stance, double radius) { return new Trek(stance, radius, true); }
    static Trek toward(BlockPos column, double radius) { return new Trek(column, radius, false); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        double distance = column.distance(p.getX(), p.getZ());
        if (limit == 0) limit = 2400 + (int) (distance * 25);
        if (++ticks > limit) return fail("the walk took too long");
        detail = Math.round(distance) + " blocks to go";
        if (!exact && distance <= radius && p.onGround()) return arrive(p);
        if (walk != null) {
            // A leg ends near its column. Its height was only a guess.
            if (!last && leg.distance(p.getX(), p.getZ()) <= NEAR && p.onGround()) return advance(p, distance);
            var result = walk.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (result == Outcome.SUCCESS) return last ? arrive(p) : advance(p, distance);
            String reason = walk.detail();
            walk.stop(p);
            walk = null;
            detour++;
            if (++refused > 14 || detour > TrekPlan.SWINGS) return fail("no way through: " + reason);
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        last = exact && distance <= FINAL && detour % 3 == 0;
        if (last) walk = new Walk(goal, radius);
        else {
            leg = TrekPlan.leg(p.getX(), p.getZ(), column, detour);
            walk = new Walk(BlockPos.containing(leg.x(), p.getY(), leg.z()), 3);
        }
        return Outcome.RUNNING;
    }

    private Outcome advance(EntityPlayerMPFake p, double distance) {
        walk.stop(p);
        walk = null;
        if (distance < best - 8) {
            best = distance;
            detour = 0;
            idle = 0;
        } else if (++idle > 10) return fail("walking in circles");
        else if (detour > 0) detour--;
        return Outcome.RUNNING;
    }

    private Outcome arrive(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
        detail = "";
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (walk != null && !walk.yieldForRetreat(p)) return false;
        // The next leg starts from wherever the retreat ends.
        if (walk != null) walk.stop(p);
        walk = null;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
    }
}
