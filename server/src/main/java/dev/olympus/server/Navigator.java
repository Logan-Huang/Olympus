package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;

/** One physical walk at a time. Navigation never grants a position, velocity or block change. */
final class Navigator {
    private final boolean mineStairs;
    private boolean surfaceOnly;
    private boolean roof;

    void roofTrip() { roof = true; }
    boolean onRoof() { return roof; }
    private boolean lavaMargin;
    private boolean country;
    /** Leaning over water or lava, step to the middle of the block underfoot and go on from there, instead of giving up. */
    private boolean poised;

    Navigator poised() {
        poised = true;
        return this;
    }


    /** See {@link NavigationTerrain#country}. */
    Navigator country() {
        country = true;
        poised = true;
        return this;
    }

    /** Nether jobs keep one cell between every step and seen lava. See NavigationTerrain.lavaMargin. */
    Navigator lavaMargin() {
        lavaMargin = true;
        return this;
    }

    private boolean hardy;

    /**
     * A Nether job keeps walking while burning or hurt: standing still under blaze fire is worse than walking
     * its checked cells. Liquids and an empty food bar still stop it. Terrain rules do not change.
     */
    Navigator hardy() {
        hardy = true;
        return this;
    }
    private int minimumY = Integer.MIN_VALUE;

    void minimumY(int y) { minimumY = y; }

    Navigator surfaceTrip() {
        surfaceOnly = true;
        return this;
    }

    Navigator() { this(false); }
    Navigator(boolean mineStairs) { this.mineStairs = mineStairs; }

    enum Result { WALKING, ARRIVED, UNSAFE, STUCK, UNREACHABLE }
    private enum Corridor { CLEAR, BLOCKED, DANGER }

    private NavigationRoute search;
    private Deque<Step> path = new ArrayDeque<>();
    private Vec3 previousGoal;
    private Vec3 checkpoint;
    private int stalled;
    private int retried;
    private static final HopGuard HOPS = new HopGuard();
    private int hopLimit = HopGuard.LIMIT;

    /** For a pickup or canopy with alternate stances, reject a failed
     * step immediately so the caller can try another approach. */
    Navigator singleHop() {
        hopLimit = 1;
        return this;
    }
    private int elapsed;
    private boolean centering;
    private boolean sprint;
    private boolean conserveFood;

    void conserveFood() { conserveFood = true; }
    private boolean fields;

    /** At a walk and never at a run, because a jump would trample what grows there. */
    void overFields() { fields = conserveFood = true; }
    boolean onFields() { return fields; }
    private boolean detour;
    private boolean onward;
    private boolean passing;
    private boolean urgent;
    private Vec3 aim;
    private static final double BRAKING_ROOM = 2.25;

    /** A walk may plan around a hazard seen ahead instead of abandoning the order, when its
     * destination is visible safe footing. Hazards under the feet, a destination that is not
     * visible safe footing, an emergency move or a follow still stop the player. */
    Navigator detour() {
        detour = true;
        return this;
    }

    /** The caller has another verified leg after this target. Keep running through the
     * target when the straight run beyond it is clear, and keep the inputs on arrival. */
    void onward(boolean continuing) { onward = continuing; }

    /** A local search holds this tick's planning budget. */
    boolean searching() { return search != null; }

    Result tick(EntityPlayerMPFake player, Vec3 goal, double radius) {
        return tick(player, goal, radius, false, radius >= 0.5);
    }

    /** A delivery needs a level catch. An ordinary approach may stop a full step below the receiver. */
    Result rendezvous(EntityPlayerMPFake player, Vec3 goal, double radius) {
        boolean step = Math.abs(player.getY() - goal.y) > 0.5 && player.position().distanceToSqr(goal) < 16;
        return tick(player, goal, step ? 0.82 : radius);
    }

    Result leg(EntityPlayerMPFake player, Vec3 goal, boolean travelling) {
        return tick(player, goal, 0.28, false, travelling);
    }

    /** Injury disallows discretionary travel, but should not pin a survivor beside an attacker. */
    Result retreat(EntityPlayerMPFake player, Vec3 goal) {
        return tick(player, goal, 0.6, true, false);
    }

    Result flee(EntityPlayerMPFake player, Vec3 goal) {
        return tick(player, goal, 0.6, true, true);
    }

