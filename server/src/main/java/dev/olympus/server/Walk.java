package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A walk to a previously witnessed destination. Wait for momentum to settle before handing off. */
final class Walk implements Skill {
    private final Vec3 goal;
    private final double radius;
    private final Navigator navigator;
    private final boolean travel;
    private String detail;
    private int ticks;
    private int still;
    private Vec3 checkpoint;
    private int lastAdvance;
    private int stalls;
    private int timeout = 500;
    private int replans;
    private Journey journey;
    private boolean obstructed;
    private int holds;
    private int floorLimit = Integer.MIN_VALUE;
    private CanopyStep clearing;
    private boolean openedCrown;
    private boolean recovery;
    private boolean homeward;
    private boolean surfaceReturn;
    private boolean loadedReturn;
    private Claims ridgeClaims;
    private int ridgeSteps;
    private Claims hauling;
    private HillClimb bankClimb;
    private int bankAttempts;
    private BlockPos attemptedBank, detourFrom;
    private double haulStart;
    private int earned;
    private BlockPos checkedSnow;
    private double skirtDistance;
    private Walk skirt;
    private int skirtTicks, skirtSide;

    /** Our own witnessed settlement can be farther away than a local order.
     * Keep each search local and the time budget bounded even for a long return. */
    Walk homeward() {
        homeward = true;
        if (recovery) surfaceReturn = true;
        return this;
    }
    private boolean mineApproach;
    private final boolean mineStairs;
    private int giveWay, queueChecks;
    private ShelfDescent shelf;
    private boolean usedShelf;
    private Vec3 hiddenShelfFrom;
    // A long trip may be flown on the player's own elytra, and a lake swum when the way around is long.
    private Glide flight;
    private boolean flightTried;
    private Swim swim;
    private WaterCrossing shore;
    private int swims, swimCheck = -100;
    private int relayed;
    // Ground the crew walked before, once the direct way stops getting closer.
    private TrailWalk trail;
    private int trails;

    /** A leg of a known path. It never starts another one. */
    Walk withoutTrail() {
        trails = 2;
        return this;
    }

    /** Legs entered without a settled stop because they were planned on the way. */
    int relayed() { return relayed; }

    /** Keep a failed hillside approach in memory across the short sideways walk.
     * Reset the exclusions with the work order, never mark permanent obstacles. */
    void skirtBank(BlockPos from, Set<Cell> blocked) {
        if (blocked.isEmpty() || from.distSqr(BlockPos.containing(goal)) < 16) return;
        floorLimit = Math.max(floorLimit, Math.min(from.getY(), (int)goal.y) - 1);
        navigator.minimumY(floorLimit);
        journey = new Journey();
        journey.banks = Set.copyOf(blocked);
        timeout += 320;
    }

    /** Do not let a surface route undo a witnessed underground ascent.
     * A single step down can still connect the next pair of landings. */
    Walk mineApproach(int highest) {
        return mineApproach(highest, false);
    }

    Walk mineApproach(int highest, boolean keepLanding) {
        floorLimit = keepLanding ? highest : highest - 1;
        navigator.minimumY(floorLimit);
        mineApproach = true;
        return this;
    }

    static Walk climbToSafety(BlockPos destination) {
        return climbToSafety(destination, 0.28);
    }

    static Walk climbToSafety(BlockPos destination, double radius) {
        var walk = new Walk(destination, radius, true);
        walk.recovery = true;
        return walk;
    }

    static Walk toSafety(EntityPlayerMPFake player, BlockPos destination, double radius) {
        Walk walk = new Walk(destination, radius).surfaceTrip(player.blockPosition());
        walk.recovery = true;
        return walk;
    }

    /** An injured worker can walk across a valley between the two hills.
     * Widen only the total height range. Emergency steps still descend at
     * most one block at a time and never sprint. A witnessed loop under
     * leaves may open a gap, never cut the footing or jump off a crown. */
    void foodReturn(BlockPos from, Claims claims) {
        homeward();
        ridgeClaims = claims;
        if (recovery && from.getY() >= 50 && span(from) >= 32) surveyTrip(from);
    }

    private int span(BlockPos from) {
        return (int) goal.subtract(Vec3.atBottomCenterOf(from)).horizontalDistance();
    }

    /** The same floor band as Navigator. Standing under a wide meeting area is still a climb away. */
    static boolean arrived(Vec3 feet, Vec3 goal, double radius) {
        return Math.abs(feet.y - goal.y) <= NavigationRoute.verticalTolerance(radius)
                && feet.subtract(goal).horizontalDistanceSqr() <= radius * radius;
    }

    /** Use the same measure at a settled look and while planning the next leg on the move. */
    double distance(Vec3 feet) {
        return bearingOnly ? goal.subtract(feet).horizontalDistance() : goal.distanceTo(feet);
    }

    /** Award the time beyond the initial 256 blocks only as whole 128-block gains are made. */
    static int haulTicks(double start, double closest) {
        int gained = Math.max(0, (int) ((start - closest) / 128)) * 128;
        int extra = Math.clamp((int) Math.ceil(start) - 256, 0, 4096 - 256);
        return Math.min(extra, gained) * 20;
    }

    void conserveFood() { navigator.conserveFood(); }

    /** Between the rows of a field that this worker looks after. */
    Walk overFields() {
        navigator.overFields();
        return this;
    }

    /** Harvest trips and eye expeditions can open a witnessed natural leaf step. */
    Walk timberTrip(BlockPos from, Claims claims) {
        clearing = new CanopyStep(claims);
        return surfaceTrip(from);
    }

    /** On a search bearing Y is the elevation at departure, not a mapped
     * landing. Allow a whole hillside over many individually safe steps.
     * Never lower the limit on ordinary local timber or porch walks. */
    Walk crossCountry(BlockPos from, Claims claims) {
        timberTrip(from, claims);
        hauling = claims;
        floorLimit = from.getY() - Math.clamp(span(from), 3, 24);
        navigator.minimumY(floorLimit);
        surfaceReturn = true;
        followBearing();
        return this;
    }

