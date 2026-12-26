package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.olympus.server.ExpeditionKit.*;
import static org.junit.jupiter.api.Assertions.*;

class ExpeditionKitTest {
    private static final Map<String, Integer> SITE = Map.of("spruce_log", 98);
    private static final List<SchematicMaterials.Recipe> LIGHT = List.of(
            new SchematicMaterials.Recipe("lantern", SchematicMaterials.Kind.CRAFT, "lantern", 1, 3, 3,
                    List.of(List.of("iron_nugget"), List.of("iron_nugget"), List.of("iron_nugget"),
                            List.of("iron_nugget"), List.of("torch"), List.of("iron_nugget"),
                            List.of("iron_nugget"), List.of("iron_nugget"), List.of("iron_nugget"))),
            new SchematicMaterials.Recipe("torch", SchematicMaterials.Kind.CRAFT, "torch", 4, 1, 2,
                    List.of(List.of("coal", "charcoal"), List.of("stick"))),
            new SchematicMaterials.Recipe("sticks", SchematicMaterials.Kind.CRAFT, "stick", 4, 1, 2,
                    List.of(List.of("oak_planks", "birch_planks"), List.of("oak_planks", "birch_planks"))),
            new SchematicMaterials.Recipe("boards", SchematicMaterials.Kind.CRAFT, "oak_planks", 4, 1, 1,
                    List.of(List.of("oak_log"))));
    private final ExpeditionKit kit = new ExpeditionKit();

    @Test void soloWithNoSurplusLeavesImmediately() {
        assertFalse(ExpeditionKit.payable(Map.of(), SITE, List.of()));
        assertFalse(ExpeditionKit.payable(Map.of("oak_log", 2), SITE, List.of()));
        assertFalse(ExpeditionKit.payable(Map.of("reserved:minecraft:oak_log", 3), SITE, List.of()));
        assertFalse(ExpeditionKit.payable(Map.of("reserved:minecraft:oak_planks", 9), SITE, List.of()));
        assertEquals(DEPART, kit.choose(10, false, () -> false, () -> null));
        assertEquals(YIELD, kit.choose(11, false, () -> true, () -> fail("axe")));
    }

    @Test void equippedScoutDoesNotSearchOrCraft() {
        assertEquals(DEPART, kit.choose(20, true, () -> fail("peer search"), () -> fail("axe")));
    }

    @Test void availableVolunteerGetsOneTurnEvenWithEnoughWoodForAnAxe() {
        assertEquals(YIELD, kit.choose(100, false, () -> true, () -> fail("axe")));
        assertEquals(DEPART, kit.choose(160, false, () -> true, () -> fail("axe")));
        assertEquals(DEPART, kit.choose(100 + CrewStock.CLOSED - 1, false, () -> true, () -> fail("axe")));
        assertEquals(YIELD, kit.choose(100 + CrewStock.CLOSED, false, () -> true, () -> fail("axe")));
    }

    @Test void onePaidAttemptThenFallbackEvenIfTheBenchOutlastsTheCooldown() {
        assertTrue(ExpeditionKit.payable(Map.of("oak_log", 3), SITE, List.of()));
        var axe = new Craft("wooden_axe", 1);
        var decision = kit.choose(50, false, () -> false, () -> axe);
        assertFalse(decision.defer());
        assertSame(axe, decision.preparation());
        assertEquals(DEPART, kit.choose(51 + CrewStock.CLOSED, false, () -> false, () -> fail("second axe")));
    }

    @Test void cancelledPreparationCannotHoldTheScoutOrSpendAnotherBatch() {
        assertNotNull(kit.choose(5, false, () -> false, () -> new Craft("stone_axe", 1)).preparation());
        assertEquals(DEPART, kit.choose(65, false, () -> fail("peer search"), () -> fail("second axe")));
        assertEquals(DEPART, kit.choose(125, false, () -> false, () -> fail("second axe")));
    }

