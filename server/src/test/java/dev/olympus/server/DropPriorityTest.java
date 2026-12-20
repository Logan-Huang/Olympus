package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DropPriorityTest {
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
}
