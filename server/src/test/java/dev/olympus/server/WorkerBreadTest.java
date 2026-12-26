package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class WorkerBreadTest {
    private static List<Stack> fullPack() {
        var pack = new ArrayList<>(Collections.nCopies(36, new Stack("reserved:tool", 1)));
        pack.set(1, new Stack("wheat", 3));
        pack.set(9, new Stack("wheat_seeds", 6));
        pack.set(16, new Stack("crafting_table", 1));
        return pack;
    }

    @Test void packedHaulerCanBakeOneLoafWithoutDispatchingAFieldVisit() {
        var pack = fullPack();
        assertTrue(MealPolicy.low(10, 11.06f));
        assertFalse(pack.contains(Stack.EMPTY));
        assertEquals(1, VillageWork.harvestSlots(false, 1, 6, 3));
        var before = WorkerBread.Pack.read(pack);
        var job = WorkerBread.choose(before, () -> new Workbench(null, new Craft("bread", 1)),
                () -> fail("a field is unnecessary"));
        assertInstanceOf(WorkerBread.class, job);
        var recipe = CraftPlan.prepare("bread", 1, 3, pack).orElseThrow().getFirst();
        assertEquals(3, recipe.transfers().size());
        assertTrue(recipe.transfers().stream().allMatch(t -> t.inventorySlot() == 1));
        assertNull(WorkerBread.choose(before, () -> null, () -> fail("no safe bench here")));
        assertNull(WorkerBread.choose(before, () -> new Craft("bread", 1), () -> fail("no table")));
    }

    @Test void fieldStillSuppliesMissingWheatWhileReservedItemsAndReadyBreadStayUntouched() {
        var pack = fullPack();
        var visit = new FieldHelp(null, null, true);
        pack.set(1, new Stack("wheat", 2));
        pack.set(2, new Stack("reserved:minecraft:wheat", 10));
        assertSame(visit, WorkerBread.choose(WorkerBread.Pack.read(pack), () -> fail("insufficient ordinary wheat"), () -> visit));
        pack.set(1, new Stack("wheat", 3));
        pack.set(3, new Stack("bread", 1));
        assertNull(WorkerBread.choose(WorkerBread.Pack.read(pack), () -> fail("bread available"), () -> fail("bread available")));
        assertTrue(WorkerBread.reserved(Map.of("hay_block", 1)));
        assertTrue(WorkerBread.reserved(Map.of("mud_brick_wall", 1)));
        assertFalse(WorkerBread.reserved(Map.of("wheat_seeds", 1, "spruce_log", 102, "hay_block", 0)));
    }

    @Test void paymentNeedsTheLoafAndAllTablesBack() {
        var pack = fullPack();
        var before = WorkerBread.Pack.read(pack);
        pack.set(16, Stack.EMPTY);
        pack.set(1, new Stack("bread", 1));
        assertFalse(before.paid(WorkerBread.Pack.read(pack)));
        pack.set(16, new Stack("crafting_table", 1));
        assertTrue(before.paid(WorkerBread.Pack.read(pack)));
        pack.set(1, Stack.EMPTY);
        assertFalse(before.paid(WorkerBread.Pack.read(pack)));
        pack.set(1, new Stack("wheat", 3));
        pack.set(2, new Stack("bread", 1));
        assertFalse(before.paid(WorkerBread.Pack.read(pack)));
    }
}