    /** Closing with an archer. A hurt fighter still runs, since walking in only lengthens the time under fire. */
    Result charge(EntityPlayerMPFake player, Vec3 goal, double radius) {
        return tick(player, goal, radius, true, true);
    }

    /** A hurt survivor can still walk to a reported meal or shelter. Never sprint or drop down a chute. */
    Result recover(EntityPlayerMPFake player, Vec3 goal, double radius) {
        return tick(player, goal, radius, true, false);
    }

    private void prepare(EntityPlayerMPFake player) {
        // Keep the key down on consecutive safe frames. Toggling sprint off and back
        // on each tick produces unnecessary start/stop events.
        if (sprint && player.isSprinting())
            Survival.inputs(player).setForward(0).setStrafing(0).start(ActionType.JUMP, null);
        else release(player);
        sprint = false;
    }

    private Result tick(EntityPlayerMPFake player, Vec3 goal, double radius, boolean emergency, boolean run) {
        boolean running = sprint;
        prepare(player);
        passing = onward && !emergency;
        urgent = emergency;
        aim = goal;
        HoleWatch.wants(player, goal);
        var result = travel(player, goal, radius, emergency, run);
        if (result == Result.ARRIVED && passing) {
            // The next leg is issued in this same tick. Leave the keys as they are.
            sprint = running;
            return result;
        }
        if (sprint != player.isSprinting()) Survival.inputs(player).setSprinting(sprint);
        return result;
    }

    // A long journey can continue on the actual bearing instead of making the
    // player brake at each short A* frontier. Revalidate the whole stopping
    // distance every tick. No movement is issued on a blocked or unknown sweep.
    boolean openLane(EntityPlayerMPFake player, Vec3 delta, double radius) {
        if (hop > 0 && !player.onGround()) {
            // Airborne in a sprint jump whose whole arc and braking room were checked at takeoff. Hold the stride.
            if (--hop == 0 || mineStairs || player.isInLiquid() || player.isUsingItem()
                    || !Double.isFinite(delta.lengthSqr())) {
                hop = 0;
                return false;
            }
            prepare(player);
            walk(player, delta, true);
            sprint = player.isSprinting();
            return true;
        }
        hop = 0;
        if (mineStairs || !player.onGround() || player.horizontalCollision || player.isUsingItem()
                || delta.horizontalDistance() - radius < BRAKING_ROOM || Math.abs(delta.y) > 5
                || !Double.isFinite(delta.lengthSqr())) return false;
        var terrain = new NavigationTerrain(player, false);
        var here = new Cell(player.getBlockX(), player.getBlockZ());
        if (!terrain.at(here).level(player.getY()) || terrain.leaves(here)
                || corridor(player, terrain, delta, BRAKING_ROOM, null) != Corridor.CLEAR) return false;
        if (checkpoint == null || checkpoint.distanceToSqr(player.position()) >= 0.25) {
            checkpoint = player.position();
            stalled = 0;
        } else if (++stalled >= 9) return false;
        prepare(player);
        walk(player, delta, true);
        sprint = canSprint(player, delta, false);
        if (sprint && player.isSprinting() && --hopWait <= 0) {
            if (hopClear(player, terrain, delta, radius)) {
                Survival.inputs(player).start(ActionType.JUMP, Action.once());
                hop = Stride.AIRTIME + 2;
                hopWait = 0;
            } else hopWait = HOP_RECHECK; // The sweep is the costliest check here. Do not repeat it every tick.
        }
        if (sprint != player.isSprinting()) Survival.inputs(player).setSprinting(sprint);
        return true;
    }

    /** Sprint jumps need this much food in reserve. Each costs a twentieth of a food point. */
    static final int HOP_FOOD = 14;
    private static final int HOP_RECHECK = 4;
    private int hop, hopWait;

