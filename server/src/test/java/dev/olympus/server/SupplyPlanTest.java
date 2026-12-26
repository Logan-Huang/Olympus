package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Stock;
import dev.olympus.server.SupplyPlan.Work;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SupplyPlanTest {
    @Test void stickErrandPreservesTheFenceBoardsAndRechecksThePack() {
        var bill = Map.of("spruce_fence", 3);
        var pack = Map.of("spruce_planks", 4, "birch_planks", 2);
        var load = plan(bill, bill, pack, 3, VanillaBook.RECIPES).next(pack, l -> l.item().equals("stick"));
        assertNotNull(load);
        assertEquals(4, load.count());
        assertEquals(List.of("birch_planks", "birch_planks"), load.quote().inputs());
        assertEquals(0, SchematicMaterials.allocate(load.quote(), Map.of("spruce_planks", 4)).affordable());
    }

    private static final List<String> STONE = List.of("stone"), ROCK = List.of("cobblestone"), PLANK = List.of("spruce_planks"), NONE = List.of();
    private static final List<Recipe> BOOK = List.of(
            new Recipe("planks", Kind.CRAFT, "spruce_planks", 4, 0, 0, List.of(List.of("spruce_log"))),
            new Recipe("stairs", Kind.CRAFT, "spruce_stairs", 4, 3, 3,
                    List.of(PLANK, NONE, NONE, PLANK, PLANK, NONE, PLANK, PLANK, PLANK)),
            new Recipe("stone", Kind.SMELT, "stone", 1, 0, 0, List.of(List.of("cobblestone"))),
            new Recipe("bricks", Kind.CRAFT, "stone_bricks", 4, 2, 2, List.of(STONE, STONE, STONE, STONE)),
            new Recipe("glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand"))),
            new Recipe("furnace", Kind.CRAFT, "furnace", 1, 3, 3, List.of(ROCK, ROCK, ROCK, ROCK, NONE, ROCK, ROCK, ROCK, ROCK)));
    private static final Map<String, Integer> OUT = Map.of();
    private static final Map<String, Integer> LODGE = Map.of("stone_bricks", 400, "spruce_planks", 240, "spruce_stairs", 60, "glass", 40);

    private static SchematicMaterials.Routes ways(List<Recipe> book) { return SchematicMaterials.routes(book, SchematicPlan.SOURCES, SchematicPlan.SKILLS); }

    private static SupplyPlan plan(Map<String, Integer> bill, Map<String, Integer> stock, int crew) { return plan(bill, bill, stock, crew, BOOK); }

    /** Nothing can be laid yet, and everything the crew has is on the site. */
    private static SupplyPlan plan(Map<String, Integer> soon, Map<String, Integer> all, Map<String, Integer> stock, int crew, List<Recipe> book) {
        return new SupplyPlan(Map.of(), soon, all, here(stock), crew, ways(book), null);
    }

    private static Stock here(Map<String, Integer> stock) { return new Stock(stock, stock, Map.of(), Map.of(), Map.of(), 0, OUT, 0); }

    /** The crew sets out one after the other with empty packs, and nobody is back yet. */
    private static List<Load> setOut(Map<String, Integer> now, Map<String, Integer> all, int crew) { return setOut(now, all, crew, BOOK, true); }

    /** @param trust whether they still get nearer to what they went for. */
    private static List<Load> setOut(Map<String, Integer> now, Map<String, Integer> all, int crew, List<Recipe> book, boolean trust) {
        var out = new ArrayList<Load>();
        for (int i = 0; i < crew; i++) {
            Map<String, Integer> coming = new HashMap<>(), quick = new HashMap<>(), hands = new HashMap<>();
            for (var load : out) {
                hands.merge(load.item(), 1, Integer::sum);
                if (!trust) continue;
                coming.merge(load.item(), load.count(), Integer::sum);
                if (load.quick()) quick.merge(load.item(), load.count(), Integer::sum);
            }
            var load = new SupplyPlan(now, all, all, new Stock(Map.of(), Map.of(), Map.of(), coming, quick, trust ? (int) out.stream().filter(Load::quick).count() : 0, hands, 0), crew, ways(book), null)
                    .next(Map.of(), l -> true);
            if (load != null) out.add(load);
        }
        return out;
    }

    @Test void theLastTwelveStonesAreSharedOut() {
        // The cottage of the night of the 24th: one was out for all twelve, three stood in the yard for 3,500 ticks.
        var due = Map.of("sandstone", 12);
        var out = setOut(due, due, 4);
        // Breaking twelve is quick, the way is what costs. One brings them all, and a second one looks somewhere else.
        assertEquals(List.of(new Load(Work.GATHER, "sandstone", 12, true), new Load(Work.GATHER, "sandstone", 12, true)), out);
        // Many hands do not all run for the same twelve.
        assertTrue(setOut(due, due, 25).stream().mapToInt(Load::count).sum() <= 28);
    }

    @Test void whatIsOnlyPromisedDoesNotKeepOthersFromLookingButAPackDoes() {
        var due = Map.of("sandstone", 12);
        var promised = new Stock(Map.of(), Map.of(), Map.of(), Map.of("sandstone", 12), Map.of(), 0, OUT, 0);
        assertEquals(new Load(Work.GATHER, "sandstone", 12, true), new SupplyPlan(due, due, due, promised, 4, ways(BOOK), null).next(Map.of(), l -> true));
        // Two pairs are enough, and what somebody carries home needs no search.
        assertNull(new SupplyPlan(due, due, due, new Stock(Map.of(), Map.of(), Map.of(), Map.of("sandstone", 24), Map.of("sandstone", 12), 2, OUT, 0), 4, ways(BOOK), null).next(Map.of(), l -> true));
        assertNull(new SupplyPlan(due, due, due, new Stock(Map.of(), Map.of("sandstone", 12), Map.of("sandstone", 12), Map.of(), Map.of(), 0, OUT, 0), 4, ways(BOOK), null).next(Map.of(), l -> true));
    }

    @Test void aFewHandsKeepTheWallGoingAndTheOthersGoForWholeLoads() {
        // The lodge at its restart: a wall of boards, three stones and four panes could be laid at once.
        var now = Map.of("spruce_planks", 40, "stone_bricks", 3, "glass", 4);
        var out = setOut(now, Map.of("spruce_planks", 316, "spruce_log", 204, "stone_bricks", 109, "glass", 84), 16);
        var runners = out.stream().filter(Load::quick).toList();
        assertEquals(16, out.size());
        // The panes and the bricks burn first, so nobody runs for a few of those.
        assertEquals(1, runners.size(), out.toString());
        // Two trees in one trip: the house takes two hundred more of them.
        assertEquals(new Load(Work.GATHER, "spruce_log", 12, true), runners.getFirst());
        assertTrue(runners.stream().allMatch(l -> l.count() <= SupplyPlan.HANDFUL), out.toString());
        assertTrue(runners.stream().filter(l -> l.item().equals("spruce_log")).mapToInt(Load::count).sum() >= 10, "all ten logs: " + out);
        assertTrue(out.stream().filter(l -> !l.quick()).allMatch(l -> l.count() >= SupplyPlan.LEAST), out.toString());
    }

    /** Nobody goes home from the rock without the stones for the furnaces, and nobody makes more of them than the rest of the rock fills. */
    @Test void theFurnacesForTheFireArePartOfTheBill() {
        var bill = Map.of("stone_bricks", 88, "glass", 40);
        var none = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, OUT, 9);
        var plan = new SupplyPlan(Map.of(), bill, bill, none, 10, ways(BOOK), null);
        assertEquals(88 + 9 * 8, plan.gather().get("cobblestone"));
        assertEquals(new Load(Work.CRAFT, "furnace", 3), plan.next(Map.of("cobblestone", 55), l -> l.work() != Work.SMELT));
        // What is over goes into them, and not into more of them.
        var pack = Map.of("cobblestone", 31, "furnace", 3);
        assertNull(new SupplyPlan(Map.of(), bill, bill, none, 10, ways(BOOK), null).next(pack, l -> l.item().equals("furnace")));
        // A few pieces are no reason for a row of them.
        var few = Map.of("glass", 8);
        assertEquals(8, new SupplyPlan(Map.of(), few, few, none, 10, ways(BOOK), null).gather().get("cobblestone"));
    }

    @Test void whatSomebodyHasCutAlreadyNeedsNoRunner() {
        var now = Map.of("spruce_planks", 40);
        var cut = new Stock(Map.of(), Map.of("spruce_log", 12), Map.of(), Map.of("spruce_log", 20), Map.of(), 0, OUT, 0);
        assertFalse(new SupplyPlan(now, LODGE, LODGE, cut, 16, ways(BOOK), null).next(Map.of(), l -> true).quick());
        var promised = new Stock(Map.of(), Map.of(), Map.of(), Map.of("spruce_log", 32), Map.of(), 0, OUT, 0);
        assertTrue(new SupplyPlan(now, LODGE, LODGE, promised, 16, ways(BOOK), null).next(Map.of(), l -> true).quick());
    }

    private static boolean calls(String item, Map<String, Integer> here, Map<String, Integer> back) {
        var now = Map.of("spruce_planks", 40, "stone_bricks", 3);
        return new SupplyPlan(now, LODGE, LODGE, new Stock(here, Map.of("spruce_log", 90, "cobblestone", 30), back, Map.of("spruce_log", 60), Map.of(), 0, OUT, 0), 16, ways(BOOK), null).calls(item);
    }

    @Test void theWallCallsForWhatIsMissingUntilEnoughIsOnTheWayBack() {
        assertTrue(calls("spruce_log", Map.of(), Map.of()));
        // One tree is not enough for forty boards, two are.
        assertTrue(calls("spruce_log", Map.of(), Map.of("spruce_log", 7)));
        assertFalse(calls("spruce_log", Map.of(), Map.of("spruce_log", 14)));
        // Nothing here to be laid out of it, or not before a furnace has done its part.
        assertFalse(calls("sand", Map.of(), Map.of()));
        assertFalse(calls("cobblestone", Map.of(), Map.of()));
    }

    @Test void nobodyIsCalledBackWhileThereIsSomethingToLay() {
        assertFalse(calls("spruce_log", Map.of("spruce_planks", 5), Map.of()));
        assertFalse(calls("spruce_log", Map.of("spruce_log", 2), Map.of()));
        // Rock for a furnace is nothing to lay.
        assertTrue(calls("spruce_log", Map.of("cobblestone", 30), Map.of()));
    }

    @Test void aPackIsWorthTheBlocksThatCanBeLaidOutOfItNow() {
        var plan = new SupplyPlan(Map.of("spruce_planks", 10, "glass", 4), LODGE, LODGE, here(Map.of()), 16, ways(BOOK), null);
        assertEquals(12, plan.layable(Map.of("spruce_planks", 56, "glass", 2, "stone_bricks", 9)));
        assertEquals(0, plan.layable(Map.of("spruce_log", 7)));
    }

    @Test void theFireForTheRoofIsLitBeforeAnotherTripForTheWall() {
        var sand = Map.of("sand", 40);
        assertEquals(new Load(Work.SMELT, "glass", 40), plan(Map.of("spruce_planks", 200), LODGE, sand, 10, BOOK).next(sand, l -> true));
    }

    /** Everybody asks one after the other, and what the ones before went for counts as good as here. */
    private static Map<String, Integer> send(Map<String, Integer> bill, int crew) {
        var coming = new HashMap<String, Integer>();
        for (int i = 0; i < crew; i++) {
            var load = plan(bill, coming, crew).next(Map.of(), l -> true);
            if (load == null) break;
            assertEquals(Work.GATHER, load.work());
            coming.merge(load.item(), load.count(), Integer::sum);
        }
        return coming;
    }

    @Test void theCrewSpreadsOverTheMaterialsByTheWorkInThem() {
        var ten = send(LODGE, 10);
        assertEquals(3, ten.size(), "stone, logs and sand at the same time: " + ten);
        assertTrue(ten.get("cobblestone") > ten.get("sand"), ten.toString());
        // Eighty-three logs and four hundred stones.
        assertTrue(ten.get("spruce_log") <= 83 && ten.get("cobblestone") <= 400, ten.toString());
    }

    @Test void nobodyIsSentForWhatIsAlreadyOnTheWay() {
        var all = send(LODGE, 200);
        assertEquals(400, all.get("cobblestone"));
        assertEquals(40, all.get("sand"));
        assertEquals(83, all.get("spruce_log"));
        assertNull(plan(LODGE, all, 10).next(Map.of(), l -> true));
    }

    @Test void loadsAreStacksWhileMuchIsDueAndSmallAtTheEnd() {
        assertEquals(new Load(Work.GATHER, "cobblestone", 128), plan(Map.of("stone_bricks", 2000), Map.of(), 10).next(Map.of(), l -> true));
        assertEquals(new Load(Work.GATHER, "cobblestone", 16), plan(Map.of("stone_bricks", 40), Map.of(), 10).next(Map.of(), l -> true));
        // Ten are no work for two.
        assertEquals(new Load(Work.GATHER, "cobblestone", 12), plan(Map.of("stone_bricks", 10), Map.of(), 10).next(Map.of(), l -> true));
        // Forty each, in whole trees.
        assertEquals(42, plan(Map.of("spruce_planks", 4000), Map.of(), 25).next(Map.of(), l -> true).count());
    }

    @Test void moreHandsBringMoreAtTheSameTime() {
        int ten = send(Map.of("stone_bricks", 4000), 10).get("cobblestone"), all = send(Map.of("stone_bricks", 4000), 25).get("cobblestone");
        assertEquals(1280, ten);
        assertTrue(all >= 2400, "" + all);
    }

    @Test void whoHoldsTheInputMakesTheNextStepOutOfIt() {
        assertEquals(new Load(Work.SMELT, "stone", 40), plan(LODGE, Map.of("cobblestone", 40), 10).next(Map.of("cobblestone", 40), l -> true));
        assertEquals(new Load(Work.CRAFT, "stone_bricks", 64), plan(LODGE, Map.of("stone", 64), 10).next(Map.of("stone", 64), l -> true));
        var logs = Map.of("spruce_log", 20);
        assertEquals("spruce_planks", plan(LODGE, logs, 10).next(logs, l -> true).item());
        // Boards for the wall stay boards while the wall still needs all of them.
        var boards = Map.of("spruce_planks", 12);
        assertNotEquals(Work.CRAFT, plan(Map.of("spruce_planks", 100, "stone_bricks", 40), boards, 10).next(boards, l -> true).work());
    }

    @Test void sixBrickBlocksDoNotWaitForTheLastFourClayBalls() {
        // The front still wants timber. A worker below the field threshold can use a furnace at camp.
        var front = Map.of("spruce_log", 108);
        var bill = Map.of("spruce_log", 108, "bricks", 6);
        var pack = Map.of("clay_ball", 20, "coal", 21, "furnace", 3, "cobblestone", 181);
        var routes = ways(VanillaBook.RECIPES);
        int kilns = SmeltPlan.kilns(SmeltPlan.pieces(bill), 13);
        var camp = new Stock(pack, pack, OUT, OUT, OUT, 0, OUT, kilns);
        var supply = new SupplyPlan(front, bill, bill, camp, 13, routes, "spruce_log");
        assertEquals(4, supply.gather().get("clay_ball"));
        assertEquals(24, supply.smelting("brick"));
        assertTrue(supply.burns(pack));
        assertEquals(Work.GATHER, supply.next(pack, l -> true).work());
        assertFalse(SchematicSupply.fieldReady(8.33f, 15, false));
        var load = supply.next(pack, l -> l.work() != Work.GATHER);
        assertEquals(new Load(Work.SMELT, "brick", 20), load);
        var product = SmeltPlan.product(load.item());
        int batch = SmeltPlan.batch(product, supply.smelting(load.item()), 0, 0, kilns);
        assertEquals(8, SiteKiln.brickLoad(product, batch, pack.get("clay_ball"), 0));
        assertEquals(new SmeltPlan.Fuel("coal", 1), SmeltPlan.fuel(batch, pack, id -> false).orElseThrow());

        // The other pack is still on the way back. Only the clay actually held can enter this furnace.
        var split = Map.of("clay_ball", 8, "coal", 1, "furnace", 1);
        var travel = new Stock(split, pack, Map.of("clay_ball", 12), OUT, OUT, 0, OUT, kilns);
        var inbound = new SupplyPlan(front, bill, bill, travel, 13, routes, "spruce_log");
        assertEquals(new Load(Work.SMELT, "brick", 8), inbound.next(split, l -> l.work() != Work.GATHER));
        assertFalse(inbound.burns(Map.of("coal", 1, "furnace", 1)));
    }

    @Test void oneClayCutCanFinishTheNextBrickBlockBeforeTheBulkWallLoad() {
        // Wrenstep has one loose brick left. Without a standing cutter the bench makes six walls.
        var bill = Map.of("bricks", 2, "brick_wall", 1);
        var bench = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.BENCH);
        var pack = Map.of("brick", 1, "clay_ball", 4, "oak_planks", 2);
        var partial = new SupplyPlan(bill, bill, bill, here(pack), 13, bench, null);
        assertEquals(31, partial.smelting("brick"));
        assertEquals(27, partial.gather().get("clay_ball"));
        assertFalse(partial.burns(Map.of("clay_ball", 4, "coal", 1)), "still below the bulk minimum even with fuel");

        // A direct placement job prices whole blocks using this worker's own loose bricks.
        var blocks = SmeltPlan.product("bricks");
        int own = SiteKiln.fired("bricks", blocks, pack);
        int batch = Math.min(blocks.pieces(2) - own, SmeltPlan.batch(blocks, 2, 0, 0, 3));
        int fire = SiteKiln.brickLoad(blocks, batch, pack.get("clay_ball"), own);
        assertEquals(3, fire);
        assertEquals(new SmeltPlan.Fuel("oak_planks", 2), SmeltPlan.fuel(fire, pack, id -> false).orElseThrow());
        assertTrue(SmeltPlan.fuel(4, pack, id -> false).isEmpty());
        assertEquals(0, SiteKiln.brickLoad(blocks, batch, 2, own));
        var recipe = VanillaBook.RECIPES.stream().filter(r -> r.kind() == Kind.CRAFT && r.output().equals("bricks"))
                .findFirst().orElseThrow();
        assertEquals(0, SchematicMaterials.allocate(recipe, Map.of("brick", fire)).affordable());
        assertEquals(1, SchematicMaterials.allocate(recipe, Map.of("brick", fire + own)).affordable());

        var full = Map.of("brick", 1, "clay_ball", 8, "coal", 1);
        var bulk = new SupplyPlan(bill, bill, bill, here(full), 13, bench, null);
        assertEquals(new Load(Work.SMELT, "brick", 8), bulk.next(full, l -> true));
        assertEquals(new SmeltPlan.Fuel("coal", 1), SmeltPlan.fuel(8, full, id -> false).orElseThrow());
    }

    @Test void theLastEightClayBallsCanBeInTwoPacks() {
        var loose = List.of("brick");
        var ball = List.of("clay_ball");
        var book = List.of(new Recipe("brick", Kind.SMELT, "brick", 1, 0, 0, List.of(ball)),
                new Recipe("clay", Kind.CRAFT, "clay", 1, 2, 2, List.of(ball, ball, ball, ball)),
                new Recipe("bricks", Kind.CRAFT, "bricks", 1, 2, 2, List.of(loose, loose, loose, loose)));
        var bill = Map.of("bricks", 2);
        var pack = Map.of("clay_ball", 4, "coal", 1);
        var both = Map.of("clay_ball", 8, "coal", 2);
        var supply = plan(bill, bill, both, 2, book);
        assertTrue(supply.gather().isEmpty());
        assertEquals(8, supply.smelting("brick"));
        var load = new Load(Work.SMELT, "brick", 4);
        assertEquals(load, supply.next(pack, l -> true));
        assertTrue(supply.burns(pack));
        assertFalse(supply.burns(Map.of("coal", 1)));

        var busy = new Stock(both, both, OUT, OUT, OUT, 0, Map.of("brick", 1), 0);
        assertFalse(new SupplyPlan(OUT, bill, bill, busy, 2, ways(book), null).burns(pack));
        var after = plan(bill, bill, Map.of("clay_ball", 4, "brick", 4, "coal", 1), 2, book);
        assertEquals(load, after.next(pack, l -> true));

        var promised = new Stock(pack, pack, OUT, Map.of("clay_ball", 4), OUT, 0, OUT, 0);
        assertFalse(new SupplyPlan(OUT, bill, bill, promised, 2, ways(book), null).burns(pack));
        var away = new Stock(pack, both, OUT, OUT, OUT, 0, OUT, 0);
        assertFalse(new SupplyPlan(OUT, bill, bill, away, 2, ways(book), null).burns(pack));
        var shared = plan(bill, Map.of("bricks", 2, "clay", 1), both, 2, book);
        assertEquals(4, shared.gather().get("clay_ball"));
        assertFalse(shared.burns(pack));
    }

    @Test void aFewLeftoversAreNoReasonForTheBench() {
        var few = Map.of("stone", 4);
        assertEquals(Work.GATHER, plan(LODGE, few, 10).next(few, l -> true).work());
        // Unless those are all that is due.
        assertEquals(new Load(Work.CRAFT, "stone_bricks", 4), plan(Map.of("stone_bricks", 4), few, 10).next(few, l -> true));
    }

    @Test void theNextCoursesComeBeforeTheRoof() {
        var next = plan(Map.of("glass", 20), LODGE, Map.of(), 10, BOOK).next(Map.of(), l -> true);
        assertEquals("sand", next.item());
        // Covered: then the rest of the building, ahead of time.
        assertNotEquals("sand", plan(Map.of("glass", 20), LODGE, Map.of("sand", 40), 10, BOOK).next(Map.of(), l -> true).item());
    }

    @Test void whatNobodyFoundIsLeftAloneAndAnotherMaterialIsNext() {
        var next = plan(LODGE, Map.of(), 10).next(Map.of(), l -> !l.item().equals("cobblestone"));
        assertEquals("sand", next.item());
        assertEquals("spruce_log", plan(LODGE, Map.of(), 10).next(Map.of(), l -> !l.item().equals("cobblestone") && !l.item().equals("sand")).item());
        assertNull(plan(LODGE, Map.of(), 10).next(Map.of(), l -> false));
    }

    @Test void theSameBillGivesTheSameAnswer() {
        for (int i = 0; i < 20; i++) assertEquals(plan(LODGE, Map.of(), 10).next(Map.of(), l -> true), plan(new HashMap<>(LODGE), Map.of(), 10).next(Map.of(), l -> true));
    }

    @Test void oneLogOfTheLocalWoodDecidesWhatABoxIsMadeOf() {
        var any = List.of("oak_planks", "spruce_planks");
        var book = List.of(new Recipe("oak", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))), BOOK.getFirst(),
                new Recipe("chest", Kind.CRAFT, "chest", 1, 3, 3, List.of(any, any, any, any, NONE, any, any, any, any)));
        var bill = Map.of("chest", 4);
        assertEquals(Map.of("oak_log", 8), plan(bill, bill, Map.of(), 10, book).gather());
        assertEquals(Map.of("spruce_log", 8), new SupplyPlan(Map.of(), bill, bill, here(Map.of()), 10, ways(book), "spruce_log").gather());
    }

    @Test void nobodySetsOutForWhatIsShutToday() {
        var bill = Map.of("glass", 24, "cobblestone", 24);
        var today = SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, java.util.Set.of("sand", "red_sand"), SchematicPlan.SKILLS);
        var plan = new SupplyPlan(bill, bill, bill, here(Map.of()), 6, today, null);
        assertFalse(plan.gather().containsKey("sand"), plan.gather().toString());
        assertNull(plan.next(Map.of(), l -> !l.item().equals("cobblestone")));
        assertEquals("cobblestone", plan.next(Map.of(), l -> true).item());
        // The same bill on the day after somebody has seen a beach.
        assertTrue(plan(bill, Map.of(), 6).gather().containsKey("sand"));
        // What the crew holds already is still used up.
        var held = new SupplyPlan(bill, bill, bill, here(Map.of("sand", 24, "coal", 8)), 6, today, null);
        assertEquals(Work.SMELT, held.next(Map.of("sand", 24, "coal", 8), l -> l.work() == Work.SMELT).work());
    }

    @Test void nobodyWalksToTheRockForFiveStones() {
        // The Astra cottage of the 24th: five trips of five hundred ticks each for five to fourteen stones.
        var now = Map.of("cobblestone", 9);
        var all = Map.of("cobblestone", 150, "spruce_log", 40);
        assertEquals(new Load(Work.GATHER, "cobblestone", SupplyPlan.HANDFUL, true), new SupplyPlan(now, all, all, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true));
        // The last few are shared out.
        var last = Map.of("cobblestone", 20);
        assertEquals(10, new SupplyPlan(now, last, last, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true).count());
        // Two trees instead of one.
        var logs = Map.of("spruce_log", 6);
        assertEquals(12, new SupplyPlan(logs, all, all, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> l.item().equals("spruce_log")).count());
    }

    /** The Astra cottage of the 24th at 588 of 620: four of six looked for the same six logs, nobody was out for a stone. */
    private static final Map<String, Integer> TAIL = Map.ofEntries(Map.entry("spruce_slab", 10), Map.entry("cobblestone", 5), Map.entry("andesite", 4),
            Map.entry("mossy_cobblestone", 3), Map.entry("spruce_stairs", 3), Map.entry("spruce_trapdoor", 2), Map.entry("oak_door", 1),
            Map.entry("spruce_fence", 1), Map.entry("cobblestone_stairs", 1), Map.entry("cobblestone_wall", 1));

    @Test void theLastThingsOnTheBillAreSharedOutByKind() {
        for (boolean trust : List.of(true, false)) for (var now : List.of(TAIL, Map.<String, Integer>of())) {
            var out = setOut(now, TAIL, 6, VanillaBook.RECIPES, trust);
            var kinds = out.stream().collect(java.util.stream.Collectors.groupingBy(Load::item, java.util.stream.Collectors.counting()));
            assertTrue(kinds.keySet().containsAll(List.of("spruce_log", "cobblestone", "andesite", "oak_log")), out.toString());
            // Somebody else may look in another direction once everything has its runner, but no third one.
            assertTrue(kinds.values().stream().allMatch(n -> n <= 2), out.toString());
            // The second one for the same logs only after everything else has somebody.
            var items = out.stream().map(Load::item).toList();
            int second = items.lastIndexOf("spruce_log");
            if (second != items.indexOf("spruce_log")) assertEquals(kinds.size(), items.subList(0, second).stream().distinct().count(), out.toString());
            assertTrue(out.stream().filter(l -> l.item().equals("spruce_log")).findFirst().orElseThrow().count() >= 5, "one trip for all: " + out);
        }
    }

    @Test void whoFindsNoTreeLeavesItToAnotherKind() {
        var next = new SupplyPlan(TAIL, TAIL, TAIL, here(Map.of()), 6, ways(VanillaBook.RECIPES), null).next(Map.of(), l -> !l.item().equals("spruce_log"));
        assertNotNull(next);
        assertNotEquals("spruce_log", next.item());
    }

    @Test void theLastOnesToSetOutDoNotWalkToTheGroveForOneTreeEach() {
        // The lodge of the 24th: eighteen were out, and a dozen more trips brought two trees each for the eight logs they were asked for.
        var due = Map.of("spruce_log", 200);
        var out = Map.of("cobblestone", 12, "sand", 6);
        var load = new SupplyPlan(Map.of(), due, due, new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, out, 0), 25, ways(BOOK), null).next(Map.of(), l -> true);
        assertEquals(new Load(Work.GATHER, "spruce_log", 30), load);
        // Whole trees, two of them at least, and three quarters of a stack at the most.
        assertEquals(12, new SupplyPlan(Map.of(), due, due, here(Map.of()), 25, ways(BOOK), null).next(Map.of(), l -> true).count());
        assertEquals(48, new SupplyPlan(Map.of(), due, due, here(Map.of()), 2, ways(BOOK), null).next(Map.of(), l -> true).count());
        var few = Map.of("spruce_log", 5);
        assertEquals(5, new SupplyPlan(Map.of(), few, few, here(Map.of()), 25, ways(BOOK), null).next(Map.of(), l -> true).count());
    }

    @Test void oneLoaderForEachCoalOfPieces() {
        // Seven went to the furnaces with one stone each.
        var bill = Map.of("stone", 1);
        var pack = Map.of("cobblestone", 9);
        assertEquals(new Load(Work.SMELT, "stone", 1), new SupplyPlan(Map.of(), bill, bill, here(pack), 7, ways(BOOK), null).next(pack, l -> true));
        assertNull(new SupplyPlan(Map.of(), bill, bill, new Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of("stone", 1), 0), 7, ways(BOOK), null).next(pack, l -> true));
        var more = Map.of("stone", 9);
        assertNotNull(new SupplyPlan(Map.of(), more, more, new Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of("stone", 1), 0), 7, ways(BOOK), null).next(pack, l -> true));
    }

    @Test void whoWalksForTheFireBringsLogsForTheHouseAsWell() {
        var bill = Map.of("glass", 64, "spruce_log", 40);
        assertEquals(new Load(Work.GATHER, "spruce_log", 24), new SupplyPlan(Map.of(), bill, bill, here(Map.of("sand", 64)), 10, ways(BOOK), "spruce_log").kindling(64));
        assertNull(new SupplyPlan(Map.of(), Map.of("glass", 64), Map.of("glass", 64), here(Map.of("sand", 64)), 10, ways(BOOK), "spruce_log").kindling(64));
        assertNull(new SupplyPlan(Map.of(), bill, bill, here(Map.of("sand", 64)), 10, ways(BOOK), null).kindling(64));
    }

    @Test void theBarkIsNoErrand() {
        var bill = Map.of("stripped_spruce_log", 3);
        var pack = Map.of("spruce_log", 3);
        assertNull(new SupplyPlan(bill, bill, bill, here(pack), 6, ways(VanillaBook.RECIPES), null).next(pack, l -> true));
    }

    @Test void theSandForThePanesIsNotTheLastThing() {
        // The Astra cottage: twelve sand against a hundred and fifty logs. It burns for a thousand ticks before anybody can lay a pane.
        var bill = Map.of("glass", 12, "spruce_log", 150, "cobblestone", 80);
        assertEquals("sand", new SupplyPlan(Map.of(), bill, bill, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true).item());
    }

    @Test void nobodyWalksForFourSandWhileTheirFireIsStillToBurn() {
        // The lodge of the 24th: panes were open at the wall, one was out for all the sand, and eighteen others went for four each.
        var panes = Map.of("glass", 40);
        var out = setOut(panes, panes, 25);
        assertTrue(out.stream().allMatch(l -> l.count() >= 8), out.toString());
        assertTrue(out.size() <= 4, out.toString());
        assertTrue(out.stream().mapToInt(Load::count).sum() >= 40, out.toString());
        // Stones that are laid as they are still come at once.
        assertTrue(setOut(Map.of("cobblestone", 20, "glass", 40), Map.of("cobblestone", 20, "glass", 40), 6).getFirst().quick());
    }

    @Test void nobodyLooksOnForGravelWhenThePowderHasCome() {
        var book = new ArrayList<>(BOOK);
        book.add(new Recipe("powder", Kind.CRAFT, "red_concrete_powder", 8, 0, 0,
                List.of(List.of("red_dye"), List.of("sand"), List.of("sand"), List.of("sand"), List.of("sand"), List.of("gravel"), List.of("gravel"), List.of("gravel"), List.of("gravel"))));
        book.add(new Recipe("hardened", Kind.WORLD, "red_concrete", 1, 0, 0, List.of(List.of("red_concrete_powder"))));
        var bill = Map.of("red_concrete", 13);
        assertTrue(plan(bill, bill, Map.of("red_dye", 2), 3, book).owed("gravel"));
        assertFalse(plan(bill, bill, Map.of("red_concrete_powder", 16), 3, book).owed("gravel"));
        // Whoever holds the powder has work with it, although no bench takes it.
        assertEquals("red_concrete", plan(bill, bill, Map.of("red_concrete_powder", 16), 3, book).next(Map.of("red_concrete_powder", 16), l -> true).item());
        assertTrue(SchematicRecipes.payable("red_concrete", Map.of("red_concrete_powder", 1), book));
        assertFalse(SchematicRecipes.payable("red_concrete", Map.of("sand", 64), book));
    }
}
