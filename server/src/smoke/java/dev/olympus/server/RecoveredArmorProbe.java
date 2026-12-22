package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Disposable phase 90. Model Hermes picking up another resident's worn
 * armor, then helping a second player upgrade without stripping either one. */
final class RecoveredArmorProbe {
    private static final List<Item> GEAR = List.of(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE,
            Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS);
    private final ItemStack iron = damaged(Items.IRON_HELMET, 17);
    private final ItemStack named = damaged(Items.DIAMOND_HELMET, 61);
    private int ticks, next;
    private ArmorShare gift;
    private Skill receive;
    private ItemStack found;
    private int picked, dropped;

    private static ItemStack damaged(Item item, int wear) {
        var stack = new ItemStack(item);
        stack.setDamageValue(wear);
        return stack;
    }

    private static boolean carries(EntityPlayerMPFake player, ItemStack expected) {
        return player.getInventory().getNonEquipmentItems().stream().anyMatch(s -> ItemStack.matches(s, expected));
    }

    private void setup(EntityPlayerMPFake donor, EntityPlayerMPFake wearer) {
        var pos = Vec3.atBottomCenterOf(donor.blockPosition().east(4));
        donor.snapTo(pos, -90, 0);
        // The two agents can see each other from different terraces. The
        // donor still needs to climb and get level before dropping a piece.
        for (int x = 3; x <= 12; x++) for (int z = -2; z <= 2; z++)
            for (int y = 0; y < (x < 5 ? 1 : 2); y++)
                donor.level().setBlockAndUpdate(donor.blockPosition().offset(x, y, z),
                        net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
        wearer.snapTo(pos.add(2, 0, 0), 90, 0);
        donor.connection.resetPosition();
        wearer.connection.resetPosition();
        var pack = donor.getInventory();
        pack.clearContent();
        wearer.getInventory().clearContent();
        for (var item : GEAR) {
            var worn = damaged(item, 9);
            donor.setItemSlot(donor.getEquipmentSlotForItem(worn), worn);
        }
        wearer.setItemSlot(EquipmentSlot.HEAD, iron.copy());
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved"));
        pack.add(named.copy());
        var enchanted = damaged(Items.DIAMOND_HELMET, 29);
        enchanted.enchant(donor.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.PROTECTION), 1);
        pack.add(enchanted);
        var repaired = damaged(Items.DIAMOND_HELMET, 37);
        repaired.set(DataComponents.REPAIR_COST, 3);
        pack.add(repaired);
        pack.add(damaged(Items.DIAMOND_HELMET, named.getMaxDamage() - 1));
        pack.add(damaged(Items.DIAMOND_PICKAXE, 30));
        if (ArmorShare.hasOffer(donor)) throw new AssertionError("Offered equipped, reserved or spent gear");
    }

