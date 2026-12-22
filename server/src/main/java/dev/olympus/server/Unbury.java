package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.FallingBlock;

/**
 * Sand or gravel has come down over the head. It suffocates in ten seconds, and it is right in front of the eyes: dig it
 * away. Around the legs it does no harm, but nobody walks out of it. Only the loose block the body is inside, never one
 * that belongs to a building.
 */
final class Unbury {
    private BlockPos digging;
    private float progress;
    private int slot = -1;
    private int held;

    /** @return whether sand or gravel has held the legs for half a second */
    boolean legs(EntityPlayerMPFake p, Claims claims) {
        var feet = p.blockPosition();
        boolean in = p.onGround() && Excavate.loose(p.level().getBlockState(feet)) && !claims.building(feet) && !claims.inYard(feet)
                && Protection.permits(p, feet) && p.containerMenu == p.inventoryMenu;
        held = in ? held + 1 : 0;
        return held > 10;
    }

    /** @return whether there is something to dig */
    boolean tick(EntityPlayerMPFake p, Claims claims) {
        var eyes = BlockPos.containing(p.getEyePosition());
        var head = held > 10 && !(p.level().getBlockState(eyes).getBlock() instanceof FallingBlock) ? p.blockPosition() : eyes;
        var state = p.level().getBlockState(head);
        if (!(state.getBlock() instanceof FallingBlock) || claims.building(head) || !Protection.permits(p, head)
                || p.containerMenu != p.inventoryMenu) {
            digging = null;
            return false;
        }
        if (!head.equals(digging) || p.getInventory().getSelectedSlot() != slot) {
            Craft.select(p, best(p, state));
            digging = head.immutable();
            slot = p.getInventory().getSelectedSlot();
            progress = 0;
            boolean instant = state.getDestroyProgress(p, p.level(), head) >= 1;
            send(p, Action.START_DESTROY_BLOCK, head);
            if (instant) digging = null;
        } else {
            progress += state.getDestroyProgress(p, p.level(), head);
            if (progress >= 1) {
                send(p, Action.STOP_DESTROY_BLOCK, head);
                digging = null;
            }
        }
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        return true;
    }

    private static int best(EntityPlayerMPFake p, net.minecraft.world.level.block.state.BlockState state) {
        int best = p.getInventory().getSelectedSlot();
        float speed = p.getInventory().getItem(best).getDestroySpeed(state);
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            float s = p.getInventory().getItem(i).getDestroySpeed(state);
            if (s > speed) {
                best = i;
                speed = s;
            }
        }
        return best;
    }

    private static void send(EntityPlayerMPFake p, Action action, BlockPos pos) {
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, pos, Direction.UP, 0));
    }
}
