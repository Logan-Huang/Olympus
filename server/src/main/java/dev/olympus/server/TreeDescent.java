package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Down from a natural tree crown, where a first join can put a player. Walk to a lower tread in view, or open one
 * leaf beside the footing by hand and step into the gap, until there is ground underfoot. On a protected spawn tree
 * nothing can be cut, so a healthy resident steps off the edge instead, at most five blocks onto ground in view.
 */
final class TreeDescent implements Skill {
    private static final int LIMIT = 2400, CUTS = 40, REACH = 5;
    private final Claims claims;
    private final Set<Cell> refused = new HashSet<>();
    private final Set<Cell> stood = new HashSet<>();
    private CanopyStep cut;
    private BlockPos cutFrom;
    private Walk step;
    private ShelfDescent leap;
    private SchematicBreak dig;
    private final Set<BlockPos> leapt = new HashSet<>();
    private Cell target;
    private int ticks, cuts, settled;
    private String detail = "climbing down from a tree";

    TreeDescent(Claims claims) { this.claims = claims; }

    /** Standing on leaves that grew there. */
    static boolean stranded(EntityPlayerMPFake p) {
        if (!p.onGround() || p.level() != p.level().getServer().overworld()) return false;
        var state = p.level().getBlockState(p.blockPosition().below());
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true);
    }

    @Override public String skillName() { return "descent"; }
    @Override public String detail() { return detail; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT) return fail("found no way down from the tree");
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire()) return fail("lost footing in the tree");
        if (step != null) {
            var outcome = step.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            if (outcome == Outcome.FAILED) {
                refused.add(target);
                trace(p, "walk to " + target + " " + step.detail());
            }
            step.stop(p);
            step = null;
            settled = 0;
            return Outcome.RUNNING;
        }
        if (leap != null) {
            var outcome = leap.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            leap.stop(p);
            leapt.add(leap.landing());
            leap = null;
            settled = 0;
            return Outcome.RUNNING;
        }
        if (dig != null) {
            // Falling ends the cut. The drop was measured against ground in view before the first swing.
            var outcome = p.onGround() ? dig.tick(p) : Outcome.SUCCESS;
            if (outcome == Outcome.RUNNING) return outcome;
            dig.stop(p);
            dig = null;
            settled = 0;
            if (outcome == Outcome.FAILED) return fail("found no way down from the tree");
            return Outcome.RUNNING;
        }
        if (cut != null && cut.active()) {
            var outcome = cut.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            cut.stop(p);
            if (outcome != Outcome.SUCCESS) trace(p, "cut stopped");
            if (outcome != Outcome.SUCCESS || cut.finishOpening(p, true)) return Outcome.RUNNING;
            var next = cut.landing(p, view(p));
            if (next != null) walk(p, next.cell(), next.y());
            else trace(p, "no landing beside the cut");
            return Outcome.RUNNING;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.025) {
            settled = 0;
            return Outcome.RUNNING;
        }
        if (++settled < 3) return Outcome.RUNNING;
        if (!stranded(p)) {
            Olympus.LOG.info("event=tree_descent agent={} at={} cuts={} ticks={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), cuts, ticks);
            return Outcome.SUCCESS;
        }
        var here = p.blockPosition();
        stood.add(new Cell(here.getX(), here.getZ()));
        if (look(p, here)) return Outcome.RUNNING;
        leap = ShelfDescent.offCrown(p, leapt);
        if (leap != null) return Outcome.RUNNING;
        if (cuts++ >= CUTS) return fail("found no way down from the tree");
        if (cut == null || !here.equals(cutFrom)) {
            cut = new CanopyStep(claims);
            cutFrom = here;
        }
        // Away from the last heading each time, so one stubborn side is not tried forever.
        var bearing = Vec3.directionFromRotation(0, p.getYRot() + 90 * (cuts % 4));
        if (cut.begin(p, view(p), bearing) || cut.openSide(p, view(p))) return Outcome.RUNNING;
        if (aside(p, here)) return Outcome.RUNNING;
        if (underfoot(p, here)) return Outcome.RUNNING;
        trace(p, "nothing to open or walk to, refused=" + refused.size() + " stood=" + stood.size());
        return fail("found no way down from the tree");
    }

    /**
     * The last way: open the leaf underfoot and drop through, as a player would. Only where cutting is allowed, and
     * only when ground in view around the tree shows that the whole fall is at most five blocks.
     */
    private boolean underfoot(EntityPlayerMPFake p, BlockPos here) {
        if (!Protection.permits(p, here.below()) || claims.building(here.below()) || claims.inYard(here.below())) return false;
        int ground = Integer.MAX_VALUE;
        for (int i = 0; i < 16; i++) for (int reach = 2; reach <= 7; reach++) {
            double turn = i * Math.PI / 8;
            var hit = Sight.ray(p, new Vec3(p.getX() + Math.cos(turn) * reach, here.getY() - 8, p.getZ() + Math.sin(turn) * reach));
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            if (!state.getFluidState().isEmpty()) return false;
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || !state.isCollisionShapeFullBlock(p.level(), hit.getBlockPos())) continue;
            ground = Math.min(ground, hit.getBlockPos().getY() + 1);
        }
        if (ground == Integer.MAX_VALUE || here.getY() - ground > 5
                || here.getY() - ground > 3 && !ShelfDescent.fit(p, here.getY() - ground)) return false;
        trace(p, "opening the leaf underfoot, ground in view at " + ground);
        dig = new SchematicBreak(claims, here.below());
        return true;
    }

    private static NavigationTerrain view(EntityPlayerMPFake p) { return new NavigationTerrain(p, true).surfaceTrip(); }

    /** The nearest lower tread that can be walked to over the crown. Ground beats another leaf. */
    private boolean look(EntityPlayerMPFake p, BlockPos here) {
        return search(p, here, true);
    }

    /** Another place on the same crown, to open the leaves from a different side. */
    private boolean aside(EntityPlayerMPFake p, BlockPos here) {
        return search(p, here, false);
    }

    private boolean search(EntityPlayerMPFake p, BlockPos here, boolean lower) {
        var terrain = view(p);
        var start = new Cell(here.getX(), here.getZ());
        Map<Cell, NavigationRoute.Surface> floors = new HashMap<>();
        floors.put(start, terrain.at(start));
        if (!floors.get(start).usable()) return false;
        var queue = new ArrayDeque<Cell>();
        queue.add(start);
        Cell best = null;
        double height = p.getY() - 0.9;
        boolean leaf = true;
        while (!queue.isEmpty() && floors.size() < 64) {
            var cell = queue.remove();
            var floor = floors.get(cell);
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = new Cell(cell.x() + side.getStepX(), cell.z() + side.getStepZ());
                if (floors.containsKey(next) || refused.contains(next)
                        || Math.max(Math.abs(next.x() - start.x()), Math.abs(next.z() - start.z())) > REACH) continue;
                var surface = terrain.at(next);
                floors.put(next, surface);
                if (!surface.reachableFrom(floor, surface.y())) continue;
                if (lower) {
                    boolean leaves = terrain.leaves(next);
                    if (surface.y() <= height && (best == null || leaf && !leaves)) {
                        best = next;
                        leaf = leaves;
                        if (!leaves) queue.clear();
                    }
                    if (best != null) continue;
                } else if (!stood.contains(next)) best = next;
                queue.add(next);
            }
        }
        if (best == null) return false;
        walk(p, best, floors.get(best).y());
        return true;
    }

    private void walk(EntityPlayerMPFake p, Cell cell, double y) {
        target = cell;
        step = new Walk(new BlockPos(cell.x(), (int) Math.floor(y + 1e-4), cell.z()), 0.28).surfaceTrip(p.blockPosition());
    }

    private void trace(EntityPlayerMPFake p, String what) {
        Olympus.LOG.info("event=tree_descent_step agent={} at={} cuts={} what=\"{}\"", p.getScoreboardName(),
                p.blockPosition().toShortString(), cuts, what);
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (step != null) step.stop(p);
        if (cut != null) cut.stop(p);
        if (leap != null) leap.stop(p);
        if (dig != null) dig.stop(p);
        step = null;
        leap = null;
        dig = null;
        cut = null;
        settled = 0;
    }
}
