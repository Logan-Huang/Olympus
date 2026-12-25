package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LoadToolsTest {
    @Test void everyMaterialHasItsTool() {
        assertEquals("pickaxe", LoadTools.kind("cobblestone"));
        assertEquals("pickaxe", LoadTools.kind("andesite"));
        assertEquals("shovel", LoadTools.kind("sand"));
        assertEquals("shovel", LoadTools.kind("clay_ball"));
        assertEquals("axe", LoadTools.kind("spruce_log"));
        assertNull(LoadTools.kind("poppy"));
    }

    @Test void aToolThatLastsForTheLoadIsKept() {
        var held = Map.of("cobblestone", 10, "stick", 4);
        assertNull(LoadTools.due("pickaxe", 64, 64, held));
        assertEquals("stone_pickaxe", LoadTools.due("pickaxe", 63, 64, held));
        assertNull(LoadTools.due(null, 0, 64, held));
    }

    @Test void nothingIsMadeOutOfNothing() {
        assertNull(LoadTools.due("axe", 0, 32, Map.of("cobblestone", 2, "stick", 2)));
        assertEquals("stone_shovel", LoadTools.due("shovel", 0, 32, Map.of("cobblestone", 1, "stick", 2)));
        assertEquals("sticks", LoadTools.due("axe", 0, 32, Map.of("cobblestone", 3, "stick", 1, "spruce_planks", 2)));
        assertNull(LoadTools.due("axe", 0, 32, Map.of("cobblestone", 3, "spruce_planks", 1)));
    }
}
