package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.MerchantOffer;

/** Inspect only the menu actually opened by this player. Buy exactly one book. */
record BookOffer(boolean purchased, boolean absent, boolean novice, String detail) {
    private static BookOffer rejected(String detail) {
        return new BookOffer(false, false, false, detail);
    }

    static boolean mending(ItemStack stack) {
        return stack.is(Items.ENCHANTED_BOOK) && EnchantmentHelper.getEnchantmentsForCrafting(stack)
                .keySet().stream().anyMatch(key -> key.is(Enchantments.MENDING));
    }

    static BookOffer visit(EntityPlayerMPFake p, Villager v, Claims claims, Skill owner) {
        int free = p.getInventory().getFreeSlot();
        if (free < 0 || !Craft.select(p, free)) return rejected("need a free hand and pack space");
        try {
            if (!TradeSight.interact(p, v, claims, owner) || !(p.containerMenu instanceof MerchantMenu menu))
                return rejected("librarian busy or out of reach");
            try {
                if (!MenuActions.canUseMenu(p) || menu.getSlot(0).hasItem() || menu.getSlot(1).hasItem())
                    return rejected("merchant inputs busy");
                var offers = menu.getOffers();
                for (int i = 0; i < offers.size(); i++) {
                    var offer = offers.get(i);
                    if (!mending(offer.getResult())) continue;
                    return buy(p, v, offer, i, menu, free);
                }
                return new BookOffer(false, true, menu.getTraderXp() == 0 && v.getVillagerData().level() == 1,
                        "no Mending offer");
            } finally {
                if (p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
            }
        } finally {
            claims.release(owner);
        }
    }

    private static BookOffer buy(EntityPlayerMPFake p, Villager v, MerchantOffer offer, int index,
                                 MerchantMenu menu, int free) {
        int price = offer.getCostA().getCount();
        if (offer.isOutOfStock()) return rejected("Mending sold out until restock");
        if (!MenuActions.read(offer.getCostA()).equals(new CraftPlan.Stack("emerald", price))
                || !MenuActions.read(offer.getCostB()).equals(new CraftPlan.Stack("book", 1))
                || price < 1 || price > 64 || offer.getResult().getCount() != 1)
            return rejected("nonstandard Mending price");
        var inventory = p.getInventory();
        int emeralds = Progression.count(p, Items.EMERALD);
        int books = Progression.count(p, Items.BOOK);
        if (emeralds < price || books < 1) return rejected("Mending costs " + price + " emeralds and one book");
        if (inventory.countItem(Items.EMERALD) != emeralds || inventory.countItem(Items.BOOK) != books)
            return rejected("keeping modified trade supplies");
        var destination = menu.findSlot(inventory, free);
        if (destination.isEmpty() || menu.getSlot(destination.getAsInt()).hasItem()) return rejected("need a free slot");
        var expected = offer.getResult().copy();
        p.connection.handleSelectTrade(new ServerboundSelectTradePacket(index));
        var output = menu.getSlot(2);
        if (p.containerMenu != menu || !MenuActions.canUseMenu(p) || !output.mayPickup(p)
                || !ItemStack.matches(output.getItem(), expected) || !offer.satisfiedBy(menu.getSlot(0).getItem(),
                        menu.getSlot(1).getItem()) || !TradeSight.visible(p, v) || EntityReach.aim(p, v) == null)
            return rejected("could not confirm the selected offer");
        // Shift-click can buy a whole batch. Lift a single result and put it in our empty slot.
        MenuActions.click(p, 2, 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !ItemStack.matches(menu.getCarried(), expected))
            return rejected("trade result unconfirmed");
        MenuActions.click(p, destination.getAsInt(), 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !menu.getCarried().isEmpty()
                || !ItemStack.matches(inventory.getItem(free), expected)) return rejected("book transfer unconfirmed");
        p.closeContainer();
        if (Progression.count(p, Items.EMERALD) != emeralds - price || Progression.count(p, Items.BOOK) != books - 1
                || !ItemStack.matches(inventory.getItem(free), expected)) return rejected("book or payment unconfirmed");
        return new BookOffer(true, false, false, "bought a Mending book for " + price + " emeralds and one book at "
                + v.blockPosition().toShortString());
    }
}
