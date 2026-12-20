package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WoodGiftTest {
    @Test void aLargeLoadNeedsFewerTripsWhileProtectingTheReserveAndCurrentNeed() {
        assertEquals(12, WoodGift.amount("oak_log", 64, 36, 0));
        assertEquals(10, WoodGift.amount("oak_log", 11, 36, 0));
        assertEquals(5, WoodGift.amount("oak_log", 17, 5, 0));
        assertEquals(24, WoodGift.amount("oak_planks", 64, 10, 40));
        assertEquals(15, WoodGift.amount("oak_planks", 19, 10, 40));
        assertEquals(13, WoodGift.amount("oak_planks", 64, 10, 13));
    }

    @Test void keepsAWorkingReserveAndNeverReplacesPostsWithBoards() {
        assertEquals(0, WoodGift.amount("spruce_log", 1, 4, 0));
        assertEquals(2, WoodGift.amount("spruce_log", 3, 4, 0));
        assertEquals(0, WoodGift.amount("spruce_planks", 31, 4, 0));
        assertEquals(3, WoodGift.amount("oak_planks", 7, 2, 4));
        assertEquals(4, WoodGift.amount("oak_planks", 64, 1, 40));
        assertEquals(0, WoodGift.amount("oak_log", 64, 0, 0));
    }

    @Test void refusesOtherItemsAndCustomOrReservedStacks() {
        for (String id : java.util.List.of("reserved:minecraft:oak_log", "mod:oak_planks",
                "stripped_oak_log", "oak_door", "diamond", "willow_log")) {
            assertEquals(0, WoodGift.amount(id, 64, 3, 12));
        }
    }
}
