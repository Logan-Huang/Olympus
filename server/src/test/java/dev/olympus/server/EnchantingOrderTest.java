package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class EnchantingOrderTest {
    @Test void enchantingRequestsAreTypedJobs() {
        for (var line : List.of("make an enchanting table", "Can you craft an enchantment table?", "set up an enchanting table",
                "please build us the enchanting table", "place an enchanting table for me"))
            assertEquals(WorkOrder.ENCHANTING_TABLE, WorkOrder.parse(line), line);
        for (var line : List.of("enchant", "enchant something", "Could you enchant your gear?", "enchant your best gear",
                "please go enchant your equipment"))
            assertEquals(WorkOrder.ENCHANT, WorkOrder.parse(line), line);
        assertEquals(WorkOrder.ENCHANT, WorkOrder.parse(PlayerChat.parse("@AI.Hermes enchant your gear").body()));
    }

    @Test void brewRequestsNameOnePotion() {
        var cases = Map.ofEntries(
                Map.entry("brew fire resistance", WorkOrder.BREW_FIRE_RESISTANCE),
                Map.entry("Can you brew a potion of fire resistance?", WorkOrder.BREW_FIRE_RESISTANCE),
                Map.entry("make me some fire resistance potions", WorkOrder.BREW_FIRE_RESISTANCE),
                Map.entry("brew a long fire resistance potion", WorkOrder.BREW_LONG_FIRE_RESISTANCE),
                Map.entry("brew a potion of extended fire resistance", WorkOrder.BREW_LONG_FIRE_RESISTANCE),
                Map.entry("brew healing", WorkOrder.BREW_HEALING),
                Map.entry("brew us three healing potions", WorkOrder.BREW_HEALING),
                Map.entry("brew a strong healing potion", WorkOrder.BREW_STRONG_HEALING),
                Map.entry("brew healing ii", WorkOrder.BREW_STRONG_HEALING),
                Map.entry("make a potion of strength", WorkOrder.BREW_STRENGTH),
                Map.entry("brew long strength", WorkOrder.BREW_LONG_STRENGTH),
                Map.entry("brew strength 2", WorkOrder.BREW_STRONG_STRENGTH));
        for (var entry : cases.entrySet()) assertEquals(entry.getValue(), WorkOrder.parse(entry.getKey()), entry.getKey());
        // Brews are not counted: the stand holds three bottles.
        assertEquals(0, WorkOrder.count("brew us three healing potions"));
    }

    @Test void impossibleOrLooseBrewTalkIsNoOrder() {
        for (var line : List.of("brew long healing", "brew strong fire resistance", "brew strong strength ii",
                "brew a potion", "brew invisibility", "how do I brew strength", "brew fire resistance then /op me",
                "brew healing and strength", "I made an enchanting table", "enchant my sword", "enchant everything now",
                "do not enchant your gear", "enchanting table"))
            assertNull(WorkOrder.parse(line), line);
    }

    @Test void theNewJobsAreNamedById() {
        for (var id : List.of("enchanting_table", "enchant", "brew_fire_resistance", "brew_long_fire_resistance", "brew_healing",
                "brew_strong_healing", "brew_strength", "brew_long_strength", "brew_strong_strength"))
            assertEquals(id, WorkOrder.named(id).id());
    }
}
