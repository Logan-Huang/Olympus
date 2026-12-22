package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchematicBatchTest {
    private static final Recipe POLISH = new Recipe("polish", SchematicMaterials.Kind.CRAFT, "polished_diorite",
            4, 2, 2, Collections.nCopies(4, List.of("diorite")));
    private static final List<String> INPUTS = Collections.nCopies(4, "diorite");

    @Test void reservesWholePayableRunsOnly() {
        var partial = SchematicMaterials.allocate(POLISH, Map.of("diorite", 11));
        assertEquals(0, SchematicMaterials.batches(POLISH, partial, 0));
        assertEquals(1, SchematicMaterials.batches(POLISH, partial, 1));
        assertEquals(2, SchematicMaterials.batches(POLISH, partial, 5));
        assertEquals(2, SchematicMaterials.batches(POLISH, partial, 64));
        assertEquals(16, SchematicMaterials.batches(POLISH,
                SchematicMaterials.allocate(POLISH, Map.of("diorite", 128)), 128));
    }

    @Test void timberHandoffRequiresOneWorkerToCarryTheCorrectWoodAndBenchBudget() {
        var door = CustomSupply.Cut.price("oak_door", 1);
        assertFalse(SchematicMaterials.canCut(door, Map.of("oak_log", 2)));
        assertTrue(SchematicMaterials.canCut(door, Map.of("oak_log", 2, "oak_planks", 2)));
        assertFalse(SchematicMaterials.canCut(door, Map.of("spruce_log", 4, "crafting_table", 1)));
        var fence = CustomSupply.Cut.price("oak_fence", 1);
        assertFalse(SchematicMaterials.canCut(fence, Map.of("oak_log", 1, "crafting_table", 1)));
        assertTrue(SchematicMaterials.canCut(fence, Map.of("oak_log", 1, "stick", 2, "crafting_table", 1)));
    }

    @Test void largestEvenDragStaysWithinOutstandingRuns() {
        var bag = List.of(new Stack("diorite", 8), new Stack("diorite", 64), Stack.EMPTY,
                new Stack("reserved:minecraft:diorite", 32), new Stack("diorite", 31), new Stack("diorite", 16));
        assertEquals(1, SchematicMaterials.dragSlot(POLISH, INPUTS, 16, bag));
        assertEquals(5, SchematicMaterials.dragSlot(POLISH, INPUTS, 8, bag));
        assertEquals(0, SchematicMaterials.dragSlot(POLISH, INPUTS, 2, bag));
        assertEquals(-1, SchematicMaterials.dragSlot(POLISH, INPUTS, 1, bag));
        assertEquals(-1, SchematicMaterials.dragSlot(POLISH, INPUTS, 16, bag.subList(2, 5)));
    }

    @Test void mixedIngredientsAndNonMatchingYieldsKeepIndividualClicks() {
        var bag = List.of(new Stack("diorite", 64));
        assertEquals(-1, SchematicMaterials.dragSlot(POLISH,
                List.of("diorite", "diorite", "granite", "granite"), 16, bag));
        var single = new Recipe("single", SchematicMaterials.Kind.CRAFT, "single", 1, 2, 2, POLISH.slots());
        assertEquals(-1, SchematicMaterials.dragSlot(single, INPUTS, 16, bag));
    }
}