    @Test void genericMillingCannotSpendAReservedLogOrIndirectIngredient() {
        var pack = Map.of("oak_log", 3, "spruce_log", 1);
        assertFalse(ExpeditionKit.payable(pack, SITE, List.of()));
        var recipe = new SchematicMaterials.Recipe("boards", SchematicMaterials.Kind.CRAFT, "oak_planks",
                4, 1, 1, List.of(List.of("oak_log", "stripped_oak_log")));
        assertFalse(ExpeditionKit.payable(pack, Map.of("oak_planks", 4), List.of(recipe)));
        assertFalse(ExpeditionKit.payable(Map.of("bamboo_block", 3), SITE, List.of()));
        assertFalse(ExpeditionKit.payable(Map.of("oak_log", 3, "sand", 8), SITE, List.of()));
    }

    @Test void aStoneAxeLeavesUnrelatedSpruceAloneButProtectsAllPossibleHeadMaterials() {
        var pack = Map.of("crafting_table", 1, "stick", 2, "cobblestone", 3, "blackstone", 1, "spruce_log", 1);
        assertTrue(ExpeditionKit.payable(pack, SITE, List.of()));
        for (var id : List.of("crafting_table", "stick", "cobblestone", "blackstone"))
            assertFalse(ExpeditionKit.payable(pack, Map.of(id, 1), List.of()), id);
    }

    @Test void axeLeavesTwoHandlesAndCoalForTheOutstandingTorch() {
        var bill = Map.of("spruce_log", 98, "torch", 1);
        var pack = Map.of("oak_log", 3, "coal", 1);
        assertTrue(CrewStock.uses("oak_log", bill, LIGHT));
        assertTrue(payable(pack, bill, LIGHT));
        assertFalse(payable(pack, Map.of("oak_planks", 12, "torch", 1), LIGHT));
        assertFalse(payable(pack, Map.of("oak_log", 1, "torch", 1), LIGHT));
        assertFalse(payable(Map.of("oak_log", 3), bill, LIGHT));
        assertFalse(payable(Map.of("oak_log", 3, "stick", 2, "coal", 1), bill, LIGHT));
        assertFalse(payable(pack, Map.of("torch", 5), LIGHT));
    }

    @Test void aSingleBatchAlsoCoversThreeLanternsButNeverCountsTheSameTorchTwice() {
        var pack = Map.of("oak_log", 3, "coal", 1);
        var due = Map.of("spruce_log", 98, "torch", 1, "lantern", 3);
        assertTrue(CrewStock.uses("oak_log", Map.of("lantern", 3), LIGHT));
        assertTrue(payable(pack, due, LIGHT));
        assertFalse(payable(pack, Map.of("torch", 1, "lantern", 4), LIGHT));
        assertTrue(payable(Map.of("oak_log", 3, "torch", 1, "lantern", 3), due, LIGHT));
        assertFalse(payable(pack, Map.of("torch", 1, "lantern", 3, "coal", 1), LIGHT));
        assertFalse(payable(pack, Map.of("torch", 1, "lantern", 3, "oak_planks", 12), LIGHT));
        assertTrue(payable(Map.of("oak_log", 3, "coal", 2), Map.of("torch", 8), LIGHT));
        assertFalse(payable(Map.of("oak_log", 3, "coal", 3), Map.of("torch", 9), LIGHT));
    }

    @Test void kilnFuelAndOtherStickDebtRemainReserved() {
        assertFalse(payable(Map.of("oak_log", 5, "coal", 1, "sand", 8), Map.of("torch", 1), LIGHT));
        assertTrue(payable(Map.of("oak_log", 5, "coal", 2, "sand", 8), Map.of("torch", 1), LIGHT));
        assertTrue(payable(Map.of("oak_log", 3, "charcoal", 1), Map.of("torch", 1), LIGHT));
        assertFalse(payable(Map.of("oak_log", 5, "charcoal", 1, "sand", 8), Map.of("torch", 1), LIGHT));
        assertFalse(payable(Map.of("oak_log", 3, "charcoal", 1), Map.of("torch", 1, "charcoal", 1), LIGHT));
        assertFalse(payable(Map.of("oak_log", 3, "coal", 1), Map.of("torch", 1, "stick", 2), LIGHT));
    }
}
