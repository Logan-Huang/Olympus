package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Finish a surveyed column that is too deep to click from the rim.
 * Look all the way to dry footing first. No descent into unknown space.
 * The owner reserves every target and reconciles each individual click. */
final class BankFill implements Skill {
    static final int LIMIT = 6;
    private final Claims claims;
    private final BlockPos rim, bottom, top;
    private final Runnable release;
    private final Consumer<BlockPos> paid, removed;
    private final Set<BlockPos> supports, lids;
    private final Predicate<BlockPos> ownsDirt;
    private BlockPos footing, lifting;
    private Skill step;
    private boolean entered;
    private int ticks, peeks, placed;
    private String failure = "approach";

    BankFill(Claims claims, BlockPos rim, BlockPos bottom, BlockPos top, Skill approach,
             Set<BlockPos> supports, Set<BlockPos> lids, Predicate<BlockPos> ownsDirt,
             Consumer<BlockPos> removed, Consumer<BlockPos> paid, Runnable release) {
        this.claims = claims;
        this.rim = rim;
        this.bottom = bottom;
        this.top = top;
        this.step = approach;
        this.paid = paid;
        this.supports = supports;
        this.lids = lids;
        this.ownsDirt = ownsDirt;
        this.removed = removed;
        this.release = release;
    }

    BlockPos bottom() { return bottom; }
    int placed() { return placed; }
    String failure() { return failure; }

    static boolean safeDrop(float health, int drop) {
        return drop <= LIMIT + 1 && health >= 12 + Math.max(0, drop - 3);
    }

    enum Surface { LAND, LIFT, REFUSE }

    /** A dirt escape step is not a permanent placement. Lift it from the rim, never from underfoot. */
    Surface surface(BlockPos floor, BlockState seen) {
        if (floor.equals(bottom.below())) return Surface.LAND;
        if (floor.getY() < bottom.getY() || floor.getY() > top.getY() || floor.getY() >= rim.getY()
                || !floor.equals(bottom.atY(floor.getY()))) return Surface.REFUSE;
        for (int y = bottom.getY(); y <= floor.getY(); y++)
            if (!supports.contains(bottom.atY(y))) return Surface.REFUSE;
        if (ownsDirt.test(floor))
            return seen.is(Blocks.DIRT) && !lids.contains(floor) ? Surface.LIFT : Surface.REFUSE;
        return seen.is(Blocks.COBBLESTONE) || seen.is(Blocks.COBBLED_DEEPSLATE) ? Surface.LAND : Surface.REFUSE;
    }

