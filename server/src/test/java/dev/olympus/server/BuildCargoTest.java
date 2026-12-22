package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BuildCargoTest {
    private static ArrayList<Stack> pack() {
        return new ArrayList<>(Collections.nCopies(36, new Stack("diamond_pickaxe", 1)));
    }

    @Test void oneClickEmptiesTheFirstPhysicalChestMenuSource() {
        var bag = pack();
        bag.set(0, new Stack("cobblestone", 64));
        bag.set(1, new Stack("reserved:minecraft:cobblestone", 64));
        bag.set(9, new Stack("cobblestone", 22));
        assertEquals(new BuildCargo("cobblestone", 22), BuildCargo.next(bag, Set.of()));
        bag.set(9, Stack.EMPTY);
        assertNull(BuildCargo.next(bag, Set.of()));
    }

    @Test void mixedLoadsRetainProjectStoneAndUsefulKit() {
        var bag = pack();
        var needed = Set.of("polished_andesite", "granite", "gravel");
        int slot = 0;
        for (String id : List.of("andesite", "granite", "gravel", "cobbled_deepslate", "diorite",
                "oak_planks", "torch", "raw_iron", "bread", "oak_log", "dirt", "cobblestone", "diamond"))
            bag.set(slot++, new Stack(id, 64));
        assertNull(BuildCargo.next(bag, needed));
        bag.set(slot, new Stack("tuff", 16));
        assertEquals(new BuildCargo("tuff", 16), BuildCargo.next(bag, needed));
        assertEquals(new BuildCargo("gravel", 64), BuildCargo.next(bag, BuildCargo.RESERVED));
    }

    @Test void debrisMayOnlyEnterSharedStorage() {
        for (var id : List.of("gravel", "leaf_litter")) {
            var source = List.of(new Stack(id, 13));
            var target = List.of(Stack.EMPTY);
            assertFalse(SupplyRequest.allowed(id));
            assertTrue(TransferPlan.prepare(id, 13, 64, source, target).isEmpty());
            assertEquals(13, TransferPlan.prepare(id, 13, 64, source, target, true).orElseThrow().size());
        }
    }
}
