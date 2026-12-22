package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DropPriorityTest {
    @Test void looseEnchantingSuppliesStayBelowTheMiningInterruptionThreshold() {
        for (var item : java.util.List.of("obsidian", "lapis_lazuli", "lapis_block")) {
            assertFalse(DropPriority.interruptsMining(item, false));
            assertTrue(DropPriority.value(item, false) > DropPriority.value("cobblestone", false));
            assertTrue(TransferPlan.allowed(item));
            assertFalse(TransferPlan.allowed("reserved:minecraft:" + item));
        }
    }

    @Test void aMinerPackingForDepartureCanLeaveLeafDropsForOtherResidents() {
        for (var item : java.util.List.of("stick", "oak_sapling", "dirt", "wheat_seeds"))
            assertFalse(DropPriority.interruptsMining(item, false));
        for (var item : java.util.List.of("oak_log", "oak_planks", "diamond", "iron_pickaxe", "raw_iron", "coal"))
            assertTrue(DropPriority.interruptsMining(item, false));
        assertTrue(DropPriority.interruptsMining("bread", true));
    }

    @Test void equipmentAndGemsComeBeforeOrdinarySupplies() {
        assertTrue(DropPriority.value("diamond", false) > DropPriority.value("iron_pickaxe", false));
        assertTrue(DropPriority.value("netherite_boots", false) > DropPriority.value("oak_log", false));
        assertTrue(DropPriority.value("iron_chestplate", false) > DropPriority.value("coal", false));
        assertTrue(DropPriority.value("bread", true) > DropPriority.value("coal", false));
        assertTrue(DropPriority.value("iron_ingot", false) > 0);
    }

    @Test void finishTheWholePileIncludingCommonBlocksAndMobDrops() {
        for (var name : java.util.List.of("dirt","cobblestone","rotten_flesh","leaf_litter","wheat_seeds","feather")) {
            assertTrue(DropPriority.value(name, false) > 0);
            assertTrue(DropPriority.value(name, false) < DropPriority.value("iron_axe", false));
        }
    }

    @Test void nobodyWalksUnarmedThroughTheNightForTimber() {
        assertFalse(DropPriority.setOut(true, false, false, 60));
        assertTrue(DropPriority.setOut(false, false, false, 60), "by day");
        assertTrue(DropPriority.setOut(true, true, false, 60), "behind a shield");
        assertTrue(DropPriority.setOut(true, false, true, 60), "for an iron pick");
        assertTrue(DropPriority.setOut(true, false, false, 12), "around the corner");
    }

    @Test void ironAndBetterIsHardWon() {
        for (var item : java.util.List.of("iron_pickaxe", "iron_ingot", "raw_iron", "shield", "diamond", "bow", "netherite_boots"))
            assertTrue(DropPriority.hardWon(item), item);
        for (var item : java.util.List.of("stone_axe", "wooden_sword", "oak_log", "beef", "cobblestone"))
            assertFalse(DropPriority.hardWon(item), item);
    }
}
