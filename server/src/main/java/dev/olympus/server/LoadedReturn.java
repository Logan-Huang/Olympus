package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

/** A full miner has exhausted the recorded stairs. Check for a lateral exit before
 * considering any new stair, and only after two real walks stall in the same chamber. */
final class LoadedReturn extends JobSteps {
    record Evidence(int cobblestone, int deepslate, int ore, boolean full, boolean pick) {
        static final int MIN_RISE = 10;
        static final int HAUL_RADIUS = 192;
        private static final int MAX_TREADS = 160;

        // Town is a horizontal landmark. Depth is paid for separately, one
        // observed tread at a time. Keep the old radius for surface walks.
        static boolean inStairRange(int rise, double horizontalSquared, int radius) {
            return rise >= MIN_RISE && rise <= MAX_TREADS && horizontalSquared <= radius * radius;
        }

        // A long stair can surface on the far side of a ridge. Losing the
        // trail on restart must not strand a full pack beyond the normal
        // regroup radius. Only extend travel to a known settlement.
        static boolean inHaulRange(int rise, double horizontalSquared) {
            return rise >= -MAX_TREADS && rise <= MAX_TREADS && horizontalSquared <= HAUL_RADIUS * HAUL_RADIUS;
        }

        // Losing a long branch can leave a loaded miner outside the ordinary
        // haul range. Clear the local stairs before planning a surface walk.
        static boolean needsLocalExit(int rise, double horizontalSquared, boolean underground) {
            return underground && rise >= MIN_RISE && !inHaulRange(rise, horizontalSquared);
        }

        static boolean below(int feet, int home) {
            return home - feet > 2;
        }

        /** A miner who got the diamond or exhausted their rations must still
         * head up after the remembered route ends inside a cave. A restart
         * can leave a genuine load without an active trail or a full bag. */
        static boolean endShift(int rise, int hunger, int gems, int rock) {
            return rise >= MIN_RISE && (gems > 0 || hunger <= 6 && rock >= 64);
        }

        static boolean followStairs(int feet, int home, int steps, int lastRoof) {
            // A climb can pass the house's elevation while still underground.
            // Daylight also appears up to three steps before the top landing.
            return below(feet, home) || steps > 0 && (feet < home || feet < lastRoof + 4);
        }

        static boolean stepBudget(int steps, int start, int highest, int lastRoof) {
            // A deep shaft can exceed a whole stack of treads. Extend the search
            // only while gaining height under a witnessed roof or cresting it.
            return steps < 64 || steps < MAX_TREADS && highest - start >= (steps + 1) / 2 && highest < lastRoof + 4;
        }

        boolean stranded(int failedWalks, double movedSquared) {
            // A side chest can hold most of either rock. Two stacks of
            // remaining mine spoil still establish a load on the way up.
            return full && atRim(failedWalks, movedSquared);
        }

        boolean atRim(int failedWalks, double movedSquared) {
            return failedWalks == 2 && movedSquared <= 8 * 8 && pick && ore > 0
                    && cobblestone + deepslate >= 128;
        }
    }

    /** One miner's optional rallies. A second walk from the same landing has
     * already failed. Give the route watchdog a turn before asking again. */
    static final class SiteRetry {
        private static final int REST = 600;
        private BlockPos landing, yard;
        private int failedAt;

        LoadedReturn plan(Tasks tasks, EntityPlayerMPFake p, BlockPos destination) {
            var route = forSite(tasks, p, destination, 8);
            if (route == null || waiting(p.blockPosition(), destination, p.level().getServer().getTickCount(),
                    p.getInventory().getFreeSlot() < 0, p.getHealth(), p.getFoodData().getFoodLevel())) return null;
            route.retry = this;
            return route;
        }

        private static boolean sameLanding(BlockPos first, BlockPos here) {
            return first.getY() == here.getY() && first.distSqr(here) <= 2;
        }

        void blocked(BlockPos first, BlockPos here, BlockPos home, int now) {
            if (!sameLanding(first, here)) return;
            landing = here.immutable();
            yard = home.immutable();
            failedAt = now;
        }

        boolean waiting(BlockPos here, BlockPos home, int now, boolean full, float health, int food) {
            // A full bag may qualify for the mine exit. Never postpone a rescue.
            return landing != null && !full && health > 12 && !MealPolicy.low(food, health)
                    && now >= failedAt && now - failedAt < REST && yard.equals(home)
                    && sameLanding(landing, here);
        }
    }

