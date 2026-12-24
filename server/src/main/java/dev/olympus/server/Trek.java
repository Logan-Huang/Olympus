package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;

/**
 * A long walk over open country. {@link LandRoute} plans it from what the walker has seen, {@link Navigator} walks it
 * one checked step at a time, and {@link Swim} takes the rivers. The next stretch is planned while walking the last.
 * A place someone has stood is approached exactly, with an ordinary {@link Walk} at the end. A bare column is only
 * approached roughly, at whatever height it has.
 */
final class Trek implements Skill {
    private static final double FINAL = 9;
    /** Steps left when planning the next stretch begins, and when a plan that could not see far enough is retried. */
    private static final int AHEAD = 9, AGAIN = 3;
    private static final int REFUSALS = 24, STEP_TICKS = 100;
    /** This long without getting five blocks away is not travelling: a ledge walked up and down, or a view that never opens. */
    private static final int LINGER = 400, PENNED = 800;

    private final BlockPos goal;
    private final double radius;
    private final boolean exact;
    private final TrekPlan.Spot column;
    private final LandRoute route;
    private final Navigator navigator = new Navigator().country();
    private final Deque<LandRoute.Leg> path = new ArrayDeque<>();
    private BooleanSupplier enough = () -> false;
    private Walk walk;
    private Swim swim;
    private Claims claims;
    /** Getting out of a crown, or up out of a hole. */
    private Skill descent;
    private int digs;
    private NightHole hole;
    private BlockPos roofless;
    private Cell bank;
    private Step target;
    private boolean planning, planned, retried, cautious;
    private int ticks, limit, refused, finals, stepTicks, idle, still, run, trees, ledges, lingering, penned;
    private Vec3 pen;
    private double longest, walked;
    private Vec3 last, camp;
    private String detail = "";

    private Trek(BlockPos goal, double radius, boolean exact) {
        this.goal = goal.immutable();
        this.radius = radius;
        this.exact = exact;
        column = new TrekPlan.Spot(goal.getX() + 0.5, goal.getZ() + 0.5);
        route = new LandRoute(column.x(), column.z(), Math.max(0.3, radius - 0.5));
    }

    static Trek to(BlockPos stance, double radius) { return new Trek(stance, radius, true); }
    static Trek toward(BlockPos column, double radius) { return new Trek(column, radius, false); }

    /** Stop early, as if arrived, once this holds. A search ends where it finds something. */
    Trek until(BooleanSupplier found) {
        enough = found;
        return this;
    }