    /** Even a short detour needs waypoint scoring. A direct local walk
     * would aim for the estimated elevation as if it were a known floor. */
    private void followBearing() {
        bearingOnly = true;
        journey = new Journey();
    }

    /** Two hilltops may be separated by a lower, open valley. The local surface
     * visibility, individual step height and hazard rules still apply at every step. */
    Walk timberReturn(BlockPos from, Claims claims) {
        hauling = claims;
        ridgeClaims = claims;
        if (span(from) >= 32) clearing = new CanopyStep(claims);
        return surfaceHome(from);
    }

    // A loaded BACK also uses timberReturn. ArcherDetour separately requires the entire pack empty.
    private boolean timberLeg() {
        return hauling != null && homeward && !loadedReturn && !recovery && !mineApproach
                && !mineStairs && !bearingOnly && radius == 2.5;
    }

    Walk loadedReturn(BlockPos from, Claims claims) {
        loadedReturn = true;
        return timberReturn(from, claims);
    }

    /** Also available to a stair follower that may not cut leaves or dig up a bank. */
    Walk surfaceHome(BlockPos from) {
        homeward();
        surfaceTrip(from);
        int span = span(from);
        surfaceReturn = span >= 16;
        if (span >= 32) {
            floorLimit -= Math.min(13, span / 7);
            navigator.minimumY(floorLimit);
        }
        return this;
    }

    /** A shared timber report is not a reason to follow a staircase down into a mine. */
    Walk surfaceTrip(BlockPos from) {
        floorLimit = Math.min(from.getY(), (int) goal.y) - 3;
        navigator.minimumY(floorLimit);
        navigator.surfaceTrip();
        return this;
    }

    Walk roofTrip(BlockPos from) {
        navigator.roofTrip();
        return surfaceTrip(from);
    }

    /** Keep short survey walks on the terrace. Longer trips between
     * sightings may cross a valley, without cutting blocks for a plot hint. */
    Walk surveyTrip(BlockPos from) {
        surfaceTrip(from);
        if (from.distSqr(BlockPos.containing(goal)) >= 16 * 16) {
            surfaceReturn = true;
            int span = span(from);
            floorLimit -= span < 32 ? 4 : Math.min(13, span / 6);
            navigator.minimumY(floorLimit);
        }
        return this;
    }

    Walk(BlockPos destination, double radius) { this(destination, radius, false); }

    Walk(BlockPos destination, double radius, boolean mineStairs) {
        this.navigator = new Navigator(mineStairs);
        if (!mineStairs) navigator.detour();
        this.mineStairs = mineStairs;
        this.travel = !mineStairs && radius >= 0.5;
        this.goal = Vec3.atBottomCenterOf(destination);
        this.radius = radius;
        detail = "walking to " + destination.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (bankClimb != null) {
            HoleWatch.leaves(player);
            var result = bankClimb.tick(player);
            if (result == Outcome.RUNNING) return result;
            Olympus.LOG.info("event=haul_bank agent={} at={} steps={} result={}",
                    player.getScoreboardName(), player.blockPosition().toShortString(), bankClimb.rises(), result);
            bankClimb.stop(player);
            bankClimb = null;
            journey = new Journey();
            return Outcome.RUNNING;
        }
        HoleWatch.wants(player, goal);
        var outcome = advance(player);
        if (outcome == Outcome.FAILED && obstructed && climbBank(player)) return Outcome.RUNNING;
        if (outcome != Outcome.FAILED || !obstructed || holds >= 3 || !HoleWatch.holds(player, goal)) {
            if (outcome != Outcome.RUNNING) HoleWatch.walked(player, goal, outcome == Outcome.SUCCESS, ticks);
            return outcome;
        }
        // Nothing is wrong with the way, only with the hole the body stands in. It is about to be taken out of it.
        holds++;
        stop(player);
        obstructed = false;
        detail = "walking to " + BlockPos.containing(goal).toShortString();
        checkpoint = null;
        stalls = 0;
        still = 0;
        timeout = Math.max(timeout, ticks + 400);
        journey = new Journey();
        return Outcome.RUNNING;
    }

    // A scout can descend a short ledge that it cannot jump on the
    // way back. Only cut a visible natural stair after a failed route.
    private boolean climbBank(EntityPlayerMPFake p) {
        if (hauling == null || bankAttempts >= 2 || !p.onGround() || p.isInLiquid() || !Farm.ready(p)
                || p.getHealth() < 12 || p.getFoodData().getFoodLevel() < 10 || hauling.nearSettlement(p.blockPosition())
                || !bearingOnly && goal.y - p.getY() < 1.5) return false;
        var delta = goal.subtract(p.position());
        if (delta.horizontalDistance() < 2) return false;
        boolean eastWest = Math.abs(delta.x) >= Math.abs(delta.z);
        int dx = eastWest ? (int) Math.signum(delta.x) : 0;
        int dz = eastWest ? 0 : (int) Math.signum(delta.z);
        if (!freshBank(p, dx, dz)) {
            // Lateral detours can make the next breadcrumb lie diagonally
            // across the bank. Try the other component toward it as well.
            if (Math.abs(eastWest ? delta.z : delta.x) < 2) return false;
            dx = eastWest ? 0 : (int) Math.signum(delta.x);
            dz = eastWest ? (int) Math.signum(delta.z) : 0;
            if (!freshBank(p, dx, dz)) return false;
        }
        if (Excavate.pick(p, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()) < 0) return false;
        stop(p);
        bankAttempts++;
        attemptedBank = p.blockPosition().offset(dx, 0, dz);
        bankClimb = HillClimb.forHaul(hauling, dx, dz, p.getBlockY());
        HoleWatch.leaves(p);
        Olympus.LOG.info("event=haul_bank_start agent={} at={} dx={} dz={}",
                p.getScoreboardName(), p.blockPosition().toShortString(), dx, dz);
        obstructed = false;
        checkpoint = null;
        stalls = still = 0;
        timeout = Math.max(timeout, ticks + 400);
        return true;
    }

