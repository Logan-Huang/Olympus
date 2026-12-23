package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Visit a reported landmark and look past a wall or frame from actual walkable stances. */
final class SupplySurvey implements Skill {
    private static final int RADIUS = 6;
    private static final int WIDTH = RADIUS * 2 + 1;
    private final Tasks tasks;
    private final VillageFinds finds;
    private final SupplyHints hints;
    private final SupplyHints.Site site;
    private final BlockPos mark;
    private Skill action;
    private Direction front;
    private int ticks, sweep, flank;
    private boolean supplied;

    SupplySurvey(Tasks tasks, VillageFinds finds, SupplyHints hints, SupplyHints.Site site) {
        this.tasks = tasks;
        this.finds = finds;
        this.hints = hints;
        this.site = site;
        mark = LandmarkSight.block(site.at());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 1200 || !VillageFinds.allowed(p, tasks.claims(), mark) || tasks.claims().nearSettlement(mark))
            return Outcome.FAILED;
        if (action != null && !(action instanceof Walk)) {
            var result = action.tick(p);
            supplied = result == Outcome.SUCCESS;
            return result;
        }
        if (!Farm.ready(p) || p.getHealth() < 10 || p.getFoodData().getFoodLevel() < 9) return Outcome.FAILED;
        if (front == null) {
            front = Direction.getApproximateNearest(p.getX() - mark.getX() - .5, 0, p.getZ() - mark.getZ() - .5);
            if (front.getAxis().isVertical()) front = Direction.NORTH;
            if (p.blockPosition().distSqr(mark) > 49) {
                var approach = new Walk(mark, 5).surfaceTrip(p.blockPosition());
                approach.conserveFood();
                action = approach;
            }
        }
        if (action != null) {
            var travel = action.tick(p);
            if (travel == Outcome.RUNNING) return travel;
            action.stop(p);
            action = null;
            if (p.blockPosition().distSqr(mark) > 14 * 14) return Outcome.FAILED;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        // Inspect a horizontal band at a time. All reports come from the first hit.
        look(p);
        action = finds.nearby(p, tasks, 14);
        if (action != null || sweep < 3 * WIDTH) return Outcome.RUNNING;
        var terrain = new NavigationTerrain(p, false).lavaMargin();
        while (flank < 2) {
            var side = flank++ == 0 ? front.getClockWise() : front.getCounterClockWise();
            for (int distance = 5; distance >= 3; distance--) {
                var position = mark.relative(side, distance);
                var ground = terrain.at(new NavigationRoute.Cell(position.getX(), position.getZ()));
                if (!ground.usable() || ground.y() != Math.rint(ground.y())) continue;
                var feet = position.atY((int)ground.y());
                if (!VillageFinds.allowed(p, tasks.claims(), feet) || !VillageFinds.allowed(p, tasks.claims(), feet.below())
                        || p.blockPosition().distSqr(feet) <= 1) continue;
                action = new Walk(feet, .9);
                sweep = 0;
                return Outcome.RUNNING;
            }
        }
        return Outcome.FAILED;
    }

    private void look(EntityPlayerMPFake p) {
        int height = p.getBlockY() + sweep / WIDTH - 1;
        int x = mark.getX() + sweep % WIDTH - RADIUS;
        sweep++;
        for (int z = mark.getZ() - RADIUS; z <= mark.getZ() + RADIUS; z++) {
            var hit = Sight.ray(p, new Vec3(x + .5, height + .5, z + .5), Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.isInside() || hit.getType() != HitResult.Type.BLOCK) continue;
            var at = hit.getBlockPos();
            if (!VillageFinds.allowed(p, tasks.claims(), at)) continue;
            var state = p.level().getBlockState(at);
            if (state.is(Blocks.CHEST) || state.is(Blocks.HAY_BLOCK))
                finds.seen(p, at, state, p.level().getServer().getTickCount());
        }
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        return action == null || action.yieldForRetreat(p);
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (action != null) action.stop(p);
        tasks.claims().release(this);
        hints.finished(site, p.level().getServer().getTickCount(), supplied);
    }

    @Override public String detail() {
        if (action != null && !(action instanceof Walk)) return action.detail();
        return site.village() ? "looking for supplies near a village bell" : "checking a ruined portal";
    }
}
