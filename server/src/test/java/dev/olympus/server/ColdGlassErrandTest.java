package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.olympus.server.SupplyPlan.Work.*;
import static org.junit.jupiter.api.Assertions.*;

class ColdGlassErrandTest {
    private static final SupplyPlan.Load GLASS = new SupplyPlan.Load(SMELT, "glass", 6);
    private static final Map<String, Integer> COLD = Map.of("sand", 10, "wheat_seeds", 1, "cobblestone", 8);
    private static final StorageLedger EMPTY = new StorageLedger(List.of(), () -> {});

    @Test void deferOnlyAnUnfundedNewGlassLoadWithoutAFieldOption() {
        assertTrue(SchematicBuild.waitForGlassFuel(GLASS, COLD, false, EMPTY));
        assertFalse(SchematicBuild.waitForGlassFuel(GLASS, COLD, true, EMPTY));
        for (var other : List.of(new SupplyPlan.Load(SMELT, "glass", 0), new SupplyPlan.Load(SMELT, "stone", 6),
                new SupplyPlan.Load(GATHER, "oak_log", 2), new SupplyPlan.Load(CRAFT, "glass_pane", 16)))
            assertFalse(SchematicBuild.waitForGlassFuel(other, COLD, false, EMPTY));
    }

    @Test void changingThePackCanImmediatelyReopenTheSameLoad() {
        for (var input : List.of("coal", "charcoal", "oak_log", "furnace", "oak_planks")) {
            var pack = new HashMap<>(COLD);
            pack.put(input, input.equals("oak_planks") ? 4 : 1);
            assertFalse(SchematicBuild.waitForGlassFuel(GLASS, pack, false, EMPTY), input);
        }
    }

    @Test void aCrewReceiptAllowsARealWithdrawalAttemptWithoutCountingItAsFuel() {
        for (var item : List.of("coal", "glass", "stick")) {
            var contents = Map.of(item, 1);
            var at = new StorageLedger.Location("minecraft:overworld", 100, 65, 0);
            for (boolean ours : List.of(true, false)) {
                var receipt = new StorageLedger.Entry(at, "chest", 1, 1, 1, true,
                        contents, ours ? contents : Map.of(), Map.of());
                var ledger = new StorageLedger(List.of(receipt), () -> {});
                assertEquals(!ours || item.equals("stick"), SchematicBuild.waitForGlassFuel(GLASS, COLD, false, ledger));
                assertEquals(List.of(receipt), ledger.entries());
            }
        }
    }
}