    private boolean freshBank(EntityPlayerMPFake p, int dx, int dz) {
        return !p.blockPosition().offset(dx, 0, dz).equals(attemptedBank) && HillClimb.haulBank(p, hauling, dx, dz);
    }

    private Outcome advance(EntityPlayerMPFake player) {
        if (skirt != null) {
            // The bearing has no surveyed arrival elevation. On reaching
            // its horizontal neighbourhood, resume the true 3D destination.
            boolean across = player.onGround() && !player.isInLiquid()
                    && (skirt.goal.subtract(player.position()).horizontalDistance() <= 5
                    || arrived(player.position(), goal, radius));
            var result = across ? Outcome.SUCCESS
                    : ++skirtTicks <= 900 ? skirt.tick(player) : Outcome.FAILED;
            if (result == Outcome.RUNNING) return result;
            Olympus.LOG.info("event=route_rejoin agent={} at={} ticks={} outcome={} detail={}",
                    player.getScoreboardName(), player.blockPosition(), skirtTicks, result, skirt.detail());
            skirt.stop(player);
            skirt = null;
            if (hauling != null && result == Outcome.FAILED && HoleWatch.Detours.samePatch(detourFrom, player.blockPosition()))
                HoleWatch.detours(player).missedSkirt(detourFrom, goal, player.level().getServer().getTickCount(), skirtSide);
            // Only lower the floor to a point the player has really reached.
            if (player.onGround() && player.getBlockY() < floorLimit) {
                floorLimit = player.getBlockY();
                navigator.minimumY(floorLimit);
            }
            checkpoint = null;
            journey = new Journey();
            return Outcome.RUNNING;
        }
        if (flight != null) {
            var outcome = flight.tick(player);
            if (outcome == Outcome.RUNNING) return outcome;
            flight.stop(player);
            Olympus.LOG.info("event=walk_flight agent={} result={} detail={}", player.getScoreboardName(), outcome, flight.detail());
            flight = null;
            // Walk the rest from wherever the wings came down. A flight that never left the ground falls back to walking.
            if (!Glide.grounded(player) && !player.isInLiquid()) return fail("flight ended in the air");
        }
        if (swim != null) {
            var outcome = swim.tick(player);
            if (outcome == Outcome.RUNNING) return outcome;
            swim.stop(player);
            Olympus.LOG.info("event=walk_swim agent={} result={} detail={}", player.getScoreboardName(), outcome, swim.detail());
            swim = null;
            if (player.isInWater()) return fail("swim stopped in the water");
            checkpoint = null;
            journey = new Journey();
            return Outcome.RUNNING;
        }
        if (trail != null) {
            var outcome = trail.tick(player);
            if (outcome == Outcome.RUNNING) return outcome;
            trail.stop(player);
            if (hauling != null && outcome == Outcome.FAILED && HoleWatch.Detours.samePatch(detourFrom, player.blockPosition()))
                HoleWatch.detours(player).missedTrail(detourFrom, goal, player.level().getServer().getTickCount());
            Olympus.LOG.info("event=walk_trail agent={} at={} result={} detail=\"{}\"", player.getScoreboardName(),
                    player.blockPosition().toShortString(), outcome, trail.detail());
            trail = null;
            checkpoint = null;
            journey = new Journey();
            return Outcome.RUNNING;
        }
        if (shelf != null) {
            var outcome = shelf.tick(player);
            if (outcome == Outcome.RUNNING) return outcome;
            var landing = shelf.landing();
            shelf.stop(player);
            shelf = null;
            if (outcome == Outcome.FAILED) {
                // Keep the same journey, floor and deadline. The shelf attempt is spent.
                // Ordinary planning must still find a safe crossing or refuse the route.
                if (hiddenShelfFrom != null && player.onGround() && Farm.ready(player) && player.hurtTime == 0
                        && !player.isCrouching() && ShelfDescent.fit(player, 4)
                        && player.getDeltaMovement().horizontalDistance() <= .025
                        && WaterCrossing.approachedLip(hiddenShelfFrom, player.position(), landing)
                        && WaterCrossing.shelfView(player, landing) == WaterCrossing.ShelfView.FLOODED)
                    return Outcome.RUNNING;
                return obstruction("ledge landing changed");
            }
            surfaceTrip(player.blockPosition());
            journey = new Journey();
            return Outcome.RUNNING;
        }
        if (player.onGround() && player.getY() < floorLimit)
            return obstruction(mineApproach ? "below the mine landing" : "below the timber route");
        if (ticks == 0) {
            double distance = goal.distanceTo(player.position());
            if (!flightTried && travel && !recovery && !mineApproach && clearing == null && floorLimit == Integer.MIN_VALUE
                    && (distance <= 256 || homeward)) {
                flightTried = true;
                if (Glide.worthwhile(player, goal)) {
                    flight = new Glide(BlockPos.containing(goal));
                    detail = flight.detail();
                    return Outcome.RUNNING;
                }
            }
            if (distance > 256 && !homeward) return fail("destination over 256 blocks away");
            if (distance > 32) {
                if (journey == null) journey = new Journey();
                timeout += (int) Math.ceil(Math.min(distance, 256) * 20);
                if (homeward && hauling != null && distance > 256) haulStart = distance;
            }
        }
        // Keep the first 256 blocks' allowance. A long haul earns more time only by closing
        // another 128 blocks toward the real destination. Retracing a detour earns nothing.
        if (haulStart > 0 && ticks % 20 == 0) {
            int allowance = haulTicks(haulStart, goal.distanceTo(player.position()));
            if (allowance > earned) {
                timeout += allowance - earned;
                earned = allowance;
            }
        }
        if (++ticks > timeout) return obstruction("walk timed out");
        // A sequence of short valid legs can still oscillate on the same landing.
        // Retire the approach if replanning can't move us out of that patch.
        if (checkpoint == null || checkpoint.distanceToSqr(player.position()) >= 6.25
                || clearing != null && clearing.active() || arrived(player.position(), goal, radius)) {
            checkpoint = player.position();
            lastAdvance = ticks;
            stalls = 0;
        } else if (ticks - lastAdvance > 140 && player.onGround()) {
            lastAdvance = ticks;
            navigator.stop(player);
            if (++stalls > 1) return obstruction("no progress after a second approach");
            if (journey == null) journey = new Journey();
            else {
                if (journey.target != null) journey.failed.add(journey.target.cell());
                journey.target = null;
                journey.search = null;
                journey.path.clear();
                journey.forgetAhead();
            }
            return Outcome.RUNNING;
        }
        if (giveWay > 0) {
            if (!player.isAlive() || player.isOnFire() || player.isInLiquid()) return fail("lost stair footing");
            giveWay--;
            return Outcome.RUNNING;
        }
        if (mineApproach && journey == null) journey = new Journey();
        if (journey != null && !journey.near(player)) {
            still = 0;
            return journey.tick(player);
        }
        if (journey != null) {
            navigator.stop(player);
            journey = null;
        }
        var result = recovery ? navigator.recover(player, goal, radius) : navigator.tick(player, goal, radius);
        if (result == Navigator.Result.ARRIVED) {
            if (player.getDeltaMovement().horizontalDistance() < 0.025 && ++still >= 3) return Outcome.SUCCESS;
            return Outcome.RUNNING;
        }
        still = 0;
        if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
        // A teammate through the turn can briefly block both the original
        // tread and the bypass. Preserve the saved route and recheck the
        // moving obstruction before treating it as missing terrain.
        if (mineStairs && result != Navigator.Result.UNSAFE && queueChecks < 6
                && player.onGround() && player.position().distanceToSqr(goal) <= 9
                && !player.level().getEntities(player, new net.minecraft.world.phys.AABB(
                        player.position(), goal).inflate(0.45, 0.7, 0.45), other ->
                        other instanceof EntityPlayerMPFake && other.isAlive() && !other.isInvisibleTo(player)
                                && other.getY() >= player.getY() && player.hasLineOfSight(other)).isEmpty()) {
            queueChecks++;
            giveWay = 7 + Math.floorMod(player.getId(), 5);
            navigator.stop(player);
            return Outcome.RUNNING;
        }
        // The last breadcrumb can lie just beyond a wall or above the carrier.
        // Give that short approach the same bounded replans as a distant one.
        if (journey == null && (player.position().distanceToSqr(goal) > 25
                || hauling != null && homeward && result != Navigator.Result.UNSAFE && !arrived(player.position(), goal, radius)
                || floorLimit != Integer.MIN_VALUE && player.getY() > goal.y + 1.25) && player.isAlive()
                && !player.isInLiquid() && !player.isOnFire() && (recovery || player.getHealth() > 6)) {
            navigator.stop(player);
            if (++replans > 2) return obstruction("no stable approach");
            journey = new Journey();
            timeout += 500;
            return Outcome.RUNNING;
        }
        return result == Navigator.Result.UNSAFE ? fail(detail + " " + result) : obstruction(detail + " " + result);
    }

