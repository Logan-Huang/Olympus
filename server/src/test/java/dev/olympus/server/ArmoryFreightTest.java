package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArmoryFreightTest {
    private static final Stack LOAD = new Stack("spruce_log", 7);

    @Test void anEscapedArcherDoesNotCostTheHomeboundLoad() {
        var order = CombatPlan.arms(7, 0, 0, 0, 0);
        assertEquals(new CombatPlan.Arms("wooden_sword", 2, true), order);
        assertTrue(Armory.optionalRematch(9, 9, 18.86, "hostile", false, false));
        var choice = Armory.milling(List.of(LOAD), order.plankBatches(), LOAD.id()::equals);
        assertTrue(choice.needsFreight());
        assertTrue(choice.batches().isEmpty());
        // One spare log cannot pay both the blade and a portable bench.
        assertTrue(Armory.milling(List.of(LOAD, new Stack("oak_log", 1)), 2, LOAD.id()::equals).needsFreight());
    }

    @Test void keepCountersFirstContactsAndCallsForHelp() {
        for (var reason : List.of("defend", "retaliate", "hunt"))
            assertFalse(Armory.optionalRematch(9, 9, 18.86, reason, false, false));
        assertFalse(Armory.optionalRematch(9, 9, 18.86, "hostile", true, false));
        assertFalse(Armory.optionalRematch(9, 9, 18.86, "hostile", false, true));
        assertFalse(Armory.optionalRematch(-1, 9, 18.86, "hostile", false, false));
        assertFalse(Armory.optionalRematch(9, 10, 18.86, "hostile", false, false));
        assertFalse(Armory.optionalRematch(9, 9, 16, "hostile", false, false));
        assertFalse(Armory.optionalRematch(9, 9, 2.45, "hostile", false, false));
    }

    @Test void payWithSpareFamiliesEvenWhenNormalMillingWouldSelectTheFreight() {
        var pack = List.of(LOAD, new Stack("birch_log", 1), new Stack("jungle_log", 1));
        assertEquals("spruce_planks", CraftPlan.prepare("planks", 2, 2, pack).orElseThrow().getFirst().output());
        var choice = Armory.milling(pack, 2, LOAD.id()::equals);
        assertFalse(choice.needsFreight());
        assertEquals(2, choice.batches().size());
        for (int i = 0; i < 2; i++) {
            var batch = choice.batches().get(i);
            var click = CraftPlan.prepare(batch.recipe(), batch.times(), 2, batch.inputs(pack)).orElseThrow().getFirst();
            assertEquals(i + 1, click.transfers().getFirst().inventorySlot());
            assertEquals(4, click.amount());
            assertTrue(CraftPlan.prepare(batch.recipe(), 1, 2, batch.inputs(List.of(LOAD))).isEmpty());
        }
    }

    @Test void ordinaryArmingAndCommittedStockStayDistinct() {
        var paid = Set.of("mangrove_log", "spruce_log");
        var pack = List.of(LOAD, new Stack("mangrove_log", 1), new Stack("reserved:minecraft:oak_log", 3),
                new Stack("bamboo_block", 2));
        assertTrue(Armory.milling(pack, 1, paid::contains).needsFreight());
        assertEquals(Armory.Milling.ORDINARY, Armory.milling(pack, 0, paid::contains));
        assertEquals(Armory.Milling.ORDINARY, Armory.milling(pack, 2, "oak_log"::equals));
        var blade = CombatPlan.arms(7, 0, 1, 2, 1);
        assertEquals(0, blade.plankBatches());
        assertFalse(Armory.milling(pack, blade.plankBatches(), paid::contains).needsFreight());
    }
}