    private SiteRetry retry;
    private final Tasks tasks;
    private final BlockPos home;
    private final boolean stairsOnly;
    private final double radius;
    private final Set<BlockPos> visited = new HashSet<>();
    // Keep junctions on the current level until an actual step up succeeds.
    private final java.util.ArrayDeque<BlockPos> junctions = new java.util.ArrayDeque<>();
    private BlockPos blocked, detour, previous;
    /** Where it stood before, and where from it came up to the highest landing so far. */
    private BlockPos last, below;
    private final Set<Integer> searchedLevels = new HashSet<>();
    private java.util.ArrayDeque<BlockPos> reported;
    private BlockPos reportedFrom, reportedTo;
    private int failedWalks, steps, levelMoves, waits;
    private int lastRoof = Integer.MIN_VALUE;
    private int highest = Integer.MIN_VALUE;
    private int startY;
    private boolean checked, climbing, approaching, surface;
    private int repairs, recentered;
    private boolean passage, cuts;
    private boolean exitOnly;
    private boolean ravineBank;
    private boolean siteHaul;
    private boolean checkedShore;

    LoadedReturn ravineBank() {
        ravineBank = true;
        return this;
    }

    LoadedReturn(Tasks tasks, BlockPos home) {
        this(tasks, home, false, 8);
    }

    /** A reserved site is a real destination before the first house and
     * its storage exist. Carry the pack there, keeping both failed-walk
     * checks and all the usual mining evidence before any excavation. */
    static LoadedReturn forSite(Tasks tasks, EntityPlayerMPFake p, BlockPos destination, double radius) {
        if (destination == null || p.level() != p.level().getServer().overworld()
                || !p.onGround() || !Farm.ready(p) || !Prospect.packHeavy(p) || Prospect.stone(p) < 64)
            return null;
        var here = p.blockPosition();
        if (!Evidence.inHaulRange(destination.getY() - here.getY(), here.atY(destination.getY()).distSqr(destination))
                || Walk.arrived(p.position(), Vec3.atBottomCenterOf(destination), radius))
            return null;
        var route = new LoadedReturn(tasks, destination, false, radius);
        route.siteHaul = true;
        return route;
    }

    /** Do not immediately walk back down the branch just retraced.
     * A stalled climb can still recheck that branch after a fresh survey. */
    LoadedReturn fromTunnel(BlockPos prior) {
        if (prior != null) visited.add(prior);
        return this;
    }

    /** A miner in front of a queue should clear the stairs even with a working pick. */
    static boolean hasClimberBelow(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        return !p.level().getEntities(p, p.getBoundingBox().inflate(2.5, 2, 2.5), other ->
                other instanceof EntityPlayerMPFake && other.isAlive() && !other.isInvisibleTo(p)
                        && other.getBlockY() < here.getY() && other.getBlockY() >= here.getY() - 2
                        && p.hasLineOfSight(other)).isEmpty();
    }

    /** A stranded worker can follow visible stairs without breaking blocks. */
    static LoadedReturn stairs(Tasks tasks, BlockPos home) {
        return stairs(tasks, home, 8);
    }

    static LoadedReturn stairs(Tasks tasks, BlockPos home, double radius) {
        return new LoadedReturn(tasks, home, true, radius);
    }

    static LoadedReturn passage(Tasks tasks, BlockPos home, boolean exitOnly) {
        return passage(tasks, home, exitOnly, 8);
    }

    static LoadedReturn passage(Tasks tasks, BlockPos home, boolean exitOnly, double radius) {
        var route = stairs(tasks, home, radius);
        route.passage = true;
        route.exitOnly = exitOnly;
        return route;
    }

    private LoadedReturn(Tasks tasks, BlockPos home, boolean stairsOnly, double radius) {
        this.tasks = tasks;
        this.home = home.immutable();
        this.stairsOnly = stairsOnly;
        this.radius = radius;
    }

    /** Whoever comes to the end of the stairs may cut on from there. */
    LoadedReturn orUp() {
        cuts = true;
        return this;
    }

    /**
     * These stairs lead no further. One of the crew was sent to look for the way five times in a row from such a spot, and two others stood behind them. So
     * whoever has come to the end cuts on upwards from it, once in a job, and with that it is a way out for everybody. Often it is only a few blocks under
     * the grass and hardly lower than the house.
     */
    private Skill ended(EntityPlayerMPFake p, BlockPos here, boolean roof, String why) {
        if (cuts && !climbing && roof && (exitOnly || home.getY() > here.getY())) {
            var up = CaveAscent.rescue(p, tasks, MinerWay.toward(here, home), true);
            if (up != null) {
                Olympus.LOG.info("event=stairs_end agent={} at={} why=\"{}\"", p.getScoreboardName(), here.toShortString(), why);
                climbing = true;
                return up;
            }
        }
        return fail(why);
    }

