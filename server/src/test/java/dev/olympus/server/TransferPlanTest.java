package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class TransferPlanTest {
    @Test void combinesSourcesAndFillsPartialStacksFirst() {
        var from = List.of(new Stack("dirt", 64), new Stack("oak_planks", 2), new Stack("oak_planks", 4));
        var to = List.of(Stack.EMPTY, new Stack("birch_planks", 2), new Stack("oak_planks", 61));
        var plan = TransferPlan.prepare("oak_planks", 4, 64, from, to).orElseThrow();
        assertEquals(List.of(new TransferPlan(1, 2), new TransferPlan(1, 2),
                new TransferPlan(2, 2), new TransferPlan(2, 0)), plan);
        assertEquals(new Stack("oak_planks", 61), to.getLast());
        assertEquals(new Stack("oak_planks", 4), from.getLast());
    }

    @Test void refusesWholeRequestIfAnyItemWouldOverflow() {
        var source = List.of(new Stack("torch", 4));
        var target = List.of(new Stack("torch", 63), new Stack("torch", 62), new Stack("dirt", 1));
        assertTrue(TransferPlan.prepare("torch", 3, 64, source, target).isPresent());
        assertTrue(TransferPlan.prepare("torch", 4, 64, source, target).isEmpty());
        assertTrue(TransferPlan.prepare("torch", 5, 64, source, List.of(Stack.EMPTY)).isEmpty());
    }

    @Test void nonStackableToolsRequireTheirOwnSlot() {
        var pickaxe = new Stack("wooden_pickaxe", 1);
        var source = List.of(pickaxe, pickaxe);
        assertTrue(TransferPlan.prepare("wooden_pickaxe", 2, 1, source, List.of(pickaxe, Stack.EMPTY)).isEmpty());
        var plan = TransferPlan.prepare("wooden_pickaxe", 2, 1, source, List.of(Stack.EMPTY, Stack.EMPTY));
        assertEquals(List.of(new TransferPlan(0, 0), new TransferPlan(1, 1)), plan.orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"planks", "sticks", "door", "reserved:minecraft:oak_log", "minecraft:stick", "stone /op"})
    void excludesAliasesModifiedStacksAndForeignIds(String item) {
        assertTrue(TransferPlan.prepare(item, 1, 64, List.of(new Stack(item, 1)), List.of(Stack.EMPTY)).isEmpty());
    }

    @Test void recognizesConcreteMaterialsAndBoundsTheBatch() {
        assertTrue(TransferPlan.ITEMS.containsAll(List.of("stick", "oak_door", "bamboo_block", "stripped_warped_stem",
                "oak_log", "furnace", "raw_iron", "iron_ingot", "charcoal", "torch", "chest")));
        var stock = List.of(new Stack("coal", 64));
        assertTrue(TransferPlan.prepare("coal", 64, 64, stock, List.of(Stack.EMPTY)).isPresent());
        for (int amount : new int[]{0, -1, 65}) {
            assertTrue(TransferPlan.prepare("coal", amount, 64, stock, List.of(Stack.EMPTY)).isEmpty());
        }
    }

    @Test void theCrewTakesEveryBuildingBlockOutOfItsOwnBoxes() {
        for (var item : List.of("gravel", "lantern", "glass", "stone_bricks", "spruce_fence", "purpur_pillar", "sea_lantern")) {
            assertTrue(TransferPlan.crewCargo(item), item);
            assertTrue(TransferPlan.prepare(item, 3, 64, List.of(new Stack(item, 5)), List.of(Stack.EMPTY), true).isPresent(), item);
        }
        for (var item : List.of("reserved:lantern", "", "command_block", "bedrock")) assertFalse(TransferPlan.crewCargo(item), item);
    }
}
