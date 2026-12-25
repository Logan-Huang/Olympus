package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TrimTest {
    @Test void flowersAndLampsWaitForTheWalls() {
        for (var item : List.of("short_grass", "fern", "poppy", "oak_leaves", "oak_sapling", "moss_carpet", "red_carpet", "flower_pot", "white_bed",
                "lantern", "candle", "red_candle", "white_banner", "vine", "pink_petals")) assertTrue(Trim.late(item), item);
        for (var item : List.of("oak_log", "spruce_stairs", "glass_pane", "moss_block", "white_wool", "torch", "ladder", "oak_door", "chest", "mossy_cobblestone",
                "gravel", "coarse_dirt", "dirt", "amethyst_block", "pumpkin", "brown_mushroom_block")) assertFalse(Trim.late(item), item);
    }

    @Test void aLawnIsNoWall() {
        assertTrue(Trim.structure(Map.of("oak_planks", 1, "poppy", 4)));
        assertFalse(Trim.structure(Map.of("oak_planks", 0, "poppy", 4, "grass_block", 60, "dirt", 3)));
        assertFalse(Trim.structure(Map.of()));
    }

    @Test void ironIsInLampsAndShearsAreForTheRest() {
        for (var item : java.util.List.of("lantern", "soul_lantern", "iron_chain", "bell")) assertTrue(Trim.forged(item), item);
        for (var item : java.util.List.of("short_grass", "white_bed", "poppy", "moss_carpet")) assertFalse(Trim.forged(item), item);
    }
}