    /**
     * A sprint jump on a long, level lane is a quarter faster than a sprint once chained. Jump only from a steady
     * sprint, uncrowded and well fed, when every cell the body crosses from takeoff to the end of the braking room
     * after touchdown is seen, level, free of hazards and has headroom for the arc. Nothing in the air is replanned.
     */
    private boolean hopClear(EntityPlayerMPFake player, NavigationTerrain terrain, Vec3 delta, double radius) {
        if (urgent || NavigationTerrain.onField(player) || player.getFoodData().getFoodLevel() < HOP_FOOD || player.getHealth() < 12
                || player.isInLiquid() || Walk.crowded(player)) return false;
        var heading = delta.horizontal().normalize();
        float course = (float) Math.toDegrees(Math.atan2(-heading.x, heading.z));
        if (Math.abs(Heading.difference(course, player.getYRot())) > 4) return false;
        var motion = player.getDeltaMovement();
        double carried = motion.x * heading.x + motion.z * heading.z;
        if (!(carried >= 0.12)) return false; // Also refuses an unknown velocity.
        var arc = Stride.sprintJump(carried);
        double room = arc.length() + BRAKING_ROOM;
        if (delta.horizontalDistance() - radius < room) return false;
        var reach = heading.scale(room);
        var box = player.getBoundingBox();
        if (!player.level().getWorldBorder().isWithinBounds(box.expandTowards(reach.x, 2, reach.z))) return false;
        for (var cell : Sweep.cells(player.getX(), player.getZ(), reach.x, reach.z, (box.maxX - box.minX) / 2 + 0.15)) {
            var surface = terrain.at(cell);
            if (!sameTread(surface, player) || !surface.jumpClear() || terrain.leaves(cell)) return false;
        }
        return true;
    }

