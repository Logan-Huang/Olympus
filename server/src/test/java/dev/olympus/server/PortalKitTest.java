package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.PortalKit.Errand;
import dev.olympus.server.Procurement.Want;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PortalKitTest {
    private static List<Stack> pack(Object... items) {
        var stacks = new java.util.ArrayList<Stack>();
        for (int i = 0; i < items.length; i += 2) stacks.add(new Stack((String) items[i], (int) items[i + 1]));
        return stacks;
    }

    @Test void anEmptyPackNeedsTheWholeKitAndEveryErrand() {
        var kit = PortalKit.missing(List.of(), false);
        assertEquals(List.of(new Want("diamond_pickaxe", 1), new Want("bucket", 1), new Want("iron_ingot", 1),
                new Want("cobblestone", 8)), kit);
        assertEquals(Set.of(Errand.WATER, Errand.FLINT, Errand.OBSIDIAN), PortalKit.errands(List.of()));
        assertEquals("diamond pickaxe, bucket, iron ingot and cobblestone", PortalKit.describe(kit));
        assertEquals("water, gravel for flint and a lava pool", PortalKit.describe(PortalKit.errands(List.of())));
    }

    @Test void tenObsidianNeedsNoPickBucketWaterOrLava() {
        var pack = pack("obsidian", 10, "cobblestone", 3, "dirt", 3, "flint_and_steel", 1);
        assertTrue(PortalKit.missing(pack, false).isEmpty());
        assertTrue(PortalKit.errands(pack).isEmpty());
        var short1 = pack("obsidian", 9, "cobblestone", 6, "flint_and_steel", 1);
        assertEquals(List.of(new Want("diamond_pickaxe", 1), new Want("bucket", 1)), PortalKit.missing(short1, false));
        assertEquals(Set.of(Errand.OBSIDIAN, Errand.WATER), PortalKit.errands(short1));
    }

    @Test void thePackIsReadForSubstitutes() {
        var ready = pack("water_bucket", 1, "iron_ingot", 1, "cobbled_deepslate", 6, "flint", 1);
        assertTrue(PortalKit.missing(ready, true).isEmpty());
        assertEquals(Set.of(Errand.OBSIDIAN), PortalKit.errands(ready));
        // The smoke test's own pack: everything but the places to visit.
        var probe = pack("water_bucket", 1, "iron_ingot", 1, "cobblestone", 16);
        assertTrue(PortalKit.missing(probe, true).isEmpty());
        assertEquals(Set.of(Errand.OBSIDIAN, Errand.FLINT), PortalKit.errands(probe));
        assertTrue(PortalKit.missing(pack("cobblestone", 5, "bucket", 1, "iron_ingot", 1), true)
                .contains(new Want("cobblestone", 8)));
    }
}
