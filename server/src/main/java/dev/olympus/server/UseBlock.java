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

    static boolean open(EntityPlayerMPFake player, BlockPos pos, Block expected) {
        if (expected != Blocks.CRAFTING_TABLE && expected != Blocks.FURNACE && expected != Blocks.CHEST
                && expected != Blocks.BARREL && expected != Blocks.ENCHANTING_TABLE && expected != Blocks.BREWING_STAND)
            return false;
        if (player.containerMenu != player.inventoryMenu || player.isUsingItem() || player.isShiftKeyDown()
                || !player.onGround() || !player.isAlive()) return false;
        var hit = Sight.aim(player, pos, Vec3.atCenterOf(pos));
        if (hit == null || !player.level().getBlockState(pos).is(expected)) return false;
        click(player, hit);
        return player.containerMenu != player.inventoryMenu && player.containerMenu.stillValid(player);
    }

    static void click(EntityPlayerMPFake player, BlockHitResult hit) {
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 0));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
    }

    /** With a shield equipped vanilla reserves normal use for blocking.
     * Sneak only for the shovel, hoe or axe action and preserve prior input. */
    static void transform(EntityPlayerMPFake player, BlockHitResult hit) {
        boolean sneak = !player.isShiftKeyDown()
                && player.getOffhandItem().has(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS);
        if (sneak) Survival.inputs(player).setSneaking(true);
        try {
            click(player, hit);
        } finally {
            if (sneak) Survival.inputs(player).setSneaking(false);
        }
    }
}
