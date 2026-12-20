package dev.olympus.server;

import java.util.Comparator;
import java.util.List;

/** What is worth carrying home from an End city or ship when bags are short. Higher first. */
final class EndLoot {
    record Offer(int slot, String item, int count, boolean enchanted) {}

    private EndLoot() {}

    static int score(String item, boolean enchanted) {
        int base = switch (item) {
            case "elytra" -> 1000;
            case "dragon_head" -> 400;
            case "diamond_chestplate", "diamond_leggings", "diamond_helmet", "diamond_boots",
                 "diamond_sword", "diamond_pickaxe", "diamond_shovel" -> 300;
            case "diamond" -> 260;
            case "emerald" -> 160;
            case "spire_armor_trim_smithing_template" -> 150;
            case "iron_chestplate", "iron_leggings", "iron_helmet", "iron_boots",
                 "iron_sword", "iron_pickaxe", "iron_shovel" -> 120;
            case "gold_ingot" -> 110;
            case "iron_ingot" -> 100;
            case "saddle" -> 90;
            case "diamond_horse_armor" -> 85;
            case "golden_horse_armor", "iron_horse_armor" -> 60;
            case "item_frame" -> 40;
            case "ender_pearl" -> 70;
            case "beetroot_seeds" -> 5;
            default -> 20;
        };
        return base + (enchanted ? 200 : 0);
    }

    /** Offers by descending value. Equal values keep the container order. */
    static List<Offer> order(List<Offer> offers) {
        return offers.stream().sorted(Comparator.comparingInt((Offer o) -> -score(o.item(), o.enchanted()))
                .thenComparingInt(Offer::slot)).toList();
    }

    /** Whether to bother taking this when only {@code freeSlots} remain. Junk waits for room. */
    static boolean worth(Offer offer, int freeSlots) {
        int value = score(offer.item(), offer.enchanted());
        return freeSlots > 4 || value >= 100 || freeSlots > 1 && value >= 60;
    }
}