    private boolean canSprint(EntityPlayerMPFake player, Vec3 delta, boolean fleeing) {
        // When escaping a live attack, allow a short sprint even if hurt. Still reserve
        // one hunger point above the vanilla cutoff and check the full stopping distance.
        return (!conserveFood || fleeing) && !mineStairs && player.getFoodData().getFoodLevel() >= (fleeing ? 8 : 10)
                && (fleeing || player.getHealth() >= 12)
                && !player.isUsingItem() && !player.isCrouching() && !player.horizontalCollision
                && !player.isInLiquid() && player.onGround()
                && Math.abs(Heading.difference((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)),
                        player.getYRot())) < 10;
    }

    private Result travel(EntityPlayerMPFake player, Vec3 goal, double radius, boolean emergency, boolean run) {
        if (!player.isAlive() || player.isPassenger() || player.isSleeping() || player.isOnFire() && !hardy
                || player.isInWater() || player.isInLava()
                || (!emergency && (player.getHealth() <= 6 && !hardy || player.getFoodData().getFoodLevel() <= 0))) {
            return Result.UNSAFE;
        }
        Vec3 delta = goal.subtract(player.position());
        if (!Double.isFinite(delta.lengthSqr()) || !Double.isFinite(radius) || radius <= 0
                || delta.lengthSqr() > 32 * 32) return Result.UNREACHABLE;
        boolean level = Math.abs(delta.y) <= NavigationRoute.verticalTolerance(radius);
        Cell missed = player.onGround() ? HOPS.missed(player.getUUID(), player.getX(), player.getY(), player.getZ(),
                player.level().getServer().getTickCount()) : null;
        if (player.onGround() && delta.horizontalDistanceSqr() <= radius * radius && level) {
            if (passing) reset();
            else stop(player);
            return Result.ARRIVED;
        }
        if (++elapsed > 20 * 60) return Result.UNREACHABLE;
        if (previousGoal == null || previousGoal.distanceToSqr(goal) > 1) {
            clearPath();
            previousGoal = goal;
            elapsed = 0;
        }
        // A jump that lands back at its start must not refresh the stall allowance twice in midair.
        if (!player.onGround()) return airborne(player);
        if (checkpoint == null || checkpoint.distanceToSqr(player.position()) >= 0.25) {
            checkpoint = player.position();
            stalled = 0;
            retried = 0;
        } else if (++stalled > 40) {
            if (++retried > 1) return Result.STUCK;
            clearPath();
            stalled = 0;
        }

        var terrain = new NavigationTerrain(player, !emergency && delta.y < -1, mineStairs && delta.y > 0 && delta.y <= 1.01);
        if (!mineStairs && !roof && lavaMargin) terrain.overDrifts();
        else if (!mineStairs && !roof) terrain.onFoot();
        if (surfaceOnly && !emergency) terrain.surfaceTrip();
        if (roof && !emergency) terrain.roofTrip();
        if (lavaMargin) terrain.lavaMargin();
        if (country) terrain.country();
        if (fields) terrain.overFields();
        var here = new Cell(player.getBlockX(), player.getBlockZ());
        if (roof && !emergency && terrain.crossTread(goal)) {
            clearPath();
            return Result.WALKING;
        }
        // Picking up a table behind the miner can leave their heels at the
        // far edge. From there the current tread hides the next lower step.
        // Recenter on this known floor before looking down again.
        boolean backEdge = mineStairs && delta.y < -0.9 && delta.y >= -1.01
                && delta.horizontalDistance() > 1.19
                && Math.abs(Math.floor(goal.x) - here.x()) + Math.abs(Math.floor(goal.z) - here.z()) == 1;
        // Also wait for both heels to clear a current before jumping again.
        if (mineStairs && !centering && (backEdge || wetHeel(player, terrain, here)) && align(player, terrain, here)) {
            clearPath();
            centering = true;
            return Result.WALKING;
        }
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
        // Keep the landing available from a different side after two failed jumps.
        if (missed != null && !path.isEmpty() && missed.equals(path.getFirst().cell())
                && path.getFirst().y() - player.getY() > 0.6) clearPath();

        if (search == null && path.isEmpty()) {
            double ahead = Math.clamp(delta.horizontalDistance() - radius + 0.16, 0.1, 1.0);
            var corridor = corridor(player, terrain, delta, ahead, null);
            if (corridor == Corridor.DANGER) {
                // A walk searches for a way around a hazard it has not reached. Standing on or
                // touching one, an emergency move, or a follow still stops at once.
                if (!avoidable(player, terrain)) return overhanging(player, terrain, here);
                corridor = Corridor.BLOCKED;
            }
            if (corridor == Corridor.CLEAR && run && detour && !urgent && !roof && !lavaMargin
                    && radius >= 0.5 && Math.abs(delta.y) <= 0.1 && delta.horizontalDistance() - radius > 4
                    && elapsed % 3 == 0 && passRight(player, terrain, here, delta))
                return step(player, terrain, here, path.getFirst());
            // A precision stance may require a final correction shorter than 0.15 blocks.
            // A search cannot help inside the target cell. Release the keys early when
            // the current motion will already carry us into the stance.
            if (corridor == Corridor.CLEAR && (level || delta.horizontalDistance() > 0.15) && retried == 0) {
                var motion = player.getDeltaMovement();
                if (terrain.sawIce()) {
                    // A long frozen inlet can take longer than a whole search if we crouch
                    // throughout. Only walk at full pace with a verified braking lane.
                    if (delta.horizontalDistance() - radius >= BRAKING_ROOM
                            && corridor(player, terrain, delta, BRAKING_ROOM, null) == Corridor.CLEAR)
                        walk(player, delta, true);
                    else crossIce(player, delta);
                    return Result.WALKING;
                }
                if (level && !passing && radius <= 0.3 && Steering.coast(delta.x, delta.z, motion.x, motion.z, radius))
                    return Result.WALKING;
                walk(player, delta, true);
                // Run on the flat approach to a hill too. The longer body sweep below
                // brakes before the first change of level, even if the destination is higher.
                // A target with a verified leg beyond it needs no braking room of its own.
                sprint = run && (passing || delta.horizontalDistance() - radius >= BRAKING_ROOM) && Math.abs(delta.y) <= 3
                        && canSprint(player, delta, emergency) && !terrain.leaves(here)
                        && corridor(player, terrain, delta, BRAKING_ROOM, null) == Corridor.CLEAR && !terrain.sawIce();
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
            search = new NavigationRoute(here, start, goal.x, goal.y, goal.z, radius, missed);
        }
        if (search != null) {
            var tuning = Olympus.performance();
            int budget = emergency || tuning == null ? NavigationRoute.EXPANSIONS_PER_TICK : tuning.active().expansions();
            long begin = System.nanoTime();
            // A short approach uses the same altitude floor as a long leg.
            // Reject a detour before crossing its lip, not after the drop.
            boolean ready = search.advance(cell -> {
                var observed = terrain.at(cell);
                return observed.y() < minimumY ? Surface.UNKNOWN : observed;
            }, budget);
            if (tuning != null) tuning.recordRoute(System.nanoTime() - begin);
            if (!ready) return Result.WALKING;
            path = search.path();
            search = null;
            if (path.isEmpty()) return Result.UNREACHABLE;
        }
        return step(player, terrain, here, path.getFirst());
    }

    private Result step(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here, Step step) {
        if (step.y() < minimumY) return Result.UNREACHABLE;
        var destination = terrain.at(step.cell());
        if (destination == Surface.DANGER) return Result.UNSAFE;
        if (here.diagonal(step.cell())) {
            // The plan can span several ticks. A newly occupied corner or lost support
            // invalidates the diagonal even before the body reaches that corner.
            var across = terrain.at(new Cell(here.x(), step.cell().z()));
            var along = terrain.at(new Cell(step.cell().x(), here.z()));
            if ((across == Surface.DANGER || along == Surface.DANGER) && !avoidable(player, terrain)) return overhanging(player, terrain, here);
            if (here.blocks(step.cell()) != 2 || !destination.level(player.getY())
                    || !across.level(player.getY()) || !along.level(player.getY())) {
                clearPath();
                return Result.WALKING;
            }
        }
        double rise = step.y() - player.getY();
        Vec3 delta = towards(player, step);
        double distance = delta.horizontalDistance();
        var corridor = corridor(player, terrain, delta, Math.min(distance, 0.85), step);
        if (corridor == Corridor.DANGER) {
            if (!avoidable(player, terrain)) return overhanging(player, terrain, here);
            corridor = Corridor.BLOCKED;
        }
        if (!destination.usable() || Math.abs(destination.y() - step.y()) > 0.01
                || rise > 1.01 || rise < (destination.dropClear() ? -3.01 : -1.01)
                || distance > 1.9 || corridor == Corridor.BLOCKED) {
            clearPath(); // New obstacle, player displacement or stale surface. Replan next tick.
            return Result.WALKING;
        }
        // Turn first. Jumping on the spot while turning can miss a low stair.
        boolean jump = rise > 0.6 && distance <= 1.15;
        if (jump && !terrain.at(here).jumpClear()) return Result.UNSAFE;
        if (terrain.sawIce() && Math.abs(rise) < 0.1) {
            crossIce(player, delta);
            return Result.WALKING;
        }
        boolean moving = walk(player, delta, rise >= -0.5 || player.getDeltaMovement().horizontalDistance() < 0.06);
        if (jump && moving) {
            // A jump that lands where it took off is not progress. After a few, report a
            // real failure so the caller picks another stance instead of bobbing in place.
            var verdict = HOPS.takeoff(player.getUUID(), player.getX(), player.getY(), player.getZ(), step.cell(),
                    player.level().getServer().getTickCount(), player.onGround(), hopLimit);
            if (verdict == HopGuard.Verdict.WAIT) return Result.WALKING;
            if (verdict == HopGuard.Verdict.BLOCKED) {
                stop(player);
                return Result.STUCK;
            }
            if (verdict == HopGuard.Verdict.LAST && hopLimit > 1) Olympus.LOG.info("event=hop_stuck agent={} at={} step={},{}",
                    player.getScoreboardName(), player.blockPosition().toShortString(), step.cell().x(), step.cell().z());
            Survival.inputs(player).start(ActionType.JUMP, Action.once());
        }
        return Result.WALKING;
    }

    private Result airborne(EntityPlayerMPFake player) {
        // Only finish a previously validated step. Never start a new route mid-flight.
        Step next = path.peekFirst();
        if (next == null) return Result.WALKING;
        Vec3 delta = towards(player, next);
        if (delta.y > 1.5 || delta.y < -3.01 || delta.horizontalDistance() > 1.9) return Result.UNSAFE;
        var terrain = new NavigationTerrain(player, delta.y < -1);
        if (fields) terrain.overFields();
        if (!mineStairs && !roof && lavaMargin) terrain.overDrifts();
        else if (!mineStairs && !roof) terrain.onFoot();
        var landing = terrain.at(next.cell());
        if (landing == Surface.DANGER) return Result.UNSAFE;
        if (!landing.usable() || Math.abs(landing.y() - next.y()) > 0.01) return Result.WALKING;
        double coast = player.getDeltaMovement().horizontalDistance() * 3;
        walk(player, delta, delta.horizontalDistance() > coast + 0.15);
        return Result.WALKING;
    }

    private static Vec3 towards(EntityPlayerMPFake player, Step step) {
        return new Vec3(step.cell().x() + 0.5, step.y(), step.cell().z() + 0.5).subtract(player.position());
    }

    static final class Steering {
        static final double LOOKAHEAD = 7.5;

        /** Release the keys when both the two-tick and resting predictions lie inside the stance.
         * Arrival still requires the actual grounded position. */
        static boolean coast(double dx, double dz, double vx, double vz, double radius) {
            double soon = 1 + Stride.GROUND_KEEP;
            double rest = 1 / (1 - Stride.GROUND_KEEP);
            return Math.hypot(dx - vx * soon, dz - vz * soon) < radius
                    && Math.hypot(dx - vx * rest, dz - vz * rest) < radius;
        }

        /** A visible player in our lane, ahead of us and facing back along our bearing. */
        static boolean headOn(double dx, double dz, double x, double z, double facingX, double facingZ) {
            double front = x * dx + z * dz;
            return front >= 2 && front <= LOOKAHEAD && Math.abs(x * dz - z * dx) < 0.65
                    && facingX * dx + facingZ * dz < -0.75;
        }

        /** Take the grid direction 45 degrees to the right of our course. */
        static Cell right(Cell here, double dx, double dz) {
            int x = (int) Math.rint(dx), z = (int) Math.rint(dz);
            return new Cell(here.x() + Integer.signum(x - z), here.z() + Integer.signum(z + x));
        }
    }

    /** Both walkers keep right before they obstruct one another. A second checked
     * step on open ground leaves room for perpendicular traffic in a crossing. */
    private boolean passRight(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here, Vec3 delta) {
        var dir = delta.horizontal().normalize();
        double distance = Math.min(delta.horizontalDistance(), Steering.LOOKAHEAD);
        var lane = player.getBoundingBox().expandTowards(dir.scale(distance)).inflate(0.65, 0, 0.65);
        var others = player.level().getEntities(player, lane, other -> {
            if (!(other instanceof ServerPlayer) || !other.isPushable() || !other.isAlive() || other.isInvisibleTo(player)
                    || Math.abs(other.getY() - player.getY()) > 0.1 || player.distanceToSqr(other) > distance * distance)
                return false;
            var facing = other.getLookAngle();
            return Steering.headOn(dir.x, dir.z, other.getX() - player.getX(), other.getZ() - player.getZ(),
                    facing.x, facing.z) && NavigationTerrain.loaded(player.level(), player.blockPosition(), other.blockPosition())
                    && player.hasLineOfSight(other);
        });
        if (others.isEmpty()) return false;
        var step = new Step(Steering.right(here, dir.x, dir.z), player.getY());
        if (!passingStep(player, terrain, here, step)) return false;
        path.add(step);
        var wide = new Step(Steering.right(step.cell(), dir.x, dir.z), player.getY());
        if (passingStep(player, terrain, step.cell(), wide)) path.add(wide);
        return true;
    }

    private static boolean passingStep(EntityPlayerMPFake player, NavigationTerrain terrain, Cell from, Step step) {
        var to = step.cell();
        return terrain.at(to).level(step.y()) && (!from.diagonal(to)
                || terrain.at(new Cell(from.x(), to.z())).level(step.y())
                && terrain.at(new Cell(to.x(), from.z())).level(step.y()))
                && straightRun(player, terrain, step, 0.06);
    }

    /** While straddling grass and its path, feet remain at the higher Y.
     * Keep advancing across this verified 1/16 lip. Recovering to the old cell
     * each time would prevent a centered approach to the entrance. */
    private static boolean sameTread(Surface surface, EntityPlayerMPFake player) {
        return surface.usable() && Math.abs(surface.y() - player.getY()) <= 1.0 / 16 + 1e-5;
    }

    /** Centering must stay entirely on the current dry support. Only
     * tolerate an existing overlap with one lower, visible water cell. */
    private static boolean wetHeel(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        var box = player.getBoundingBox();
        if (box.minX >= here.x() && box.maxX < here.x() + 1 && box.minZ >= here.z() && box.maxZ < here.z() + 1)
            return false;
        if (player.isInLiquid() || !terrain.at(here).level(player.getY())) return false;
        var feet = Sweep.cells(player.getX(), player.getZ(), 0, 0, (box.maxX - box.minX) / 2);
        if (feet.size() != 2) return false;
        var edge = feet.getFirst().equals(here) ? feet.getLast() : feet.getFirst();
        if (terrain.at(edge) != Surface.DANGER) return false;
        var water = new BlockPos(edge.x(), player.getBlockY() - 1, edge.z());
        if (!Protection.permits(player, water)) return false;
        var hit = Sight.ray(player, Vec3.atBottomCenterOf(water).add(0, .01, 0), 3,
                net.minecraft.world.level.ClipContext.Fluid.ANY);
        return Sight.hits(hit, water) && player.level().getBlockState(water).is(net.minecraft.world.level.block.Blocks.WATER);
    }

    /** An overhanging foot can keep an otherwise safe sweep blocked. Center on observed support. */
    static boolean recoverEdge(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        var surface = terrain.at(here);
        boolean aboveWater = surface == Surface.DANGER && terrain.waterBelowFeet();
        if (surface == Surface.DANGER && !aboveWater || sameTread(surface, player)) return false;
        // The center of the player's body can already be over a lower block while the feet still
        // overlap an edge. Move back onto the visible support underfoot before planning a descent.
        var bounds = player.getBoundingBox();
        Cell nearest = null;
        Cell lip = null;
        int overlaps = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int x = (int) Math.floor(bounds.minX + 0.001); x <= (int) Math.floor(bounds.maxX - 0.001); x++) {
            for (int z = (int) Math.floor(bounds.minZ + 0.001); z <= (int) Math.floor(bounds.maxZ - 0.001); z++) {
                var cell = new Cell(x, z);
                if (!cell.equals(here)) {
                    overlaps++;
                    lip = cell;
                }
                // Only allow retreat directly onto dry support already touching the feet.
                if (aboveWater && (cell.equals(here) || x != here.x() && z != here.z())) continue;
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
        if (nearest != null) return align(player, terrain, nearest);
        if (overlaps != 1 || !terrain.canLeaveCrowdedLip(here, lip)) return false;
        // Ease away from the occupied lip. Only enter space already under our body.
        walk(player, new Vec3(here.x() + 0.5 - player.getX(), 0, here.z() + 0.5 - player.getZ()),
                player.getDeltaMovement().horizontalDistance() < 0.06);
        return true;
    }

    static boolean align(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        double dx = here.x() + 0.5 - player.getX();
        double dz = here.z() + 0.5 - player.getZ();
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= 0.19) return false;
        var floor = terrain.at(here);
        if (!sameTread(floor, player)) return false;
        // Head inward within the current cell only, allowing existing momentum to settle first.
        walk(player, new Vec3(dx, 0, dz), player.getDeltaMovement().horizontalDistance() < 0.06);
        return true;
    }

    private Result overhanging(EntityPlayerMPFake player, NavigationTerrain terrain, Cell here) {
        if (!poised || urgent || !align(player, terrain, here)) return Result.UNSAFE;
        clearPath();
        return Result.WALKING;
    }

    /** Only a destination seen to be safe footing justifies walking around a hazard to reach it. */
    private boolean avoidable(EntityPlayerMPFake player, NavigationTerrain terrain) {
        return detour && !urgent && aim != null
                && corridor(player, terrain, Vec3.ZERO, 0, null) != Corridor.DANGER
                && terrain.at(new Cell((int) Math.floor(aim.x), (int) Math.floor(aim.z))).usable();
    }

    private static Corridor corridor(EntityPlayerMPFake player, NavigationTerrain terrain,
                                     Vec3 delta, double ahead, Step next) {
        var direction = delta.horizontal();
        direction = direction.lengthSqr() < 1e-12 ? Vec3.ZERO : direction.normalize().scale(ahead);
        var box = player.getBoundingBox();
        if (!player.level().getWorldBorder().isWithinBounds(box.expandTowards(direction))) return Corridor.DANGER;
        // Only the cells the body actually crosses. An axis-aligned sweep is identical to its bounding box.
        boolean blocked = false;
        for (var cell : Sweep.cells(player.getX(), player.getZ(), direction.x, direction.z, (box.maxX - box.minX) / 2)) {
            var surface = terrain.at(cell);
            if (surface == Surface.DANGER) return Corridor.DANGER;
            if (next != null && next.cell().equals(cell)) continue;
            if (!sameTread(surface, player) && !terrain.leavingVine(cell, direction)) blocked = true;
        }
        return blocked ? Corridor.BLOCKED : Corridor.CLEAR;
    }

    /** A straight, level run from the feet to the centre of a later tread on the same height.
     * A small margin keeps the line off hazards and edges that the body would only graze. */
    static boolean straightRun(EntityPlayerMPFake player, NavigationTerrain terrain, Step to, double margin) {
        if (Math.abs(to.y() - player.getY()) > 1.0 / 16 + 1e-5) return false;
        double dx = to.cell().x() + 0.5 - player.getX(), dz = to.cell().z() + 0.5 - player.getZ();
        var box = player.getBoundingBox();
        if (!player.level().getWorldBorder().isWithinBounds(box.expandTowards(dx, 0, dz))) return false;
        for (var cell : Sweep.cells(player.getX(), player.getZ(), dx, dz, (box.maxX - box.minX) / 2 + margin)) {
            var surface = terrain.at(cell);
            if (surface == Surface.DANGER || !sameTread(surface, player)) return false;
        }
        return true;
    }

    /** Keep the edge guard engaged and counter lateral drift before it carries us past a turn. */
    private static void crossIce(EntityPlayerMPFake player, Vec3 delta) {
        Survival.inputs(player).setSneaking(true);
        var aim = delta.horizontal().subtract(player.getDeltaMovement().horizontal().scale(4));
        walk(player, aim, aim.horizontalDistance() > 0.03);
    }

    private static boolean walk(EntityPlayerMPFake player, Vec3 delta, boolean advance) {
        if (!advance) {
            Survival.inputs(player).setForward(0).setStrafing(0);
            return false;
        }
        var input = Heading.walking(player.getYRot(), player.getXRot(), delta.x, delta.y, delta.z, !player.onGround());
        Survival.inputs(player).look(input.yaw(), input.pitch()).setForward(input.forward()).setStrafing(input.strafe());
        player.setYHeadRot(player.getYRot());
        return input.forward() != 0 || input.strafe() != 0;
    }

    /** Track a point at bounded angular speed. Callers must still verify the hit before acting. */
    static boolean face(EntityPlayerMPFake player, Vec3 target, float maxDegrees) {
        var delta = target.subtract(player.getEyePosition());
        if (!Double.isFinite(delta.lengthSqr()) || delta.lengthSqr() < 1e-8
                || !Float.isFinite(maxDegrees) || maxDegrees <= 0) return false;
        float yaw = delta.horizontalDistanceSqr() < 1e-8 ? player.getYRot()
                : (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance()));
        Survival.inputs(player).look(Heading.turn(player.getYRot(), yaw, maxDegrees),
                Heading.turn(player.getXRot(), pitch, maxDegrees));
        player.setYHeadRot(player.getYRot());
        return Math.abs(Heading.difference(yaw, player.getYRot())) < 0.001 && Math.abs(pitch - player.getXRot()) < 0.001;
    }

    static void steer(EntityPlayerMPFake player, Vec3 delta, boolean advance) {
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        Survival.inputs(player).look(yaw, 0).setStrafing(0).setForward(advance ? 1 : 0);
        player.setYHeadRot(yaw);
    }

    private static void release(EntityPlayerMPFake player) {
        Survival.inputs(player).stopMovement().start(ActionType.JUMP, null);
    }

    private void clearPath() {
        path.clear();
        search = null;
    }

    /** Forget the finished leg without touching the keys. */
    private void reset() {
        clearPath();
        previousGoal = null;
        checkpoint = null;
        centering = false;
        elapsed = stalled = retried = 0;
    }

    void stop(EntityPlayerMPFake player) {
        release(player);
        reset();
        sprint = false;
        onward = false;
        hop = hopWait = 0;
    }
}
