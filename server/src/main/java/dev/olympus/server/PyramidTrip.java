package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Carve a reversible stair around the outside of the trap shaft. Never walk across the plate. */
final class PyramidTrip extends JobSteps {
    private final Tasks tasks;
    private final BlockPos center;
    private final PyramidFinds finds;
    private final List<BlockPos> steps;
    private final Direction front;
    private int tread = -1, boxes, opened;
    private boolean returning, headingIn;
    private Skill loot;

    PyramidTrip(Tasks tasks, BlockPos center, Direction front, PyramidFinds finds) {
        this.tasks = tasks;
        this.center = center;
        this.front = front;
        this.finds = finds;
        steps = PyramidStair.route(front.getStepX(), front.getStepZ()).stream()
                .map(step -> center.offset(step.x(), step.y(), step.z())).toList();
    }

    static boolean masonry(BlockState state) {
        return state.is(Blocks.SANDSTONE) || state.is(Blocks.CUT_SANDSTONE) || state.is(Blocks.CHISELED_SANDSTONE);
    }

    private static boolean floorTile(EntityPlayerMPFake p, BlockPos pos, net.minecraft.world.level.block.Block type) {
        var top = Vec3.atCenterOf(pos).add(0, .499, 0);
        return Sight.hits(Sight.ray(p, top), pos) && p.level().getBlockState(pos).is(type);
    }

    private boolean mosaic(EntityPlayerMPFake p) {
        if (!floorTile(p, center, Blocks.DYED_TERRACOTTA.blue())) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (!floorTile(p, center.relative(dir, 2), Blocks.DYED_TERRACOTTA.orange())) return false;
            if (!floorTile(p, center.relative(dir).relative(dir.getClockWise()), Blocks.DYED_TERRACOTTA.orange()))
                return false;
        }
        return true;
    }

    @Override String name() { return returning ? "leaving the pyramid" : "searching a desert pyramid"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !VillageFinds.allowed(p, tasks.claims(), center)
                || !tasks.claims().acquire(p, center, this)) return fail("pyramid unavailable");
        if (tread < 0) {
            if (!headingIn && p.blockPosition().distSqr(center) > 100) {
                headingIn = true;
                return new Walk(center.relative(front, 11).above(), 1.4);
            }
            if (!p.blockPosition().equals(steps.getFirst())) return new Walk(steps.getFirst(), .19);
            if (!mosaic(p)) return fail("unconfirmed pyramid floor");
            tread = 0;
        }
        if (!p.onGround() || !p.blockPosition().equals(steps.get(tread))) return fail("lost pyramid footing");
        if (returning) return leave(p);
        if (tread < steps.size() - 1) return descend(p, steps.get(tread + 1));
        var floor = center.below(11);
        while (boxes < 4 && p.getInventory().getFreeSlot() >= 0) {
            var chest = floor.relative(Direction.from2DDataValue(boxes++), 2);
            loot = StructureChest.plan(StructureLoot.DESERT_PYRAMID, p, tasks, chest);
            if (loot != null) return loot;
        }
        return leave(p);
    }

    /** Its own stair is the way out, and it keeps off the plate. */
    @Override public boolean leavesHoles() { return tread > 0; }

    private Skill descend(EntityPlayerMPFake p, BlockPos feet) {
        // Cut only a first-hit surface in the next column, always from the previous tread.
        for (int offset = 2; offset >= 0; offset--) {
            var pos = feet.above(offset);
            var point = Vec3.atCenterOf(pos).add(0, offset == 0 ? .49 : 0, 0);
            var hit = Sight.ray(p, point, 5, ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.MISS) continue;
            if (!Sight.hits(hit, pos) || tread >= 12 || !masonry(p.level().getBlockState(pos))
                    || !VillageFinds.allowed(p, tasks.claims(), pos)
                    || !tasks.claims().acquire(p, pos, this)) return leave(p);
            return BlockCut.pyramid(pos, point);
        }
        var support = feet.below();
        var point = Vec3.atCenterOf(support).add(0, .499, 0);
        if (!Sight.hits(Sight.soil(p, point), support) || !masonry(p.level().getBlockState(support))
                || !VillageFinds.allowed(p, tasks.claims(), support)) return leave(p);
        return new Walk(feet, .18, true);
    }

    private Skill leave(EntityPlayerMPFake p) {
        returning = true;
        if (tread > 0) return new Walk(steps.get(tread - 1), .18, true);
        if (opened == 0) return fail("no safely reachable pyramid loot");
        finds.finished(center, p.level().getServer().getTickCount());
        Olympus.LOG.info("event=pyramid_return agent={} chests={}", p.getScoreboardName(), opened);
        return null;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child == loot) opened++;
        if (child instanceof Walk && tread >= 0) tread += returning ? -1 : 1;
    }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (failed == loot) return true;
        if (tread < 0 || returning) return false;
        returning = true;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
    }
}