    @Override String name() { return stairsOnly ? "following the stairs home" : "hauling mining supplies home"; }

    /** It knows the stair and has its own ways up. Whoever queues on a narrow one stands in no hole. */
    @Override public boolean leavesHoles() { return true; }

    // Tasks asks after a successful yield. A surface walk can plan from the dry
    // landing. A mine tread, repair or underground approach still needs its checkpoint.
    @Override public boolean canResumeAway() { return surface; }

    @Override boolean reposition(EntityPlayerMPFake p, Walk walk) {
        surface = false;
        if (reportedTo != null) {
            if (walk.obstructed()) tasks.stairs.blocked(reportedFrom, reportedTo);
            reported.clear();
            reportedTo = null;
        }
        if (!walk.obstructed() || climbing || !p.onGround() || !Farm.ready(p)) return false;
        if (!approaching) {
            checked = true; // A side path closed. Recheck the actual route.
            return true;
        }
        if (blocked == null) blocked = p.blockPosition().immutable();
        checked = false;
        visited.clear();
        junctions.clear();
        return ++failedWalks <= 2;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        surface = false;
        // A paid haul stops after eight treads even on a much deeper
        // branch. Search the new landing before attempting another lift.
        if (siteHaul && child instanceof CaveAscent && p.getBlockY() > highest
                && p.getBlockY() - startY < Evidence.MAX_TREADS) {
            climbing = checked = false;
            failedWalks = levelMoves = 0;
            blocked = null;
            visited.clear();
            junctions.clear();
        }
        if (child instanceof Walk) reportedTo = null;
        if (child instanceof LedgeExit) {
            checked = false;
            junctions.clear();
            levelMoves = 0;
            steps += 2;
        }
        if (child instanceof NaturalExit exit) {
            detour = exit.destination();
            checked = detour == null;
        }
        if (child instanceof Walk && !approaching) waits = 0;
        if (child instanceof Walk && approaching) failedWalks = -1;
    }

