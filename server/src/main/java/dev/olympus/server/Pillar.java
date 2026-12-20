package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Rise a few blocks in place the ordinary way: center on the cell, jump, and at the top of the jump place a
 * carried plain block on the seen top face below the feet. Checks the headroom by sight before every jump.
 */
final class Pillar implements Skill {
    private final BlockPos start;
    private final int rises;
    private int placed, ticks, jumpTicks;
    private boolean jumped;
    private String detail;

    Pillar(BlockPos start, int rises) {
        if (rises < 1 || rises > 4) throw new IllegalArgumentException("Pillar 1 to 4 blocks.");
        this.start = start.immutable();
        this.rises = rises;
        detail = "pillaring up " + rises;
    }

    /** Plain blocks a pillar may use, in order of preference. */
    static int material(EntityPlayerMPFake p) {
        for (var item : new net.minecraft.world.item.Item[]{Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.DIRT})
            for (int i = 0; i < 36; i++) {
                var stack = p.getInventory().getItem(i);
                if (stack.is(item) && stack.getComponentsPatch().isEmpty()) return i;
            }
        return -1;
    }

    static int blocks(EntityPlayerMPFake p) {
        return Progression.count(p, Items.COBBLESTONE) + Progression.count(p, Items.COBBLED_DEEPSLATE) + Progression.count(p, Items.DIRT);
    }

    int placed() { return placed; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        if (++ticks > 60 * rises + 60 || p.isInLiquid() || p.isOnFire()) return fail(p, "could not pillar up");
        var from = start.above(placed);
        if (placed >= rises) {
            input.stopMovement();
            return p.onGround() && p.getY() >= from.getY() - 0.01 ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (!jumped) {
            if (!p.onGround()) return Outcome.RUNNING;
            var delta = Vec3.atBottomCenterOf(from).subtract(p.position());
            if (Math.hypot(delta.x, delta.z) > 0.15 || p.getDeltaMovement().horizontalDistance() > 0.02) {
                input.setSneaking(true);
                EndMove.steer(p, delta, (float) Math.min(0.5, Math.hypot(delta.x, delta.z) * 3));
                return Outcome.RUNNING;
            }
            // The cell two above the feet must be seen open, or the jump hits the ceiling.
            var head = from.above(2);
            var look = Sight.ray(p, Vec3.atCenterOf(head), Sight.RANGE);
            if (look == null || look.getType() == HitResult.Type.BLOCK && look.getBlockPos().equals(head))
                return fail(p, "no headroom to pillar at " + from.toShortString());
            if (material(p) < 0) return fail(p, "out of blocks to pillar with");
            input.stopMovement();
            input.setSneaking(false);
            input.start(ActionType.JUMP, Action.once());
            jumped = true;
            jumpTicks = 0;
            return Outcome.RUNNING;
        }
        if (++jumpTicks > 14) return fail(p, "jump too low to place");
        if (p.getY() < from.getY() + 1.0) return Outcome.RUNNING;
        var support = from.below();
        var hit = Sight.aim(p, support, Vec3.atBottomCenterOf(from).add(0, -0.001, 0));
        if (hit == null || hit.getDirection() != Direction.UP) return Outcome.RUNNING;
        int slot = material(p);
        if (slot < 0) return fail(p, "out of blocks to pillar with");
        var block = ((BlockItem) p.getInventory().getItem(slot).getItem()).getBlock();
        if (!Craft.select(p, slot) || !p.mayUseItemAt(from, Direction.UP, p.getMainHandItem())) return fail(p, "cannot hold the block");
        int before = p.getInventory().countItem(block.asItem());
        UseBlock.click(p, hit);
        if (!p.level().getBlockState(from).is(block) || p.getInventory().countItem(block.asItem()) != before - 1)
            return fail(p, "placement unconfirmed at " + from.toShortString());
        placed++;
        jumped = false;
        detail = "pillared " + placed + "/" + rises;
        return Outcome.RUNNING;
    }

    private Outcome fail(EntityPlayerMPFake p, String why) {
        detail = why;
        Survival.inputs(p).stopMovement();
        Survival.inputs(p).setSneaking(false);
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        Survival.inputs(p).setSneaking(false);
    }
}
