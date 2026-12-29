package dev.olympus.server;

import dev.olympus.server.Stockpile.Kind;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StockpileTest {
    private static final Set<Kind> ALL = EnumSet.allOf(Kind.class);

    /** A bit of everything helps the next house little. All logs of a lodge come first, and then the stones and the sand. */
    @Test void theCrewBringsTheLogsFirstAndStopsWithEnoughForOneHouse() {
        var there = new EnumMap<Kind, Integer>(Kind.class);
        var order = new java.util.ArrayList<Kind>();
        for (Kind kind; (kind = Stockpile.lacking(there, Map.of(), ALL)) != null; order.add(kind)) there.merge(kind, Stockpile.LOAD, Integer::sum);
        int loads = order.size();
        assertEquals(java.util.Collections.nCopies(4, Kind.WOOD), order.subList(0, 4));
        assertEquals(java.util.Collections.nCopies(2, Kind.SAND), order.subList(4, 6), "it has to burn before it is of any use");
        assertEquals(java.util.Collections.nCopies(4, Kind.WOOD), order.subList(6, 10));
        assertEquals(java.util.Collections.nCopies(4, Kind.STONE), order.subList(10, 14));
        assertEquals(Map.of(Kind.WOOD, 512, Kind.STONE, 256, Kind.SAND, 128), there);
        assertEquals(14, loads);
        assertNull(Stockpile.lacking(there, Map.of(), ALL), "and then it is over");
        there.put(Kind.STONE, 60);
        assertEquals(Kind.STONE, Stockpile.lacking(there, Map.of(), ALL), "until the next house has emptied the boxes");
    }

    @Test void loadsOnTheirWayCountAndNobodyGoesForAHandful() {
        assertNull(Stockpile.lacking(Map.of(Kind.WOOD, 480, Kind.STONE, 233, Kind.SAND, 89), Map.of(), ALL));
        assertNull(Stockpile.lacking(Map.of(), Map.of(Kind.WOOD, 8, Kind.STONE, 4, Kind.SAND, 2), ALL));
        assertEquals(Kind.SAND, Stockpile.lacking(Map.of(), Map.of(Kind.WOOD, 8), EnumSet.of(Kind.WOOD, Kind.SAND)), "all the logs are on their way");
        assertEquals(Kind.STONE, Stockpile.lacking(Map.of(), Map.of(), EnumSet.of(Kind.STONE)), "somebody with stones in the pack does not wait for the logs");
        assertEquals(Kind.WOOD, Stockpile.lacking(Map.of(Kind.WOOD, 100), Map.of(Kind.WOOD, 2), ALL));
        assertEquals(Kind.SAND, Stockpile.lacking(Map.of(Kind.WOOD, 128), Map.of(Kind.WOOD, 2), ALL));
        assertEquals(Kind.WOOD, Stockpile.lacking(Map.of(Kind.WOOD, 128), Map.of(Kind.WOOD, 2, Kind.SAND, 2), ALL), "two bring all of it");
        assertNull(Stockpile.lacking(Map.of(Kind.STONE, 264), Map.of(), EnumSet.of(Kind.STONE)));
    }

    /** One chest has 27 slots. The stock stops at thirteen, and in a full house nobody begins. */
    @Test void halfOfTheBoxesStayFree() {
        int held = 0;
        while (Stockpile.room(27 - held, held, 0)) held++;
        assertEquals(13, held);
        assertFalse(Stockpile.room(0, 0, 0) || Stockpile.room(1, 0, 0));
        assertTrue(Stockpile.room(2, 0, 0));
        assertFalse(Stockpile.room(2, 0, 1), "the load of a mate is on its way");
        assertFalse(Stockpile.room(10, 10, 0), "others have filled the rest");
    }

    @Test void mostOfTheCrewGoesOnWithItsOwnThings() {
        int diamond = 0, iron = 0;
        while (Stockpile.spare(25, diamond, true)) diamond++;
        while (Stockpile.spare(25, iron, false)) iron++;
        assertEquals(8, diamond);
        assertEquals(4, iron);
        assertFalse(Stockpile.spare(2, 0, true));
    }

    @Test void boardsAndPanesCountAsWhatTheyAreMadeOf() {
        assertEquals(Map.of(Kind.WOOD, 100, Kind.STONE, 64, Kind.SAND, 30),
                Stockpile.count(Map.of("oak_log", 60, "oak_planks", 160, "cobblestone", 64, "sand", 20, "glass", 10, "iron_ingot", 9, "oak_door", 3), "oak"));
        assertNull(Stockpile.kind("crimson_stem"));
    }

    /** On the 26th of December 150 logs of oak and 91 of birch counted as 241. The house was drawn in oak. */
    @Test void aHouseTakesOneWood() {
        var goods = Map.of("oak_log", 150, "birch_log", 91, "birch_planks", 40);
        assertEquals("oak", Stockpile.drawn(goods, Map.of()));
        assertEquals(Map.of(Kind.WOOD, 150), Stockpile.count(goods, "oak"));
        assertEquals(Map.of(Kind.WOOD, 101), Stockpile.count(goods, "birch"), "with enough birch round the houses that is what the next one takes");
        assertEquals("birch", Stockpile.drawn(Map.of("oak_log", 60, "birch_log", 60, "birch_planks", 16), Map.of()), "boards count as well");
        assertNull(Stockpile.drawn(Map.of("oak_log", 40, "oak_planks", 90), Map.of()), "less than a load decides nothing");
        assertNull(Stockpile.drawn(Map.of("cobblestone", 640), Map.of()));
        assertEquals(Map.of(Kind.STONE, 640), Stockpile.count(Map.of("cobblestone", 640), null));
        // What the owner's case of the 26th had before the first load: oaks round the houses, and one resident with birch in the pack.
        assertEquals("oak", Stockpile.drawn(Map.of("birch_log", 64), Map.of("oak", 366, "birch", 66)));
    }

    /**
     * The owner's house of the 26th of December: 131 logs of birch in the boxes, 61 more in the packs at the most, few birches near the site, and it was drawn in
     * birch. What stood in the trees was not counted in that run, so those numbers are assumed.
     */
    @Test void theHouseIsDrawnInTheWoodOfWhichThereIsEnough() {
        var ready = Map.of("birch_log", 192, "oak_log", 6, "oak_planks", 12, "sand", 64);
        assertEquals("oak", Stockpile.drawn(ready, Map.of("oak", 380, "birch", 30)));
        assertEquals("birch", Stockpile.drawn(ready, Map.of("oak", 480, "birch", 240)), "both are enough, and most of the birch is there");
        assertEquals("oak", Stockpile.drawn(ready, Map.of("oak", 480, "birch", 200)));
        assertEquals("birch", Stockpile.drawn(ready, Map.of("oak", 120)), "neither is enough");
    }

    @Test void withoutAStockTheTreesDecide() {
        assertEquals("spruce", Stockpile.drawn(Map.of(), Map.of("oak", 90, "spruce", 300)));
        assertNull(Stockpile.drawn(Map.of("oak_log", 20), Map.of("oak", 40)), "less than a load says nothing");
        assertNull(Stockpile.drawn(Map.of(), Map.of()));
    }

    /** Seed 4 of the 26th of December: a plain of snow, no tree within 64 blocks, 50 logs of oak 290 blocks away and 420 of spruce around it. */
    @Test void withoutATreeAtTheSiteTheNextWoodDecides() {
        var asked = new java.util.ArrayList<Integer>();
        java.util.function.IntFunction<Map<String, Integer>> plain = ring -> {
            asked.add(ring);
            return ring < 256 ? Map.of() : ring < 512 ? Map.of("spruce", 20) : Map.of("spruce", 420, "oak", 50);
        };
        assertEquals("spruce", Stockpile.drawn(Map.of("bread", 18), plain));
        assertEquals(java.util.List.of(64, 128, 256, 512), asked);
        asked.clear();
        assertEquals("oak", Stockpile.drawn(Map.of("oak_log", 80), plain), "a load in the boxes, as before");
        assertEquals(java.util.List.of(64), asked);
        assertEquals("birch", Stockpile.drawn(Map.of(), ring -> ring < 128 ? Map.of("birch", 70) : Map.of("birch", 70, "oak", 900)), "nobody walks past the wood at the site");
        assertEquals("oak", Stockpile.drawn(Map.of(), ring -> ring < 512 ? Map.of() : Map.of("oak", 30, "birch", 12)), "less than a load, and still more than of any other");
        assertEquals("spruce", Stockpile.drawn(Map.of("oak_log", 13), ring -> ring < 256 ? Map.of() : ring < 512 ? Map.of("spruce", 17) : Map.of("oak", 30, "spruce", 25)),
                "few of any, and those nearest count");
        assertEquals("spruce", Stockpile.drawn(Map.of("bread", 62), ring -> ring < 256 ? Map.of() : Map.of("spruce", 5)), "less than a tree is still a sign of what grows there");
        assertEquals("oak", Stockpile.drawn(Map.of(), ring -> ring < 256 ? Map.of("birch", 3) : Map.of("birch", 3, "oak", 30)), "a whole tree says more than a part of one");
        assertNull(Stockpile.drawn(Map.of(), ring -> Map.of()));
    }

    /** Two of twenty-five in the pit beside the four who go for wood. In a small crew nobody is left for it. */
    @Test void twoDigBesideTheOthers() {
        assertFalse(Stockpile.spare(25, 4, false));
        assertTrue(Stockpile.digs(25, 4, 0));
        assertTrue(Stockpile.digs(25, 5, 1));
        assertFalse(Stockpile.digs(25, 6, 2), "the third goes for diamonds");
        assertFalse(Stockpile.digs(25, 8, 0), "a third of the crew is out already");
        assertFalse(Stockpile.digs(2, 0, 0));
    }

    /** Between two loads nobody closes the pit. The next house takes its own stones out of it and closes it, and so does anybody after two minutes. */
    @Test void thePitStaysOpenForTheNextLoadOnly() {
        var house = new net.minecraft.core.BlockPos(10, 64, 6);
        var stock = new Stockpile();
        assertFalse(stock.digs(house, 0, false), "after a start of the server nobody knows of a load");
        stock.digs(house, 1_000);
        assertTrue(stock.digs(house, 3_000, false));
        assertFalse(stock.digs(house, 3_000, true));
        assertFalse(stock.digs(house, 3_400, false));
        assertFalse(stock.digs(house.above(), 3_000, false));
    }

    /** The way to the trees is longer than the work at them. In the afternoon nobody would be home before dark. */
    @Test void oneTripBringsTwoLoadsOfWoodInTheMorning() {
        assertEquals(2, Stockpile.loads(Kind.WOOD, 500, 1_000));
        assertEquals(1, Stockpile.loads(Kind.WOOD, 500, 6_000));
        assertEquals(1, Stockpile.loads(Kind.WOOD, 100, 1_000), "the last of them brings what is lacking");
        assertEquals(1, Stockpile.loads(Kind.SAND, 96, 1_000));
        assertEquals(2, Stockpile.loads(Kind.STONE, 512, 9_000), "the pit is beside the houses");
    }

    /** Two loads of 64 come with each of them, and that is enough for one fire and its furnaces. */
    @Test void twoPeopleBringTheStonesForTheFire() {
        var stone = EnumSet.of(Kind.STONE);
        assertEquals(Hearth.GOALS.get("stone") + Hearth.ROW * SmeltPlan.ROCK, Kind.STONE.goal);
        assertEquals(Kind.STONE, Stockpile.lacking(Map.of(), Map.of(Kind.STONE, Stockpile.DUG), stone));
        assertNull(Stockpile.lacking(Map.of(), Map.of(Kind.STONE, 2 * Stockpile.DUG), stone));
        assertNull(Stockpile.lacking(Map.of(Kind.STONE, 256), Map.of(), stone));
    }

    @Test void nobodyBringsAStoneAgainThatBurns() {
        assertEquals(Kind.STONE.goal, Stockpile.fired(Map.of("cobblestone", 128), Map.of("stone", 200, "glass", 96), 8));
        assertEquals(200, Stockpile.fired(Map.of("stone", 150), Map.of("stone", 150), 0), "more than one house takes is not in place of the furnaces");
        assertEquals(64, Stockpile.fired(Map.of(), Map.of("glass", 40), 11), "the ones beyond the row are for something else");
        assertEquals(0, Stockpile.fired(Map.of("cobblestone", 300), Map.of(), 0));
    }

    /** A handful in every pack does not come to the boxes by itself. */
    @Test void onlyAWholeLoadInAPackCountsAsStones() {
        assertEquals(0, Stockpile.stones(Map.of("cobblestone", 87, "cobbled_deepslate", 200)));
        assertEquals(64, Stockpile.stones(Map.of("cobblestone", 88)));
        assertEquals(0, Stockpile.stones(Map.of()));
    }

    /** Twenty-five people with twelve logs each have 300 that nobody can use for a house. */
    @Test void whatEverybodyKeepsForToolsIsNoStock() {
        var goods = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < 25; i++) Stockpile.spare(Map.of("oak_log", 12, "oak_planks", 40, "cobblestone", 200, "sand", 1), goods);
        assertEquals(Map.of(), goods);
        Stockpile.spare(Map.of("birch_log", 90), goods);
        assertEquals("birch", Stockpile.drawn(goods, Map.of()));
    }

    /** An owner's house: 64 sand in the packs of the miners, 24 in the boxes and 40 in the fire were called enough, and 40 panes were all that was ready. */
    @Test void sandCountsOnlyWhereTheFireCanHaveIt() {
        var goods = new java.util.HashMap<String, Integer>(Map.of("sand", 24));
        for (int i = 0; i < 4; i++) Stockpile.spare(Map.of("sand", 16), goods);
        var there = Stockpile.count(goods, "oak");
        assertEquals(Map.of(Kind.SAND, 24), there);
        there.merge(Kind.SAND, 40, Integer::sum);
        assertEquals(Kind.SAND, Stockpile.lacking(there, Map.of(), EnumSet.of(Kind.SAND)));
        assertNull(Stockpile.lacking(there, Map.of(Kind.SAND, 1), EnumSet.of(Kind.SAND)), "one goes, not two");
        assertEquals(Kind.SAND, Stockpile.lacking(Map.of(Kind.SAND, 88), Map.of(), EnumSet.of(Kind.SAND)), "a house takes 96");
        assertNull(Stockpile.lacking(Map.of(Kind.SAND, 96), Map.of(), EnumSet.of(Kind.SAND)));
    }

    @Test void aHandfulOfSandIsWorthAShortWayAndHalfALoadALongOne() {
        assertTrue(Stockpile.brings(Kind.SAND, 8, 40));
        assertFalse(Stockpile.brings(Kind.SAND, 7, 0), "less than what goes into one furnace");
        assertFalse(Stockpile.brings(Kind.SAND, 31, 41));
        assertTrue(Stockpile.brings(Kind.SAND, 32, 90));
        assertFalse(Stockpile.brings(Kind.WOOD, 63, 0));
        assertFalse(Stockpile.brings(Kind.STONE, 63, 0));
        assertTrue(Stockpile.brings(Kind.STONE, 64, 90));
    }

    /** An owner who orders far from the village gets a house in the wood that grows there. The boxes count as far as a site sends people to them. */
    @Test void boxesThatNoSiteFetchesFromAreNoStock() {
        var boxes = java.util.List.of(chest(120, 69, true, "oak_log"), chest(300, 69, true, "spruce_log"), chest(10, 12, true, "birch_log"), chest(20, 69, false, "jungle_log"));
        assertEquals(Map.of("oak_log", 128), MaterialDesk.gathered(new net.minecraft.core.BlockPos(0, 64, 0), java.util.List.of(), boxes));
        assertEquals(Map.of("spruce_log", 128), MaterialDesk.gathered(new net.minecraft.core.BlockPos(290, 64, 0), java.util.List.of(), boxes));
    }

    private static StorageLedger.Chest chest(int x, int y, boolean crew, String item) {
        var items = Map.of(item, 128);
        return new StorageLedger.Chest("minecraft:overworld", x, y, 0, 0, "chest", crew, true, true, items, items, Map.of(), "", null);
    }
}
