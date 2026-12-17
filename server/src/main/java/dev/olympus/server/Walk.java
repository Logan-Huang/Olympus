package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/** A walk to a previously witnessed destination. Wait for momentum to settle before handing off. */
final class Walk implements Skill {
    private final Vec3 goal;
    private final double radius;
    private final Navigator navigator = new Navigator();
    private String detail;
    private int ticks;
    private int still;
    private int timeout = 500;
    private Journey journey;
    private boolean obstructed;

    Walk(BlockPos destination, double radius) {
        this.goal = Vec3.atBottomCenterOf(destination);
        this.radius = radius;
        detail = "walking to " + destination.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (ticks == 0) {
            double distance = goal.distanceTo(player.position());
            if (distance > 256) return fail("destination over 256 blocks away");
            if (distance > 32) {
                journey = new Journey();
                timeout += (int) Math.ceil(distance * 20);
            }
        }
        if (++ticks > timeout) return obstruction("walk timed out");
        if (journey != null && !journey.near(player)) {
            still = 0;
            return journey.tick(player);
        }
        if (journey != null) {
            navigator.stop(player);
            journey = null;
        }
        var result = navigator.tick(player, goal, radius);
        if (result == Navigator.Result.ARRIVED) {
            if (player.getDeltaMovement().horizontalDistance() < 0.025 && ++still >= 3) return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        still = 0;
        if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (journey == null && player.position().distanceToSqr(goal) > 25 && player.isAlive()
                && !player.isInLiquid() && !player.isOnFire() && player.getHealth() > 6) {
            navigator.stop(player);
            journey = new Journey();
            timeout += 500;
            return Outcome.RUNNING;
        }
        return result == Navigator.Result.UNSAFE ? fail(detail + " " + result) : obstruction(detail + " " + result);
    }

    boolean obstructed() { return obstructed; }

    private Outcome obstruction(String reason) {
        obstructed = true;
        return fail(reason);
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    private final class Journey {
        private final Deque<Cell> recent = new ArrayDeque<>();
        private final Set<Cell> failed = new HashSet<>();
        private Deque<Step> path = new ArrayDeque<>();
        private Waypoints search;
        private Step start;
        private Step target;
        private int legTicks;
        private int retries;
        private int stale;
        private double bestDistance = Double.POSITIVE_INFINITY;

        private boolean near(EntityPlayerMPFake player) {
            return Math.abs(goal.y - player.getY()) <= NavigationRoute.verticalTolerance(radius)
                    && (goal.subtract(player.position()).horizontalDistance() <= radius
                    || new Cell(player.getBlockX(), player.getBlockZ()).distance(goal.x, goal.z) <= radius);
        }

        private Outcome tick(EntityPlayerMPFake player) {
            if (!player.isAlive() || player.isPassenger() || player.isSleeping() || player.isOnFire()
                    || player.isInLiquid() || player.getHealth() <= 6 || player.getFoodData().getFoodLevel() <= 0) {
                return fail("unsafe to continue walking");
            }
            var here = new Cell(player.getBlockX(), player.getBlockZ());
            if (!here.equals(recent.peekLast())) {
                recent.addLast(here);
                if (recent.size() > 64) recent.removeFirst();
            }
            if (target == null) {
                navigator.stop(player);
                if (!player.onGround() || player.getDeltaMovement().horizontalDistance() > 0.025) {
                    search = null;
                    return Outcome.RUNNING;
                }
                var terrain = new NavigationTerrain(player, goal.y < player.getY() - 1);
                if (Navigator.recoverEdge(player, terrain, here)) {
                    path.clear();
                    search = null;
                    return Outcome.RUNNING;
                }
                if (path.isEmpty()) {
                    if (search == null || !here.equals(start.cell()) || Math.abs(start.y() - player.getY()) > 0.01) {
                        var floor = terrain.at(here);
                        if (!floor.usable()) return fail("no visible safe footing");
                        start = new Step(here, floor.y());
                        search = new Waypoints(here, floor, goal.x, goal.y, goal.z, radius, recent);
                    }
                    var tuning = Olympus.performance();
                    int budget = tuning == null ? Waypoints.PER_TICK : tuning.active().expansions();
                    long begin = System.nanoTime();
                    boolean ready = search.advance(cell -> failed.contains(cell) ? Surface.UNKNOWN : terrain.at(cell), budget);
                    if (tuning != null) tuning.recordRoute(System.nanoTime() - begin);
                    if (!ready) return Outcome.RUNNING;
                    path = search.path();
                    search = null;
                    if (path.isEmpty()) return obstruction("no visible route");
                    double distance = goal.distanceTo(player.position());
                    if (distance < bestDistance - 0.5) {
                        bestDistance = distance;
                        stale = 0;
                    } else if (++stale > 16) return obstruction("no progress toward destination");
                }
                target = Waypoints.next(path, new Step(here, player.getY()));
                var floor = terrain.at(target.cell());
                if (!floor.usable() || Math.abs(floor.y() - target.y()) > 0.01) return retry(player);
                legTicks = 0;
            }
            var point = new Vec3(target.cell().x() + 0.5, target.y(), target.cell().z() + 0.5);
            var result = navigator.tick(player, point, 0.28);
            if (result == Navigator.Result.ARRIVED) {
                target = null;
                retries = 0;
                failed.clear();
                return Outcome.RUNNING;
            }
            if (result == Navigator.Result.WALKING && ++legTicks <= 125) return Outcome.RUNNING;
            return retry(player);
        }

        private Outcome retry(EntityPlayerMPFake player) {
            navigator.stop(player);
            path.clear();
            failed.add(target.cell());
            target = null;
            return ++retries <= 3 ? Outcome.RUNNING : obstruction("waypoint obstructed");
        }
    }

    @Override public void stop(EntityPlayerMPFake player) {
        navigator.stop(player);
        journey = null;
    }
    @Override public String detail() { return detail; }
}
