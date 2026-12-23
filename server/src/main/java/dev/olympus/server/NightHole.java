package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * Sit out a night far from home the way a traveller without a bed does: dig three blocks down, close the hole overhead,
 * wait for daylight, then open it and climb out on the blocks that came out of it. The ground is left as it was.
 */
final class NightHole implements Skill {
    private static final int DEPTH = 3, REACH = 9;

    private final Claims claims;
    private final Navigator navigator = new Navigator();
    private final Set<Cell> tried = new HashSet<>();
    private Skill child;
    private BlockPos top, walkTo;
    private boolean giveUp, awake;
    private int ticks, settling, faults;
    private String detail = "digging in for the night";

    NightHole(Claims claims) { this.claims = claims; }

    /** Nothing keeps the player here any longer. Open the lid now instead of at dawn. */
    void wake() { awake = true; }

    /** Below the ground it was dug into. */
    boolean inside(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        return top != null && feet.getY() < top.getY() && feet.getX() == top.getX() && feet.getZ() == top.getZ();
    }

    /** Out in the Overworld with the night coming on, on ground that is nobody's yard. */
    static boolean wanted(EntityPlayerMPFake p, Claims claims) {
        return p.level().dimension() == Level.OVERWORLD && p.onGround() && TrekPlan.dark(MobDrops.dayTime(p.level().getOverworldClockTime()))
                && !claims.inYard(p.blockPosition()) && !claims.building(p.blockPosition());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid()) return fail("the shelter flooded");
        if (++ticks > 16_000) return fail("the night did not end");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            String reason = child.detail();
            child = null;
            if (result == Outcome.FAILED) return fault(p, reason);
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var feet = p.blockPosition();
        int depth = top == null ? 0 : top.getY() - feet.getY();
        boolean inside = top != null && depth > 0 && top.getX() == feet.getX() && top.getZ() == feet.getZ();
        if (top != null && !inside && !feet.equals(top)) top = null;
        boolean day = awake || !TrekPlan.dark(MobDrops.dayTime(p.level().getOverworldClockTime()));
        if (day || giveUp) {
            if (!inside) return giveUp ? fail(detail) : Outcome.SUCCESS;
            return leave(p, feet);
        }
        if (top == null) return choose(p, feet);
        if (inside && depth >= DEPTH) {
            var lid = feet.above(2);
            if (!p.level().getBlockState(lid).getCollisionShape(p.level(), lid).isEmpty()) {
                detail = "waiting for morning in a dugout";
                navigator.stop(p);
                return Outcome.RUNNING;
            }
            String block = material(p);
            if (block == null) return abandon("nothing to close the shelter with");
            child = new Place(claims, block, lid);
            return Outcome.RUNNING;
        }
        if (!centred(p, feet)) return Outcome.RUNNING;
        // Fallen leaves and grass hide the ground they lie on.
        child = BlockCut.litter(p.level().getBlockState(feet))
                ? BlockCut.foliage(feet.immutable(), Vec3.atCenterOf(feet.below()).add(0, 0.499, 0), claims) : BlockCut.under(feet.below());
        return Outcome.RUNNING;
    }

    private Outcome choose(EntityPlayerMPFake p, BlockPos feet) {
        if (walkTo != null) {
            var result = navigator.leg(p, Vec3.atBottomCenterOf(walkTo), false);
            if (result == Navigator.Result.WALKING && ++settling < 120) return Outcome.RUNNING;
            navigator.stop(p);
            walkTo = null;
            settling = 0;
            return Outcome.RUNNING;
        }
        var terrain = new NavigationTerrain(p, false);
        Cell best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (int dx = -REACH; dx <= REACH; dx++) for (int dz = -REACH; dz <= REACH; dz++) {
            var cell = new Cell(feet.getX() + dx, feet.getZ() + dz);
            double off = Math.hypot(dx, dz);
            if (off >= nearest || tried.contains(cell) || !diggable(p, terrain, cell)) continue;
            nearest = off;
            best = cell;
        }
        if (best == null) return fail("no ground here to dig into");
        tried.add(best);
        if (nearest == 0) top = feet.immutable();
        else {
            walkTo = new BlockPos(best.x(), feet.getY(), best.z());
            // Taken again on arrival, as the cell underfoot.
            tried.remove(best);
        }
        return Outcome.RUNNING;
    }

    /**
     * Dry, natural ground. A side may be one block lower, as on a hillside: the lid fills that level. It needs one side at
     * least as high as the hole to hold on to.
     */
    private boolean diggable(EntityPlayerMPFake p, NavigationTerrain terrain, Cell cell) {
        if (!terrain.at(cell).level(p.getBlockY()) || p.getY() != p.getBlockY()) return false;
        var under = new BlockPos(cell.x(), p.getBlockY() - 1, cell.z());
        var state = p.level().getBlockState(under);
        if (!BlockCut.ground(state) && !state.is(net.minecraft.world.level.block.Blocks.GRAVEL) || !BlockCut.hasTool(p, state)) return false;
        for (int down = 0; down < DEPTH; down++) {
            var pos = under.below(down);
            if (claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos)) return false;
        }
        boolean hold = false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var floor = terrain.at(new Cell(cell.x() + side.getStepX(), cell.z() + side.getStepZ()));
            if (floor == NavigationRoute.Surface.DANGER) return false;
            // No floor in reach may be a bank higher than a step, which is as good a wall as any, or a drop.
            if (!floor.usable()) {
                var wall = under.relative(side);
                if (!Sight.hits(Sight.ray(p, Vec3.atCenterOf(wall.above())), wall.above())) return false;
            }
            hold |= !floor.usable() || floor.y() > p.getY() - 0.01;
        }
        return hold;
    }

    /** Open the lid, then stand on one block after another until the feet are back at the surface. */
    private Outcome leave(EntityPlayerMPFake p, BlockPos feet) {
        detail = giveUp ? detail : "climbing out of the dugout";
        for (int up = 2; up <= 3; up++) {
            var above = feet.above(up);
            if (above.getY() > top.getY() + 1) break;
            if (p.level().getBlockState(above).getCollisionShape(p.level(), above).isEmpty()) continue;
            child = new BlockCut(above, Vec3.atCenterOf(above).add(0, -0.45, 0));
            return Outcome.RUNNING;
        }
        if (!centred(p, feet)) return Outcome.RUNNING;
        String block = material(p);
        if (block == null) return fail("nothing to climb out on");
        child = new Place(claims, block, feet).escapeStep();
        return Outcome.RUNNING;
    }

    private boolean centred(EntityPlayerMPFake p, BlockPos feet) {
        double off = Math.max(Math.abs(p.getX() - feet.getX() - 0.5), Math.abs(p.getZ() - feet.getZ() - 0.5));
        if (off <= 0.17 && p.getDeltaMovement().horizontalDistanceSqr() < 1e-4) {
            settling = 0;
            navigator.stop(p);
            return true;
        }
        if (off <= 0.1) navigator.stop(p);
        else Navigator.steer(p, Vec3.atBottomCenterOf(feet).subtract(p.position()), p.getDeltaMovement().horizontalDistance() < 0.05);
        if (++settling > 60) {
            settling = 0;
            navigator.stop(p);
            return true;
        }
        return false;
    }

    private Outcome fault(EntityPlayerMPFake p, String reason) {
        Olympus.LOG.info("event=night_hole agent={} at={} fault={}", p.getScoreboardName(), p.blockPosition().toShortString(), reason);
        if (++faults > 8) return fail("could not dig in: " + reason);
        if (top != null && p.blockPosition().equals(top)) {
            top = null;
            return Outcome.RUNNING;
        }
        return faults >= 3 && !giveUp ? abandon("could not dig in: " + reason) : Outcome.RUNNING;
    }

    private Outcome abandon(String reason) {
        giveUp = true;
        detail = reason;
        return Outcome.RUNNING;
    }

    static String material(EntityPlayerMPFake p) {
        return Progression.count(p, Items.DIRT) > 0 ? "dirt" : Progression.count(p, Items.COBBLESTONE) > 0 ? "cobblestone"
                : Progression.count(p, Items.COBBLED_DEEPSLATE) > 0 ? "cobbled_deepslate" : null;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        walkTo = null;
        navigator.stop(p);
    }
}
