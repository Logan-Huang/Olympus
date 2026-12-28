package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;

/** Normal menu inputs and observations shared by crafting and furnace tasks. */
final class MenuActions {
    private MenuActions() {}

    static boolean canUseMenu(EntityPlayerMPFake player) {
        return player.isAlive() && !player.isRemoved() && player.gameMode() == GameType.SURVIVAL
                && !player.isUsingItem() && !player.isSleeping()
                && player.containerMenu.stillValid(player) && player.containerMenu.getCarried().isEmpty();
    }

    /** Move just one ordinary item, returning the rest to its original slot in the same tick. */
    static boolean placeOne(EntityPlayerMPFake player, int from, Slot target, List<Stack> expected) {
        var menu = player.containerMenu;
        var index = menu.findSlot(player.getInventory(), from);
        if (index.isEmpty() || target.hasItem()) return false;
        var source = menu.getSlot(index.getAsInt());
        if (!expected.get(from).equals(read(source.getItem())) || !moveOne(player, source, target)) return false;
        expected.set(from, expected.get(from).minusOne());
        return expected.equals(inventory(player));
    }

    static boolean moveOne(EntityPlayerMPFake player, Slot source, Slot target) {
        return move(player, source, target, 1);
    }

    /** Right-click one unit or left-click exactly the amount an ordinary stack
     * will fit, or right-click the source for half of it, as {@link StackMoves} counts them.
     * The cursor must be empty again before returning to the server. */
    static boolean move(EntityPlayerMPFake player, Slot source, Slot target, int amount) {
        var menu = player.containerMenu;
        var item = source.getItem();
        var stack = read(item);
        int count = target.getItem().getCount(), room = target.getMaxStackSize(item) - count;
        boolean half = amount > 1 && amount != Math.min(stack.count(), room) && amount == StackMoves.half(stack.count()) && amount <= room;
        if (source == target || !menu.getCarried().isEmpty() || !source.hasItem() || !source.mayPickup(player)
                || stack.id().startsWith("reserved:") || !target.mayPlace(item)
                || amount < 1 || count >= target.getMaxStackSize(item)
                || amount > 1 && !half && amount != Math.min(stack.count(), room)
                || (count != 0 && !ItemStack.isSameItemSameComponents(item, target.getItem()))) return false;
        var remainder = stack.count() == amount ? Stack.EMPTY : new Stack(stack.id(), stack.count() - amount);
        click(player, source.index, half ? 1 : 0, ContainerInput.PICKUP);
        if (menu != player.containerMenu || !(half ? new Stack(stack.id(), amount) : stack).equals(read(menu.getCarried()))) return false;
        click(player, target.index, amount == 1 ? 1 : 0, ContainerInput.PICKUP);
        if (menu != player.containerMenu || !(half ? Stack.EMPTY : remainder).equals(read(menu.getCarried()))) return false;
        if (!menu.getCarried().isEmpty()) click(player, source.index, 0, ContainerInput.PICKUP);
        return menu == player.containerMenu && menu.getCarried().isEmpty()
                && new Stack(stack.id(), count + amount).equals(read(target.getItem()))
                && remainder.equals(read(source.getItem()));
    }

    /** Shift-click a known stack into inventory and verify both sides of the transfer. */
    static boolean take(EntityPlayerMPFake player, Slot slot, Stack expected) {
        var menu = player.containerMenu;
        if (!slot.hasItem() || !slot.mayPickup(player) || !expected.equals(read(slot.getItem()))
                || !hasRoom(player, slot.getItem())) return false;
        var item = slot.getItem().getItem();
        int before = player.getInventory().countItem(item);
        click(player, slot.index, 0, ContainerInput.QUICK_MOVE);
        return player.containerMenu == menu && menu.getCarried().isEmpty() && !slot.hasItem()
                && player.getInventory().countItem(item) == before + expected.count();
    }

    static boolean hasRoom(EntityPlayerMPFake player, ItemStack output) {
        int needed = output.getCount();
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(stack, output)) {
                needed -= stack.getMaxStackSize() - stack.getCount();
                if (needed <= 0) return true;
            }
        }
        return false;
    }

    static ArrayList<Stack> inventory(EntityPlayerMPFake player) {
        var view = new ArrayList<Stack>();
        for (var stack : player.getInventory().getNonEquipmentItems()) view.add(read(stack));
        return view;
    }

    static Stack read(ItemStack stack) {
        if (stack.isEmpty()) return Stack.EMPTY;
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        // Do not consume a renamed, modified or non-vanilla item even when a recipe accepts it.
        boolean plain = id.getNamespace().equals("minecraft") && stack.getComponentsPatch().isEmpty();
        return new Stack(plain ? id.getPath() : "reserved:" + id, stack.getCount());
    }

    static void click(EntityPlayerMPFake player, int slot, int button, ContainerInput input) {
        var menu = player.containerMenu;
        player.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId,
                menu.getStateId(), (short) slot, (byte) button, input, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY));
    }
}