    /** Across wild country: cuts its way out of a tree or a hole it is stuck in, and digs in when night falls. */
    Trek wild(Claims claims) {
        this.claims = claims;
        return this;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        double distance = column.distance(p.getX(), p.getZ());
        if (limit == 0) {
            limit = 1200 + (int) (distance * 30);
            // Going around a lake is fine. Going around a sea is not.
            longest = 120 + distance * 4;
            last = p.position();
        }
        double moved = p.position().subtract(last).horizontalDistance();
        if (moved > 1) {
            walked += moved;
            last = p.position();
        }
        detail = Math.round(distance) + " blocks to go";
        if (hole != null) {
            var result = hole.tick(p);
            detail = hole.detail();
            if (result == Outcome.RUNNING) return result;
            // No ground to dig into just here. Try again a little further on.
            if (result == Outcome.FAILED) roofless = p.blockPosition().immutable();
            forget(p);
            return Outcome.RUNNING;
        }
        if (++ticks > limit || walked > longest) return fail("the way there is too long");
        if (swim != null) return swim(p);
        if (descent != null) {
            var result = descent.tick(p);
            if (result == Outcome.RUNNING) return result;
            String reason = descent.detail();
            // An edge that turned out to be a step. There are two more tries, and cutting up instead of down.
            boolean again = descent instanceof LedgeStair;
            forget(p);
            if (result == Outcome.SUCCESS || again) return Outcome.RUNNING;
            return fail("no way through from " + p.blockPosition().toShortString() + ": " + reason);
        }
        if (p.onGround() && (!exact && distance <= radius || enough.getAsBoolean())) return arrive(p);
        // The last stretch home, or a place already near, is walked in the dark. Anything longer waits for morning.
        if (claims != null && distance > 40 && (roofless == null || roofless.distSqr(p.blockPosition()) > 100) && NightHole.wanted(p, claims)) {
            forget(p);
            hole = new NightHole(claims);
            return Outcome.RUNNING;
        }
        if (walk != null) return approach(p, distance);
        if (p.isInWater()) {
            // The reflex that keeps a swimmer alive brings it ashore. Start again from there.
            forget(p);
            return ++idle > 400 ? fail("stuck in the water") : Outcome.RUNNING;
        }
        if (camp == null || p.position().subtract(camp).horizontalDistance() > 5) {
            camp = p.position();
            lingering = 0;
        } else if (++lingering > LINGER && claims != null && p.onGround()) {
            forget(p);
            return boxed(p);
        }
        // From edge to edge of a table of rock is a walk as well, but it leads nowhere.
        if (pen == null || p.position().subtract(pen).horizontalDistance() > 14) {
            pen = p.position();
            penned = 0;
        } else if (++penned > PENNED && claims != null && p.onGround()) {
            forget(p);
            return boxed(p);
        }
        if (!path.isEmpty()) {
            plan(p);
            return follow(p, distance);
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (exact && distance <= FINAL && Math.abs(goal.getY() - p.getY()) <= 4) {
            navigator.stop(p);
            walk = new Walk(goal, radius);
            return Outcome.RUNNING;
        }
        navigator.stop(p);
        if (!planning || planned) {
            if (!start(p)) return ++still > 60 ? fail("no footing") : Outcome.RUNNING;
        }
        plan(p);
        if (!planned) return Outcome.RUNNING;
        return settle(p);
    }

    /** Begin a plan from the ground underfoot. */
    private boolean start(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, true).country().onFoot();
        var here = new Cell(p.getBlockX(), p.getBlockZ());
        Cell from = null;
        Surface floor = null;
        double best = Double.POSITIVE_INFINITY;
        // Half over an edge, the body still stands on the higher block beside the one its middle is over.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var cell = new Cell(here.x() + dx, here.z() + dz);
            double off = cell.distance(p.getX(), p.getZ());
            if (off >= best || Math.abs(cell.x() + 0.5 - p.getX()) >= 0.8 || Math.abs(cell.z() + 0.5 - p.getZ()) >= 0.8) continue;
            var surface = terrain.at(cell);
            if (!surface.level(p.getY())) continue;
            best = off;
            from = cell;
            floor = surface;
        }
        if (from == null) return false;
        still = 0;
        route.begin(from, floor);
        planning = true;
        planned = false;
        return true;
    }

    /** Spend this tick's looks on the plan, starting the next stretch before the current one runs out. */
    private void plan(EntityPlayerMPFake p) {
        if (!planning && !path.isEmpty() && !path.getLast().water()
                && path.size() <= (retried ? AGAIN : AHEAD) && !route.reached()) {
            var end = path.getLast().step();
            var floor = route.floor(end);
            if (floor.usable()) {
                route.begin(end.cell(), floor);
                planning = true;
                planned = false;
            }
        }
        if (!planning || planned || navigator.searching()) return;
        var terrain = new NavigationTerrain(p, true).country().onFoot();
        var eyes = new LandRoute.Eyes() {
            @Override public double distance(Cell cell) { return cell.distance(p.getX(), p.getZ()); }
            @Override public double height() { return p.getEyeY(); }
            @Override public LandRoute.Look look(Cell cell, double from) { return terrain.across(cell, from); }
        };
        var tuning = Olympus.performance();
        int looks = 4 * (tuning == null ? NavigationRoute.EXPANSIONS_PER_TICK : tuning.active().expansions());
        long begin = System.nanoTime();
        planned = route.advance(eyes, looks);
        if (tuning != null) tuning.recordRoute(System.nanoTime() - begin);
        if (!planned || path.isEmpty()) return;
        // Made on the way, from the end of this stretch. It joins on without a stop, or is made again nearer by.
        planning = false;
        retried = route.blind();
        if (!route.blind()) path.addAll(route.path());
    }

    /** A plan made standing still is ready. */
    private Outcome settle(EntityPlayerMPFake p) {
        planning = planned = retried = false;
        // Made from too far away to see the next step. Look again from here.
        if (route.blind()) return Outcome.RUNNING;
        path.addAll(route.path());
        if (!path.isEmpty()) {
            idle = 0;
            return Outcome.RUNNING;
        }
        if (route.reached()) {
            // As near as the ground allows. An exact place at another height is still worth one ordinary try.
            if (!exact) return arrive(p);
            walk = new Walk(goal, radius);
            return Outcome.RUNNING;
        }
        // Everything seen is closed off. Something that moves may have been in the way.
        if (++idle > 2 || claims != null && TreeDescent.stranded(p)) return boxed(p);
        route.reconsider();
        return Outcome.RUNNING;
    }

    /** No way on from here on foot: up in a crown, on a ledge or at the foot of a drop. Cut a way out, then look again. */
    private Outcome boxed(EntityPlayerMPFake p) {
        idle = lingering = penned = 0;
        route.reconsider();
        if (claims != null && trees < 3 && TreeDescent.stranded(p)) {
            trees++;
            descent = new TreeDescent(claims);
            return Outcome.RUNNING;
        }
        // Sheer on every side: cut a stair down the edge. The ground below is where the way goes on.
        if (claims != null && ledges < 3 && (!exact || goal.getY() <= p.getY() + 2)) {
            var stair = LedgeStair.find(p, claims, Vec3.atBottomCenterOf(goal));
            if (stair != null) {
                ledges++;
                descent = stair;
                Olympus.LOG.info("event=trek_ledge agent={} at={}", p.getScoreboardName(), p.blockPosition().toShortString());
                return Outcome.RUNNING;
            }
        }
        if (claims == null || digs >= 5) return fail("no way through from " + p.blockPosition().toShortString());
        // More steps each time: a view from higher up may show the way.
        descent = new StepCut(claims, Vec3.atBottomCenterOf(goal), ++digs);
        Olympus.LOG.info("event=trek_cut agent={} at={} steps={}", p.getScoreboardName(), p.blockPosition().toShortString(), digs);
        return Outcome.RUNNING;
    }

    private Outcome follow(EntityPlayerMPFake p, double distance) {
        if (exact && distance <= FINAL && Math.abs(goal.getY() - p.getY()) <= 4 && p.onGround() && finals < 2) {
            forget(p);
            walk = new Walk(goal, radius);
            return Outcome.RUNNING;
        }
        var first = path.getFirst();
        if (first.water()) return p.onGround() ? wade(p) : Outcome.RUNNING;
        // One target until it is reached. Choosing again on the way would turn back for a step already passed.
        if (target == null) {
            target = first.step();
            run = 1;
            if (!cautious && p.onGround() && Math.abs(target.y() - p.getY()) < 0.1) {
                // Run straight through level ground instead of from block to block.
                var terrain = new NavigationTerrain(p, false).country();
                int i = 0;
                for (var leg : path) {
                    if (++i > 12 || leg.water() || !Navigator.straightRun(p, terrain, leg.step(), 0.05)) break;
                    target = leg.step();
                    run = i;
                }
            }
            cautious = false;
        }
        var point = new Vec3(target.cell().x() + 0.5, target.y(), target.cell().z() + 0.5);
        var beyond = path.stream().skip(run).findFirst().orElse(null);
        navigator.onward(beyond != null && !beyond.water() && Math.abs(beyond.step().y() - target.y()) <= 1.01);
        var result = navigator.leg(p, point, true);
        navigator.onward(false);
        if (result == Navigator.Result.ARRIVED) {
            for (int i = 0; i < run; i++) path.removeFirst();
            target = null;
            stepTicks = 0;
            return Outcome.RUNNING;
        }
        if (result == Navigator.Result.WALKING && ++stepTicks <= STEP_TICKS) return Outcome.RUNNING;
        if (run > 1) {
            // The run was cut short, perhaps by a cow. Go on block by block from here before blaming the ground.
            forget(p);
            cautious = true;
            return Outcome.RUNNING;
        }
        // Too hurt or hungry to travel is a matter for the reflexes, not a fault in the ground.
        boolean unwell = p.getHealth() <= 6 || p.getFoodData().getFoodLevel() <= 0 || p.isOnFire();
        if (!unwell) route.refuse(first.step().cell());
        Olympus.LOG.info("event=trek_refused agent={} at={} step={},{},{} result={} count={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), first.step().cell().x(), first.step().y(), first.step().cell().z(), result, refused);
        forget(p);
        if (unwell) return ++idle > 600 ? fail("too hurt to go on") : Outcome.RUNNING;
        return ++refused > REFUSALS ? fail("kept being stopped on the way") : Outcome.RUNNING;
    }

    /** The plan goes through water from here. Swim to the bank it comes out on. */
    private Outcome wade(EntityPlayerMPFake p) {
        var entry = path.getFirst().step();
        int length = 0;
        while (!path.isEmpty() && path.getFirst().water()) {
            path.removeFirst();
            length++;
        }
        navigator.stop(p);
        if (path.isEmpty() || p.getHealth() <= 6 || p.getAirSupply() < SwimPlan.MAX_AIR) {
            route.refuse(entry.cell());
            forget(p);
            return ++refused > REFUSALS ? fail("no way over the water") : Outcome.RUNNING;
        }
        var exit = path.getFirst().step();
        bank = entry.cell();
        swim = Swim.cross(new WaterCrossing.Crossing(new Vec3(entry.cell().x() + 0.5, entry.y(), entry.cell().z() + 0.5),
                BlockPos.containing(exit.cell().x(), exit.y() + 0.01, exit.cell().z()), length, 0));
        Olympus.LOG.info("event=trek_swim agent={} from={} exit={},{},{} length={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), exit.cell().x(), exit.y(), exit.cell().z(), length);
        return Outcome.RUNNING;
    }

    private Outcome swim(EntityPlayerMPFake p) {
        var result = swim.tick(p);
        if (result == Outcome.RUNNING) return result;
        if (result == Outcome.FAILED) {
            Olympus.LOG.info("event=trek_swim_failed agent={} at={} detail={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), swim.detail());
            route.refuse(bank);
            refused++;
        }
        forget(p);
        return refused > REFUSALS ? fail("no way over the water") : Outcome.RUNNING;
    }

    /** The last few blocks to a place someone has stood. */
    private Outcome approach(EntityPlayerMPFake p, double distance) {
        var result = walk.tick(p);
        if (result == Outcome.RUNNING) return result;
        if (result == Outcome.SUCCESS) return arrive(p);
        String reason = walk.detail();
        walk.stop(p);
        walk = null;
        if (++finals >= 2 || distance <= radius + 1) return fail(reason);
        return Outcome.RUNNING;
    }

    /** Drop the current stretch. What was seen of the land stays known. */
    private void forget(EntityPlayerMPFake p) {
        if (swim != null) swim.stop(p);
        if (walk != null) walk.stop(p);
        if (descent != null) descent.stop(p);
        if (hole != null) hole.stop(p);
        navigator.stop(p);
        descent = null;
        hole = null;
        swim = null;
        walk = null;
        target = null;
        path.clear();
        planning = planned = retried = false;
        stepTicks = 0;
    }

    private Outcome arrive(EntityPlayerMPFake p) {
        forget(p);
        detail = "";
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /** Waiting in a dugout, not looking for anything. */
    boolean resting() { return hole != null; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        // Half in the ground, the hole itself is the way on.
        if (hole != null) return hole.yieldForRetreat(p);
        if (walk != null && !walk.yieldForRetreat(p)) return false;
        // The walk goes on from wherever the retreat ends.
        forget(p);
        last = p.position();
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) { forget(p); }
}
