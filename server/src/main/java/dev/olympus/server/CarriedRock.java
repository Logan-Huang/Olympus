package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/** Temporarily carry one ordinary stack in an empty offhand while making room in a mine.
 * Preserve the exact stack across a verified vanilla swap in each direction. */
final class CarriedRock {
    private ItemStack carried = ItemStack.EMPTY;

    boolean isEmpty() { return carried.isEmpty(); }

    boolean hold(EntityPlayerMPFake p, String rock) {
        return hold(p, rock, 64);
    }

    /** A ration may need the last slot even when every stone stack is partial. */
    boolean hold(EntityPlayerMPFake p, String rock, int count) {
        if (!carried.isEmpty() || !p.getOffhandItem().isEmpty() || !MenuActions.canUseMenu(p)
                || p.containerMenu != p.inventoryMenu || count <= 0 || count > 64) return false;
        var inv = p.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inv.getItem(i);
            if (stack.getCount() != count || !MenuActions.read(stack).id().equals(rock)) continue;
            int from = p.inventoryMenu.findSlot(inv, i).orElse(-1);
            if (from < 0 || !p.inventoryMenu.getSlot(from).mayPickup(p)) continue;
            var previous = stack.copy();
            MenuActions.click(p, from, Inventory.SLOT_OFFHAND, ContainerInput.SWAP);
            if (!inv.getItem(i).isEmpty() || !ItemStack.matches(previous, p.getOffhandItem())) return false;
            carried = previous;
            return true;
        }
        return false;
    }

    boolean restore(EntityPlayerMPFake p) {
        int free = p.getInventory().getFreeSlot();
        if (carried.isEmpty() || free < 0 || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu
                || !ItemStack.matches(carried, p.getOffhandItem())) return false;
        int to = p.inventoryMenu.findSlot(p.getInventory(), free).orElse(-1);
        if (to < 0 || !p.inventoryMenu.getSlot(to).mayPlace(carried)) return false;
        MenuActions.click(p, to, Inventory.SLOT_OFFHAND, ContainerInput.SWAP);
        if (!p.getOffhandItem().isEmpty() || !ItemStack.matches(carried, p.getInventory().getItem(free))) return false;
        carried = ItemStack.EMPTY;
        return true;
    }
}
