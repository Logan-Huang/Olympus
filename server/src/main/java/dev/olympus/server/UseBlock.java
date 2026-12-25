package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class UseBlock {
    private UseBlock() {}

    // A low plant can obscure the middle of a furnace but leave its top exposed.
    // Use the same outline and authoritative crosshair checks at both points.
    private static Vec3 furnaceTop(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).add(0, 0.96, 0);
    }

    static boolean seesFurnaceTop(EntityPlayerMPFake player, BlockPos pos) {
        return Sight.hits(Sight.ray(player, furnaceTop(pos)), pos);
    }

    static BlockHitResult aim(EntityPlayerMPFake player, BlockPos pos, boolean furnace) {
        var hit = Sight.aim(player, pos, Vec3.atCenterOf(pos));
        return hit == null && furnace ? Sight.aim(player, pos, furnaceTop(pos)) : hit;
    }

    static boolean open(EntityPlayerMPFake player, BlockPos pos, Block expected) {
        if (expected != Blocks.CRAFTING_TABLE && expected != Blocks.FURNACE && expected != Blocks.CHEST
                && expected != Blocks.BARREL && expected != Blocks.ENCHANTING_TABLE && expected != Blocks.BREWING_STAND
                && expected != Blocks.STONECUTTER)
            return false;
        if (player.containerMenu != player.inventoryMenu || player.isUsingItem() || player.isShiftKeyDown()
                || !player.onGround() || !player.isAlive()) return false;
        var hit = aim(player, pos, expected == Blocks.FURNACE);
        if (hit == null || !player.level().getBlockState(pos).is(expected)) return false;
        click(player, hit);
        return player.containerMenu != player.inventoryMenu && player.containerMenu.stillValid(player);
    }

    static void click(EntityPlayerMPFake player, BlockHitResult hit) {
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
    }

    /** With a shield equipped vanilla reserves normal use for blocking.
     * Sneak only for the shovel, hoe or axe action and preserve prior input. A door would only swing. */
    static void transform(EntityPlayerMPFake player, BlockHitResult hit) {
        var block = player.level().getBlockState(hit.getBlockPos()).getBlock();
        boolean sneak = !player.isShiftKeyDown()
                && (player.getOffhandItem().has(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS)
                || block instanceof net.minecraft.world.level.block.DoorBlock || block instanceof net.minecraft.world.level.block.TrapDoorBlock);
        if (sneak) Survival.inputs(player).setSneaking(true);
        try {
            click(player, hit);
        } finally {
            if (sneak) Survival.inputs(player).setSneaking(false);
        }
    }
}
