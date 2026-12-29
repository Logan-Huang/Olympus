package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashSet;

/**
 * Steps and workbenches that crews have left out in the field, for whoever has time. One visit for each: the crew did not get there either,
 * and after that it is ground. Kept in memory only.
 */
final class LeftSteps {
    static final int MOST = 64;
    /** Blocks that somebody without work walks for one at most. */
    private static final int NEAR = 24;

    private final LinkedHashSet<BlockPos> steps = new LinkedHashSet<>();

    void add(BlockPos step) {
        steps.addLast(step.immutable());
        if (steps.size() > MOST) steps.removeFirst();
    }

    /** The nearest one that may be taken down, off the list. */
    BlockPos next(BlockPos from, java.util.function.Predicate<BlockPos> free) {
        var best = steps.stream().filter(step -> step.distSqr(from) <= NEAR * NEAR && free.test(step))
                .min(java.util.Comparator.comparingDouble(step -> step.distSqr(from))).orElse(null);
        if (best != null) steps.remove(best);
        return best;
    }

    /** Somebody without work takes one down. One look at each step, of which there are hardly ever more than two. */
    Skill idle(EntityPlayerMPFake p, Claims claims) {
        if (steps.isEmpty() || p.level() != p.level().getServer().overworld() || !p.onGround() || !Farm.ready(p)) return null;
        var step = next(p.blockPosition(), at -> !claims.inYard(at) && !claims.building(at) && Protection.permits(p, at)
                && p.level().isLoaded(at));
        return step == null ? null : new Visit(claims, step);
    }

    private static final class Visit implements Skill {
        private final Claims claims;
        private final BlockPos step;
        private Skill child;
        private boolean there;

        Visit(Claims claims, BlockPos step) {
            this.claims = claims;
            this.step = step;
            child = new Walk(step, 3);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var outcome = child.tick(p);
            if (outcome == Outcome.RUNNING || there) return outcome;
            child.stop(p);
            // Only now does anybody see what stands there. Something else is not the crew's.
            var state = p.level().getBlockState(step);
            if (outcome == Outcome.FAILED || !Sight.sees(p, step) || !SchematicBuild.footing(state) && !state.is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE) || SiteTools.missing(p, state) != null
                    || claims.pits.owns(step) || !standsOut(p)) return Outcome.FAILED;
            there = true;
            child = new SchematicBreak(claims, step).only(state);
            return Outcome.RUNNING;
        }

        /** With air on one of its sides, seen from here. The lid of an old stone pit lies level with the ground. */
        private boolean standsOut(EntityPlayerMPFake p) {
            var terrain = new NavigationTerrain(p, true);
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var at = net.minecraft.world.phys.Vec3.atCenterOf(step.relative(side));
                if (terrain.clear(at.x, at.y, at.z)) return true;
            }
            return false;
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child.yieldForRetreat(p); }
        @Override public void stop(EntityPlayerMPFake p) { child.stop(p); }
        @Override public String detail() { return "taking down an old step at " + step.toShortString(); }
    }
}
