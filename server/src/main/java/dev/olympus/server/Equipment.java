package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** Fill unoccupied equipment slots. Never remove worn gear or put an item on the cursor. */
final class Equipment implements Skill {
    private static final List<EquipmentSlot> ORDER = List.of(EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.HEAD, EquipmentSlot.FEET, EquipmentSlot.OFFHAND);

    /** Compare real vanilla defensive modifiers, preserving inventory order for exact ties. */
    record Rating(double armor, double toughness, double knockback, int durability) implements Comparable<Rating> {
        @Override public int compareTo(Rating other) {
            int result = Double.compare(armor, other.armor);
            if (result == 0) result = Double.compare(toughness, other.toughness);
            if (result == 0) result = Double.compare(knockback, other.knockback);
            if (result == 0) result = Integer.compare(durability, other.durability);
            return result;
        }
    }

    private record Move(EquipmentSlot part, int source, int target, Rating rating) {}
    private List<ItemStack> expected;
    private List<Move> moves;
    private int done;
    private Outcome outcome = Outcome.RUNNING;
    private String detail = "checking armor and shield";

    @Override public String detail() { return detail; }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        var menu = player.inventoryMenu;
        if (player.containerMenu != menu || !MenuActions.canUseMenu(player) || player.isPassenger()
                || !player.onGround() || player.isOnFire() || menu.getResultSlot().hasItem()
                || menu.getInputGridSlots().stream().anyMatch(Slot::hasItem)) return fail("inventory busy");
        if (moves == null) {
            moves = choose(player);
            if (moves.isEmpty()) return fail("no plain equipment for empty slots");
            expected = new ArrayList<>(menu.slots.size());
            for (Slot slot : menu.slots) expected.add(slot.getItem().copy());
        }
        var next = moves.get(done);
        var source = menu.getSlot(next.source());
        var target = menu.getSlot(next.target());
        if (!unchanged(player) || target.hasItem() || !player.getItemBySlot(next.part()).isEmpty()
                || !source.mayPickup(player) || !target.mayPlace(source.getItem())) {
            return fail("inventory changed");
        }

        // An offhand-key swap and an armor shift-click are each a single vanilla operation.
        if (next.part() == EquipmentSlot.OFFHAND) {
            MenuActions.click(player, next.source(), Inventory.SLOT_OFFHAND, ContainerInput.SWAP);
        } else {
            MenuActions.click(player, next.source(), 0, ContainerInput.QUICK_MOVE);
        }
        var item = expected.set(next.source(), ItemStack.EMPTY);
        expected.set(next.target(), item);
        if (!unchanged(player) || !ItemStack.matches(item, player.getItemBySlot(next.part()))) {
            return fail("equipment move unconfirmed");
        }
        done++;
        detail = moves.size() == 1 ? "equipped 1 item" : "equipped " + done + "/" + moves.size() + " items";
        if (done == moves.size()) outcome = Outcome.SUCCESS;
        return outcome;
    }

    private static List<Move> choose(EntityPlayerMPFake player) {
        var menu = player.inventoryMenu;
        var inventory = player.getInventory();
        var targets = new EnumMap<EquipmentSlot, Slot>(EquipmentSlot.class);
        for (Slot slot : menu.slots) {
            if (slot.container != inventory || slot.hasItem()) continue;
            var part = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot.getContainerSlot());
            if (part != null && ORDER.contains(part)) targets.put(part, slot);
        }
        var best = new EnumMap<EquipmentSlot, Move>(EquipmentSlot.class);
        for (int index = 0; index < Inventory.INVENTORY_SIZE; index++) {
            var stack = inventory.getItem(index);
            if (stack.getCount() != 1 || stack.isDamaged() || MenuActions.read(stack).id().startsWith("reserved:")) continue;
            var part = stack.is(Items.SHIELD) ? EquipmentSlot.OFFHAND : player.getEquipmentSlotForItem(stack);
            var target = targets.get(part);
            if (target == null || !target.mayPlace(stack)) continue;
            var attributes = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            double armor = attributes.compute(Attributes.ARMOR, 0, part);
            if (part == EquipmentSlot.OFFHAND ? !stack.is(Items.SHIELD) : armor <= 0) continue;
            var rating = new Rating(armor, attributes.compute(Attributes.ARMOR_TOUGHNESS, 0, part),
                    attributes.compute(Attributes.KNOCKBACK_RESISTANCE, 0, part), stack.getMaxDamage());
            var previous = best.get(part);
            if (previous != null && rating.compareTo(previous.rating()) <= 0) continue;
            var source = menu.findSlot(inventory, index);
            if (source.isPresent()) best.put(part, new Move(part, source.getAsInt(), target.index, rating));
        }
        return ORDER.stream().filter(best::containsKey).map(best::get).toList();
    }

    private boolean unchanged(EntityPlayerMPFake player) {
        var menu = player.inventoryMenu;
        if (player.containerMenu != menu || !menu.getCarried().isEmpty() || menu.slots.size() != expected.size()) return false;
        for (int i = 0; i < expected.size(); i++) {
            if (!ItemStack.matches(expected.get(i), menu.getSlot(i).getItem())) return false;
        }
        return true;
    }

    private Outcome fail(String reason) {
        detail = "equip stopped after " + done + (done == 1 ? " item, " : " items, ") + reason;
        return outcome = Outcome.FAILED;
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail("cancelled");
    }
}
