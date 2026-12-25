package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.FloorWay.Goal;
import dev.olympus.server.FloorWay.Site;
import dev.olympus.server.FloorWay.Spot;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Walk round the walls to a place, and look there if there is something to look for. Leg by leg: on the way the builder sees
 * ditches and walls that change the rest. One search of {@link FloorWay} for each leg, and none while walking.
 */
final class RoundWalk implements Skill {
    /** What the crew knows of its site. Columns are counted from the corner of the plan. */
    record Yard(BlockPos corner, int width, int length, Site site, Predicate<BlockPos> floor) {
        Spot spot(BlockPos at) { return new Spot(at.getX() - corner.getX(), at.getZ() - corner.getZ()); }
        /** One higher where the crew has laid its floor. */
        BlockPos feet(Spot at) {
            var cell = corner.offset(at.x(), 0, at.z());
            return floor.test(cell) ? cell.above() : cell;
        }
        Goal shows(BlockPos cell, boolean covered) { return FloorWay.shows(width, length, spot(cell), covered, site); }
    }

    private static final int FAILS = 4, STAND = 10;
    private final Yard yard;
    private final Goal goal;
    private final BlockPos toward;
    private final Predicate<EntityPlayerMPFake> seen;
    private final boolean across;
    private final Set<Spot> avoid = new HashSet<>();
    private Walk walk;
    private Spot leg, from;
    private int ticks, limit, failed, stood;

    /**
     * @param toward where to walk straight when no way is known, once
     * @param seen looks with a bounded number of rays and says whether that is enough, or null to end at the place itself
     */
    RoundWalk(Yard yard, Goal goal, BlockPos toward, Predicate<EntityPlayerMPFake> seen) { this(yard, goal, toward, seen, true); }

    /** @param across false when a wall stands between here and there, so that a straight walk leads nowhere */
    RoundWalk(Yard yard, Goal goal, BlockPos toward, Predicate<EntityPlayerMPFake> seen, boolean across) {
        this.across = across;
        this.yard = yard;
        this.goal = goal;
        this.toward = toward;
        this.seen = seen;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (seen != null && p.onGround() && seen.test(p)) return Outcome.SUCCESS;
        if (limit > 0 && ++ticks > limit && p.onGround()) return Outcome.FAILED;
        if (walk != null) {
            // The ground out there may lie higher or lower than the drawing says. The column decides, so that a leg always moves.
            var here = yard.spot(p.blockPosition());
            boolean there = leg != null && p.onGround() && here.equals(leg);
            var result = there ? Outcome.SUCCESS : walk.tick(p);
            if (result == Outcome.RUNNING) return result;
            walk.stop(p);
            walk = null;
            boolean reached = there || result == Outcome.SUCCESS;
            if (leg == null) return seen == null ? result : Outcome.FAILED;
            // A walk may end just before the column. Only one that failed or never moved was no way.
            if (!there && (result == Outcome.FAILED || here.equals(from))) {
                if (++failed > FAILS) return Outcome.FAILED;
                avoid.add(leg);
            }
            // The next leg takes over in this same tick, so that the keys are never up between two of them.
            if (reached && p.onGround()) {
                var outcome = next(p);
                if (outcome == Outcome.RUNNING && walk != null) walk.tick(p); // How that went shows in the next tick.
                return outcome;
            }
        }
        return p.onGround() ? next(p) : Outcome.RUNNING;
    }

    private Outcome next(EntityPlayerMPFake p) {
        var way = FloorWay.way(yard.width, yard.length, yard.spot(p.blockPosition()), goal, yard.site, avoid);
        // Nothing known leads there, or the plan is too large to ask. The walker finds its own way once.
        if (way.isEmpty()) {
            if (!across) return Outcome.FAILED;
            leg = null;
            walk = new Walk(toward, 2.8);
        } else if (way.size() == 1) {
            // This is the place. What does not show from here within a few looks lies behind something.
            if (seen == null) return Outcome.SUCCESS;
            if (++stood > STAND) return Outcome.FAILED;
        } else {
            from = way.getFirst();
            leg = FloorWay.leg(way, yard.site, avoid);
            walk = new Walk(yard.feet(leg), 0.6);
            if (!leg.equals(way.getLast())) walk.through();
        }
        // Twice the time for the whole way at a walk.
        if (limit == 0) limit = 80 + 10 * Math.max(way.size(), (int) Math.sqrt(p.blockPosition().distSqr(toward)));
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "going round to " + toward.toShortString(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return walk == null || walk.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { if (walk != null) walk.stop(p); }
}