    /** Swim when visible water blocks the straight way and its far bank is nearer than the way around. */
    private boolean crossWater(EntityPlayerMPFake player, boolean blocked) {
        if (mineStairs || mineApproach || swims >= 3 || ticks - swimCheck < (blocked ? 20 : 60)
                || player.getHealth() <= 6 || player.getAirSupply() < SwimPlan.MAX_AIR) return false;
        swimCheck = ticks;
        if (shore == null) shore = new WaterCrossing();
        var crossing = shore.scan(player, goal, blocked, bearingOnly);
        if (crossing == null || crossing.exit().getY() <= floorLimit) return false;
        shore.planned(player.blockPosition(), crossing.exit(), player.level().getServer().getTickCount());
        swims++;
        navigator.stop(player);
        swim = Swim.cross(crossing);
        Olympus.LOG.info("event=route_swim agent={} from={} exit={} length={} detour={} blocked={}", player.getScoreboardName(),
                player.blockPosition().toShortString(), crossing.exit().toShortString(), (int) crossing.length(),
                (int) crossing.detour(), blocked);
        return true;
    }

    boolean obstructed() { return obstructed; }
    boolean openedCrown() { return openedCrown; }

    private Outcome obstruction(String reason) {
        obstructed = true;
        return fail(reason);
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    /** Ground under a walkable tread is never slipperier than this. Steeper glides are hazards. */
    private static final double GLIDE = 1 / (1 - 0.65 * 0.91);

    /** The body will come to rest in this cell once the keys are released. */
    static boolean restsIn(EntityPlayerMPFake player, Cell cell) {
        var motion = player.getDeltaMovement();
        if (motion.horizontalDistance() <= 0.025) return true;
        return Sweep.rests(player.getX(), player.getZ(), motion.x * GLIDE, motion.z * GLIDE, cell.x(), cell.z(), 0.1);
    }

    /** Another visible body close enough to push or block the next stride. */
    static boolean crowded(EntityPlayerMPFake player) {
        return !player.level().getEntities(player, player.getBoundingBox().inflate(2.5, 1, 2.5),
                e -> e.isPushable() && e.isAlive() && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty();
    }

    /** Plan the next leg once the last target of this one is within this many blocks. */
    private static final double LOOK_AHEAD = 5;

    private boolean bearingOnly;
    private final class Journey {
        private final Deque<Cell> recent = new ArrayDeque<>();
        private final Set<Cell> failed = new HashSet<>();
        private final Set<Cell> deadEnds = new HashSet<>();
        private Set<Cell> banks = Set.of();
        private Deque<Step> path = new ArrayDeque<>();
        private Waypoints search;
        private Step start;
        private Step target;
        private boolean chained;
        private int legTicks;
        private int retries;
        private int stale;
        private int rechecks;
        private double bestDistance = Double.POSITIVE_INFINITY;
        // Cells walked since the last real gain, and the patches that already led nowhere.
        private final Set<Cell> since = new HashSet<>();
        private final List<Set<Cell>> pockets = new ArrayList<>();
        // The next leg, planned from the end of this one over terrain seen while walking there (ADR 0029).
        private Waypoints ahead;
        private Step aheadFrom;
        // A finished next leg the relay declined. The settled look takes it instead of searching the same ground again.
        private Waypoints kept;
        private Step keptFrom;

        private void forgetAhead() {
            ahead = null;
            aheadFrom = null;
            kept = null;
            keptFrom = null;
        }

        private boolean near(EntityPlayerMPFake player) {
            return Math.abs(goal.y - player.getY()) <= NavigationRoute.verticalTolerance(radius)
                    && (goal.subtract(player.position()).horizontalDistance() <= radius
                    || new Cell(player.getBlockX(), player.getBlockZ()).distance(goal.x, goal.z) <= radius);
        }

        private Outcome tick(EntityPlayerMPFake player) {
            if (!player.isAlive() || player.isPassenger() || player.isSleeping() || player.isOnFire()
                    || player.isInLiquid() || !recovery && (player.getHealth() <= 6 || player.getFoodData().getFoodLevel() <= 0)) {
                return fail("unsafe to continue walking");
            }
            if (clearing != null && clearing.active()) {
                var result = clearing.tick(player);
                if (result != Outcome.RUNNING) {
                    clearing.stop(player);
                    if (result == Outcome.SUCCESS) {
                        openedCrown = true;
                        if (clearing.finishOpening(player, true)) return Outcome.RUNNING;
                        var next = clearing.landing(player, new NavigationTerrain(player, true).surfaceTrip());
                        if (next != null && next.y() >= floorLimit) {
                            failed.remove(next.cell());
                            path.add(next);
                        }
                    }
                    Olympus.LOG.info("event=timber_descent agent={} at={} opening={}", player.getScoreboardName(),
                            player.blockPosition().toShortString(), result);
                }
                return Outcome.RUNNING;
            }
            var here = new Cell(player.getBlockX(), player.getBlockZ());
            // A strip of powder can divide a whole ridge. Pay for one
            // step on a visible upper face, then survey the new floor.
            if (ridgeClaims != null && ridgeSteps < 16 && player.getY() - goal.y > 12
                    && player.onGround() && !player.blockPosition().equals(checkedSnow)) {
                checkedSnow = player.blockPosition().immutable();
                var step = PowderStep.ahead(player, goal, ridgeClaims);
                if (step != null) {
                    navigator.stop(player);
                    path.clear();
                    target = null;
                    search = null;
                    forgetAhead();
                    ridgeSteps++;
                    try {
                        var result = step.place().tick(player);
                        Olympus.LOG.info("event=powder_step agent={} at={} result={} detail={}",
                                player.getScoreboardName(), checkedSnow, result, step.place().detail());
                        if (result == Outcome.SUCCESS) {
                            var terrain = view(player);
                            var next = new Cell(step.at().getX(), step.at().getZ());
                            var surface = terrain.at(next);
                            if (surface.level(step.at().getY() + 1) && surface.reachableFrom(terrain.at(here), goal.y)) {
                                target = new Step(next, surface.y());
                                legTicks = 0;
                            }
                        }
                    }
                    finally { step.place().stop(player); }
                    return Outcome.RUNNING;
                }
            }
            if (!here.equals(recent.peekLast())) {
                recent.addLast(here);
                if (recent.size() > 64) recent.removeFirst();
                if (since.size() < 256) since.add(here);
                var loop = Waypoints.repeatedEdge(recent);
                if (loop != null && player.onGround()) {
                    navigator.stop(player);
                    failed.add(loop);
                    target = null;
                    search = null;
                    path.clear();
                    forgetAhead();
                }
            }
            if (target == null) {
                if (!recovery && travel && search == null && failed.isEmpty() && banks.isEmpty() && stale < 2) {
                    var delta = goal.subtract(player.position());
                    if (path.isEmpty() && timberLeg())
                        delta = ArcherDetour.bearing(player, Walk.this, goal, delta);
                    var lookahead = player.position().add(delta.horizontal().normalize().scale(1.6));
                    var front = new Cell((int) Math.floor(lookahead.x), (int) Math.floor(lookahead.z));
                    if (!recent.contains(front) && Waypoints.forward(path, new Step(here, player.getY()), delta.x, delta.z)
                            && navigator.openLane(player, delta, radius)) {
                        path.clear();
                        forgetAhead();
                        return Outcome.RUNNING;
                    }
                }
                if (path.isEmpty() && ahead != null) {
                    if (relay(player, here) && detour(here) && crossWater(player, false)) {
                        path.clear();
                        return Outcome.RUNNING;
                    }
                }
                // Remaining verified steps are walked without a stop. A new look needs a settled
                // body, and so does a step taken while another body is close enough to push.
                boolean flowing = player.onGround() && !path.isEmpty() && !crowded(player);
                if (!flowing) {
                    navigator.stop(player);
                    if (!player.onGround() || !restsIn(player, here)) {
                        search = null;
                        return Outcome.RUNNING;
                    }
                }
                var terrain = view(player);
                if (!flowing && Navigator.recoverEdge(player, terrain, here)) {
                    path.clear();
                    search = null;
                    return Outcome.RUNNING;
                }
                if (path.isEmpty()) {
                    if (search == null || !here.equals(start.cell()) || Math.abs(start.y() - player.getY()) > 0.01) {
                        var floor = terrain.at(here);
                        if (!floor.usable()) return fail("no visible safe footing");
                        start = new Step(here, floor.y());
                        search = kept != null && here.equals(keptFrom.cell()) && Math.abs(keptFrom.y() - floor.y()) <= 0.01
                                ? kept : legFrom(here, floor, terrain, recent);
                        kept = null;
                        keptFrom = null;
                    }
                    if (!plan(search, terrain)) return Outcome.RUNNING;
                    path = search.path();
                    search = null;
                    forgetAhead();
                    double distance = distance(player.position());
                    if (distance < bestDistance - LegRelay.GAIN) {
                        bestDistance = distance;
                        stale = 0;
                        since.clear();
                        since.add(here);
                    } else if (++stale > 16) return obstruction("no progress toward destination");
                    else if (hauling != null && stale == LegRelay.POCKET && crossWater(player, true)) {
                        path.clear();
                        return Outcome.RUNNING;
                    }
                    else if (stale >= LegRelay.POCKET && climbBank(player)) return Outcome.RUNNING;
                    else if (stale >= LegRelay.POCKET && knownPath(player)) return Outcome.RUNNING;
                    else if (stale >= LegRelay.POCKET && pocketable()) {
                        // Three looks without a gain: the walked patch is a pocket. Plan wider from it,
                        // and stop choosing ends inside it. Only cells this walker stood on mark it.
                        // Separate stalls keep separate pockets, so two far-apart traps never span the land between.
                        if (stale == LegRelay.POCKET) {
                            pockets.add(new HashSet<>());
                            if (pockets.size() > 4) pockets.removeFirst();
                        }
                        pockets.getLast().addAll(since);
                        if (stale == LegRelay.POCKET) {
                            Olympus.LOG.info("event=route_pocket agent={} at={} cells={}", player.getScoreboardName(),
                                    player.blockPosition().toShortString(), pockets.getLast().size());
                            if (recovery && homeward && ridgeClaims != null && player.getBlockY() >= 50) {
                                if (clearing == null) clearing = new CanopyStep(ridgeClaims);
                                if (clearing.leavePocket(player, goal.subtract(player.position()))) {
                                    path.clear();
                                    return Outcome.RUNNING;
                                }
                            }
                            skirtHillside(player, distance);
                            path.clear();
                            return Outcome.RUNNING;
                        }
                    }
                    // A broad crown may hide every route down. After a stalled search, try an
                    // adjacent natural leaf. Re-observe after each bounded cut.
                    if (!recovery && clearing != null && (goal.y + 1.25 < player.getY() || homeward && terrain.leaves(here))
                            && (path.isEmpty() || stale >= LegRelay.CROWN)
                            && path.stream().noneMatch(step -> step.y() < player.getY())
                            && clearing.begin(player, terrain, goal.subtract(player.position()))) {
                        path.clear();
                        return Outcome.RUNNING;
                    }
                    if (!recovery && path.isEmpty() && clearing != null && clearing.openSide(player, terrain, failed)) {
                        return Outcome.RUNNING;
                    }
                    if (homeward && clearing != null && stale > LegRelay.POCKET
                            && clearing.leavePocket(player, goal.subtract(player.position()))) {
                        path.clear();
                        return Outcome.RUNNING;
                    }
                    if (path.isEmpty() && !mineStairs && !mineApproach && !recovery
                            && floorLimit != Integer.MIN_VALUE) {
                        // Let moving bodies clear the rim. Re-observe an excluded edge once
                        // before treating it as blocked or committing to a descent.
                        if (rechecks++ < 2) {
                            failed.clear();
                            giveWay = 6 + Math.floorMod(player.getId(), 5);
                            return Outcome.RUNNING;
                        }
                        if (!usedShelf && banks.isEmpty() && failed.isEmpty()) {
                            var descent = ShelfDescent.find(player, goal);
                            if (descent != null) {
                                var seen = WaterCrossing.shelfView(player, descent.landing());
                                if (seen != WaterCrossing.ShelfView.FLOODED) {
                                    if (seen == WaterCrossing.ShelfView.POST) hiddenShelfFrom = player.position();
                                    shelf = descent;
                                    usedShelf = true;
                                    return Outcome.RUNNING;
                                }
                            }
                        }
                    }
                    if (path.isEmpty() && crossWater(player, true)) return Outcome.RUNNING;
                    // Stalled looks mean the land route is not getting closer: a crossing then needs no saving to win.
                    if (!path.isEmpty() && (stale >= LegRelay.POCKET || detour(here)) && crossWater(player, stale >= LegRelay.POCKET)) {
                        path.clear();
                        return Outcome.RUNNING;
                    }
                    if (path.isEmpty() && !mineStairs && !mineApproach && deadEnds.size() < 3
                            && !deadEnds.contains(here)) {
                        var previous = Waypoints.backtrack(recent,here,terrain::at,banks,deadEnds,floorLimit);
                        if (previous != null) {
                            deadEnds.add(here);
                            failed.clear();
                            path.add(previous);
                            Olympus.LOG.info("event=route_backtrack agent={} from={} exitsTried={}",
                                    player.getScoreboardName(),player.blockPosition().toShortString(),deadEnds.size());
                        }
                    }
                    if (path.isEmpty()) {
                        if (knownPath(player)) return Outcome.RUNNING;
                        Olympus.LOG.info("event=route_blocked agent={} from={} goal={} floor={} crown={} failed={}",
                                player.getScoreboardName(), player.blockPosition().toShortString(),
                                BlockPos.containing(goal).toShortString(), floorLimit, terrain.leaves(here), failed.size());
                        return obstruction("no visible route");
                    }
                }
                target = Waypoints.next(path, new Step(here, player.getY()));
                var floor = terrain.at(target.cell());
                if (!floor.usable() || Math.abs(floor.y() - target.y()) > 0.01) return retry(player);
                target = stretch(player, terrain, target);
                legTicks = 0;
            }
            var point = new Vec3(target.cell().x() + 0.5, target.y(), target.cell().z() + 0.5);
            lookAhead(player, point);
            // A queued step, or a following leg already planned that would be taken without a stop, lets the walker
            // run through this target.
            navigator.onward(!recovery && (!path.isEmpty() || relayReady(point)));
            var result = recovery ? navigator.recover(player, point, 0.28) : navigator.leg(player, point, travel);
            navigator.onward(false);
            if (result == Navigator.Result.ARRIVED) {
                if (path.isEmpty() && !target.equals(aheadFrom)) forgetAhead();
                target = null;
                retries = 0;
                failed.clear();
                if (chained || path.isEmpty()) return Outcome.RUNNING;
                // Steer for the next leg in this same tick so the keys are never released between legs.
                chained = true;
                try {
                    return tick(player);
                } finally {
                    chained = false;
                }
            }
            if (result == Navigator.Result.WALKING && ++legTicks <= 125) return Outcome.RUNNING;
            return retry(player);
        }

        private Waypoints legFrom(Cell from, Surface floor, NavigationTerrain terrain, Collection<Cell> walked) {
            boolean canopy = floorLimit != Integer.MIN_VALUE && goal.y + 1.25 < floor.y()
                    && (clearing != null || from.distance(goal.x, goal.z) < 12) && terrain.leaves(from);
            var boxes = pockets.stream().map(Waypoints.Pocket::of).toList();
            var leave = boxes.reversed().stream().filter(box -> box.contains(from)).findFirst().orElse(null);
            var route = new Waypoints(from, floor, goal.x, goal.y, goal.z, radius, walked, canopy, boxes, leave, bearingOnly);
            return homeward && hauling != null ? route.preferAscent() : route;
        }

        /**
         * Walking the last target of a leg, plan the next leg from that target with this tick's search budget,
         * so a settled stop is not needed to look again. Only terrain seen from the walking body is used, the
         * same exclusions apply, and nothing runs while the navigator's own search holds this tick's budget.
         */
        private void lookAhead(EntityPlayerMPFake player, Vec3 point) {
            if (!path.isEmpty() || recovery || mineStairs || mineApproach || !travel || navigator.searching()
                    || clearing != null && clearing.active()) return;
            if (ahead != null && !target.equals(aheadFrom)) forgetAhead();
            if (ahead != null && ahead.done()) return;
            if (ahead == null && (point.subtract(player.position()).horizontalDistance() > LOOK_AHEAD || !player.onGround())) return;
            var terrain = view(player);
            if (ahead == null) {
                var floor = terrain.at(target.cell());
                if (!floor.level(target.y())) return;
                // The rest of this leg counts as walked, as it will be by the time the next leg starts.
                var walked = new ArrayList<Cell>(recent);
                walked.addAll(Sweep.cells(player.getX(), player.getZ(), point.x - player.getX(), point.z - player.getZ(), 0));
                ahead = legFrom(target.cell(), floor, terrain, walked);
                aheadFrom = target;
            }
            plan(ahead, terrain);
        }

        /** The following leg is ready and arriving would not call for a settled look: no stop is needed there. */
        private boolean relayReady(Vec3 point) {
            return ahead != null && ahead.done() && target.equals(aheadFrom) && ahead.hasPath()
                    && LegRelay.judge(distance(point), bestDistance, stale, clearing != null) != LegRelay.Verdict.LOOK;
        }

        /**
         * Arrived at the end of a leg and with no open lane to the goal, walk straight into the leg planned on the
         * way when it is ready and the body stands on its first tread, keeping the same stall books as a settled
         * look. A look that would mark a pocket or clear a crown, and every crossing, shelf and backtrack rule,
         * still runs standing still.
         */
        private boolean relay(EntityPlayerMPFake player, Cell here) {
            var plan = ahead;
            var from = aheadFrom;
            forgetAhead();
            if (plan == null || !plan.done() || !plan.hasPath()) return false;
            double distance = distance(player.position());
            if (!player.onGround() || !here.equals(from.cell()) || Math.abs(from.y() - player.getY()) > 0.01) return false;
            var verdict = crowded(player) ? LegRelay.Verdict.LOOK : LegRelay.judge(distance, bestDistance, stale, clearing != null);
            switch (verdict) {
                case LOOK -> {
                    // Stop and keep every stall rule, but the settled look need not search this ground again.
                    kept = plan;
                    keptFrom = from;
                    return false;
                }
                case GAINED -> {
                    bestDistance = distance;
                    stale = 0;
                    since.clear();
                    since.add(here);
                }
                case CONTINUE -> stale++;
            }
            path = plan.path();
            relayed++;
            return true;
        }

        private NavigationTerrain view(EntityPlayerMPFake player) {
            // A level contour follows the rim in single steps. A downhill
            // detour can also survey visible, safe drops toward its lower goal.
            boolean descending = bearingOnly ? hauling != null : goal.y < player.getY() - 1;
            var terrain = new NavigationTerrain(player, !recovery && descending);
            if (!mineStairs && !navigator.onRoof()) terrain.onFoot();
            if (!mineApproach && !recovery && floorLimit != Integer.MIN_VALUE) terrain.surfaceTrip();
            if (navigator.onRoof()) terrain.roofTrip();
            if (navigator.onFields()) terrain.overFields();
            return terrain;
        }

        /** Advance a leg search with this tick's budget. Excluded cells read as unknown. */
        private boolean plan(Waypoints route, NavigationTerrain terrain) {
            var tuning = Olympus.performance();
            int budget = tuning == null ? Waypoints.PER_TICK : tuning.active().expansions();
            long begin = System.nanoTime();
            boolean ready = route.advance(cell -> {
                if (failed.contains(cell) || banks.contains(cell) || deadEnds.contains(cell)) return Surface.UNKNOWN;
                var seen = terrain.at(cell);
                return seen.y() < floorLimit ? Surface.UNKNOWN : seen;
            }, budget);
            if (tuning != null) tuning.recordRoute(System.nanoTime() - begin);
            return ready;
        }

        /** The planned leg walks at least twice as far as it gains toward the goal: a way around something. */
        private boolean detour(Cell here) {
            double length = 0, x = here.x() + 0.5, z = here.z() + 0.5;
            for (var step : path) {
                length += Math.hypot(step.cell().x() + 0.5 - x, step.cell().z() + 0.5 - z);
                x = step.cell().x() + 0.5;
                z = step.cell().z() + 0.5;
            }
            double gain = here.distance(goal.x, goal.z) - Math.hypot(goal.x - x, goal.z - z);
            return length > 6 && gain < length * 0.5;
        }

        /** Turn to a path the crew has walked. Twice at most: the second starts from wherever the first one ended. */
        private boolean knownPath(EntityPlayerMPFake player) {
            if (bearingOnly || trails >= 2 || recovery || mineStairs || mineApproach || clearing != null && clearing.active()) return false;
            if (hauling != null && !HoleWatch.detours(player).tryTrail(player.blockPosition(), goal,
                    player.level().getServer().getTickCount())) return false;
            var known = TrailWalk.toward(player, goal, radius);
            if (known == null) return false;
            detourFrom = player.blockPosition().immutable();
            trails++;
            trail = known;
            navigator.stop(player);
            path.clear();
            search = null;
            target = null;
            forgetAhead();
            return true;
        }

        private boolean pocketable() {
            return (!recovery || surfaceReturn) && !mineStairs && !mineApproach
                    && (clearing == null || homeward || bearingOnly) && banks.isEmpty();
        }

        /** Replace a near target with a later tread on the same level when the body can walk straight
         * to it over observed, level ground. Fewer targets mean fewer turns and longer runs. */
        private Step stretch(EntityPlayerMPFake player, NavigationTerrain terrain, Step first) {
            if (recovery || mineStairs || mineApproach || Math.abs(first.y() - player.getY()) > 1.0 / 16 + 1e-5) return first;
            var best = first;
            while (!path.isEmpty()) {
                var next = path.peekFirst();
                if (Math.abs(next.y() - first.y()) > 0.01 || next.cell().distance(player.getX(), player.getZ()) > 9
                        || !Navigator.straightRun(player, terrain, next, 0.1)) break;
                best = path.removeFirst();
            }
            return best;
        }

        private Outcome retry(EntityPlayerMPFake player) {
            navigator.stop(player);
            path.clear();
            forgetAhead();
            failed.add(target.cell());
            target = null;
            return ++retries <= 3 ? Outcome.RUNNING : obstruction("waypoint obstructed");
        }
    }

    /** After yielding, keep only the active site route that can replan from the new footing. */
    static Skill resumedApproach(Skill active, Skill approach) {
        if (active != approach) return null;
        return active instanceof Walk || active instanceof LoadedReturn haul && haul.canResumeAway() ? active : null;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (flight != null && player.isFallFlying()) return false;
        if (bankClimb != null && !bankClimb.yieldForRetreat(player)) return false;
        if (timberLeg()) ArcherDetour.yielded(player, goal);
        stop(player);
        // An escape can move the body to another side of the bank. Plan from its new
        // footing without spending a local replan on a goal beyond Navigator's range.
        checkpoint = null;
        stalls = still = 0;
        if (hauling != null || bearingOnly) journey = new Journey();
        return true;
    }

    /** On a return between two high points the shortest way can end at
     * a sheer drop. Try the rim after three failed looks. A long haul may
     * meet a separate cut near home after getting past the first ridge.
     * This is a search bearing only.
     * Each step still needs a visible floor, headroom and a safe descent. */
    private void skirtHillside(EntityPlayerMPFake player, double distance) {
        var turn = Waypoints.hillside(distance, skirtDistance, homeward && !recovery, loadedReturn);
        if (turn == null || !surfaceReturn || mineApproach
                || Math.abs(goal.y - player.getY()) > 8 || !player.onGround()
                || player.level() != player.level().getServer().overworld()) return;
        var sky = Sight.throughLeaves(player, player.getEyePosition().add(0, 8, 0));
        if (sky == null || sky.getType() != net.minecraft.world.phys.HitResult.Type.MISS) return;
        var dir = goal.subtract(player.position()).horizontal().normalize();
        skirtSide = hauling == null ? 1 : HoleWatch.detours(player).skirtSide(player.blockPosition(), goal,
                player.level().getServer().getTickCount());
        if (skirtSide == 0) return;
        // Keep a full lateral search near home. Shortening the detour can
        // put the next destination on the bottom of the very same gully.
        int lateral = turn.side() * skirtSide;
        var bearing = dir.scale(turn.forward()).add(-dir.z * lateral, turn.rise(), dir.x * lateral);
        var via = BlockPos.containing(player.position().add(bearing));
        navigator.stop(player);
        skirtDistance = distance;
        detourFrom = player.blockPosition().immutable();
        skirtTicks = 0;
        skirt = recovery ? Walk.toSafety(player, via, 4) : new Walk(via, 4).surfaceTrip(player.blockPosition());
        if (hauling != null && turn.rise() == 0) {
            // Compass mode would discard the descent on a valley crossing.
            skirt.followBearing();
            skirt.conserveFood();
        }
        if (turn.rise() == 0) {
            // Follow the contour in single steps. A lower vertical goal
            // would allow dropping off a ledge into the cut.
            skirt.floorLimit = via.getY() - 7;
            skirt.navigator.minimumY(skirt.floorLimit);
        } else if (!recovery) {
            skirt.floorLimit = via.getY() - 6;
            skirt.navigator.minimumY(skirt.floorLimit);
        }
        skirt.timeout += 400;
        timeout += 600;
        Olympus.LOG.info("event=route_skirt agent={} via={}", player.getScoreboardName(), via);
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (bankClimb != null) bankClimb.stop(player);
        bankClimb = null;
        if (skirt != null) skirt.stop(player);
        skirt = null;
        if (flight != null) flight.stop(player);
        flight = null;
        if (swim != null) swim.stop(player);
        swim = null;
        shore = null;
        if (shelf != null) shelf.stop(player);
        shelf = null;
        if (trail != null) trail.stop(player);
        trail = null;
        if (clearing != null && clearing.active()) clearing.stop(player);
        navigator.stop(player);
        journey = null;
    }
    @Override public String detail() {
        if (bankClimb != null) return bankClimb.detail();
        if (skirt != null) return "walking around the hillside " + skirt.detail();
        if (flight != null) return flight.detail();
        if (swim != null) return swim.detail();
        if (trail != null) return trail.detail();
        return shelf == null ? detail : shelf.detail();
    }
}
