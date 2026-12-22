package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/** Shared Nether-job safety: which jobs hold their own fight and footing, and wearing gold among piglins. */
final class NetherSafety {
    private NetherSafety() {}

    /**
     * Generic reflex movement (fight, defend, retreat, cover and recovery search) is not lava-safe. In the Nether
     * the blaze hunter and quartz collector return along their own checked trails. Meals still apply.
     */
    static boolean guarded(String skill, ServerPlayer player) {
        return player.level().dimension() == Level.NETHER && (skill.equals("blaze_rods") || skill.equals("quartz"));
    }

    static boolean gold(ServerPlayer player) { return PiglinAi.isWearingSafeArmor(player); }

    /** Any fire block touching the body. The feet cell alone misses fire beside a fence or in a corner. */
    static boolean touchingFire(ServerPlayer player) {
        var box = player.getBoundingBox().inflate(0.05, 0, 0.05);
        for (var pos : net.minecraft.core.BlockPos.betweenClosed(net.minecraft.core.BlockPos.containing(box.minX, box.minY, box.minZ),
                net.minecraft.core.BlockPos.containing(box.maxX, box.maxY, box.maxZ)))
            if (player.level().getBlockState(pos).is(net.minecraft.tags.BlockTags.FIRE)) return true;
        return false;
    }

    private static boolean goldPiece(ItemStack stack) {
        return stack.is(Items.GOLDEN_HELMET) || stack.is(Items.GOLDEN_CHESTPLATE) || stack.is(Items.GOLDEN_LEGGINGS)
                || stack.is(Items.GOLDEN_BOOTS);
    }

    static boolean carriesGold(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (goldPiece(inventory.getItem(i))) return true;
        return false;
    }

    /**
     * Put on one carried gold piece with a single verified click: into its empty slot, or swapped through the
     * hotbar with the piece worn there. A cursed or locked slot is left alone.
     */
    static boolean wearGold(EntityPlayerMPFake p) {
        if (gold(p)) return true;
        var menu = p.inventoryMenu;
        var inventory = p.getInventory();
        if (p.containerMenu != menu || !MenuActions.canUseMenu(p) || !menu.getCarried().isEmpty()) return false;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (!goldPiece(stack) || stack.getCount() != 1) continue;
            var part = p.getEquipmentSlotForItem(stack);
            if (part.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) continue;
            var piece = stack.copy();
            for (var slot : menu.slots) {
                if (slot.container != inventory || Inventory.EQUIPMENT_SLOT_MAPPING.get(slot.getContainerSlot()) != part) continue;
                if (!slot.mayPlace(piece) || slot.hasItem() && !slot.mayPickup(p)) break;
                if (!slot.hasItem()) {
                    var source = menu.findSlot(inventory, i);
                    if (source.isEmpty()) break;
                    MenuActions.click(p, source.getAsInt(), 0, ContainerInput.QUICK_MOVE);
                } else {
                    if (!Craft.select(p, i)) break;
                    MenuActions.click(p, slot.index, inventory.getSelectedSlot(), ContainerInput.SWAP);
                }
                return ItemStack.matches(piece, p.getItemBySlot(part)) && gold(p);
            }
        }
        return false;
    }
}
