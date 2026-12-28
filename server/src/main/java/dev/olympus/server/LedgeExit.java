package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;

/** Escape a dead-end shelf by jumping against a witnessed natural bank. */
final class LedgeExit extends JobSteps {
    private final Tasks tasks;
    private final BlockPos base;
    private int raised;
    private int centers;
    private BlockPos landing;
    private BlockPos tread;

    private LedgeExit(Tasks tasks, BlockPos base) {
        this.tasks = tasks;
        this.base = base;
    }

    static String material(EntityPlayerMPFake p) {
        if (Farm.slot(p, Items.DIRT) >= 0) return "dirt";
        if (Farm.slot(p, Items.COBBLESTONE) >= 0) return "cobblestone";
        if (Farm.slot(p, Items.COBBLED_DEEPSLATE) >= 0) return "cobbled_deepslate";
        return null;
    }

    private static boolean safe(EntityPlayerMPFake p, Tasks tasks, BlockPos pos) {
        return !tasks.claims().inYard(pos) && !tasks.claims().building(pos) && Protection.permits(p, pos);
    }

    private static boolean bank(EntityPlayerMPFake p, Tasks tasks, BlockPos here) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var face = here.relative(side).above();
            if (!safe(p, tasks, face) || !Sight.sees(p, face)) continue;
            var state = p.level().getBlockState(face);
            if (Excavate.soil(state) || Excavate.stairRock(state)) return true;
        }
        return false;
    }

    /** One lost tread leaves a level landing below a two-block lip. Look across
     * the lip for the next open step before committing a single support. */
    static LedgeExit repair(EntityPlayerMPFake p, Tasks tasks) {
        var here = p.blockPosition();
        if (!p.onGround() || !Farm.ready(p) || material(p) == null
                || !safe(p, tasks, here) || !safe(p, tasks, here.below()) || !Sight.sees(p, here.below())) return null;
        var base = p.level().getBlockState(here.below());
        if (!Excavate.soil(base) && !Excavate.stairRock(base)) return null;
        var view = new NavigationTerrain(p, false, true);
        var floor = view.at(new Cell(here.getX(), here.getZ()));
        if (!floor.level(p.getY()) || !floor.jumpClear()
                || !view.clear(here.getX() + 0.5, here.getY() + 3.8, here.getZ() + 0.5)) return null;
        LedgeExit step = null;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = here.relative(dir);
            var top = view.at(new Cell(side.getX(), side.getZ()));
            if (top.reachableFrom(floor, floor.y()) && top.y() > floor.y()) return null;
            if (step != null || !safe(p, tasks, side.above()) || !Sight.sees(p, side.above())) continue;
            var face = p.level().getBlockState(side.above());
            if (!Excavate.soil(face) && !Excavate.stairRock(face)) continue;
            double x = side.getX() + 0.5, z = side.getZ() + 0.5;
            if (!safe(p, tasks, side.above(2)) || !view.clear(x, side.getY() + 2.95, z)
                    || !view.clear(x, side.getY() + 3.85, z) || Place.occupied(p, side.above(2))) continue;
            step = new LedgeExit(tasks, here);
            step.tread = side.above(2);
        }
        return step;
    }

    static Skill plan(EntityPlayerMPFake p, Tasks tasks) {
        if (!Farm.ready(p) || !p.onGround() || material(p) == null) return null;
        var here = p.blockPosition();
        if (!safe(p, tasks, here) || !safe(p, tasks, here.below()) || !Sight.sees(p, here.below())
                || !bank(p, tasks, here)) return null;
        var footing = p.level().getBlockState(here.below());
        if (!Excavate.soil(footing) && !Excavate.stairRock(footing)) return null;
        var view = new NavigationTerrain(p);
        var floor = view.at(new Cell(here.getX(), here.getZ()));
        if (!floor.jumpClear() || !floor.level(here.getY())) return null;
        int exits = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var adjacent = here.relative(side);
            var surface = view.at(new Cell(adjacent.getX(), adjacent.getZ()));
            if (surface.reachableFrom(floor, here.getY()) && surface.y() >= floor.y()
                    && (surface.y() > floor.y() || ++exits >= 2)) return null;
        }
        return new LedgeExit(tasks, here);
    }

    @Override String name() { return tread != null ? "repairing a missing stair" : "climbing out of a ravine, " + raised + " supports"; }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Place) raised++;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p)) return fail("unsafe footing");
        if (!p.onGround()) return new BuildRow.Settle();
        if (landing != null) return p.blockPosition().equals(landing) ? null : fail("missed bank");
        var here = p.blockPosition();
        if (!here.equals(base.above(raised)) || !safe(p, tasks, here)) return fail("left the ledge");
        if (Math.abs(p.getX() - here.getX() - 0.5) > 0.15 || Math.abs(p.getZ() - here.getZ() - 0.5) > 0.15
                || p.getDeltaMovement().horizontalDistance() > 0.025) {
            if (++centers > 4) return fail("cannot center on ledge");
            return new Walk(here, 0.12);
        }
        if (tread != null && raised > 0) {
            var view = new NavigationTerrain(p, false, true);
            var floor = view.at(new Cell(here.getX(), here.getZ()));
            var top = view.at(new Cell(tread.getX(), tread.getZ()));
            if (!top.level(tread.getY()) || !top.reachableFrom(floor, here.getY())
                    || !safe(p, tasks, tread) || Place.occupied(p, tread)) return fail("stair landing changed");
            landing = tread;
            return new Walk(landing, 0.2, true);
        }
        if (raised > 0) {
            var view = new NavigationTerrain(p);
            var floor = view.at(new Cell(here.getX(), here.getZ()));
            for (var side : Direction.Plane.HORIZONTAL) {
                var beside = here.relative(side);
                var top = view.at(new Cell(beside.getX(), beside.getZ()));
                if (!top.reachableFrom(floor, here.getY()) || top.y() < floor.y()) continue;
                var dest = beside.atY((int) top.y());
                if (safe(p, tasks, dest) && !Place.occupied(p, dest)) {
                    landing = dest;
                    return new Walk(landing, 0.2);
                }
            }
        }
        String block = material(p);
        if (tread != null) {
            var fresh = repair(p, tasks);
            if (fresh == null || !tread.equals(fresh.tread)) return fail("stair lip changed");
        }
        if (raised >= 6 || block == null || !bank(p, tasks, here))
            return fail("no open step or safe support");
        return tasks.place(block, here).toStepOn().raiseSpan();
    }
}
