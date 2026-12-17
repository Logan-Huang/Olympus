package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;

/** One physical walk at a time. Navigation never grants a position, velocity or block change. */
final class Navigator {
    enum Result { WALKING, ARRIVED, UNSAFE, STUCK, UNREACHABLE }
    private enum Corridor { CLEAR, BLOCKED, DANGER }

    private NavigationRoute search;
    private Deque<Step> path = new ArrayDeque<>();
    private Vec3 previousGoal;
    private Vec3 checkpoint;
    private int stalled;
    private int retried;
    private int elapsed;
    private boolean centering;

    Result tick(EntityPlayerMPFake player, Vec3 goal, double radius) {
        return tick(player, goal, radius, false);
    }

    /** Injury disallows discretionary travel, but should not pin a survivor beside an attacker. */
    Result retreat(EntityPlayerMPFake player, Vec3 goal) {
        return tick(player, goal, 0.6, true);
    }

    private Result tick(EntityPlayerMPFake player, Vec3 goal, double radius, boolean emergency) {
        release(player);
        if (!player.isAlive() || player.isPassenger() || player.isSleeping() || player.isOnFire()
                || player.isInWater() || player.isInLava()
                || (!emergency && (player.getHealth() <= 6 || player.getFoodData().getFoodLevel() <= 0))) {
            return Result.UNSAFE;
        }
        Vec3 delta = goal.subtract(player.position());
        if (!Double.isFinite(delta.lengthSqr()) || !Double.isFinite(radius) || radius <= 0
                || delta.lengthSqr() > 32 * 32) return Result.UNREACHABLE;
        if (player.onGround() && delta.horizontalDistanceSqr() <= radius * radius
                && Math.abs(delta.y) <= NavigationRoute.verticalTolerance(radius)) {
            stop(player);
            return Result.ARRIVED;
        }
        if (++elapsed > 20 * 60) return Result.UNREACHABLE;
        if (previousGoal == null || previousGoal.distanceToSqr(goal) > 1) {
            clearPath();
            previousGoal = goal;
            elapsed = 0;
        }
        if (checkpoint == null || checkpoint.distanceToSqr(player.position()) >= 0.25) {
            checkpoint = player.position();
            stalled = 0;
            retried = 0;
        } else if (++stalled > 40) {
            if (++retried > 1) return Result.STUCK;
            clearPath();
            stalled = 0;
        }

        if (!player.onGround()) return airborne(player);
        var terrain = new NavigationTerrain(player, delta.y < -1);
        var here = new Cell(player.getBlockX(), player.getBlockZ());
        if ((path.isEmpty() || path.getFirst().y() >= player.getY()) && recoverEdge(player, terrain, here)) {
            clearPath();
            centering = true;
            return Result.WALKING;
        }
        if (centering && align(player, terrain, here)) return Result.WALKING;
        centering = false;
        Step next = path.peekFirst();
        if (next != null && next.cell().distance(player.getX(), player.getZ()) < 0.24
                && Math.abs(next.y() - player.getY()) < 0.1) path.removeFirst();

        if (search == null && path.isEmpty()) {
            double ahead = Math.clamp(delta.horizontalDistance() - radius + 0.16, 0.1, 1.0);
            var corridor = corridor(player, terrain, delta, ahead, null);
            if (corridor == Corridor.DANGER) return Result.UNSAFE;
            if (corridor == Corridor.CLEAR && delta.horizontalDistance() > 0.15 && retried == 0) {
                steer(player, delta, true);
                return Result.WALKING;
            }
            // Already inside a small work cell, A* would return an empty path. Center before replanning
            // when the sweep includes the air beyond a roof edge.
            boolean sameCell = here.distance(goal.x, goal.z) <= radius;
            if (corridor == Corridor.BLOCKED && (sameCell || stalled >= 3) && align(player, terrain, here)) {
                return Result.WALKING;
            }
            var start = terrain.at(here);
            if (!start.usable()) return Result.UNSAFE;
            search = new NavigationRoute(here, start, goal.x, goal.y, goal.z, radius);
        }
        if (search != null) {
            var tuning = Olympus.performance();
            int budget = emergency || tuning == null ? NavigationRoute.EXPANSIONS_PER_TICK : tuning.active().expansions();
            long begin = System.nanoTime();
            boolean ready = search.advance(terrain::at, budget);
            if (tuning != null) tuning.recordRoute(System.nanoTime() - begin);
            if (!ready) return Result.WALKING;
            path = search.path();
            search = null;
            if (path.isEmpty()) return Result.UNREACHABLE;
        }
        return step(player, terrain, here, path.getFirst());
    }

