package dev.olympus.server;

import dev.olympus.server.MaterialAccess.Facts;
import dev.olympus.server.MaterialAccess.State;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The crew's real sources and tools. Only the facts are made up. */
class MaterialGatesTest {
    @BeforeAll static void blocks() { VanillaBook.blocks(); }

    private static MaterialAccess judge(Set<String> known, Set<String> tools, boolean silk, boolean nether, Set<String> places) {
        return MaterialAccess.of(new Facts(known, Map.of(), tools, MaterialGates.shut(known, silk, nether, places::contains)),
                MaterialGates.skills(VanillaBook.RECIPES));
    }

    @Test void everyClosedSourceSaysWhatOpensIt() {
        var shut = MaterialGates.shut(MaterialAccessTest.known(), false, false, item -> false);
        assertEquals("needs a Nether trip", shut.get("quartz"));
        assertEquals("only isolated grass needs Silk Touch", shut.get("grass_block"));
        assertEquals("needs Silk Touch", shut.get("podzol"));
        assertEquals("nobody has seen poppy yet", shut.get("poppy"));
        assertEquals("nobody has seen cherry log yet", shut.get("cherry_log"));
        for (var open : List.of("cobblestone", "iron_ingot", "coal", "white_wool", "leather")) assertNull(shut.get(open), open);

        var all = MaterialGates.shut(BlockFamilies.rows().keySet(), false, true, item -> false);
        assertEquals("no bee nest found nearby", all.get("honeycomb"));
        assertEquals("no squid found nearby", all.get("ink_sac"));
        assertEquals("no cinnabar found nearby", all.get("cinnabar"));
        assertEquals("the last Nether trip found no quartz", all.get("quartz"));
        assertEquals(HaulPlan.LEFT, all.get("shroomlight"));
        assertNull(all.get("poppy"));
        assertNull(all.get("clay_ball"));
        // Nothing stays closed for good without a reason that somebody can act on.
        assertEquals(Set.of(HaulPlan.LEFT), Set.copyOf(MaterialGates.shut(BlockFamilies.rows().keySet(), true, true, item -> true).values()));
    }

    @Test void aNewToolPlaceOrSightingOpensBlocksAtOnce() {
        var known = MaterialAccessTest.known("oak", "quartz", "gold");
        known.addAll(List.of("podzol", "honeycomb_block", "black_wool", "bee_nest", "beehive"));
        var before = judge(known, Set.of(), false, false, Set.of());
        assertEquals(State.DISCOVERED, before.get("podzol").state());
        assertEquals("needs Silk Touch", before.get("podzol").reason());
        assertEquals("no bee nest found nearby", before.get("honeycomb_block").reason());
        assertEquals("needs a Nether trip", before.get("quartz_pillar").reason());
        assertTrue(before.get("gold_block").open(), "the iron pickaxe is the crew's own work");
        assertTrue(before.get("black_wool").open(), "and so are the shears");
        var after = judge(known, Set.of(), true, true, Set.of("honeycomb", "quartz"));
        for (var item : List.of("podzol", "honeycomb_block", "quartz_pillar")) assertEquals(State.OBTAINABLE, after.get(item).state(), item);
        assertFalse(before.facts.sameWays(after.facts), "so the next judgement prices them anew");
    }

    @Test void theGroundTellsWhatIsNear() {
        var ground = new ArrayList<String>();
        for (var block : List.of("grass_block", "clay", "deepslate", "snow", "poppy")) ground.addAll(Collections.nCopies(3, block));
        ground.addAll(List.of("spruce_leaves", "andesite", "podzol", "podzol", "podzol"));
        var near = MaterialGates.near(ground);
        assertTrue(near.containsAll(Set.of("dirt", "clay_ball", "cobbled_deepslate", "snowball", "poppy", "spruce_log")), near.toString());
        assertFalse(near.contains("andesite"), "one boulder is no quarry");
        assertFalse(near.contains("spruce_sapling"));
    }

    private static Map<String, String> shut(Set<String> known, boolean silk, boolean nether) {
        return MaterialGates.shut(known, silk, nether, item -> true);
    }

    @Test void everythingBeyondThePortalOpensWithIt() {
        var before = shut(Set.of(), false, false);
        var after = shut(Set.of(), false, true);
        for (var item : HaulPlan.RAW) {
            // What a wall over there may be made of stays closed, lit portal or not.
            boolean fetched = HaulPlan.fetched(item);
            assertEquals(fetched ? "needs a Nether trip" : HaulPlan.LEFT, before.get(item), item);
            assertEquals(fetched ? null : HaulPlan.LEFT, after.get(item), item);
            assertEquals(fetched, SchematicPlan.SOURCES.contains(item), item);
        }
    }

    @Test void silkTouchOpensWhatSomebodyHasSeen() {
        for (var item : Set.of("mycelium", "brown_mushroom_block", "red_mushroom_block", "mushroom_stem", "podzol", "ice", "packed_ice")) {
            assertEquals("needs Silk Touch", shut(Set.of(item), false, true).get(item), item);
            assertNull(shut(Set.of(item.equals("ice") ? "packed_ice" : item), true, true).get(item), item);
            assertNotNull(shut(Set.of(), true, true).get(item), "nobody has seen " + item);
        }
        assertEquals("only isolated grass needs Silk Touch", shut(Set.of(), false, true).get("grass_block"));
        assertNull(shut(Set.of(), true, true).get("grass_block"));
    }

    /** What a crew with every way open can lay. The rest names its obstacle. */
    @Test void mostOfTheTableIsWithinReach() {
        var places = new HashSet<>(MaterialGates.LEADS);
        places.addAll(HaulPlan.RAW);
        var access = judge(BlockFamilies.rows().keySet(), Set.of(), true, true, places);
        var closed = new java.util.TreeMap<String, List<String>>();
        int open = 0;
        for (var entry : access.entries()) {
            if (entry.open()) open++;
            else closed.computeIfAbsent(String.valueOf(entry.reason()), k -> new ArrayList<>()).add(entry.item());
        }
        System.out.println("ACCESS " + open + " of " + access.entries().size() + " items open");
        closed.forEach((reason, items) -> System.out.println("ACCESS " + items.size() + " closed, " + reason + ": " + items.subList(0, Math.min(9, items.size()))));
        assertTrue(open >= 700, open + " open");
        assertFalse(closed.containsKey("null"));
    }
}
