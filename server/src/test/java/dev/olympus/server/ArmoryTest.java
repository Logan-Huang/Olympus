package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class ArmoryTest {
    @Test void sharedStockPaysForArmorEvenIfTheMinerMakesAPickFirst() {
        var head = EnumSet.of(ArmorPlan.Part.HEAD);
        assertNull(ArmorPlan.diamonds(head, 0, 5, true));
        assertNull(ArmorPlan.diamonds(head, 1, 6, true));
        assertEquals(Map.of("diamond", 6), ArmorPlan.diamonds(head, 2, 6, true).materials());
        assertEquals(Map.of("diamond", 5), ArmorPlan.diamonds(head, 0, 5, false).materials());
        assertNull(ArmorPlan.diamonds(head, 5, 20, false));
        assertNull(ArmorPlan.diamonds(EnumSet.noneOf(ArmorPlan.Part.class), 0, 20, true));
    }

    @Test void spentPickCanUseSurplusWithoutTakingTheNextChestplate() {
        assertNull(ArmorPlan.replacement(0, 10));
        assertNull(ArmorPlan.replacement(2, 8));
        assertNull(ArmorPlan.replacement(3, 100));
        assertEquals(Map.of("diamond", 3), ArmorPlan.replacement(0, 11).materials());
        assertEquals(Map.of("diamond", 1), ArmorPlan.replacement(2, 9).materials());
    }

    @Test void takeOnlyEnoughMetalForTheNextPiece() {
        var open = EnumSet.allOf(ArmorPlan.Part.class);
        assertNull(ArmorPlan.need(open, "iron_ingot", 0, 3));
        assertEquals(Map.of("iron_ingot", 4), ArmorPlan.need(open,"iron_ingot",4,12).materials());
        assertEquals(Map.of("raw_iron", 3), ArmorPlan.need(open,"raw_iron",2,4).materials());
        open.remove(ArmorPlan.Part.CHEST);
        assertEquals(Map.of("diamond", 6), ArmorPlan.need(open,"diamond",1,30).materials());
        assertNull(ArmorPlan.need(open,"diamond",7,30));
        open.clear();
        assertNull(ArmorPlan.need(open,"diamond",0,64));
    }

    @Test void protectTheMiningPickAndCountOnlyMissingIngotsForSmelting() {
        var open = EnumSet.of(ArmorPlan.Part.LEGS, ArmorPlan.Part.CHEST);
        assertNull(ArmorPlan.armor(open, "iron", 1, 8, 3));
        assertEquals(new ArmorPlan.Order("iron_leggings","iron_ingot",6,0),
                ArmorPlan.armor(open, "iron", 1, 9, 3));
    }

    @Test void reserveOneIngotForAReadyShieldBeforeBuyingArmor() {
        var slots = EnumSet.allOf(ArmorPlan.Part.class);
        assertNull(ArmorPlan.need(slots, "iron_ingot", 0, 0, true));
        assertEquals(Map.of("iron_ingot", 1), ArmorPlan.need(slots, "iron_ingot", 0, 4, true).materials());
        assertEquals(Map.of("iron_ingot", 5), ArmorPlan.need(slots, "iron_ingot", 0, 5, true).materials());
        assertEquals(Map.of("iron_ingot", 9), ArmorPlan.need(slots, "iron_ingot", 0, 30, true).materials());
        assertEquals(Map.of("raw_iron", 1), ArmorPlan.need(slots, "raw_iron", 0, 2, true).materials());
        slots.clear();
        assertEquals(Map.of("iron_ingot", 1), ArmorPlan.need(slots, "iron_ingot", 0, 1, true).materials());
        assertNull(ArmorPlan.need(slots, "diamond", 0, 12, true));
    }

    @Test void completeOneFurnaceFromWitnessedStone() {
        assertNull(ArmorPlan.furnace(2, 3, 2));
        assertNull(ArmorPlan.furnace(8, 64, 64));
        assertEquals(Map.of("cobblestone", 6), ArmorPlan.furnace(2, 64, 0).materials());
        assertEquals(Map.of("cobbled_deepslate", 4), ArmorPlan.furnace(1, 3, 4).materials());
    }

    @Test void transferOnlyASurplusThatFundsOneNewPiece() {
        var slots = EnumSet.allOf(ArmorPlan.Part.class);
        assertEquals(0, ArmorPlan.surplus(slots, 27, 3));
        assertEquals(1, ArmorPlan.surplus(slots, 28, 3));
        assertEquals(0, ArmorPlan.contribution(slots, 0, 3, 0));
        assertEquals(0, ArmorPlan.contribution(slots, 0, 6, 3));
        assertEquals(7, ArmorPlan.contribution(slots, 0, 7, 3));
        assertEquals(6, ArmorPlan.contribution(slots, 2, 16, 0));
        assertEquals(0, ArmorPlan.contribution(slots, 4, 16, 0));
        assertEquals(0, ArmorPlan.contribution(EnumSet.noneOf(ArmorPlan.Part.class), 0, 16, 3));
    }
}
