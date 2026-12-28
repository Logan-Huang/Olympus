package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * The ways over the building sites, for whoever has to cross one on another errand. The crew knows its ground and its walls, a
 * walk over land only what it sees from where it is, and that took the open side of a half-built house for the way through: at one
 * lodge of the 25th fourteen of the twenty-four longest walks went up and down in there, for 500 to 2,250 ticks each.
 */
final class Crossings {
    /** A site while somebody works on it. */
    interface Site {
        boolean open();
        /** On the ground that the crew knows. */
        boolean holds(BlockPos feet);
        /** Whether the straight way leads over the ground of the house. */
        boolean across(BlockPos feet, BlockPos goal);
        /** Null when the crew knows none, or none that stays as high as {@code lowest}. At most two searches. */
        Way way(EntityPlayerMPFake p, BlockPos goal, double radius, int lowest);
        /** Off the site, to the place on its edge from which this says that the least is left. Null when the crew knows none. At most two searches. */
        Way off(EntityPlayerMPFake p, ToDoubleFunction<Cell> left);
    }

    /** @param end where it leads: to the goal, or to the edge of the known ground on the way there */
    record Way(Skill skill, BlockPos end) {
        /** So close to its end the walk goes on by itself, without a stop. */
        private static final double NEAR = 2.5;

        boolean done(EntityPlayerMPFake p, Vec3 goal, double radius) {
            return p.onGround() && (p.position().distanceToSqr(goal) <= radius * radius
                    || !end.closerThan(BlockPos.containing(goal), NEAR + radius) && Vec3.atBottomCenterOf(end).distanceToSqr(p.position()) <= NEAR * NEAR);
        }
    }

    private static final Map<ServerLevel, List<WeakReference<Site>>> SITES = new WeakHashMap<>();
    /** One resident searches in a tick. */
    private static int searched = -1;

    /** What it is worth to end where the walk ends, for each block short of that. */
    private static final double SHORT = 3;
    /** Two places on the edge that are nearer to each other lead to the same ground. */
    private static final double SAME = 6;
    /** Blocks from the place by which somebody has left until it counts as having come back. A way ends two or three blocks short of its edge. */
    private static final double AWAY = 8;
    /** Over the site it is the way as it is. Outside nobody knows it yet: trips for wood walked 1.43 and 1.54 times the straight way at two lodges. */
    private static final double UNKNOWN = 1.5;

    private Crossings() {}

    static void add(ServerLevel level, Site site) { SITES.computeIfAbsent(level, l -> new ArrayList<>()).add(new WeakReference<>(site)); }

    /** The site whose ground these feet are on, or null. */
    static Site at(ServerLevel level, BlockPos feet) {
        var sites = SITES.get(level);
        if (sites == null) return null;
        sites.removeIf(site -> site.get() == null);
        for (var known : sites) if (known.get() instanceof Site site && site.holds(feet) && site.open()) return site;
        return null;
    }

    /** Whether this resident may search now. The others ask again in the next tick. */
    static boolean turn(int now) {
        if (searched == now) return false;
        searched = now;
        return true;
    }

    /**
     * Where to go of all the places that one search came to, or null. For a goal on the site itself that is a place close to it. For
     * one outside it is a place on the edge with the house behind it, the one from which the least is left, with what it takes to get
     * there. Pure, unit tested.
     *
     * @param across the house is in between that place and the goal
     */
    static Cell end(Map<Cell, SchematicRoute.Reach> reached, Cell goal, double radius, Cell min, Cell max, Predicate<Cell> across) {
        boolean within = goal.x() >= min.x() && goal.x() <= max.x() && goal.z() >= min.z() && goal.z() <= max.z();
        double near = Math.max(1.5, radius), least = Double.POSITIVE_INFINITY;
        Cell best = null;
        for (var place : reached.entrySet()) {
            var at = place.getKey();
            double left = Math.sqrt(Math.pow(goal.x() - at.x(), 2) + Math.pow(goal.y() - at.y(), 2) + Math.pow(goal.z() - at.z(), 2));
            if (within ? left > near : at.x() != min.x() && at.x() != max.x() && at.z() != min.z() && at.z() != max.z()) continue;
            double whole = place.getValue().cost() + (within ? SHORT * Math.max(0, left - radius) : left);
            if (whole > least || whole == least && order(at, best) > 0 || !within && across.test(at)) continue;
            least = whole;
            best = at;
        }
        return best;
    }

    /**
     * The place on the edge by which somebody leaves for a goal far off, or null. Pure, unit tested.
     *
     * @param left blocks from there to the goal, infinite where nobody should leave
     */
    static Cell exit(Map<Cell, SchematicRoute.Reach> reached, Cell min, Cell max, ToDoubleFunction<Cell> left) {
        double least = Double.POSITIVE_INFINITY;
        Cell best = null;
        for (var place : reached.entrySet()) {
            var at = place.getKey();
            if (at.x() != min.x() && at.x() != max.x() && at.z() != min.z() && at.z() != max.z() || place.getValue().cost() > least) continue;
            double whole = place.getValue().cost() + left.applyAsDouble(at);
            if (whole == Double.POSITIVE_INFINITY || whole > least || whole == least && order(at, best) > 0) continue;
            least = whole;
            best = at;
        }
        return best;
    }

    /** Whether somebody on the site looks for a way off it. Not at the edge to which the last one has just led. */
    static boolean again(BlockPos feet, List<BlockPos> used) { return used.isEmpty() || Math.sqrt(feet.distSqr(used.getLast())) >= AWAY; }

    /** What the way to a goal outside costs from a place on the edge. It does not lead back over the site, and nobody leaves twice by the same place. */
    static ToDoubleFunction<Cell> onward(SiteRing ring, int x, int z, List<BlockPos> used) {
        return at -> {
            for (var exit : used) if (Math.hypot(exit.getX() - at.x(), exit.getZ() - at.z()) < SAME) return Double.POSITIVE_INFINITY;
            return ring.next(new BlockPos(at.x(), at.y(), at.z()), x, z) != null ? Double.POSITIVE_INFINITY : UNKNOWN * ring.way(at.x(), at.z(), x, z);
        };
    }

    private static int order(Cell a, Cell b) { return a.x() != b.x() ? Integer.compare(a.x(), b.x()) : a.z() != b.z() ? Integer.compare(a.z(), b.z()) : Integer.compare(a.y(), b.y()); }
}