    private Result step(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here, Step step) {
        var destination = terrain.at(step.cell());
        if (destination == Surface.DANGER) return Result.UNSAFE;
        double rise = step.y() - player.getY();
        Vec3 delta = towards(player, step);
        double distance = delta.horizontalDistance();
        var corridor = corridor(player, terrain, delta, Math.min(distance, 0.85), step);
        if (corridor == Corridor.DANGER) return Result.UNSAFE;
        if (!destination.usable() || Math.abs(destination.y() - step.y()) > 0.01
                || rise > 1.01 || rise < (destination.dropClear() ? -3.01 : -1.01)
                || distance > 1.9 || corridor == Corridor.BLOCKED) {
            clearPath(); // New obstacle, player displacement or stale surface. Replan next tick.
            return Result.WALKING;
        }
        if (rise > 0.6 && distance <= 1.15) {
            if (!terrain.at(here).jumpClear()) return Result.UNSAFE;
            Survival.inputs(player).start(ActionType.JUMP, Action.once());
        }
        // Slow before walking off a step to limit horizontal momentum in the air.
        steer(player, delta, rise >= -0.5 || player.getDeltaMovement().horizontalDistance() < 0.06);
        return Result.WALKING;
    }

    private Result airborne(EntityPlayerMPFake player) {
        // Only finish a previously validated step. Never start a new route mid-flight.
        Step next = path.peekFirst();
        if (next == null) return Result.WALKING;
        Vec3 delta = towards(player, next);
        if (delta.y > 1.5 || delta.y < -3.01 || delta.horizontalDistance() > 1.9) return Result.UNSAFE;
        var landing = new NavigationTerrain(player, delta.y < -1).at(next.cell());
        if (landing == Surface.DANGER) return Result.UNSAFE;
        if (!landing.usable() || Math.abs(landing.y() - next.y()) > 0.01) return Result.WALKING;
        double coast = player.getDeltaMovement().horizontalDistance() * 3;
        steer(player, delta, delta.horizontalDistance() > coast + 0.15);
        return Result.WALKING;
    }

    private static Vec3 towards(EntityPlayerMPFake player, Step step) {
        return new Vec3(step.cell().x() + 0.5, step.y(), step.cell().z() + 0.5).subtract(player.position());
    }

    /** An overhanging foot can keep an otherwise safe sweep blocked. Center on observed support. */
    static boolean recoverEdge(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        var surface = terrain.at(here);
        if (surface == Surface.DANGER || surface.usable() && Math.abs(surface.y() - player.getY()) < 0.01) return false;
        // The center of the player's body can already be over a lower block while the feet still
        // overlap an edge. Move back onto the visible support underfoot before planning a descent.
        var bounds = player.getBoundingBox();
        Cell nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (int x = (int) Math.floor(bounds.minX + 0.001); x <= (int) Math.floor(bounds.maxX - 0.001); x++) {
            for (int z = (int) Math.floor(bounds.minZ + 0.001); z <= (int) Math.floor(bounds.maxZ - 0.001); z++) {
                var cell = new Cell(x, z);
                var observed = terrain.at(cell);
                if (observed == Surface.DANGER) return false;
                if (!observed.usable() || Math.abs(observed.y() - player.getY()) > 0.01) continue;
                double distance = cell.distance(player.getX(), player.getZ());
                if (distance < best) {
                    nearest = cell;
                    best = distance;
                }
            }
        }
        return nearest != null && align(player, terrain, nearest);
    }

    static boolean align(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        double dx = here.x() + 0.5 - player.getX();
        double dz = here.z() + 0.5 - player.getZ();
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= 0.19) return false;
        var floor = terrain.at(here);
        if (!floor.usable() || Math.abs(floor.y() - player.getY()) > 0.01) return false;
        // Head inward within the current cell only, allowing existing momentum to settle first.
        steer(player, new Vec3(dx, 0, dz), player.getDeltaMovement().horizontalDistance() < 0.06);
        return true;
    }

    private static Corridor corridor(EntityPlayerMPFake player, NavigationTerrain terrain,
                                     Vec3 delta, double ahead, Step next) {
        var sweep = player.getBoundingBox().expandTowards(delta.horizontal().normalize().scale(ahead));
        if (!player.level().getWorldBorder().isWithinBounds(sweep)) return Corridor.DANGER;
        boolean blocked = false;
        for (var feet : BlockPos.betweenClosed(BlockPos.containing(sweep.getMinPosition()),
                BlockPos.containing(sweep.maxX, sweep.minY, sweep.maxZ))) {
            var cell = new Cell(feet.getX(), feet.getZ());
            var surface = terrain.at(cell);
            if (surface == Surface.DANGER) return Corridor.DANGER;
            if (next != null && next.cell().equals(cell)) continue;
            if (!surface.usable() || Math.abs(surface.y() - player.getY()) > 0.01) blocked = true;
        }
        return blocked ? Corridor.BLOCKED : Corridor.CLEAR;
    }

    static void steer(EntityPlayerMPFake player, Vec3 delta, boolean advance) {
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        Survival.inputs(player).look(yaw, 0).setForward(advance ? 1 : 0);
        player.setYHeadRot(yaw);
    }

    private static void release(EntityPlayerMPFake player) {
        Survival.inputs(player).stopMovement().start(ActionType.JUMP, null);
    }

    private void clearPath() {
        path.clear();
        search = null;
    }

    void stop(EntityPlayerMPFake player) {
        release(player);
        clearPath();
        previousGoal = null;
        checkpoint = null;
        centering = false;
        elapsed = stalled = retried = 0;
    }
}
