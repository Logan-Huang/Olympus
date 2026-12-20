package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/**
 * The player's own elytra and rockets. Swaps go through the vanilla inventory menu one click per tick, the same way
 * a player presses a number key over the chest slot. Only plain rockets are flown: a rocket with stars explodes.
 */
final class Wings {
    private Wings() {}

    /**
     * Vanilla wings with flight left. Wear, enchantments and anvil cost are ordinary on wings in use. Renamed or
     * otherwise changed wings stay the owner's, and so do wings bound to the chest slot for good.
     */
    static boolean glider(ItemStack stack) {
        if (stack.isEmpty() || !stack.has(DataComponents.GLIDER) || stack.nextDamageWillBreak()
                || !BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minecraft")) return false;
        return stack.getComponentsPatch().forget(type -> type == DataComponents.DAMAGE || type == DataComponents.ENCHANTMENTS
                || type == DataComponents.REPAIR_COST).isEmpty()
                && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE);
    }

    static boolean wearing(EntityPlayerMPFake player) { return glider(player.getItemBySlot(EquipmentSlot.CHEST)); }

    /** Gliding ticks left on the worn elytra, or on the best carried one when none is worn. */
    static int ticksLeft(EntityPlayerMPFake player, int flightTicks) {
        var worn = player.getItemBySlot(EquipmentSlot.CHEST);
        if (glider(worn)) return GlidePhysics.ticksLeft(worn.getMaxDamage(), worn.getDamageValue(), flightTicks);
        int slot = carried(player);
        if (slot < 0) return 0;
        var stack = player.getInventory().getItem(slot);
        return GlidePhysics.ticksLeft(stack.getMaxDamage(), stack.getDamageValue(), 0);
    }

    /** Inventory slot of the carried elytra with the most flight left. */
    static int carried(EntityPlayerMPFake player) {
        var inventory = player.getInventory();
        int best = -1, left = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (!glider(stack)) continue;
            int remaining = stack.getMaxDamage() - stack.getDamageValue();
            if (remaining > left) {
                best = i;
                left = remaining;
            }
        }
        return best;
    }

    /** A vanilla rocket of any flight duration with no stars. Anything else on it, such as a name, is the owner's. */
    static boolean plainRocket(ItemStack stack) {
        if (!stack.is(Items.FIREWORK_ROCKET) || !stack.getComponentsPatch().forget(type -> type == DataComponents.FIREWORKS).isEmpty())
            return false;
        var fireworks = stack.get(DataComponents.FIREWORKS);
        return fireworks == null || fireworks.explosions().isEmpty();
    }

    /** Flight duration of a rocket: the gunpowder in it. */
    static int flight(ItemStack stack) {
        var fireworks = stack.get(DataComponents.FIREWORKS);
        return fireworks == null ? 1 : fireworks.flightDuration();
    }

    static int rockets(EntityPlayerMPFake player) {
        int count = 0;
        var inventory = player.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (plainRocket(stack)) count += stack.getCount();
        }
        if (plainRocket(player.getOffhandItem())) count += player.getOffhandItem().getCount();
        return count;
    }

    /**
     * Hold plain rockets in the main hand, the shortest burn first: it is the easiest to steer with. Returns whether
     * they are there now.
     */
    static boolean holdRockets(EntityPlayerMPFake player) {
        var inventory = player.getInventory();
        int best = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (plainRocket(stack) && (best < 0 || flight(stack) < flight(inventory.getItem(best)))) best = i;
        }
        var held = player.getMainHandItem();
        if (plainRocket(held) && (best < 0 || flight(held) <= flight(inventory.getItem(best)))) return true;
        return best >= 0 && Craft.select(player, best) && plainRocket(player.getMainHandItem());
    }

    /** Put on a carried elytra, trading places with any chestplate. One menu operation. */
    static boolean wear(EntityPlayerMPFake player) {
        if (wearing(player)) return true;
        int slot = carried(player);
        return slot >= 0 && swapChest(player, slot);
    }

    /** After a flight, put the best carried plain chestplate back on. One menu operation. */
    static boolean restore(EntityPlayerMPFake player) {
        if (!player.getItemBySlot(EquipmentSlot.CHEST).has(DataComponents.GLIDER)) return true;
        var inventory = player.getInventory();
        int best = -1;
        double armor = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || stack.getCount() != 1 || player.getEquipmentSlotForItem(stack) != EquipmentSlot.CHEST
                    || stack.has(DataComponents.GLIDER)) continue;
            var attributes = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            double value = attributes.compute(Attributes.ARMOR, 0, EquipmentSlot.CHEST);
            if (value > armor) {
                armor = value;
                best = i;
            }
        }
        return best < 0 || swapChest(player, best);
    }

    private static boolean swapChest(EntityPlayerMPFake player, int inventorySlot) {
        var menu = player.inventoryMenu;
        if (player.containerMenu != menu || !MenuActions.canUseMenu(player) || menu.getResultSlot().hasItem()
                || menu.getInputGridSlots().stream().anyMatch(Slot::hasItem)) return false;
        var incoming = player.getInventory().getItem(inventorySlot).copy();
        if (!Craft.select(player, inventorySlot) || !ItemStack.matches(incoming, player.getMainHandItem())) return false;
        var inventory = player.getInventory();
        for (var target : menu.slots) {
            if (target.container != inventory || Inventory.EQUIPMENT_SLOT_MAPPING.get(target.getContainerSlot()) != EquipmentSlot.CHEST)
                continue;
            var outgoing = target.getItem().copy();
            if (!target.mayPlace(incoming) || target.hasItem() && !target.mayPickup(player)) return false;
            MenuActions.click(player, target.index, inventory.getSelectedSlot(), ContainerInput.SWAP);
            return ItemStack.matches(incoming, player.getItemBySlot(EquipmentSlot.CHEST))
                    && ItemStack.matches(outgoing, player.getMainHandItem());
        }
        return false;
    }
}