    private boolean landing(EntityPlayerMPFake p) {
        failure = "footing";
        var hit = Sight.soil(p, Vec3.atBottomCenterOf(bottom).add(0, -.01, 0));
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) return false;
        var floor = hit.getBlockPos();
        if (!Protection.permits(p, floor)) return false;
        var support = p.level().getBlockState(floor);
        if (!support.isCollisionShapeFullBlock(p.level(), floor) || support.hasBlockEntity()
                || !support.getFluidState().isEmpty() || !EarthLoad.soil(support) && !support.is(Blocks.STONE)
                && !support.is(Blocks.COBBLESTONE) && !support.is(Blocks.COBBLED_DEEPSLATE)) return false;
        var surface = surface(floor, support);
        if (surface == Surface.REFUSE) return false;
        // Check the column vertically from the lip. A ray through one side of
        // an opening alone is no guarantee of headroom or a way back up.
        failure = "headroom";
        for (int y = rim.getY() + 1; y > floor.getY(); y--) {
            var pos = bottom.atY(y);
            var view = Sight.soil(p, Vec3.atCenterOf(pos));
            if (view == null || view.getType() != HitResult.Type.MISS
                    || !Protection.permits(p, pos) || Place.occupied(p, pos)) return false;
            var state = p.level().getBlockState(pos);
            if (!state.isAir() && (!pos.equals(bottom) || !state.is(Blocks.SHORT_GRASS))) return false;
        }
        if (surface == Surface.LIFT) {
            failure = "escape step";
            if (!p.isWithinBlockInteractionRange(floor, 0)) return false;
            lifting = floor;
            step = new SchematicBreak(claims, floor).only(support);
        } else footing = floor.above();
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 360 || !p.isAlive() || p.isOnFire() || p.isInLiquid()) return Outcome.FAILED;
        if (step != null) {
            if (lifting != null && (!ownsDirt.test(lifting) || !p.onGround() || !rim.equals(p.blockPosition())
                    || Place.occupied(p, lifting.above()))) return Outcome.FAILED;
            var pos = bottom.above(placed);
            if (step instanceof Pillar pillar && pillar.placed() == 0 && (!Protection.permits(p, pos)
                    || !Protection.permits(p, pos.below()) || !claims.acquire(p, pos, this)
                    || !claims.acquire(p, pos.below(), this))) return Outcome.FAILED;
            var result = step.tick(p);
            if (step instanceof SchematicBreak cut && p.level().getBlockState(cut.position()).isAir()) {
                removed.accept(cut.position());
                lifting = null;
                step.stop(p);
                step = null;
                return Outcome.RUNNING;
            }
            if (step instanceof Pillar pillar && pillar.placed() == 1) {
                // Pillar already checked the server block and the inventory delta.
                paid.accept(pos);
                placed++;
                result = Outcome.SUCCESS;
            }
            if (result != Outcome.SUCCESS) return result;
            step.stop(p);
            step = null;
        }
        var next = bottom.above(placed);
        if (next.getY() > top.getY()) return Outcome.SUCCESS;
        if (!p.onGround()) return Outcome.RUNNING;
        if (entered) {
            var under = p.blockPosition().below();
            if (supports.contains(under) && under.getY() >= next.getY()) {
                var state = p.level().getBlockState(under);
                if (!state.is(Blocks.COBBLESTONE) && !state.is(Blocks.COBBLED_DEEPSLATE)
                        || !Sight.sees(p, under)) return Outcome.FAILED;
                step = new SchematicBreak(claims, under).only(state);
                return Outcome.RUNNING;
            }
            if (!p.blockPosition().equals(next)) return Outcome.FAILED;
            var here = p.level().getBlockState(next);
            if (here.is(Blocks.SHORT_GRASS)) {
                // The landing check sees ground through a tuft. Clear it with
                // a real, close-range crosshair hit before the first jump.
                failure = "tuft";
                step = new SchematicBreak(claims, next).only(here);
                return Outcome.RUNNING;
            }
            if (!here.isAir()) return Outcome.FAILED;
            failure = "jump";
            step = Pillar.dirt(next, 1);
            return Outcome.RUNNING;
        }
        failure = "lip";
        if (!p.blockPosition().equals(rim) || ++peeks > 40 || p.hurtTime > 0
                || !safeDrop(p.getHealth(), (int) Math.ceil(p.getY()) - bottom.getY())
                || Progression.count(p, Items.DIRT) < top.getY() - bottom.getY() + 1) return Outcome.FAILED;
        var input = Survival.inputs(p);
        input.setSneaking(true);
        var edge = Vec3.atBottomCenterOf(rim).lerp(Vec3.atBottomCenterOf(bottom.atY(rim.getY())), .44);
        var gap = edge.subtract(p.position());
        if (gap.horizontalDistance() > .045) {
            EndMove.steer(p, gap, (float) Math.min(.7, gap.horizontalDistance() * 6));
            return Outcome.RUNNING;
        }
        input.stopMovement();
        // Approach a covered gap the same way as an open one. Only lift
        // already verified soil, looking again after each individual cut.
        if (!lids.isEmpty()) {
            failure = "lid";
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(bottom), 10, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP)
                return Outcome.FAILED;
            var lid = hit.getBlockPos();
            if (lids.contains(lid)) {
                if (!p.isWithinBlockInteractionRange(lid, 0) || !Protection.permits(p, lid)
                        || Place.occupied(p, lid.above()) || !p.level().getBlockState(lid.above()).isAir())
                    return Outcome.FAILED;
                var soil = p.level().getBlockState(lid);
                if (!soil.is(Blocks.DIRT) && !soil.is(Blocks.GRASS_BLOCK)) return Outcome.FAILED;
                step = new SchematicBreak(claims, lid).only(soil);
                return Outcome.RUNNING;
            }
        }
        if (!landing(p)) return Outcome.FAILED;
        if (lifting != null) return Outcome.RUNNING; // survey the new surface after the cut
        failure = "step";
        input.setSneaking(false);
        entered = true;
        step = new Nudge(footing);
        return Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (step != null) step.stop(p);
        claims.release(this);
        release.run();
        Survival.inputs(p).stopMovement();
        Survival.inputs(p).setSneaking(false);
    }

    @Override public String detail() { return "filling the hillside at " + bottom.toShortString(); }
}
