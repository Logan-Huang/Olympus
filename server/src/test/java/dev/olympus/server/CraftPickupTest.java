package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class CraftPickupTest {
    private final Stack log = new Stack("oak_log", 2);
    private final Stack apple = new Stack("apple", 1);
    private final List<Stack> original = List.of(log, Stack.EMPTY);

    @Test void anUnrelatedPickupOrStackIncreaseLeavesEveryPlannedInputInPlace() {
        assertTrue(CraftPlan.unchangedOrAdded(original, original));
        assertTrue(CraftPlan.unchangedOrAdded(original, List.of(log, apple)));
        assertTrue(CraftPlan.unchangedOrAdded(original, List.of(new Stack("oak_log", 3), apple)));
    }

    @Test void additionsCannotMaskMovedRemovedRenamedOrSubstitutedIngredients() {
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(Stack.EMPTY, log)));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(log.minusOne(), apple)));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(new Stack("birch_log", 3), apple)));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(new Stack("reserved:minecraft:oak_log", 3), apple)));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(log, new Stack("reserved:minecraft:apple", 1))));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(new Stack("oak_log", 65), apple)));
        assertFalse(CraftPlan.unchangedOrAdded(original, List.of(log)));
    }
}
