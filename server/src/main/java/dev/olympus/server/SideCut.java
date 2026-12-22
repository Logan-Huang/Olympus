package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A few blocks of level passage into natural rock, away from water in view and from the stones that hold it back. Where
 * a leak has closed the way up, new steps can start at the end of it.
 */
final class SideCut implements Skill {
    private static final int LENGTH = 5, LIMIT = 900;
    private final Claims claims;
    private final Navigator navigator = new Navigator().country();
    private final Set<Direction> closed = new HashSet<>();
    private BlockCut cut;
    private Direction heading;
    private BlockPos to;
    private int ticks, done, walking;
    private String detail = "cutting a level way out";

    SideCut(Claims claims) { this.claims = claims; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLava() || ++ticks > LIMIT) return fail("could not cut a level way out");
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            if (result == Outcome.FAILED) close(p);
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var feet = p.blockPosition();
        if (to != null && feet.equals(to)) {
            navigator.stop(p);
            to = null;
            walking = 0;
            if (++done >= LENGTH) return Outcome.SUCCESS;
        }
        if (heading == null && (heading = choose(p, feet)) == null)
            return done > 0 ? Outcome.SUCCESS : fail("no dry rock beside " + feet.toShortString());
        var next = feet.relative(heading);
        for (var pos : new BlockPos[]{next.above(), next}) {
            if (StepCut.open(p, pos)) continue;
            if (!StepCut.cuttable(p, pos, claims)) {
                close(p);
                return Outcome.RUNNING;
            }
            cut = new BlockCut(pos, Vec3.atCenterOf(pos));
            return Outcome.RUNNING;
        }
        if (StepCut.open(p, next.below()) || LavaWatch.visible(p, next, 1, p.getBlockY()) != null) {
            close(p);
            return Outcome.RUNNING;
        }
        to = next;
        var result = navigator.leg(p, Vec3.atBottomCenterOf(next), false);
        if (result == Navigator.Result.WALKING && ++walking < 80) return Outcome.RUNNING;
        navigator.stop(p);
        if (result != Navigator.Result.ARRIVED) close(p);
        return Outcome.RUNNING;
    }

    private void close(EntityPlayerMPFake p) {
        navigator.stop(p);
        // After a few blocks there is no sense in turning around. The steps start from here.
        if (heading != null) closed.add(heading);
        heading = null;
        to = null;
        walking = 0;
        if (done > 0) for (var side : Direction.Plane.HORIZONTAL) closed.add(side);
    }

    private Direction choose(EntityPlayerMPFake p, BlockPos feet) {
        var wet = wet(p, feet);
        List<Direction> sides = new ArrayList<>();
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = feet.relative(side);
            if (closed.contains(side) || StepCut.open(p, next) || !StepCut.seen(p, next, side) || !StepCut.cuttable(p, next, claims)
                    || !StepCut.open(p, next.above()) && !StepCut.cuttable(p, next.above(), claims)) continue;
            sides.add(side);
        }
        return sides.stream().min(Comparator.comparingDouble(side -> wet.dot(side.getUnitVec3()))).orElse(null);
    }

    /** Toward the water and the dam, as far as they are in view. */
    private static Vec3 wet(EntityPlayerMPFake p, BlockPos feet) {
        var sum = Vec3.ZERO;
        for (var pos : BlockPos.betweenClosed(feet.offset(-3, 0, -3), feet.offset(3, 3, 3))) {
            var hit = Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) continue;
            var state = p.level().getBlockState(pos);
            if (!state.getFluidState().isEmpty() || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE))
                sum = sum.add(Vec3.atCenterOf(pos).subtract(p.position()).horizontal());
        }
        return sum;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        to = null;
        navigator.stop(p);
    }
}