    private Walk nextTread(BlockPos here, BlockPos step) {
        detour = null;
        previous = here;
        if (step.getY() > here.getY()) junctions.clear();
        else if (here.distManhattan(step) == 1 && lastRoof == here.getY()) junctions.addLast(here.immutable());
        levelMoves = step.getY() > here.getY() ? 0 : levelMoves + 1;
        steps++;
        return new Walk(step, 0.28, true);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (failedWalks < 0) return null;
        approaching = false;
        var here = p.blockPosition();
        if (highest == Integer.MIN_VALUE) startY = here.getY();
        else if (here.getY() > highest) below = last;
        highest = Math.max(highest, here.getY());
        last = here.immutable();
        if (detour != null) return nextTread(here, detour);
        // The surface walker cannot use a three-high mining staircase. Follow
        // each witnessed tread, including corners leading temporarily away from
        // home, before handing control back to long-distance navigation.
        boolean covered = !climbing && CaveAscent.underBank(p);
        // Local exit searches can follow a witnessed corridor under a
        // protected roof. This evidence is for walking, never repairs.
        boolean roof = covered || !climbing && passage && exitOnly && here.getY() < 0 && CaveAscent.passageWalls(p);
        if (roof) lastRoof = here.getY();
        boolean uphill = (passage || !stairsOnly) && roof || Evidence.followStairs(here.getY(), home.getY(), steps, lastRoof);
        boolean shortMine = roof && home.getY() - startY < Evidence.MIN_RISE;
        // With no known exit a long deep branch may initially lead away
        // from the meeting point. Keep checking bends and backtracking
        // while still under a visible roof, bounded like a long stair.
        boolean explore = shortMine && levelMoves < 48 && steps < 108
                || exitOnly && roof && startY < 0 && levelMoves < 80 && steps < Evidence.MAX_TREADS;
        // A higher home is not evidence of a mine stair on an open frozen
        // lake. Only the surface walker can cross ice without building on it.
        boolean onIce = !roof && p.onGround() && NavigationTerrain.solidIce(p.level().getBlockState(here.below()));
        if (onIce && !checkedShore && !exitOnly && home.getY() - here.getY() >= 5
                && here.distSqr(home) > radius * radius) {
            checkedShore = true;
            var via = alongShore(p, here);
            if (via != null) return new Walk(via, 1.5).surfaceTrip(here);
        }
        if (!onIce && !checked && !climbing && failedWalks < 2 && (explore || Evidence.stepBudget(steps, startY, highest, lastRoof))
                && (uphill || failedWalks == 1 && visited.isEmpty())) {
            if (!p.onGround() || !Farm.ready(p)) return fail("lost the haul route");
            var terrain = new NavigationTerrain(p, false, true);
            var floor = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
            // Leave the leading climber space. A parallel stair with its own
            // visible landing can be used immediately, even by the rear worker.
            if (roof && waits < 12 && !p.level().getEntities(p, p.getBoundingBox().inflate(1.1), e ->
                    e instanceof EntityPlayerMPFake && e.isAlive() && !e.isInvisibleTo(p)
                            && (e.getBlockY() > here.getY() || e.getBlockY() == here.getY()
                            && e.blockPosition().distSqr(home) < here.distSqr(home)) && p.hasLineOfSight(e)).isEmpty()
                    && !clearAscent(p, terrain, floor)) {
                waits++;
                return new Clearance();
            }
            if (!floor.level(p.getY())) {
                // A nudge from the queue can leave the centre over a lower
                // step while our heels still stand on the higher tread.
                if (floor != NavigationRoute.Surface.DANGER && recentered++ < 3) {
                    for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        var tread = here.relative(dir);
                        if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(tread))
                                && terrain.at(new NavigationRoute.Cell(tread.getX(), tread.getZ())).level(p.getY())
                                && Protection.permits(p, tread) && Protection.permits(p, tread.below()))
                            return new Walk(tread, 0.28, true);
                    }
                }
                return fail("lost the haul route at " + here.toShortString());
            }
            visited.add(here.immutable());
            if (roof && here.getY() < 48 && home.getY() >= here.getY() + Evidence.MIN_RISE && (passage || !stairsOnly)) {
                if ((reported == null || reported.isEmpty()) && searchedLevels.add(here.getY()))
                    reported = tasks.stairs.climb(here, visited);
                if (reported != null && !reported.isEmpty()) {
                    var next = reported.removeFirst();
                    // Only walk to a cardinal neighbour visible and safe now.
                    // Never dig or bridge on the strength of a reported route.
                    if (MineRoutes.adjacent(here, next) && !visited.contains(next)
                            && Protection.permits(p, next) && Protection.permits(p, next.below())) {
                        var landing = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
                        if (landing.level(next.getY()) && landing.reachableFrom(floor, next.getY())) {
                            if (steps == 0) Olympus.LOG.info("event=shared_exit agent={} at={} steps={}",
                                    p.getScoreboardName(), here.toShortString(), reported.size() + 1);
                            reportedFrom = here;
                            reportedTo = next;
                            return nextTread(here, next);
                        }
                        tasks.stairs.blocked(here, next);
                    }
                    reported.clear();
                }
            }
            return new NaturalExit(here, visited, floor, uphill ? home : null,
                    explore || (roof || ravineBank) && levelMoves < 3);
        }
        if (checked && uphill && !climbing && here.getY() == highest && (lastRoof >= startY || ravineBank) && p.onGround()) {
            if (repairs < 4 && (covered || !roof)) {
                // At an open bank the route can require more than one lift.
                // Under a roof, pay only for the missing tread we can see.
                Skill step = roof || ravineBank ? LedgeExit.repair(p, tasks) : null;
                if (step == null && !roof) step = LedgeExit.plan(p, tasks);
                if (step != null) {
                    repairs++;
                    return step;
                }
            }
            // A corridor facing town can be a dead end. Walk back one real
            // footfall and inspect the other branches before another long path.
            if (roof && !junctions.isEmpty() && (steps < 64 || explore) && failedWalks < 2) {
                var parent = junctions.removeLast();
                if (parent.distManhattan(here) == 1 && parent.getY() == here.getY()) {
                    checked = false;
                    steps++;
                    return new Walk(parent, 0.28, true);
                }
                junctions.clear();
            }
            // A long surface walk can immediately undo the last climb. Stop
            // at this landing when a second local search finds no higher exit.
            if (stairsOnly && roof && failedWalks > 0 && steps > 0) return ended(p, here, roof, "no visible way out at " + here.toShortString());
        }
        if (failedWalks == 2 && !climbing) {
            if (stairsOnly) return ended(p, here, roof, "no visible way out");
            var inv = p.getInventory();
            var stock = new Evidence(inv.countItem(Items.COBBLESTONE), inv.countItem(Items.COBBLED_DEEPSLATE),
                    inv.countItem(Items.DIAMOND) + inv.countItem(Items.RAW_IRON) + inv.countItem(Items.RAW_COPPER),
                    inv.getFreeSlot() < 0, Excavate.pick(p, Blocks.STONE.defaultBlockState()) >= 0);
            double drift = blocked.distSqr(here);
            boolean stranded = stock.stranded(failedWalks, drift)
                    || roof && here.getY() <= 50 && home.getY() - here.getY() >= 32
                        && stock.atRim(failedWalks, drift) && Prospect.packHeavy(p)
                    || drift <= 8 * 8 && stock.pick()
                    && stock.ore() > 0 && tasks.mineStore.leavingCache(p);
            // Use the checked escape before starvation or a broken last
            // pick leaves a wounded miner stranded with a full load.
            boolean critical = p.getHealth() <= 12 || p.getFoodData().getFoodLevel() <= 6;
            // Up on a ledge that leads nowhere, with nothing beside it to build along. The bank is where it came up.
            // A haul to a site has its own way up from here, see siteBank.
            boolean liftable = drift <= 8 * 8 && stock.cobblestone() + stock.deepslate() >= 128
                    && (critical && roof && Prospect.packHeavy(p) || stock.atRim(failedWalks, drift));
            if (liftable && !siteHaul && below != null && here.getY() == highest && below.distSqr(here) <= 3
                    && below.getY() > 50 && home.getY() - below.getY() >= Evidence.MIN_RISE) {
                var foot = below;
                below = null;
                Olympus.LOG.info("event=haul_ledge agent={} from={} to={}", p.getScoreboardName(), here.toShortString(), foot.toShortString());
                return new Walk(foot, 0.28, true);
            }
            // Both routes have just led us back down from a real higher
            // landing. Use the visible bank to raise our footing instead
            // of asking the same jump to fix the return route again.
            if (liftable && highest > here.getY() && here.getY() > 50 && home.getY() - here.getY() >= Evidence.MIN_RISE) {
                var lift = CaveAscent.slipped(p, tasks, steps, home);
                if (lift != null) {
                    Olympus.LOG.info("event=haul_lift agent={} from={} highest={}", p.getScoreboardName(),
                            here.toShortString(), highest);
                    climbing = true;
                    return lift;
                }
            }
            // A loaded miner heads up with two slots still reserved for
            // the last pickups. Waiting for those slots to fill can strand
            // a wounded worker on a ledge with nothing left to collect.
            if (critical && roof && Prospect.packHeavy(p) && stock.cobblestone() + stock.deepslate() >= 128
                    && drift <= 8 * 8 && (home.getY() - here.getY() >= Evidence.MIN_RISE
                        || siteHaul && CaveAscent.minePassage(p))) {
                var exit = CaveAscent.rescue(p, tasks, steps, true);
                if (exit != null) {
                    Olympus.LOG.info("event=haul_rescue agent={} from={}", p.getScoreboardName(), here.toShortString());
                    climbing = true;
                    return exit;
                }
            }
            if (stock.atRim(failedWalks, drift)) {
                var rim = CaveAscent.rim(p, tasks, home);
                if (rim != null) {
                    Olympus.LOG.info("event=haul_rim agent={} from={}", p.getScoreboardName(), here.toShortString());
                    climbing = true;
                    return rim;
                }
                if (!stranded && !siteHaul) return fail("no safe haul landing · " + CaveAscent.landingView(p));
            }
            var escape = stranded ? CaveAscent.haul(p, tasks, home) : null;
            if (escape == null && siteHaul && Prospect.packHeavy(p) && stock.atRim(failedWalks, drift)) {
                escape = CaveAscent.siteBank(p, tasks, home);
                if (escape == null && !stranded) {
                    if (retry != null) retry.blocked(blocked, here, home, p.level().getServer().getTickCount());
                    return fail("no safe site haul landing at " + here.toShortString());
                }
            }
            if (escape == null && !stranded) return fail("no established mining haul");
            if (escape == null) return fail("no witnessed mine exit · " + CaveAscent.landingView(p));
            climbing = true;
            return escape;
        }
        if (!roof && !uphill && previous != null && previous.getY() < here.getY()
                && previous.distSqr(home) < here.distSqr(home) && lastRoof >= startY) {
            // The direct bearing can point straight down the flight we just
            // climbed. Step onto the visible bank before taking that bearing.
            var side = bank(p, here, previous);
            previous = null;
            if (side != null) return new Walk(side, 0.28, true);
        }
        // A return without a house must never "arrive" at its own starting
        // cell while still underground. Let another escape action try.
        if (exitOnly && roof && checked && here.distSqr(home) <= radius * radius)
            return ended(p, here, roof, "no visible way out at " + here.toShortString());
        // Before founding a settlement we have no surface meeting point yet.
        if (exitOnly && !roof && lastRoof >= startY && here.getY() >= lastRoof + 2) return null;
        // Keep a hard-won mine landing after exhausting its level and uphill approaches.
        boolean keep = roof && uphill && checked && (!stairsOnly || passage && exitOnly) && here.getY() == highest
                && (siteHaul || highest <= 50 && home.getY() - highest >= Evidence.MIN_RISE)
                && CaveAscent.minePassage(p);
        return approach(here, roof, uphill, keep, tasks.claims());
    }

    Walk approach(BlockPos here, boolean roof, boolean uphill, boolean keep, Claims claims) {
        approaching = true;
        surface = false;
        var route = new Walk(home, radius).homeward();
        if (ravineBank && !roof && uphill) return route.surfaceTrip(here).mineApproach(highest);
        if (roof && uphill) return route.mineApproach(highest, keep);
        // A stair survey has no permission to cut a new bank on the surface.
        if (roof || exitOnly) return route.surfaceTrip(here);
        if (stairsOnly) return route.surfaceHome(here);
        surface = true;
        return route.loadedReturn(here, claims);
    }

    // A high bank blocks the home bearing at eye level. Look along its face
    // for a visible stretch of ice to approach from another angle. This is
    // a waypoint only. The surface walker still validates every footfall.
    private BlockPos alongShore(EntityPlayerMPFake p, BlockPos here) {
        var direction = Vec3.atBottomCenterOf(home).subtract(p.position()).horizontal().normalize();
        var obstruction = Sight.ray(p, p.getEyePosition().add(direction.scale(6)));
        if (obstruction == null || obstruction.getType() != HitResult.Type.BLOCK || obstruction.isInside()
                || !obstruction.getDirection().getAxis().isHorizontal()) return null;
        var side = obstruction.getDirection().getClockWise();
        for (int distance : new int[]{18, 12}) {
            for (Direction heading : new Direction[]{side, side.getOpposite()}) {
                var floor = here.relative(heading, distance).below();
                var top = Vec3.atBottomCenterOf(floor).add(0, .99, 0);
                if (Sight.hits(Sight.ray(p, top), floor) && Protection.canWalk(p, floor.above())
                        && NavigationTerrain.solidIce(p.level().getBlockState(floor))) return floor.above();
            }
        }
        return null;
    }

    private static boolean clearAscent(EntityPlayerMPFake p, NavigationTerrain terrain, NavigationRoute.Surface floor) {
        if (!floor.level(p.getY()) || !floor.jumpClear()) return false;
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var next = p.blockPosition().relative(side).above();
            if (Protection.permits(p, next) && Protection.permits(p, next.below())
                    && terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ())).level(next.getY()))
                return true;
        }
        return false;
    }

    private BlockPos bank(EntityPlayerMPFake p, BlockPos here, BlockPos last) {
        int dx = Integer.signum(here.getZ() - last.getZ()), dz = Integer.signum(last.getX() - here.getX());
        if (Math.abs(dx) + Math.abs(dz) != 1) return null;
        var view = new NavigationTerrain(p, false);
        BlockPos best = null;
        for (int sign : new int[]{1, -1}) {
            for (int i = 1; i <= 2; i++) {
                var side = here.offset(sign * dx * i, 0, sign * dz * i);
                if (!Protection.permits(p, side) || !Protection.permits(p, side.below()) || visited.contains(side)
                        || !view.at(new NavigationRoute.Cell(side.getX(), side.getZ())).level(p.getY())) break;
                if (best == null || here.distSqr(side) > here.distSqr(best)
                        || here.distSqr(side) == here.distSqr(best) && side.distSqr(home) < best.distSqr(home))
                    best = side;
            }
        }
        return best;
    }

    private static final class Clearance implements Skill {
        int ticks;
        @Override public Outcome tick(EntityPlayerMPFake player) { return ++ticks < 12 ? Outcome.RUNNING : Outcome.SUCCESS; }
        @Override public String detail() { return "waiting for a teammate to clear the stairs"; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return true; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
