package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class CraterMaterialsTest {
    @Test void onlyNaturalGroundQualifies() {
        for (var block : new String[] {"grass_block", "dirt", "podzol", "coarse_dirt", "dirt_path", "farmland", "stone",
                "deepslate", "andesite", "iron_ore", "deepslate_coal_ore", "sand", "red_sand", "gravel", "sandstone",
                "clay", "snow_block", "mud", "terracotta", "orange_terracotta", "suspicious_sand", "cobblestone"})
            assertTrue(CraterMaterials.natural(block), block);
        for (var block : new String[] {"oak_planks", "oak_log", "oak_leaves", "short_grass", "poppy", "torch", "chest",
                "glass", "white_glazed_terracotta", "stone_bricks", "oak_door", "air", "water", "bedrock", "obsidian",
                "smooth_stone", "cobblestone_slab", null})
            assertFalse(CraterMaterials.natural(block), String.valueOf(block));
    }

    @Test void grassAndPathsComeBackAsDirt() {
        var dirt = Map.of("dirt", 5);
        assertEquals("dirt", CraterMaterials.choose("grass_block", true, false, true, dirt, 0, true));
        assertEquals("dirt", CraterMaterials.choose("dirt_path", true, false, true, dirt, 0, true));
        assertEquals("dirt", CraterMaterials.choose("farmland", true, false, true, dirt, 0, true));
        assertEquals("dirt", CraterMaterials.choose("podzol", true, false, true, dirt, 0, true));
        assertEquals("shovel", CraterMaterials.finish("dirt_path"));
        assertEquals("hoe", CraterMaterials.finish("farmland"));
        assertNull(CraterMaterials.finish("grass_block"));
    }

    @Test void theOriginalBlockComesFirstWhenOwned() {
        var both = Map.of("dirt", 5, "podzol", 2, "andesite", 3, "cobblestone", 9);
        assertEquals("podzol", CraterMaterials.choose("podzol", true, false, true, both, 0, true));
        assertEquals("andesite", CraterMaterials.choose("andesite", false, false, true, both, 0, true));
        // Ore is never minted back into the ground.
        assertEquals("cobblestone", CraterMaterials.choose("iron_ore", false, false, true,
                Map.of("cobblestone", 3, "iron_ore", 3), 0, true));
        assertFalse(CraterMaterials.fills("iron_ore", false, false).contains("iron_ore"));
    }

    @Test void stoneTakesCobblestoneAndDeepslateTakesCobbledDeepslate() {
        assertEquals("cobblestone", CraterMaterials.choose("stone", false, false, true, Map.of("cobblestone", 4, "dirt", 4), 0, true));
        assertEquals("cobbled_deepslate", CraterMaterials.choose("deepslate", false, false, true,
                Map.of("cobblestone", 4, "cobbled_deepslate", 4), 0, true));
        assertEquals("cobblestone", CraterMaterials.choose("deepslate", false, false, true, Map.of("cobblestone", 4), 0, true));
    }

    @Test void sandStaysSandAndNeverHangsOverAir() {
        assertEquals("sand", CraterMaterials.choose("sand", true, false, true, Map.of("sand", 3, "dirt", 3), 0, true));
        assertEquals("dirt", CraterMaterials.choose("sand", true, false, false, Map.of("sand", 3, "dirt", 3), 0, true));
        assertNull(CraterMaterials.choose("gravel", true, false, false, Map.of("gravel", 3), 0, true));
        assertTrue(CraterMaterials.gravity("sand") && CraterMaterials.gravity("gravel") && !CraterMaterials.gravity("dirt"));
    }

    @Test void theVisibleTopStaysWithinItsLayer() {
        // A buried cell may take any ordinary fill. A grass top never becomes cobblestone.
        assertNull(CraterMaterials.choose("grass_block", true, false, true, Map.of("cobblestone", 20), 0, true));
        assertEquals("cobblestone", CraterMaterials.choose("dirt", false, false, true, Map.of("cobblestone", 20), 0, true));
        // A stone top falls back to walkable soil rather than staying a pit.
        assertEquals("dirt", CraterMaterials.choose("stone", true, false, true, Map.of("dirt", 2), 0, true));
    }

    @Test void aBankOrWallAboveTheBlastOnlyTakesItsOwnFamily() {
        assertNull(CraterMaterials.choose("cobblestone", true, true, true, Map.of("dirt", 20), 0, true));
        assertNull(CraterMaterials.choose("dirt", false, true, true, Map.of("cobblestone", 20), 0, true));
        assertEquals("cobblestone", CraterMaterials.choose("cobblestone", true, true, true, Map.of("cobblestone", 2), 0, true));
        assertEquals("dirt", CraterMaterials.choose("grass_block", false, true, true, Map.of("dirt", 2), 0, true));
    }

    @Test void buriedSoilLeavesScarceDirtForTheSurface() {
        var scarce = Map.of("dirt", 3, "cobblestone", 10);
        assertEquals("cobblestone", CraterMaterials.choose("dirt", false, false, true, scarce, 3, true));
        assertEquals("dirt", CraterMaterials.choose("dirt", false, false, true, scarce, 2, true));
        // With nothing else to use, dirt still fills the hole.
        assertEquals("dirt", CraterMaterials.choose("dirt", false, false, true, Map.of("dirt", 3), 3, true));
    }

    @Test void theSameLayerIsSoughtBeforeAnySubstitute() {
        assertNull(CraterMaterials.choose("dirt", false, false, true, Map.of("cobblestone", 20), 0, false));
        assertEquals("cobblestone", CraterMaterials.choose("dirt", false, false, true, Map.of("cobblestone", 20), 0, true));
        assertNull(CraterMaterials.choose("stone", true, false, true, Map.of("dirt", 20), 0, false));
        assertEquals("dirt", CraterMaterials.choose("stone", true, false, true, Map.of("dirt", 20), 0, true));
        assertEquals("cobblestone", CraterMaterials.choose("stone", false, false, true, Map.of("cobblestone", 1, "dirt", 9), 0, false));
        assertEquals("dirt", CraterMaterials.choose("dirt", false, false, true, Map.of("cobblestone", 9, "dirt", 1), 5, false));
    }

    @Test void aSmallReserveOfBroughtCobblestoneIsKept() {
        assertEquals(0, CraterMaterials.spendable("cobblestone", 3, 10));
        assertEquals(7, CraterMaterials.spendable("cobblestone", 10, 10));
        assertEquals(10, CraterMaterials.spendable("cobblestone", 10, 0));
        assertEquals(3, CraterMaterials.spendable("dirt", 5, 5));
        assertEquals(5, CraterMaterials.spendable("sand", 5, 5));
    }

    @Test void everyFillIsAPlainPlaceableBlock() {
        for (var before : new String[] {"grass_block", "stone", "deepslate", "sand", "red_sand", "gravel", "sandstone",
                "clay", "snow_block", "mud", "terracotta", "emerald_ore"})
            for (boolean top : new boolean[] {true, false})
                for (var item : CraterMaterials.fills(before, top, false)) {
                    assertTrue(CraterMaterials.placeable().contains(item), before + " -> " + item);
                    assertFalse(item.endsWith("_ore") || item.equals("grass_block") && !before.equals("grass_block"), item);
                }
        assertEquals(java.util.List.of(), CraterMaterials.fills("oak_planks", true, false));
    }
}
