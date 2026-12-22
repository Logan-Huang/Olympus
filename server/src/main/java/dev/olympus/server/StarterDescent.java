package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A worker can spawn on an isolated crown over the chosen shelter. Look for
 * a lower branch beside it, then open one adjacent column from the rim. */
final class StarterDescent extends JobSteps {
    private final BlockPos start;
    private final Claims claims;
    private CanopyStep cut;
    private int resets;
    private final Search search = new Search();
    private BlockPos rim, step, low;
    private int stage;
    private double score = Double.POSITIVE_INFINITY;

    static boolean stranded(EntityPlayerMPFake p, Claims claims) {
        var floor = p.blockPosition().below();
        return (claims.aboveStarter(floor) || claims.aboveStarter(floor.below())) && p.onGround() && Farm.ready(p)
                && Sight.sees(p, floor) && CanopyStep.natural(p.level().getBlockState(floor));
    }

    StarterDescent(Claims claims, BlockPos here) {
        this.claims = claims;
        start = here.immutable();
        cut = new CanopyStep(claims);
    }

    @Override String name() { return "finding a lower branch"; }

    // The hand or the leaf state can change between swings. After the
    // aborted swing, recheck our footing and rescan the column from the top.
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (failed != cut || ++resets > 3 || !p.blockPosition().equals(rim) || !stranded(p, claims)) return false;
        cut = new CanopyStep(claims);
        Olympus.LOG.info("event=starter_leaf_retry agent={} attempts={}", p.getScoreboardName(), resets);
        return true;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (stage == 0) {
            stage++;
            return search;
        }
        if (rim == null) return null;
        if (stage == 1) {
            stage++;
            Olympus.LOG.info("event=starter_canopy agent={} rim={} step={} low={}",
                    p.getScoreboardName(), rim.toShortString(), step.toShortString(), low.toShortString());
            return new Walk(rim, .24);
        }
        if (stage == 2) {
            stage++;
            return new Edge(rim, step);
        }
        if (stage == 3) {
            if (!p.blockPosition().equals(rim) || !stranded(p, claims)) return fail("left the rim");
            for (var dir : Direction.Plane.HORIZONTAL) {
                if (!rim.relative(dir).atY(step.getY()).equals(step)) continue;
                for (int height = 1; height >= step.getY() - rim.getY(); --height)
                    if (cut.starterStep(p, dir, height)) return cut;
            }
            stage++;
            return walk(p, step);
        }
        if (stage == 4) {
            stage++;
            return new Edge(step, low);
        }
        if (stage++ == 5) return walk(p, low);
        Olympus.LOG.info("event=starter_descent agent={} at={}", p.getScoreboardName(), p.blockPosition());
        return null;
    }

    private Skill walk(EntityPlayerMPFake p, BlockPos dest) {
        var view = new NavigationTerrain(p, true).surfaceTrip();
        var floor = view.at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        var to = view.at(new NavigationRoute.Cell(dest.getX(), dest.getZ()));
        if (!to.level(dest.getY()) || !to.reachableFrom(floor, dest.getY())) return fail("branch hidden at " + dest.toShortString());
        return new Walk(dest, .26);
    }

    /** A centred stance can hide the far side of a three-block drop.
     * Approach the lip within the current block, stop, then look again. */
    private static final class Edge implements Skill {
        private final BlockPos source;
        private final Vec3 point;
        private int ticks;

        Edge(BlockPos source, BlockPos dest) {
            this.source = source;
            var dir = Vec3.atBottomCenterOf(dest).subtract(Vec3.atBottomCenterOf(source)).horizontal();
            point = Vec3.atBottomCenterOf(source).add(dir.scale(.13));
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            Survival.inputs(p).stopMovement();
            if (++ticks > 32 || !p.onGround() || !p.blockPosition().equals(source)
                    || p.getY() != source.getY() || !Protection.permits(p, source)
                    || !Sight.sees(p, source.below()) || !CanopyStep.natural(p.level().getBlockState(source.below())))
                return Outcome.FAILED;
            if (p.getDeltaMovement().horizontalDistance() > .013) return Outcome.RUNNING;
            if (p.position().distanceToSqr(point) < .05 * .05) return Outcome.SUCCESS;
            if (Navigator.face(p, point.with(Direction.Axis.Y, p.getEyeY()), Heading.WALK_TURN))
                Survival.inputs(p).setForward(.35f);
            return Outcome.RUNNING;
        }

        @Override public String detail() { return "checking the lip"; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
    }

    // Look through cutout foliage only to choose a direction. Cuts still need
    // an ordinary crosshair hit. Every landing needs a fresh unobstructed ray.
    private static boolean leaf(EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos)) return false;
        var ray = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
        return ray != null && ray.getType() == HitResult.Type.MISS && CanopyStep.natural(p.level().getBlockState(pos));
    }

    private static boolean branch(EntityPlayerMPFake p, BlockPos feet) {
        if (!leaf(p, feet.below())) return false;
        for (int y = 0; y <= 3; y++) {
            var pos = feet.above(y);
            var ray = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
            if (ray == null || ray.getType() != HitResult.Type.MISS || !p.level().getBlockState(pos).isAir()) return false;
        }
        return true;
    }

    private final class Search implements Skill {
        private int index;
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!p.blockPosition().equals(start) || !stranded(p, claims)) return Outcome.FAILED;
            // One candidate per tick. A two-step descent may lose six blocks.
            // The survey can finish one block either side of the rim's
            // height. Only try the other two bands if the first was empty.
            int below = switch (index / 121) { case 0 -> 3; case 1 -> 2; default -> 4; };
            var middle = start.offset(index % 11 - 5, -below, index % 121 / 11 - 5);
            if (claims.aboveStarter(middle) && leaf(p, middle.below())) {
                for (var down : Direction.Plane.HORIZONTAL) {
                    var bottom = middle.relative(down).below(3);
                    if (!branch(p, bottom)) continue;
                    for (var up : Direction.Plane.HORIZONTAL) {
                        if (up == down) continue;
                        for (int rise = 2; rise <= 3; rise++) {
                            var top = middle.relative(up).above(rise);
                            double cost = start.distSqr(top) + 8 * rise;
                            if (cost >= score || !claims.aboveStarter(top.below()) || !branch(p, top)) continue;
                            rim = top;
                            step = middle;
                            low = bottom;
                            score = cost;
                        }
                    }
                }
            }
            return ++index % 121 == 0 && (rim != null || index == 363) ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        @Override public String detail() { return "checking the edge"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
