package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WayWantTest {
    @Test void theGravelTheMossAndTheFlowersComeAlongWithTheSand() {
        var due = Map.of("sand", 24, "gravel", 5, "moss_block", 15, "poppy", 5, "cornflower", 3, "spruce_log", 40, "cobblestone", 80, "raw_iron", 2);
        var wants = WayWant.of(due, "sand", item -> true);
        // The walls first, then the garden. Trees, rock faces and ores take a trip of their own.
        assertEquals(List.of("moss_block", "gravel", "poppy", "cornflower"), wants.stream().map(WayWant::item).toList());
        assertEquals(15, wants.getFirst().count());
    }

    @Test void nobodyStopsForGrassWithoutShears() {
        var due = Map.of("short_grass", 3, "dandelion", 2, "oak_leaves", 7);
        assertEquals(List.of("dandelion"), WayWant.of(due, "gravel", item -> WildSource.of(item).tool() != WildSource.Tool.SHEARS).stream().map(WayWant::item).toList());
    }

    @Test void oneTripLooksOutForAFewKindsAndAHandfulOfEach() {
        var due = new HashMap<String, Integer>();
        for (var item : List.of("sand", "gravel", "clay_ball", "moss_block", "poppy", "allium", "dandelion", "lilac", "peony", "azure_bluet", "pumpkin")) due.put(item, 12);
        var wants = WayWant.of(due, "red_sand", item -> true);
        assertEquals(WayWant.KINDS, wants.size());
        assertTrue(wants.stream().allMatch(want -> want.count() == 12));
        assertFalse(Trim.late(wants.getFirst().item()));
    }

    @Test void theSandForAllThePanesIsNothingInPassing() {
        // The lodge of the 24th: seven who went for logs dug four hundred of it, where eighty-four were due.
        assertEquals(List.of("gravel"), WayWant.of(Map.of("sand", 84, "gravel", 7), "spruce_log", item -> true).stream().map(WayWant::item).toList());
        assertEquals(1, WayWant.of(Map.of("sand", SupplyPlan.HANDFUL), "spruce_log", item -> true).size());
    }

    @Test void bringOneFurnaceLoadOfClayAndSmallMasonryInputsEvenOnABulkOrder() {
        var due = Map.of("clay_ball", 51, "moss_block", 34, "flowering_azalea", 1, "sand", 84, "vine", 20);
        var wants = WayWant.of(due, "spruce_log", item -> !item.equals("vine"));
        assertEquals(List.of(new WayWant("clay_ball", SupplyPlan.LEAST), new WayWant("moss_block", 4),
                new WayWant("flowering_azalea", 1)), wants);
        var shears = WayWant.of(due, "clay_ball", item -> true);
        assertTrue(shears.contains(new WayWant("vine", 4)));
        assertFalse(shears.stream().anyMatch(w -> w.item().equals("clay_ball")));
    }

    @Test void rareThingsAndHerdsAreNoErrandInPassing() {
        for (var item : List.of("honeycomb", "white_wool", "leather", "wheat_seeds", "spore_blossom", "cinnabar", "bamboo", "mycelium", "oak_log", "iron_ingot"))
            assertFalse(WayWant.passing(item), item);
        for (var item : List.of("gravel", "sand", "terracotta", "andesite", "moss_block", "short_grass", "oak_leaves")) assertTrue(WayWant.passing(item), item);
    }
}
