package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HouseStockTest {
    private static final List<String> STONE = List.of("stone"), ROCK = List.of("cobblestone"), PLANK = List.of("oak_planks"), NONE = List.of();
    private static final List<Recipe> BOOK = List.of(
            new Recipe("planks", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))),
            new Recipe("stairs", Kind.CRAFT, "oak_stairs", 4, 3, 3, List.of(PLANK, NONE, NONE, PLANK, PLANK, NONE, PLANK, PLANK, PLANK)),
            new Recipe("slab", Kind.CRAFT, "oak_slab", 6, 3, 1, List.of(PLANK, PLANK, PLANK)),
            new Recipe("stone", Kind.SMELT, "stone", 1, 0, 0, List.of(List.of("cobblestone"))),
            new Recipe("bricks", Kind.CRAFT, "stone_bricks", 4, 2, 2, List.of(STONE, STONE, STONE, STONE)),
            new Recipe("glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand"))),
            new Recipe("furnace", Kind.CRAFT, "furnace", 1, 3, 3, List.of(ROCK, ROCK, ROCK, ROCK, NONE, ROCK, ROCK, ROCK, ROCK)));
    private static final SchematicMaterials.Routes WAYS = SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, SchematicPlan.SKILLS);

    private static Map<String, Integer> uses(Map<String, Integer> bill) { return HouseStock.uses(bill, SchematicMaterials.plan(bill, Map.of(), WAYS)); }

    private static SupplyPlan plan(Map<String, Integer> bill, Map<String, Integer> packs) {
        return new SupplyPlan(bill, bill, bill, new SupplyPlan.Stock(packs, packs, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0), 25, WAYS, null);
    }

    /** What somebody with this pack goes for next, at the wall of a lodge that waits for bricks, when these lie in a house of the crew. */
    private static SupplyPlan.Load next(Map<String, Integer> held, Map<String, Integer> lying, int kilns) {
        var lodge = Map.of("oak_log", 262, "oak_planks", 530, "stone_bricks", 202, "glass", 96);
        var plan = new SupplyPlan(Map.of("stone_bricks", 15), lodge, lodge, new SupplyPlan.Stock(held, held, Map.of(), lying, lying, 0, Map.of(), kilns), 16, WAYS, null);
        // No furnace stands yet, or all are full.
        java.util.function.Predicate<SupplyPlan.Load> open = load -> load.work() != SupplyPlan.Work.SMELT;
        var fire = plan.own(held) > 0 ? plan.fire(held, open) : null;
        return fire != null ? fire : plan.next(held, open);
    }

    private static final Map<String, Integer> OPEN = Map.of("oak_log", 262, "oak_planks", 530, "stone_bricks", 202, "glass", 96);
    private static final Map<String, Integer> CARRIER = Map.of("cobblestone", 132, "oak_log", 15);

    private static boolean storeFirst(Map<String, Integer> held, Map<String, Integer> lying, Map<String, Integer> open, int kilns) {
        var load = next(held, lying, kilns);
        return HouseStock.before(load, load.item().equals("furnace") && kilns > 0, held, lying, open);
    }

    /** On the 26th no furnace stood for 2,270 ticks after the order, until the last log of the store was spoken for. */
    @Test void stonesForTheFireGoBeforeTheStore() {
        var logs = Map.of("oak_log", 268);
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "furnace", 4), next(CARRIER, logs, 25));
        assertFalse(storeFirst(CARRIER, logs, OPEN, 25));
        assertTrue(storeFirst(Map.of("cobblestone", 3, "oak_log", 15), logs, OPEN, 25), "too few for the fire");
        assertTrue(storeFirst(CARRIER, logs, OPEN, 0), "enough furnaces stand, and all are full");
    }

    @Test void bricksThatLieReadyAreQuickerThanTheFire() {
        assertTrue(storeFirst(CARRIER, Map.of("oak_log", 268, "stone_bricks", 64), OPEN, 25));
        assertFalse(storeFirst(CARRIER, Map.of("oak_log", 60, "glass", 96), OPEN, 25), "the stones do not make glass");
        assertFalse(storeFirst(CARRIER, Map.of("sand", 96), OPEN, 25));
        var packed = new java.util.HashMap<>(OPEN);
        packed.put("glass", 0);
        var both = Map.of("cobblestone", 132, "sand", 20, "oak_log", 15);
        assertFalse(HouseStock.burnt(HouseStock.burns(both, packed), Map.of("oak_log", 60, "glass", 14), packed), "all the glass is in the packs of the others");
        packed.put("stone_bricks", 0);
        assertFalse(HouseStock.burnt(HouseStock.burns(both, packed), Map.of("glass", 14, "stone_bricks", 8), packed));
        assertFalse(HouseStock.burnt(HouseStock.burns(both, OPEN), Map.of("glass", 14), OPEN), "the stones have to wait for nobody");
        assertTrue(HouseStock.burnt(HouseStock.burns(both, OPEN), Map.of("glass", 14, "stone_bricks", 8), OPEN));
    }

    @Test void whatIsInAFurnaceHereComesOutFirst() {
        var ready = Map.of("oak_log", 268, "stone_bricks", 64);
        assertFalse(HouseStock.before(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "stone", 0), false, CARRIER, ready, OPEN));
        assertTrue(HouseStock.before(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "stone", 40), false, CARRIER, ready, OPEN));
        assertFalse(HouseStock.before(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "glass", 40), false, CARRIER, ready, OPEN));
        assertTrue(HouseStock.before(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "oak_log", 12), false, CARRIER, ready, OPEN));
    }

    /** 192 cobblestone and 128 logs lay next door, and the crew dug a pit for its bricks and felled trees for its boards. */
    @Test void logsPayForBoardsStairsAndSlabs() {
        assertEquals(Map.of("oak_planks", 40, "oak_log", 10), uses(Map.of("oak_planks", 40)));
        assertEquals(Map.of("oak_stairs", 8, "oak_planks", 12, "oak_log", 3), uses(Map.of("oak_stairs", 8)));
        assertEquals(Map.of("oak_slab", 12, "oak_planks", 8, "oak_log", 2), uses(Map.of("oak_slab", 12)), "by whole logs");
        assertEquals(30, uses(Map.of("oak_log", 20, "oak_planks", 40)).get("oak_log"), "the logs of the frame and those for the boards");
    }

    @Test void stonesOfBothKindsPayForBricksAndSandForPanes() {
        assertEquals(Map.of("stone_bricks", 200, "stone", 200, "cobblestone", 200), uses(Map.of("stone_bricks", 200)));
        assertEquals(Map.of("glass", 64, "sand", 64), uses(Map.of("glass", 64)));
    }

    @Test void furnacesAreTakenAsTheyAreOrAsTheirStones() {
        var uses = uses(Map.of("furnace", 4, "stone_bricks", 40));
        assertEquals(4, uses.get("furnace"));
        assertEquals(72, uses.get("cobblestone"));
    }

    /** Nobody has seen a spruce. The logs next door pay for the boards all the same, and scouts only leave for what is still lacking. */
    @Test void nobodyLooksForWhatLiesNextDoor() {
        var book = List.of(new Recipe("planks", Kind.CRAFT, "spruce_planks", 4, 0, 0, List.of(List.of("spruce_log"))));
        var spruce = java.util.Set.of("spruce_log");
        var shut = SchematicMaterials.routes(book, spruce, spruce, SchematicPlan.SKILLS);
        var ordered = SchematicMaterials.routes(book, spruce, java.util.Set.of(), spruce, SchematicPlan.SKILLS);
        var bill = Map.of("spruce_planks", 40);
        assertFalse(HouseStock.uses(bill, SchematicMaterials.plan(bill, Map.of(), shut)).containsKey("spruce_log"), "that is why an order asks with its own ways");
        assertEquals(Map.of("spruce_planks", 40, "spruce_log", 10), HouseStock.uses(bill, SchematicMaterials.plan(bill, Map.of(), ordered)));
        assertEquals(Map.of(), SchematicMaterials.plan(bill, Map.of("spruce_log", 10), ordered).gather());
        assertEquals(Map.of("spruce_log", 6), SchematicMaterials.plan(bill, Map.of("spruce_log", 4), ordered).gather());
    }

    @Test void earthIsDugBesideTheSite() { assertTrue(uses(Map.of("dirt", 30, "grass_block", 9)).isEmpty()); }

    /** What is in the packs is off the bill, and a board next door takes its quarter of a log off it. */
    @Test void whatIsStillMadeOrGathered() {
        var bill = Map.of("oak_planks", 40, "oak_log", 20, "stone_bricks", 16);
        assertEquals(30, plan(bill, Map.of()).parts(Map.of("oak_log", 128)).get("oak_log"), "the whole need of a raw material");
        assertEquals(20, plan(bill, Map.of()).parts(Map.of("oak_log", 128, "oak_planks", 40)).get("oak_log"));
        assertEquals(24, plan(bill, Map.of("oak_log", 6)).parts(Map.of()).get("oak_log"));
        assertEquals(6, plan(bill, Map.of("stone", 10)).parts(Map.of("cobblestone", 64)).get("cobblestone"));
        assertFalse(plan(bill, Map.of()).parts(Map.of("stone_bricks", 16)).containsKey("cobblestone"));
    }

    /** What the fire has done before the order lies there for the bricks. */
    @Test void burnedStonesThatLieReadyAreFetchedForTheBricks() {
        var bill = Map.of("stone_bricks", 202, "glass", 96, "oak_log", 262);
        var ready = Map.of("stone", 200, "glass", 96, "cobblestone", 64);
        var parts = plan(bill, Map.of()).parts(ready);
        assertEquals(204, parts.get("stone"), parts.toString());
        assertEquals(4, parts.get("cobblestone"), "only what is not burned yet");
        assertEquals(96, parts.get("glass"));
        assertEquals(144, plan(bill, Map.of("stone", 60, "cobblestone", 132)).parts(ready).get("stone"), "raw stones in a pack do not keep the burned ones there");
        assertFalse(plan(bill, Map.of("stone_bricks", 202)).parts(ready).containsKey("stone"));
    }

    @Test void burnedGoodsComeInTheFirstLoadsWhateverTheGroundWants() {
        var open = row("oak_log", 262, "glass", 96, "stone", 200, "sand", 33);
        HouseStock.rest(open, Set.of(), true);
        assertEquals(row("glass", 96, "stone", 200), open);
        assertEquals(List.of(row("glass", 64, "stone", 64), row("glass", 32, "stone", 64), row("stone", 72)), visits(open, Map.of("glass", 96, "stone", 200), 6), "nobody goes for the last eight");
    }

    /** At a lodge with everything in its store Iris, Atlas and Poseidon were each away for 300 ticks for one log. */
    @Test void nobodyWalksForAHandfulThatTheWallDoesNotTakeSoon() {
        assertTrue(HouseStock.waits(Map.of("oak_log", 1), Set.of("stone_bricks"), Set.of()));
        assertTrue(HouseStock.waits(Map.of("oak_planks", 7, "oak_slab", 8), Set.of(), Set.of()));
        assertFalse(HouseStock.waits(Map.of("oak_door", 3), Set.of("oak_door"), Set.of("oak_planks")), "the last of it, and the wall waits");
        assertTrue(HouseStock.waits(Map.of("oak_planks", 3), Set.of("oak_planks"), Set.of("oak_planks")), "somebody brings some already");
        assertFalse(HouseStock.waits(Map.of("oak_planks", 3, "oak_door", 1), Set.of("oak_planks", "oak_door"), Set.of("oak_planks")));
        assertFalse(HouseStock.waits(Map.of("oak_planks", 12, "stone_bricks", 4), Set.of(), Set.of("oak_planks")));
    }

    @Test void whoeverGoesForAHandfulTakesMoreOfTheSameAlong() {
        var load = row("oak_planks", 7, "cobblestone", 8);
        HouseStock.fill(load, Map.of("oak_planks", 90, "cobblestone", 200), Map.of("oak_planks", 160));
        assertEquals(row("oak_planks", 32, "cobblestone", 8), load);
        load = row("oak_planks", 7);
        HouseStock.fill(load, Map.of("oak_planks", 90), Map.of("oak_planks", 9));
        assertEquals(row("oak_planks", 9), load, "no more than the wall takes");
        load = row("oak_planks", 64);
        HouseStock.fill(load, Map.of("oak_planks", 90), Map.of("oak_planks", 90));
        assertEquals(row("oak_planks", 64), load);
    }

    /** Hermes, Hestia, Hades and Ares went to one box for two logs. */
    @Test void aLoadBeginsAtAStoreOnlyWhenEnoughLiesThere() {
        assertFalse(HouseStock.worth(2, 24));
        assertTrue(HouseStock.worth(16, 24));
        assertTrue(HouseStock.worth(8, 8));
        assertFalse(HouseStock.worth(-22, 24), "a mate takes them");
        assertFalse(HouseStock.worth(0, 0));
    }

    /** Two went for 64 logs each and a third one for six, with 650 cells of ground in the way and wood for the next 300 blocks in the packs. */
    @Test void whileTheGroundWantsHandsOnlyWhatTheNextBlocksLackIsFetched() {
        var open = row("oak_log", 64, "sand", 33, "cobblestone", 80, "glass", 20);
        HouseStock.rest(open, Set.of("glass"), true);
        assertEquals(row("cobblestone", 80, "glass", 20), open, "stones take a long time in the fire");
        open = row("oak_log", 64, "sand", 33);
        HouseStock.rest(open, Set.of(), false);
        assertEquals(row("oak_log", 64, "sand", 33), open);
    }

    @Test void whatTheNextBlocksLackGoesByThePacksAndByThoseOnTheWay() {
        var next = Map.of("oak_planks", 40, "stone_bricks", 8);
        assertEquals(Set.of("oak_planks", "oak_log", "stone_bricks", "stone", "cobblestone"), plan(next, Map.of()).lacks(next, Map.of()));
        assertEquals(Set.of(), plan(next, Map.of("oak_log", 4, "stone_bricks", 8)).lacks(next, Map.of("oak_log", 6)));
        assertTrue(plan(next, Map.of("oak_log", 4, "stone_bricks", 8)).lacks(next, Map.of()).contains("oak_log"));
    }

    /** One after the other sets out until everything is promised. */
    private static List<Map<String, Integer>> visits(Map<String, Integer> open, Map<String, Integer> there, int crew) {
        Map<String, Integer> due = new LinkedHashMap<>(open), left = new LinkedHashMap<>(there);
        var visits = new ArrayList<Map<String, Integer>>();
        while (HouseStock.load(due, left, crew) instanceof Map<String, Integer> load && !load.isEmpty()) {
            visits.add(load);
            load.forEach((item, count) -> { due.merge(item, -count, Integer::sum); left.merge(item, -count, Integer::sum); });
        }
        return visits;
    }

    private static Map<String, Integer> row(Object... pairs) {
        var row = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) row.put((String) pairs[i], (Integer) pairs[i + 1]);
        return row;
    }

    /** The shares of twenty-five builders were sixteen pieces each, and eight walked there for 128 logs. */
    @Test void oneTakesAStackOfEachKindAndNobodyGoesForAHandful() {
        var visits = visits(row("oak_log", 420, "cobblestone", 394, "glass", 96), Map.of("oak_log", 128, "cobblestone", 192, "glass", 64), 25);
        assertEquals(List.of(row("oak_log", 64, "cobblestone", 64, "glass", 64), row("oak_log", 64, "cobblestone", 64), row("cobblestone", 64)), visits);
        assertEquals(List.of(row("oak_planks", 60)), visits(row("oak_planks", 60), Map.of("oak_planks", 300), 5), "no more than the house takes");
        assertTrue(visits(row("oak_planks", 0), Map.of("oak_planks", 300), 5).isEmpty());
    }

    @Test void aLargeStoreGoesByFullPacks() {
        assertEquals(List.of(row("cobblestone", 576), row("cobblestone", 424)), visits(row("cobblestone", 1_000), Map.of("cobblestone", 5_000), 1));
        var kinds = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < 12; i++) kinds.put("kind" + i, 64);
        assertEquals(HouseTrip.LOAD, HouseStock.load(kinds, kinds, 25).size(), "the pack is full");
    }

    /** One visitor at a time takes one stack there, so the plan does not wait for all that such a house holds. */
    @Test void ofARoomOfTheSettlementAFewStacksCount() {
        assertEquals(Map.of("cobblestone", 192), HouseStock.visits(Map.of("cobblestone", 1_000, "oak_log", 30), 3));
        assertEquals(Map.of("cobblestone", 70, "oak_log", 30), HouseStock.visits(Map.of("cobblestone", 70, "oak_log", 30, "coal", 64), 3), "and no coal");
        assertTrue(HouseStock.visits(Map.of(), 3).isEmpty());
    }

    @Test void whoeverIsThereTakesTheToolThatItLacks() {
        var there = Map.of("iron_axe", 1, "stone_axe", 2, "stone_pickaxe", 1, "wooden_shovel", 1, "oak_log", 9);
        assertEquals(List.of("iron_axe", "stone_pickaxe"), HouseStock.tools(there, kind -> 0), "the best one, and no wooden one");
        assertEquals(List.of("iron_axe"), HouseStock.tools(there, kind -> kind.equals("pickaxe") ? 2 : 1), "one of wood is not enough");
        assertTrue(HouseStock.tools(there, kind -> 4).isEmpty());
        assertFalse(HouseStock.pays("iron_axe") || HouseStock.pays("coal"), "no reason for a walk");
        assertTrue(HouseStock.pays("cobblestone"));
        assertEquals(26, HouseStock.coals(202));
    }

    @Test void coalAndToolsAreNoReasonToBeginAtAHouse() {
        assertTrue(HouseStock.stocked(Map.of("oak_log", 10, "cobblestone", 6)), "together they are a load");
        assertFalse(HouseStock.stocked(Map.of("oak_log", 15)));
        assertFalse(HouseStock.stocked(Map.of("coal", 64, "iron_axe", 1)));
        assertFalse(HouseStock.stocked(Map.of()));
    }

    /** r3-n100-full at 1,600: 181 logs due, 135 in the packs, 44 at home, and three out at the trees. Six went home for eight each. */
    @Test void aCellIsGivenBackOnlyForAVisitThatBringsSomethingForIt() {
        java.util.function.Predicate<String> furnace = Set.of("furnace", "cobblestone")::contains;
        assertFalse(HouseStock.helps(Map.of("oak_stairs", 36), furnace));
        assertTrue(HouseStock.helps(Map.of("oak_stairs", 36, "cobblestone", 64), furnace));
        assertFalse(HouseStock.helps(Map.of(), furnace));
    }

    @Test void nobodyIsCalledBackForWhatLiesAtHomeBeforeSomebodyGoesForIt() {
        var open = Map.of("oak_log", 181 - 135);
        var home = new java.util.HashMap<>(Map.of("oak_log", 44));
        var visit = HouseStock.load(open, home, 24);
        assertEquals(Map.of("oak_log", 44), visit, "all of it in one load");
        assertFalse(HouseStock.waits(visit, Set.of(), Set.of()), "and at once");
        assertFalse(HouseStock.brought("oak_log", visit), "the woodcutters go on");
        assertTrue(HouseStock.brought("sand", visit), "that has nothing to do with them");
        // One of the crew is on the way.
        home.merge("oak_log", -visit.get("oak_log"), Integer::sum);
        var next = HouseStock.load(Map.of("oak_log", 2), home, 24);
        assertEquals(Map.of(), next, "nobody goes after the first one");
        assertTrue(HouseStock.brought("oak_log", next), "now they can come back");
    }
}
