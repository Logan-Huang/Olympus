package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Break one block in the End with the ordinary start, swing and finish packets, using the best tool the
 * agent carries. Only plain terrain, city stone and the agent's own blocks. Never containers, portals,
 * bedrock or obsidian.
 */
final class EndCut implements Skill {
    private final BlockPos pos;
    private final Vec3 point;
    private BlockState seen;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private int ticks;
    private String detail;

    EndCut(BlockPos pos, Vec3 point) {
        this.pos = pos.immutable();
        this.point = point;
        detail = "cut " + pos.toShortString();
    }

    /** Aim at the face of {@code pos} that is turned toward {@code eye}. */
    static Vec3 face(BlockPos pos, Vec3 eye) {
        var center = Vec3.atCenterOf(pos);
        var delta = eye.subtract(center);
        var axis = Math.abs(delta.x) >= Math.abs(delta.y) && Math.abs(delta.x) >= Math.abs(delta.z) ? Direction.Axis.X
                : Math.abs(delta.y) >= Math.abs(delta.z) ? Direction.Axis.Y : Direction.Axis.Z;
        var face = Direction.fromAxisAndDirection(axis, delta.get(axis) > 0
                ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE);
        return center.add(face.getUnitVec3().scale(0.499));
    }

    static boolean cuttable(BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || state.is(Blocks.BEDROCK) || state.is(Blocks.OBSIDIAN)
                || state.is(Blocks.END_PORTAL_FRAME) || state.is(Blocks.END_GATEWAY) || state.is(Blocks.END_PORTAL)
                || state.is(Blocks.CRYING_OBSIDIAN) || state.is(BlockTags.SHULKER_BOXES)
                || !state.getFluidState().isEmpty()) return false;
        float hardness = state.getBlock().defaultDestroyTime();
        return hardness >= 0 && hardness <= 5;
    }

    /** Owned plain blocks a player would use to bridge, End stone first. Never falling blocks or valuables. */
    static int material(EntityPlayerMPFake player) {
        var inventory = player.getInventory();
        int best = -1, rank = Integer.MAX_VALUE;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            int r = rank(stack);
            if (r < rank) {
                rank = r;
                best = i;
            }
        }
        return best;
    }

    static int blocks(EntityPlayerMPFake player) {
        int count = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = player.getInventory().getItem(i);
            if (rank(stack) < Integer.MAX_VALUE) count += stack.getCount();
        }
        return count;
    }

    private static int rank(ItemStack stack) {
        if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !(stack.getItem() instanceof BlockItem item))
            return Integer.MAX_VALUE;
        var block = item.getBlock();
        if (block instanceof FallingBlock) return Integer.MAX_VALUE;
        if (stack.is(Items.END_STONE)) return 0;
        if (stack.is(Items.COBBLESTONE) || stack.is(Items.COBBLED_DEEPSLATE) || stack.is(Items.NETHERRACK)) return 1;
        if (stack.is(Items.DIRT) || stack.is(Items.STONE) || stack.is(Items.DEEPSLATE) || stack.is(Items.BLACKSTONE)
                || stack.is(Items.ANDESITE) || stack.is(Items.DIORITE) || stack.is(Items.GRANITE) || stack.is(Items.TUFF))
            return 2;
        if (stack.is(Items.PURPUR_BLOCK) || stack.is(Items.END_STONE_BRICKS)) return 3;
        if (block.defaultBlockState().is(BlockTags.PLANKS)) return 4;
        return Integer.MAX_VALUE;
    }

    private static int toolFor(EntityPlayerMPFake player, BlockState state) {
        var inventory = player.getInventory();
        int best = -1;
        float speed = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || state.requiresCorrectToolForDrops() && !stack.isCorrectToolForDrops(state)) continue;
            // Keep a nearly broken tool for the trip home rather than snapping it.
            if (stack.isDamageableItem() && stack.getMaxDamage() - stack.getDamageValue() <= 2) continue;
            float s = stack.getDestroySpeed(state);
            if (s > speed) {
                speed = s;
                best = i;
            }
        }
        if (best < 0 && !state.requiresCorrectToolForDrops()) best = inventory.getFreeSlot();
        return best;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 240 || !player.isAlive() || player.containerMenu != player.inventoryMenu || player.isPassenger()
                || !Protection.permits(player, pos)) return fail("unsafe cut");
        var current = player.level().getBlockState(pos);
        if (seen == null) {
            if (!cuttable(current)) return fail("not a block to cut");
            seen = current;
        }
        var hit = Sight.aim(player, pos, point);
        if (hit == null) return fail("cannot aim at " + pos.toShortString());
        if (current != seen) return fail("block changed");
        if (side == null) {
            int slot = toolFor(player, seen);
            if (slot < 0 || !Craft.select(player, slot)) return fail("need a pickaxe");
            tool = player.getMainHandItem().copy();
            side = hit.getDirection();
            boolean instant = seen.getDestroyProgress(player, player.level(), pos) >= 1;
            send(player, Action.START_DESTROY_BLOCK);
            if (instant) {
                player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
                side = null;
                return verify(player);
            }
        } else {
            if (!ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) return fail("tool changed");
            float speed = seen.getDestroyProgress(player, player.level(), pos);
            if (!Float.isFinite(speed) || speed <= 0) return fail("unbreakable");
            progress += speed;
        }
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        if (progress < 1) {
            detail = "cutting " + pos.toShortString();
            return Outcome.RUNNING;
        }
        send(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        return verify(player);
    }

    private Outcome verify(EntityPlayerMPFake player) {
        if (!player.level().getBlockState(pos).isAir()) return fail("break rejected");
        detail = "cut " + pos.toShortString();
        return Outcome.SUCCESS;
    }

    private void send(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, side, 0));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        if (side != null && !player.isRemoved()) send(player, Action.ABORT_DESTROY_BLOCK);
        side = null;
        progress = 0;
    }
}
