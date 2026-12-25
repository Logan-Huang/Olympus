package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Follow ground the crew walked before, in short ordinary walks. Used when the direct way home stops getting closer. */
final class TrailWalk implements Skill {
    private static final Map<MinecraftServer, Footpaths> KNOWN = new WeakHashMap<>();
    private static final int SEARCH_PER_TICK = 600, LEG = 10;

    private final Footpaths paths;
    private final Footpaths.Search search;
    private final Vec3 goal;
    private List<Footpaths.Stand> route;
    private Walk leg;
    private int at, target, stride = LEG, ticks, limit;
    private String detail = "following a known path";

    TrailWalk(Footpaths paths, Vec3 goal, Footpaths.Search search) {
        this.paths = paths;
        this.goal = goal;
        this.search = search;
    }

    private static Footpaths paths(EntityPlayerMPFake p) {
        return KNOWN.computeIfAbsent(p.level().getServer(), ignored -> new Footpaths());
    }

    /** Called once a tick for every crew member. */
    static void observe(EntityPlayerMPFake p) {
        var paths = paths(p);
        if (!p.isAlive() || p.level() != p.level().getServer().overworld() || p.isInLiquid() || p.isPassenger()
                || p.isFallFlying() || p.isSleeping()) {
            paths.lift(p.getUUID());
            return;
        }
        if (!p.onGround()) return;
        // A tread below the feet cell, such as a slab or a path, is still this cell. Leaves are no road.
        var feet = BlockPos.containing(p.getX(), p.getY() + 0.01, p.getZ());
        if (TreeDescent.stranded(p)) paths.lift(p.getUUID());
        else paths.step(p.getUUID(), feet.getX(), feet.getY(), feet.getZ(), () -> Walk.roofed(p));
    }

    /** A way along remembered ground, or null when the goal is too near or in another world. */
    static TrailWalk toward(EntityPlayerMPFake p, Vec3 goal, double radius) {
        if (p.level() != p.level().getServer().overworld() || goal.distanceTo(p.position()) < 12) return null;
        return new TrailWalk(paths(p), goal, paths(p).search(p.getX(), p.getY(), p.getZ(), goal.x, goal.y, goal.z, Math.max(3, radius)));
    }

    /** The same to a column whose ground nobody has seen, or as near to it as somebody has walked. See {@link Walk#overland}.
     * @param nearest as near as the walk has been. It does not go back to such a place. */
    static TrailWalk overland(EntityPlayerMPFake p, Vec3 goal, double radius, double nearest) {
        if (p.level() != p.level().getServer().overworld() || goal.subtract(p.position()).horizontalDistance() < 6) return null;
        return new TrailWalk(paths(p), goal, paths(p).overland(p.getX(), p.getY(), p.getZ(), goal.x, goal.z, Math.max(3, radius), nearest));
    }

    /** Out of the site by a way that somebody has walked, on the side that suits the goal. */
    static TrailWalk leaving(EntityPlayerMPFake p, Vec3 goal, SiteRing ring) {
        if (p.level() != p.level().getServer().overworld()) return null;
        return new TrailWalk(paths(p), goal, paths(p).leaving(ring, p.getX(), p.getY(), p.getZ(), goal.x, goal.z));
    }

    /** Looks for the way while the body goes on with something else.
     * @param steps remembered places to look at in this tick. True once the answer is known */
    boolean look(int steps) {
        if (route == null && search.advance(steps)) route = search.route();
        return route != null;
    }

    /** There is a way, and it never goes lower than this. */
    boolean leads(int lowest) { return route != null && route.size() > 1 && route.stream().allMatch(stand -> stand.y() >= lowest); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (limit == 0) {
            Survival.inputs(p).stopMovement();
            if (!look(SEARCH_PER_TICK)) return Outcome.RUNNING;
            if (route.size() < 2) return fail("no known path leads there");
            limit = 600 + route.size() * 30;
            Olympus.LOG.info("event=trail_found agent={} from={} goal={} stands={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), BlockPos.containing(goal).toShortString(), route.size());
        }
        if (++ticks > limit) return fail("the known path took too long");
        if (leg == null) {
            if (at >= route.size() - 1) return Outcome.SUCCESS;
            target = Math.min(route.size() - 1, at + stride);
            // A leg never spans a drop: walk to its edge first, then step down.
            for (int i = at; i < target; i++) if (Math.abs(route.get(i + 1).y() - route.get(i).y()) > 1) {
                target = i == at ? at + 1 : i;
                break;
            }
            var stand = route.get(target);
            leg = new Walk(new BlockPos(stand.x(), stand.y(), stand.z()), 1.2).withoutTrail();
            // Run on through the end of a leg, but not over a drop.
            if (target < route.size() - 1 && Math.abs(route.get(target + 1).y() - stand.y()) <= 1) leg.through();
        }
        var outcome = leg.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        if (outcome == Outcome.SUCCESS) {
            boolean on = target < route.size() - 1;
            if (!on) leg.stop(p);
            leg = null;
            at = target;
            stride = Math.min(LEG, stride + 2);
            return on && !chained ? chain(p) : Outcome.RUNNING;
        }
        leg.stop(p);
        leg = null;
        if (stride > 1) {
            stride = stride > 3 ? 3 : 1;
            return Outcome.RUNNING;
        }
        paths.forget(route.get(at), route.get(target));
        Olympus.LOG.info("event=trail_broken agent={} at={} next={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                route.get(target));
        return fail("the known path is blocked");
    }

    private boolean chained;

    /** The next leg takes over in this same tick, so that the keys are never up between two of them. */
    private Outcome chain(EntityPlayerMPFake p) {
        chained = true;
        try {
            return tick(p);
        } finally {
            chained = false;
        }
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (leg != null && !leg.yieldForRetreat(p)) return false;
        stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (leg != null) leg.stop(p);
        leg = null;
    }
}
