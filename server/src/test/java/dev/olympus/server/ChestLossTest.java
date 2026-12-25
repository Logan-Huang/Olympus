package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class ChestLossTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static CraftPlan.Stack stack(String id, int count) { return new CraftPlan.Stack(id, count); }

    @Test void theWallsAreNotTheContents() {
        var log = Blocks.SPRUCE_LOG.defaultBlockState();
        var lying = List.of(stack("spruce_log", 12), stack("spruce_log", 1), stack("spruce_log", 4), stack("stone_bricks", 1), stack("cobblestone", 30),
                stack("coal", 12), stack("bread", 1));
        var broken = List.of(log, log, Blocks.STONE_BRICKS.defaultBlockState());
        assertEquals(Map.of("spruce_log", 16, "coal", 12, "bread", 1), ChestLoss.thrown(lying, null, broken));
    }

    @Test void nothingBeyondTheRecordOfTheChest() {
        var lying = List.of(stack("spruce_log", 17), stack("cobblestone", 30), stack("coal", 12), stack("diamond", 3), stack("golden_apple", 2));
        assertEquals(Map.of("spruce_log", 16, "cobblestone", 8, "diamond", 1),
                ChestLoss.thrown(lying, Map.of("spruce_log", 16, "cobblestone", 8, "diamond", 1, "bread", 4), List.of()));
        assertEquals(Map.of(), ChestLoss.thrown(lying, Map.of(), List.of()), "a chest that was empty");
    }

    /** A player falls beside the broken chest and a resident walks through both piles. */
    @Test void theGoodsOfAPlayerNeverGoIntoTheHouse() {
        var pack = new HashMap<String, Integer>();
        java.util.function.Function<java.util.Set<String>, Map<String, Integer>> packs = items -> {
            var held = new HashMap<>(pack);
            held.keySet().retainAll(items);
            return held;
        };
        var box = new RepairCase.Box(net.minecraft.core.BlockPos.ZERO);
        assertTrue(box.look(List.of(stack("coal", 12), stack("iron_ingot", 9)), null, List.of(), false, packs));
        var shared = box.thrown;
        pack.put("coal", 5);
        assertTrue(box.look(List.of(stack("coal", 7), stack("iron_ingot", 9)), null, List.of(), false, packs));
        assertEquals(Map.of("coal", 5), box.owed);
        assertFalse(box.look(List.of(stack("coal", 7), stack("iron_ingot", 40), stack("diamond", 6)), null, List.of(), true, packs));
        assertTrue(shared.isEmpty(), "whoever was on the way turns back");
        pack.putAll(Map.of("coal", 12, "iron_ingot", 40, "diamond", 6));
        // Their pile is gone, and it still counts as mixed.
        assertFalse(box.look(List.of(), null, List.of(), false, packs));
        assertEquals(Map.of("coal", 5), box.owed);

        var late = new RepairCase.Box(net.minecraft.core.BlockPos.ZERO);
        pack.clear();
        assertFalse(late.look(List.of(stack("diamond", 6)), Map.of("diamond", 6), List.of(), true, packs), "they had died before the blast");
        pack.put("diamond", 6);
        assertFalse(late.look(List.of(), null, List.of(), false, packs));
        assertEquals(Map.of(), late.owed);
    }

    @Test void onlyWhatTheResidentsTookIsOwed() {
        var thrown = new HashMap<>(Map.of("coal", 12, "bread", 6, "iron_ingot", 9));
        var owed = new HashMap<String, Integer>();
        // Five coal in a pack, the iron with a player, and bread from somewhere else.
        ChestLoss.taken(thrown, owed, Map.of("coal", 12, "bread", 6, "iron_ingot", 9), Map.of("coal", 7, "bread", 6), Map.of("coal", 1), Map.of("coal", 6, "bread", 4));
        assertEquals(Map.of("coal", 5), owed);
        assertEquals(7, thrown.get("coal"));
        ChestLoss.taken(thrown, owed, Map.of("coal", 9), Map.of(), Map.of("coal", 6), Map.of("coal", 15));
        assertEquals(12, owed.get("coal"), "never more than the chest held");
    }
}
