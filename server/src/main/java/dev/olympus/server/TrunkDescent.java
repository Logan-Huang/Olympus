package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * Climb down out of a wild tree, the way a player does it: through the leaves to the trunk, then down inside the trunk
 * one log at a time. Each cut lowers the feet by one block, so there is no long fall. Newcomers often arrive in a crown,
 * four or more blocks up, where no bench can stand and no ordinary step leads down.
 */
final class TrunkDescent implements Skill {
    private static final int REACH = 4, LIMIT = 1600;
    private final Claims claims;
    private final Navigator navigator = new Navigator();
    private final Set<BlockPos> refused = new HashSet<>();
    private BlockCut cut;
    private BlockPos cutting, trunk, step;
    private int ticks, stepTicks, looks, blind;
    private String detail = "climbing down from a tree";

    TrunkDescent(Claims claims) { this.claims = claims; }

    /** Standing on wild leaves or on top of a wild trunk. */
    static boolean needed(EntityPlayerMPFake p, Claims claims) {
        if (!p.onGround()) return false;
        var under = p.blockPosition().below();
        return BlockCut.wild(p, under, p.level().getBlockState(under), claims);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || ++ticks > LIMIT) return fail("could not get down from the tree");
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (result == Outcome.FAILED && !refused.add(cutting)) return fail("a branch is in the way: " + cut.detail());
            cut.stop(p);
            cut = null;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (step != null) return walk(p);
        if (p.getDeltaMovement().horizontalDistanceSqr() > 1e-4) {
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        if (!needed(p, claims)) return Outcome.SUCCESS;
        var feet = p.blockPosition();
        if (p.level().getBlockState(feet.below()).is(BlockTags.LOGS)) return cut(p, feet.below(), true);
        if (trunk == null || refused.contains(trunk)) trunk = trunk(p, feet);
        if (trunk != null) {
            int dx = trunk.getX() - feet.getX(), dz = trunk.getZ() - feet.getZ();
            var along = dx > 0 ? Direction.EAST : Direction.WEST;
            var across = dz > 0 ? Direction.SOUTH : Direction.NORTH;
            boolean first = Math.abs(dx) >= Math.abs(dz);
            for (var side : new Direction[]{first ? along : across, first ? across : along}) {
                if ((side.getAxis() == Direction.Axis.X ? dx : dz) == 0) continue;
                var next = open(p, feet, side);
                if (next != null) return next;
            }
            refused.add(trunk);
            trunk = null;
            return ++looks > 6 ? fail("could not reach the trunk") : Outcome.RUNNING;
        }
        // No trunk in sight: go down through the leaves themselves. The lowest are a short fall from the ground.
        if (p.getHealth() < 16 || ++blind > 6) return fail("no safe way down from the tree");
        return cut(p, feet.below(), true);
    }

    /** Clear the way one cell toward the trunk, or take the step once it is clear. Null when it cannot be done. */
    private Outcome open(EntityPlayerMPFake p, BlockPos feet, Direction side) {
        var next = feet.relative(side);
        for (var pos : new BlockPos[]{next.above(), next}) {
            var state = p.level().getBlockState(pos);
            if (state.getCollisionShape(p.level(), pos).isEmpty()) continue;
            if (refused.contains(pos) || !BlockCut.wild(p, pos, state, claims)) return null;
            return cut(p, pos, false);
        }
        // Something must be there to stand on, at most three blocks down.
        var floor = new NavigationTerrain(p, true).at(new NavigationRoute.Cell(next.getX(), next.getZ()));
        if (!floor.usable() || floor.y() > p.getY() + 0.01 || floor.y() < p.getY() - 1 && !floor.dropClear()) return null;
        step = BlockPos.containing(next.getX(), floor.y() + 0.01, next.getZ());
        stepTicks = 0;
        return Outcome.RUNNING;
    }

    private Outcome walk(EntityPlayerMPFake p) {
        var result = navigator.leg(p, Vec3.atBottomCenterOf(step), false);
        if (result == Navigator.Result.WALKING && ++stepTicks < 80) return Outcome.RUNNING;
        navigator.stop(p);
        if (result != Navigator.Result.ARRIVED && trunk != null) refused.add(trunk);
        step = null;
        return Outcome.RUNNING;
    }

    /** The nearest trunk seen the way a player sees one, through the leaves of its crown. */
    private BlockPos trunk(EntityPlayerMPFake p, BlockPos feet) {
        BlockPos best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) for (int dy = 1; dy >= -2; dy--) {
            var pos = feet.offset(dx, dy, dz);
            double off = Math.hypot(dx, dz) + 0.1 * Math.abs(dy);
            if (dx == 0 && dz == 0 || off >= nearest || refused.contains(pos)) continue;
            var hit = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) continue;
            var state = p.level().getBlockState(pos);
            if (!state.is(BlockTags.LOGS) || !BlockCut.wild(p, pos, state, claims)) continue;
            best = pos;
            nearest = off;
        }
        return best;
    }

    private Outcome cut(EntityPlayerMPFake p, BlockPos pos, boolean under) {
        var point = under ? Vec3.atCenterOf(pos).add(0, 0.499, 0) : Vec3.atCenterOf(pos);
        cutting = pos.immutable();
        cut = BlockCut.foliage(pos, point, claims);
        return Outcome.RUNNING;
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
        step = null;
        trunk = null;
        navigator.stop(p);
    }
}
