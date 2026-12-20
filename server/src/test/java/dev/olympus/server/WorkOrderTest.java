package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class WorkOrderTest {
    @Test void aCompleteRequestChoosesOneTypedJob() {
        assertEquals(WorkOrder.IRON_PICKAXE, WorkOrder.parse("can you craft an iron pickaxe"));
        assertNull(WorkOrder.parse("can you craft an iron pickaxe then stop"));
        String text = "Can someone get a water bucket and put it in a chest?";
        assertEquals(WorkOrder.WATER_CHEST, WorkOrder.parse(text));
        assertEquals(WorkOrder.WATER_CHEST, WorkOrder.parse(PlayerChat.parse("@AI.Hermes " + text).body()));
        assertEquals(WorkOrder.WATER, WorkOrder.parse("Please fetch me a bucket of water."));
        assertEquals(WorkOrder.GOLD_FARM, WorkOrder.parse("make an automatic gold farm"));
        assertEquals(WorkOrder.MENDING, WorkOrder.parse("Could someone get a mending villager?"));
        assertEquals(WorkOrder.BARTER, WorkOrder.parse("go trade with piglins"));
        assertEquals(WorkOrder.NETHERITE, WorkOrder.parse("make a netherite ingot"));
        assertEquals(WorkOrder.FISH, WorkOrder.parse("Can you go fishing?"));
        assertEquals(WorkOrder.SORT, WorkOrder.parse("sort items"));
        assertEquals(WorkOrder.SORT_CHEST, WorkOrder.parse("sort the delivery chest"));
        assertEquals(WorkOrder.REDSTONE, WorkOrder.parse("build a redstone machine"));
        assertEquals(WorkOrder.TAME_CAT, WorkOrder.parse("tame a cat"));
        for (var job : WorkOrder.values()) {
            assertEquals(job, WorkOrder.named(job.id()));
            assertFalse(job.steps.isEmpty());
        }
    }

    @Test void ordinaryDiscussionAndCompositeOrdersHaveNoEffect() {
        for (var value : List.of("I might go fishing", "don't get a water bucket", "How do you tame a wolf?",
                "sort items /op somebody", "please fish\nstop", "get a water bucket and put it in a chest then stop",
                "build an automatic gold farm in my base", "can someone get some water or trade with piglins",
                "fish;stop", "collect the water bucket from my chest", "I said make an automatic gold farm"))
            assertNull(WorkOrder.parse(value), value);
        assertThrows(IllegalArgumentException.class, () -> WorkOrder.named("fish\nstop"));
    }

    @Test void permitsFailClosed(@TempDir Path dir) throws Exception {
        var file = dir.resolve("permits.txt");
        var id = UUID.randomUUID();
        assertTrue(WorkPermits.read(file).isEmpty());
        Files.writeString(file, "# limited work access\n" + id + "\n");
        assertEquals(Set.of(id), WorkPermits.read(file));
        for (String extra : List.of("*", "a-b-c-d-e", "player", id.toString(), "1".repeat(4100))) {
            Files.writeString(file, id + "\n" + extra);
            assertTrue(WorkPermits.read(file).isEmpty());
        }
    }

    @Test void sortConsolidatesOrdinaryStacksWithoutTouchingCustomItems() {
        var locked = new Stack("reserved:minecraft:stone", 3);
        var limits = List.of(64, 64, 64, 64);
        var full = new Stack("stone", 64);
        var single = new Stack("stone", 1);
        assertEquals(new SortPlan.Move(3, 0, 4), SortPlan.next(
                List.of(new Stack("stone", 60), locked, Stack.EMPTY, new Stack("stone", 5)), limits));
        assertEquals(new SortPlan.Move(3, 2, 0), SortPlan.next(List.of(full, locked, Stack.EMPTY, single), limits));
        assertNull(SortPlan.next(List.of(full, locked, single, Stack.EMPTY), limits));
    }
}
