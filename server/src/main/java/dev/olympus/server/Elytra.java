package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * Elytra ownership for flight planning. An elytra glides only while it has more than one durability point
 * left; it is mended with phantom membranes at an anvil or by Mending. The chestplate stays in the bag so
 * a fight can swap it back with one ordinary click.
 */
final class Elytra {
    private Elytra() {}

    /** Vanilla refuses to glide on an elytra with one durability point left. */
    static boolean usable(ItemStack stack) {
        return stack.is(Items.ELYTRA) && stack.getDamageValue() < stack.getMaxDamage() - 1;
    }

    static boolean worn(EntityPlayerMPFake player) { return usable(player.getItemBySlot(EquipmentSlot.CHEST)); }

    /** Inventory index of the least worn usable elytra in the bag, or -1. */
    static int carried(EntityPlayerMPFake player) {
        int best = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = player.getInventory().getItem(i);
            if (usable(stack) && (best < 0 || stack.getDamageValue() < player.getInventory().getItem(best).getDamageValue()))
                best = i;
        }
        return best;
    }

    /** For flight planners: does the agent have an elytra it could glide on now or after one swap? */
    static boolean available(EntityPlayerMPFake player) { return worn(player) || carried(player) >= 0; }

    /** Remaining glide durability of the worn or best carried elytra; zero without one. */
    static int durability(EntityPlayerMPFake player) {
        var stack = worn(player) ? player.getItemBySlot(EquipmentSlot.CHEST)
                : carried(player) >= 0 ? player.getInventory().getItem(carried(player)) : ItemStack.EMPTY;
        return stack.isEmpty() ? 0 : stack.getMaxDamage() - 1 - stack.getDamageValue();
    }

    /** Phantom membranes an anvil needs to fully mend it: each restores a quarter of its durability. */
    static int membranesToMend(ItemStack stack) {
        if (!stack.is(Items.ELYTRA) || !stack.isDamaged()) return 0;
        int quarter = stack.getMaxDamage() / 4;
        return Math.min(4, (stack.getDamageValue() + quarter - 1) / quarter);
    }

    /** The best chestplate in the bag by armor value, or -1. */
    static int chestplate(EntityPlayerMPFake player) {
        int best = -1;
        double armor = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = player.getInventory().getItem(i);
            if (player.getEquipmentSlotForItem(stack) != EquipmentSlot.CHEST || stack.is(Items.ELYTRA)) continue;
            double value = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
                    .compute(Attributes.ARMOR, 0, EquipmentSlot.CHEST);
            if (value > armor) {
                armor = value;
                best = i;
            }
        }
        return best;
    }

    /** Swap the elytra on (to fly) or the chestplate back on (to fight) with one inventory swap click. */
    static Skill wear(boolean flight) { return new Wear(flight); }

    private static final class Wear implements Skill {
        private final boolean flight;
        private String detail;

        Wear(boolean flight) {
            this.flight = flight;
            detail = flight ? "putting on the elytra" : "putting the chestplate back on";
        }

        @Override public Outcome tick(EntityPlayerMPFake actor) {
            if (flight ? worn(actor) : !actor.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)
                    && !actor.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) return done("already wearing it");
            var menu = actor.inventoryMenu;
            if (!MenuActions.canUseMenu(actor) || actor.containerMenu != menu || actor.isPassenger()
                    || actor.isFallFlying() || !actor.onGround()) return fail("not while busy or airborne");
            int source = flight ? carried(actor) : chestplate(actor);
            if (source < 0) return fail(flight ? "no usable elytra" : "no chestplate to wear");
            var inventory = actor.getInventory();
            var incoming = inventory.getItem(source).copy();
            var outgoing = actor.getItemBySlot(EquipmentSlot.CHEST).copy();
            for (var target : menu.slots) {
                if (target.container != inventory
                        || Inventory.EQUIPMENT_SLOT_MAPPING.get(target.getContainerSlot()) != EquipmentSlot.CHEST) continue;
                if (target.hasItem() && !target.mayPickup(actor) || !target.mayPlace(incoming) || !Craft.select(actor, source))
                    return fail("cannot swap the chest slot");
                MenuActions.click(actor, target.index, inventory.getSelectedSlot(), ContainerInput.SWAP);
                boolean swapped = ItemStack.matches(incoming, actor.getItemBySlot(EquipmentSlot.CHEST))
                        && ItemStack.matches(outgoing, actor.getMainHandItem());
                Olympus.LOG.info("event=elytra_swap agent={} flight={} ok={}", actor.getScoreboardName(), flight, swapped);
                return swapped ? done(flight ? "wearing the elytra" : "wearing the chestplate") : fail("swap unconfirmed");
            }
            return fail("no chest slot");
        }

        private Outcome done(String what) {
            detail = what;
            return Outcome.SUCCESS;
        }

        private Outcome fail(String what) {
            detail = what;
            return Outcome.FAILED;
        }

        @Override public String detail() { return detail; }

        @Override public void stop(EntityPlayerMPFake player) {}
    }
}
