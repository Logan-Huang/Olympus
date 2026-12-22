package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Walk toward a goal in short legs over seen floor, keeping a cell between every step and seen lava.
 * Each leg ends on a cell the walker actually stood on, and the trail of those cells leads home.
 * No sprinting, no flight, no swimming and no generic long-walk shortcuts.
 */
final class NetherWalk {
    enum Result { WALKING, ARRIVED, BLOCKED }

    private static final int[] BEARINGS = {0, -20, 20, -40, 40, -65, 65, -90, 90, -120, 120};
    private static final int[] REACH = {10, 8, 6, 4, 3};
    private Navigator navigator = fresh();
    private final List<BlockPos> trail = new ArrayList<>();
    private final Set<BlockPos> refused = new HashSet<>();
    private Vec3 leg;
    private Vec3 goal;
    private int failures, legTicks;

    private static Navigator fresh() { return new Navigator().detour().lavaMargin().hardy(); }

    List<BlockPos> trail() { return trail; }

    /** The drop's own cell, or the seen safe floor cell beside it whose centre is nearest the drop and in pickup reach. */
    static Vec3 pickupStance(EntityPlayerMPFake p, Vec3 drop) {
        return pickupStance(p, drop, null);
    }

    static Vec3 pickupStance(EntityPlayerMPFake p, Vec3 drop, java.util.Set<Vec3> rejected) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        int x = (int) Math.floor(drop.x), z = (int) Math.floor(drop.z);
        Vec3 best = null;
        double nearest = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var floor = terrain.at(new NavigationRoute.Cell(x + dx, z + dz));
            if (!floor.usable() || Math.abs(floor.y() - drop.y) > 1.01) continue;
            var stance = new Vec3(x + dx + 0.5, floor.y(), z + dz + 0.5);
            if (rejected != null && rejected.contains(stance)) continue;
            // Vanilla pickup reaches one block past the body on each side.
            if (Math.abs(stance.x - drop.x) > 1.2 || Math.abs(stance.z - drop.z) > 1.2) continue;
            double d = stance.distanceToSqr(drop);
            if (d < nearest) {
                nearest = d;
                best = stance;
            }
        }
        return best;
    }

    /** Record where the walker stands, once per cell, so a return can retrace it. */
    void mark(EntityPlayerMPFake p) {
        if (!p.onGround()) return;
        var here = p.blockPosition();
        if (trail.isEmpty() || trail.getLast().distManhattan(here) >= 3) trail.add(here.immutable());
    }

    Result toward(EntityPlayerMPFake p, Vec3 target, double radius) {
        if (goal == null || goal.distanceToSqr(target) > 1) {
            goal = target;
            leg = null;
            failures = 0;
            refused.clear();
        }
        var delta = target.subtract(p.position());
        if (p.onGround() && delta.horizontalDistance() <= radius && Math.abs(delta.y) <= 1.2) {
            stop(p);
            return Result.ARRIVED;
        }
        if (leg == null) {
            leg = next(p, target, radius);
            legTicks = 0;
            if (leg == null) {
                stop(p);
                return Result.BLOCKED;
            }
        }
        boolean last = leg.distanceToSqr(target) < 0.01;
        var movement = navigator.tick(p, leg, last ? Math.max(0.3, Math.min(radius, 0.45)) : 0.45);
        if (movement == Navigator.Result.WALKING && ++legTicks < 400) return Result.WALKING;
        if (movement == Navigator.Result.ARRIVED) {
            mark(p);
            leg = null;
            failures = 0;
            return last ? Result.ARRIVED : Result.WALKING;
        }
        // An unsafe, stuck or unreachable leg is refused. In liquid the reflexes take over first.
        navigator.stop(p);
        if (movement == Navigator.Result.UNSAFE && p.isInLiquid()) return Result.WALKING;
        refused.add(BlockPos.containing(leg));
        leg = null;
        navigator = fresh();
        return ++failures > 10 ? Result.BLOCKED : Result.WALKING;
    }

    /** A direct leg when the goal is close, else the farthest seen safe floor near the bearing. */
    private Vec3 next(EntityPlayerMPFake p, Vec3 target, double radius) {
        var delta = target.subtract(p.position());
        var terrain = new NavigationTerrain(p, delta.y < -1).lavaMargin();
        if (delta.horizontalDistance() <= 10 && Math.abs(delta.y) <= 3 && !refused.contains(BlockPos.containing(target)))
            return target;
        double heading = Math.atan2(delta.z, delta.x);
        double span = Math.min(10, delta.horizontalDistance());
        for (int bearing : BEARINGS) {
            double angle = heading + Math.toRadians(bearing);
            for (int reach : REACH) {
                if (reach > span + 0.5 && reach != REACH[REACH.length - 1]) continue;
                int x = (int) Math.floor(p.getX() + Math.cos(angle) * reach);
                int z = (int) Math.floor(p.getZ() + Math.sin(angle) * reach);
                var surface = terrain.at(new Cell(x, z));
                if (!surface.usable() || Math.abs(surface.y() - p.getY()) > 3) continue;
                var point = new Vec3(x + 0.5, surface.y(), z + 0.5);
                if (refused.contains(BlockPos.containing(point)) || !Protection.permits(p, BlockPos.containing(point))) continue;
                // Only a step toward the goal, unless the direct ways are refused.
                if (bearing != 0 && Math.abs(bearing) <= 65 && point.distanceToSqr(target) >= p.position().distanceToSqr(target))
                    continue;
                return point;
            }
        }
        return null;
    }

    void stop(EntityPlayerMPFake p) {
        navigator.stop(p);
        leg = null;
    }
}