    boolean tick(EntityPlayerMPFake donor, EntityPlayerMPFake wearer) {
        if (++ticks == 1) setup(donor, wearer);
        if (ticks < 10) return false;
        if (ticks > 600) throw new AssertionError("Armor exchange timeout " + next);
        var item = GEAR.get(next);
        var slot = donor.getEquipmentSlotForItem(new ItemStack(item));
        if (!ItemStack.matches(donor.getItemBySlot(slot), damaged(item, 9)))
            throw new AssertionError("Donor lost worn armor");
        if (found == null) {
            found = damaged(item, 61 + next);
            picked = wearer.getStats().getValue(Stats.ITEM_PICKED_UP, item);
            dropped = donor.getStats().getValue(Stats.ITEM_DROPPED, item);
            if (!donor.level().addFreshEntity(new ItemEntity(donor.level(), donor.getX(), donor.getY() + .1,
                    donor.getZ(), found.copy(), 0, 0, 0))) throw new AssertionError("No salvage drop");
            return false;
        }
        if (gift == null) {
            if (!carries(donor, found) || !wearer.onGround()) return false;
            if (!ArmorShare.hasOffer(donor) || !MenuActions.read(found).id().startsWith("reserved:"))
                throw new AssertionError("Wear exception leaked or missing");
            if (next == 0) cancellation(donor, wearer);
            gift = ArmorShare.offer(donor, wearer, false);
            if (gift == null) throw new AssertionError("No offer for " + item);
            receive = gift.receive();
        }
        var result = gift.tick(donor);
        if (result == Skill.Outcome.RUNNING) {
            if (receive.tick(wearer) != Skill.Outcome.RUNNING) throw new AssertionError("Wearer left early");
            return false;
        }
        gift.stop(donor);
        if (result != Skill.Outcome.SUCCESS || receive.tick(wearer) != Skill.Outcome.SUCCESS)
            throw new AssertionError("Exchange failed " + gift.detail() + " slot=" + wearer.getItemBySlot(slot));
        receive.stop(wearer);
        if (donor.getStats().getValue(Stats.ITEM_DROPPED, item) != dropped + 1
                || wearer.getStats().getValue(Stats.ITEM_PICKED_UP, item) != picked + 1
                || !ItemStack.matches(found, wearer.getItemBySlot(slot)) || carries(donor, found)
                || !carries(wearer, iron) || !carries(donor, named) || ArmorShare.hasOffer(donor))
            throw new AssertionError("Gear or wear not conserved for " + item);
        Olympus.LOG.info("RECOVERED_ARMOR item={} wear={} dropped=1 picked=1 ironKept=true tick={}",
                item, found.getDamageValue(), ticks);
        gift = null;
        found = null;
        if (next == 0) {
            wearer.snapTo(Vec3.atBottomCenterOf(donor.blockPosition().east(10).above(2)), 90, 0);
            wearer.connection.resetPosition();
        }
        return ++next == GEAR.size();
    }

    private void cancellation(EntityPlayerMPFake donor, EntityPlayerMPFake wearer) {
        var request = new HandOver(wearer, "diamond_helmet", 1);
        if (request.tick(donor) != Skill.Outcome.FAILED || !carries(donor, found))
            throw new AssertionError("A normal request spent reserved gear");
        request.stop(donor);
        var trial = ArmorShare.offer(donor, wearer, false);
        if (trial == null) throw new AssertionError("Missing iron upgrade");
        trial.receive().stop(wearer);
        if (trial.tick(donor) != Skill.Outcome.FAILED || !carries(donor, found))
            throw new AssertionError("Threw canceled helmet");
        trial.stop(donor);
        var current = donor.getItemBySlot(EquipmentSlot.HEAD);
        trial = ArmorShare.offer(donor, wearer, false);
        donor.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        if (trial.tick(donor) != Skill.Outcome.FAILED || !carries(donor, found)
                || ArmorShare.offer(donor, wearer, false) != null)
            throw new AssertionError("Gave away only wearable helmet");
        trial.stop(donor);
        donor.setItemSlot(EquipmentSlot.HEAD, current);
        trial = ArmorShare.offer(donor, wearer, false);
        wearer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        if (trial.tick(donor) != Skill.Outcome.FAILED || !carries(donor, found)
                || ArmorShare.offer(donor, wearer, false) != null)
            throw new AssertionError("Duplicate delivery to equipped wearer");
        trial.stop(donor);
        wearer.setItemSlot(EquipmentSlot.HEAD, iron.copy());
        var source = donor.getInventory().getNonEquipmentItems().stream()
                .filter(s -> ItemStack.matches(s, found)).findFirst().orElseThrow();
        trial = ArmorShare.offer(donor, wearer, false);
        source.setDamageValue(4);
        if (trial.tick(donor) != Skill.Outcome.FAILED)
            throw new AssertionError("Replaced the agreed piece with a different helmet");
        trial.stop(donor);
        source.setDamageValue(found.getDamageValue());
    }
}
