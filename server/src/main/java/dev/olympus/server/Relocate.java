package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Leave an exhausted search area by moving to a new, witnessed vantage on foot. */
final class Relocate implements Skill {
    private final Scout scout;
    private final Survey survey = new Survey();
    private int ticks;
    private boolean climbing;
    private final Set<Cell> tried = new HashSet<>();
    private final Navigator navigator = new Navigator();
    private Vec3 next;
    private int steps;

    Relocate(Claims claims) { scout = new Scout(18, claims); }

    Relocate(Claims claims, OutcropChart.Route route) {
        this(claims);
        scout.prospect(route);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 560) return Outcome.FAILED;
        if (!climbing) {
            var result = scout.tick(p, survey);
            if (result != Outcome.FAILED) return result;
            scout.stop(p);
            climbing = true;
        }
        // The next landing in a cut or steep valley may be only one block away. Each
        // step reveals a fresh view. Avoid descending farther or retracing the same loop.
        if (next == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            var terrain = new NavigationTerrain(p);
            var here = new Cell(p.getBlockX(), p.getBlockZ());
            var floor = terrain.at(here);
            tried.add(here);
            for (var dir : Direction.Plane.HORIZONTAL) {
                var cell = new Cell(here.x() + dir.getStepX(), here.z() + dir.getStepZ());
                if (tried.contains(cell)) continue;
                var dest = terrain.at(cell);
                if (dest.y() < floor.y() || !dest.reachableFrom(floor, dest.y())) continue;
                if (next == null || dest.y() > next.y)
                    next = new Vec3(cell.x() + 0.5, dest.y(), cell.z() + 0.5);
            }
            if (next == null) return steps == 0 ? Outcome.FAILED : Outcome.SUCCESS;
            tried.add(new Cell((int) Math.floor(next.x), (int) Math.floor(next.z)));
        }
        var result = navigator.tick(p, next, 0.3);
        if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
        navigator.stop(p);
        next = null;
        if (result == Navigator.Result.ARRIVED && ++steps >= 6) return Outcome.SUCCESS;
        return Outcome.RUNNING;
    }
    @Override public String detail() { return "scouting a different route"; }
    @Override public void stop(EntityPlayerMPFake p) { scout.stop(p); navigator.stop(p); }
}
