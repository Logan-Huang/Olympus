package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Place one carried block by clicking a named face of a seen, sturdy support, as a player would. The click
 * is a real use packet from the agent's own inventory. Success requires the block in the cell and one item fewer.
 */
final class FacePlace implements Skill {
    /** Plain blocks a builder uses as scaffold or a frame corner. Never valuables or falling blocks. */
    static final List<Item> FILLER = List.of(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.DIRT, Items.NETHERRACK,
            Items.STONE, Items.DEEPSLATE, Items.ANDESITE, Items.DIORITE, Items.GRANITE, Items.TUFF, Items.BLACKSTONE);

    private final List<Item> materials;
    private final BlockPos target;
    private final BlockPos support;
    private final Direction face;
    private boolean wet;
    private int ticks;
    private String detail;

    FacePlace(List<Item> materials, BlockPos target, BlockPos support, Direction face) {
        if (!support.relative(face).equals(target)) throw new IllegalArgumentException("Support face must border the target");
        this.materials = List.copyOf(materials);
        this.target = target.immutable();
        this.support = support.immutable();
        this.face = face;
        detail = "place a block at " + target.toShortString();
    }

    BlockPos target() { return target; }

    static int slot(EntityPlayerMPFake player, List<Item> materials) {
        var inventory = player.getInventory();
        for (var item : materials) {
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                var stack = inventory.getItem(i);
                if (stack.is(item) && stack.getComponentsPatch().isEmpty() && stack.getItem() instanceof BlockItem) return i;
            }
        }
        return -1;
    }

    /** Fill an open cell against whatever side of it can be seen from here. Null when none can. */
    static FacePlace against(EntityPlayerMPFake player, BlockPos target) {
        return player.level().getBlockState(target).isAir() ? fill(player, target) : null;
    }

    /** The same, into water. The stone takes its place. */
    static FacePlace into(EntityPlayerMPFake player, BlockPos target) {
        if (!player.level().getBlockState(target).is(net.minecraft.world.level.block.Blocks.WATER)) return null;
        var filler = fill(player, target);
        if (filler != null) filler.wet = true;
        return filler;
    }

    private static FacePlace fill(EntityPlayerMPFake player, BlockPos target) {
        var level = player.level();
        if (slot(player, FILLER) < 0
                || player.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target))) return null;
        for (var side : Direction.values()) {
            var support = target.relative(side);
            var face = side.getOpposite();
            var state = level.getBlockState(support);
            if (!state.canBeReplaced() && state.isFaceSturdy(level, support, face) && aimFace(player, support, face) != null)
                return new FacePlace(FILLER, target, support, face);
        }
        return null;
    }

    static int count(EntityPlayerMPFake player, List<Item> materials) {
        int total = 0;
        var inventory = player.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.getComponentsPatch().isEmpty() && materials.stream().anyMatch(stack::is)) total += stack.getCount();
        }
        return total;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 40 || !player.isAlive() || player.isUsingItem() || player.isPassenger()
                || player.containerMenu != player.inventoryMenu) return fail("unsafe or busy");
        var level = player.level();
        if (!Protection.permits(player, target) || !Protection.permits(player, support)) return fail("protected");
        var current = level.getBlockState(target);
        if (!current.isAir() && !(current.canBeReplaced() && (current.getFluidState().isEmpty()
                || wet && current.is(net.minecraft.world.level.block.Blocks.WATER))))
            return fail("cell occupied at " + target.toShortString());
        var base = level.getBlockState(support);
        if (base.canBeReplaced() || !base.isFaceSturdy(level, support, face)) return fail("no support at " + support.toShortString());
        if (Place.occupied(player, target) || player.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target)))
            return fail("cell occupied by someone");
        var hit = aimFace(player, support, face);
        if (hit == null) {
            detail = "lining up on " + support.toShortString();
            return ticks < 6 ? Outcome.RUNNING : fail("cannot see the support face at " + support.toShortString());
        }
        int slot = slot(player, materials);
        if (slot < 0) return fail("material unavailable");
        Block block = ((BlockItem) player.getInventory().getItem(slot).getItem()).getBlock();
        if (!Craft.select(player, slot) || !player.mayUseItemAt(target, face, player.getMainHandItem()))
            return fail("cannot select or use material");
        int before = player.getInventory().countItem(block.asItem());
        var input = Survival.inputs(player);
        input.setSneaking(true);
        try {
            UseBlock.click(player, hit);
        } finally {
            input.setSneaking(false);
        }
        if (!level.getBlockState(target).is(block) || player.getInventory().countItem(block.asItem()) != before - 1)
            return fail("placement unconfirmed at " + target.toShortString());
        TrailWalk.shuts(player, target, wet ? "dam" : "face");
        TrailWalk.changed(level, target);
        detail = "placed " + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getPath()
                + " at " + target.toShortString();
        return Outcome.SUCCESS;
    }

    private static final double[] OFFSETS = {0, 0.2, -0.2, 0.38, -0.38};

    /**
     * Aim at any seen part of the face: a rim in front can hide its centre while a corner stays in view.
     * The face's centre comes first, then points across it.
     */
    static net.minecraft.world.phys.BlockHitResult aimFace(EntityPlayerMPFake player, BlockPos support, Direction face) {
        var center = Vec3.atCenterOf(support).add(face.getUnitVec3().scale(0.499));
        var axes = new Direction.Axis[2];
        int n = 0;
        for (var axis : Direction.Axis.values()) if (axis != face.getAxis()) axes[n++] = axis;
        for (double a : OFFSETS) for (double b : OFFSETS) {
            var point = center.add(offset(axes[0], a)).add(offset(axes[1], b));
            var hit = Sight.aim(player, support, point);
            if (hit != null && hit.getDirection() == face && hit.getBlockPos().equals(support)) return hit;
        }
        return null;
    }

    private static Vec3 offset(Direction.Axis axis, double amount) {
        return switch (axis) {
            case X -> new Vec3(amount, 0, 0);
            case Y -> new Vec3(0, amount, 0);
            case Z -> new Vec3(0, 0, amount);
        };
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    /** A click and its receipt are synchronous, so there is nothing to replay. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        ticks = 0;
        return true;
    }

    @Override public void stop(EntityPlayerMPFake player) {}
}
