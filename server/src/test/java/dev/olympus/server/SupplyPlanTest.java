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

    @Test void aStandstillNamesTheBlockThatIsMissing() {
        var open = Map.of("stone_bricks", 8, "spruce_planks", 4);
        var stock = new Stock(Map.of("spruce_log", 1), Map.of("spruce_log", 1), Map.of(), Map.of("cobblestone", 20), Map.of(), 0, OUT, 0);
        assertEquals("open=2 short={stone_bricks=8} raw={cobblestone=8} coming={cobblestone=20}",
                new SupplyPlan(open, LODGE, LODGE, stock, 4, ways(BOOK), null).shortage(Map.of()));
        // Eight stones in the fire: nobody has to dig, and still no brick can be laid.
        var burning = Map.of("stone", 8, "spruce_planks", 4);
        assertEquals("open=2 short={stone_bricks=8} raw={} coming={}",
                new SupplyPlan(open, LODGE, LODGE, here(burning), 4, ways(BOOK), null).shortage(Map.of("stone", 8)));
        assertEquals("open=0 short={} raw={} coming={}", plan(LODGE, Map.of(), 4).shortage(Map.of()));
    }

    @Test void theFirstFurnacesBurnFourStonesEach() {
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 19), 0, 0, true));
        assertEquals(2, SupplyPlan.kilns(Map.of("cobblestone", 26), 0, 0, true));
        assertEquals(3, SupplyPlan.kilns(Map.of("cobblestone", 42), 0, 0, true));
        // One stands there empty: four stones for it and twelve for another one.
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 15), 0, 1, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 16), 0, 1, true));
        // Nothing waits for them, so each gets a coal's worth.
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 26), 0, 0, false));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 15), 0, 0, false));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 15), 0, 1, false));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 11), 0, 0, false));
        // From the fifth on eight for each.
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 47), 0, 4, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 48), 0, 4, true));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 12), 0, 1, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 12), 0, 0, true));
        // Fifty-three stones and five furnaces in the pack.
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 53, "furnace", 5), 0, 0, true));
        assertEquals(4, SupplyPlan.kilns(Map.of("cobblestone", 93), 0, 0, true));
        // Sand fills it as well, and then eight stones are enough.
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 8), 8, 0, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 8), 64, 0, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 13), 2, 0, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 13), 5, 0, true));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 7), 64, 0, true));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 8), 3, 0, true));
        assertEquals(1, SupplyPlan.kilns(Map.of("cobblestone", 8), 8, 1, true));
        assertEquals(0, SupplyPlan.kilns(Map.of("cobblestone", 8), 8, 1, false));
    }

    /** The one with the first stones went for more of them, and nothing burned. */
    @Test void whatIsInThePackForTheFireComesFirst() {
        var bill = Map.of("stone_bricks", 88, "oak_planks", 40);
        var plan = new SupplyPlan(bill, bill, bill, new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, OUT, 9), 10, ways(BOOK), null);
        assertEquals(new Load(Work.CRAFT, "furnace", 2), plan.fire(Map.of("cobblestone", 33, "oak_planks", 25), l -> l.work() != Work.SMELT));
        assertEquals(Work.SMELT, plan.fire(Map.of("cobblestone", 9, "oak_planks", 25), l -> true).work());
        // Four pay for bricks, and three for nothing. Then the next load is due.
        assertEquals(new Load(Work.SMELT, "stone", 4), plan.fire(Map.of("cobblestone", 4), l -> true));
        assertNull(plan.fire(Map.of("cobblestone", 3), l -> true));
        assertNull(plan.fire(Map.of("oak_planks", 25), l -> true));
    }

    /** Thirty-six stones in the pack, and still she asked two others for a furnace, one after the other. */
    @Test void whoeverHasTheStonesMakesTheFurnace() {
        var bill = Map.of("stone_bricks", 88, "glass", 40);
        var none = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, OUT, 9);
        var plan = new SupplyPlan(Map.of(), bill, bill, none, 10, ways(BOOK), null);
        assertEquals(2, plan.own(Map.of("cobblestone", 36, "spruce_log", 5)));
        assertEquals(3, new SupplyPlan(Map.of("stone_bricks", 88), bill, bill, none, 10, ways(BOOK), null).own(Map.of("cobblestone", 36, "spruce_log", 5)));
        // The wall waits for bricks, too. Two furnaces for the sand would leave one stone.
        assertEquals(1, plan.own(Map.of("cobblestone", 17, "sand", 16)));
        assertEquals(0, plan.own(Map.of("cobblestone", 11, "sand", 16, "furnace", 1)));
        assertEquals(1, plan.own(Map.of("cobblestone", 9, "sand", 12)));
        assertEquals(new Load(Work.CRAFT, "furnace", 1), plan.next(Map.of("cobblestone", 9, "sand", 12), l -> l.work() != Work.SMELT));
        // Sand alone pays for none, nor does what the house does not burn. They ask.
        assertEquals(0, plan.own(Map.of("sand", 40)));
        assertEquals(0, plan.own(Map.of("cobblestone", 9, "clay_ball", 30)));
        // No more furnaces are due at the site.
        assertEquals(0, new SupplyPlan(Map.of(), bill, bill, new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, OUT, 0), 10, ways(BOOK), null)
                .own(Map.of("cobblestone", 36)));
    }

    @Test void allLoadsOfStoneTogetherAreWhatTheHouseLacks() {
        assertEquals(64, SupplyPlan.share(202, 3));
        assertEquals(51, SupplyPlan.share(202, 4));
        assertEquals(32, SupplyPlan.share(100, 6), "a stair for each is worth no less");
        assertEquals(20, SupplyPlan.share(20, 2));
        assertEquals(47, SupplyPlan.share(47, 2), "a rest of fifteen comes along");
        assertEquals(32, SupplyPlan.share(48, 2));
        assertEquals(79, SupplyPlan.share(79, 1));
        assertEquals(64, SupplyPlan.share(80, 1));
    }

    @Test void aCottageGetsItsStoneInOneRound() {
        // The cottage of the 25th: six walks for sixteen each, 18,000 ticks, and the wall stood 3,100 ticks for the last thirty.
        var now = Map.of("cobblestone", 21);
        var all = Map.of("cobblestone", 100, "spruce_planks", 180, "spruce_log", 60);
        var out = setOut(now, all, 10).stream().filter(l -> l.item().equals("cobblestone")).toList();
        assertEquals(100, out.stream().mapToInt(Load::count).sum(), out.toString());
        assertTrue(out.size() >= 2 && out.size() <= 3, out.toString());
        assertTrue(out.stream().allMatch(l -> l.count() >= 32 && !l.quick()), out.toString());
    }

    @Test void theFireTakesNoBoardsThatTheWallWaitsFor() {
        var now = Map.of("spruce_planks", 20);
        var all = Map.of("stone_bricks", 40, "cobblestone", 10, "spruce_planks", 60);
        var plan = new SupplyPlan(now, all, all, here(Map.of("spruce_planks", 40)), 10, ways(BOOK), null);
        assertEquals(40, plan.burnt("cobblestone"), "ten are laid as they are");
        assertEquals(0, plan.burnt("spruce_log"));
        assertTrue(plan.spares("spruce_planks", 20));
        assertFalse(plan.spares("spruce_planks", 21));
        assertFalse(plan.spares("oak_planks", 1), "nobody here has any");
    }

    @Test void whoBringsNoStoneIsReplacedAndNobodyDigsWithoutAPlace() {
        var all = Map.of("cobblestone", 60);
        var lost = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 2), 0, 0, Map.of(), Map.of());
        assertEquals(new Load(Work.GATHER, "cobblestone", 32), new SupplyPlan(all, all, all, lost, 4, ways(BOOK), null).next(Map.of(), l -> true));
        var sent = Map.of("cobblestone", new SupplyPlan.Sent(1, 60));
        var there = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, sent, Map.of());
        assertNull(new SupplyPlan(all, all, all, there, 4, ways(BOOK), null).next(Map.of(), l -> true));
        var full = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, Map.of("cobblestone", new SupplyPlan.Sent(1, 10)), Map.of("cobblestone", 1));
        assertNull(new SupplyPlan(all, all, all, full, 4, ways(BOOK), null).next(Map.of(), l -> true));
    }

    @Test void aStoneThatIsJustBeingLaidSendsNobody() {
        var one = Map.of("cobblestone", 1, "spruce_log", 3);
        assertEquals(0, new SupplyPlan(one, one, one, here(Map.of("spruce_log", 3)), 10, ways(BOOK), null).rockHeads());
        var out = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, Map.of("cobblestone", new SupplyPlan.Sent(1, 0)), Map.of());
        assertEquals(1, new SupplyPlan(one, one, one, out, 10, ways(BOOK), null).rockHeads(), "somebody is out for it");
        var eight = Map.of("cobblestone", 8, "spruce_log", 300);
        assertEquals(1, new SupplyPlan(eight, eight, eight, here(Map.of()), 10, ways(BOOK), null).rockHeads());
    }

    @Test void theWallTellsWhatItWaitsForOutOfTheFire() {
        var open = Map.of("stone_bricks", 64);
        assertEquals(java.util.Set.of("stone"), new SupplyPlan(open, LODGE, LODGE, here(Map.of("stone", 22)), 25, ways(BOOK), null).hurry(Map.of("stone", 22)));
        assertEquals(java.util.Set.of(), new SupplyPlan(open, LODGE, LODGE, here(Map.of("stone", 86)), 25, ways(BOOK), null).hurry(Map.of("stone", 22)), "enough in the packs");
        assertEquals(java.util.Set.of(), new SupplyPlan(Map.of("spruce_planks", 4), LODGE, LODGE, here(Map.of()), 25, ways(BOOK), null).hurry(Map.of()));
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
        assertNull(new SupplyPlan(due, due, due, new Stock(Map.of(), Map.of(), Map.of(), Map.of("sandstone", 24), Map.of("sandstone", 12), 2, Map.of("sandstone", 2), 0), 4, ways(BOOK), null).next(Map.of(), l -> true));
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

    /** The lodge stood still for 4,200 ticks for 64 bricks, while three people had twice the stones in their packs and dug on. */
    @Test void whoeverDigsForStoneGoesHomeWhenTheWallStandsStill() {
        var now = Map.of("stone_bricks", 64);
        java.util.function.Function<Map<String, Integer>, Integer> lacks = back -> new SupplyPlan(now, LODGE, LODGE,
                new Stock(Map.of(), Map.of("cobblestone", 137), back, Map.of("cobblestone", 100), Map.of(), 0, OUT, 0), 25, ways(BOOK), null).lacks("cobblestone");
        assertEquals(64, lacks.apply(Map.of()));
        assertTrue(SupplyPlan.enough(64, 16, true, false));
        assertFalse(SupplyPlan.enough(64, 15, true, false));
        // Whoever is on the way back counts, and the last few need nobody else.
        assertEquals(27, lacks.apply(Map.of("cobblestone", 37)));
        assertEquals(0, lacks.apply(Map.of("cobblestone", 64)));
        assertFalse(SupplyPlan.enough(0, 64, true, true));
        assertTrue(SupplyPlan.enough(3, 3, true, false));
        // As long as blocks are laid a load is a whole one, but for the very first.
        assertFalse(SupplyPlan.enough(64, 60, false, false));
        assertTrue(SupplyPlan.enough(64, 32, false, true));
        assertFalse(SupplyPlan.enough(64, 31, false, true));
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
        var ten = new HashMap<String, Integer>();
        for (var load : setOut(Map.of(), LODGE, 10)) ten.merge(load.item(), load.count(), Integer::sum);
        assertEquals(3, ten.size(), "stone, logs and sand at the same time: " + ten);
        assertTrue(ten.get("cobblestone") > ten.get("sand"), ten.toString());
        // Four hundred stones, and fourteen whole trees for eighty-three logs.
        assertTrue(ten.get("spruce_log") <= 84 && ten.get("cobblestone") <= 400, ten.toString());
    }

    @Test void nobodyIsSentForWhatIsAlreadyOnTheWay() {
        var all = send(LODGE, 200);
        assertEquals(400, all.get("cobblestone"));
        assertEquals(40, all.get("sand"));
        assertEquals(83, all.get("spruce_log"));
        assertNull(plan(LODGE, all, 10).next(Map.of(), l -> true));
    }

    @Test void loadsAreStacksWhileMuchIsDueAndSmallAtTheEnd() {
        assertEquals(new Load(Work.GATHER, "cobblestone", 64), plan(Map.of("stone_bricks", 2000), Map.of(), 10).next(Map.of(), l -> true));
        // Forty are no work for two, since each of them would dig a stair of its own first.
        assertEquals(new Load(Work.GATHER, "cobblestone", 40), plan(Map.of("stone_bricks", 40), Map.of(), 10).next(Map.of(), l -> true));
        assertEquals(new Load(Work.GATHER, "cobblestone", 12), plan(Map.of("stone_bricks", 10), Map.of(), 10).next(Map.of(), l -> true));
        // Forty each, in whole trees.
        assertEquals(42, plan(Map.of("spruce_planks", 4000), Map.of(), 25).next(Map.of(), l -> true).count());
    }

    @Test void moreHandsBringMoreAtTheSameTime() {
        int ten = send(Map.of("stone_bricks", 4000), 10).get("cobblestone"), all = send(Map.of("stone_bricks", 4000), 25).get("cobblestone");
        assertEquals(640, ten);
        assertEquals(1600, all);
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

    /** Two with five logs each, and the wall takes twenty boards and four logs. The first may still be opening the bench. */
    @Test void theSecondOfTwoCountsWhatTheFirstIsSawing() {
        var all = Map.of("spruce_planks", 20, "spruce_log", 4);
        Map<String, Integer> pack = Map.of("spruce_log", 5), packs = Map.of("spruce_log", 10);
        assertEquals(new Load(Work.CRAFT, "spruce_planks", 20), new SupplyPlan(all, all, all, here(packs), 2, ways(BOOK), null).next(pack, l -> true));
        var coming = Map.of("spruce_planks", 20);
        var stock = new Stock(Map.of("spruce_log", 10, "spruce_planks", 20), packs, Map.of(), coming, coming, 0, OUT, 0);
        assertNull(new SupplyPlan(all, all, all, stock, 2, ways(BOOK), null).next(pack, l -> true));
        // Done: five logs have become the boards.
        assertNull(new SupplyPlan(all, all, all, here(Map.of("spruce_log", 5, "spruce_planks", 20)), 2, ways(BOOK), null).next(pack, l -> true));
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
        // Four of the six belong at the rock, and the four loads are all that the house takes.
        assertEquals(new Load(Work.GATHER, "cobblestone", 38), new SupplyPlan(now, all, all, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true));
        // One brings the last few.
        var last = Map.of("cobblestone", 20);
        assertEquals(20, new SupplyPlan(now, last, last, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true).count());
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

    @Test void theFirstWayToTheGroveIsForOneTree() {
        var bill = Map.of("cobblestone", 70, "spruce_log", 40);
        var plan = new SupplyPlan(Map.of(), bill, bill, here(Map.of("cobblestone", 6)), 10, ways(BOOK), "spruce_log");
        assertEquals(64, plan.rock());
        assertEquals(new Load(Work.GATHER, "spruce_log", 6), plan.tree(3));
        assertNull(new SupplyPlan(Map.of(), bill, bill, here(Map.of()), 10, ways(BOOK), null).tree(3));
        assertEquals(new Load(Work.GATHER, "spruce_log", 6, true), SupplyPlan.first(new Load(Work.GATHER, "spruce_log", 16, true)));
        for (var same : List.of(new Load(Work.GATHER, "spruce_log", 4), new Load(Work.GATHER, "cobblestone", 16), new Load(Work.CRAFT, "spruce_planks", 24)))
            assertEquals(same, SupplyPlan.first(same));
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
        assertEquals(new Load(Work.GATHER, "cobblestone", 20), setOut(Map.of("cobblestone", 20, "glass", 40), Map.of("cobblestone", 20, "glass", 40), 6).getFirst());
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

    @Test void woodForTheFireIsWhatTheNextCoursesLeave() {
        var courses = Map.of("spruce_planks", 40, "stone_bricks", 24);
        assertEquals(120, plan(courses, LODGE, Map.of("spruce_planks", 100, "spruce_log", 15, "birch_log", 0), 25, BOOK).firewood());
        // Wood of any kind burns, and stones do not.
        assertEquals(24, plan(courses, LODGE, Map.of("birch_log", 16, "cobblestone", 64), 25, BOOK).firewood());
        assertTrue(plan(LODGE, Map.of("spruce_planks", 200), 25).firewood() < SupplyPlan.PLENTY, "the house itself takes all of it");
    }

    @Test void twoStonesAreTheRestOfABrickThatTheHouseStillNeeds() {
        var plan = plan(Map.of("stone_bricks", 1), Map.of("stone", 4), 7);
        assertNull(plan.next(Map.of("stone", 2), load -> true), "the four on the site cover it, and nobody can make it");
        assertEquals(Map.entry("stone", 4), plan.rest(Map.of("stone", 2)));
        assertNull(plan.rest(Map.of("stone", 4)), "that one makes it alone");
        assertNull(plan.rest(Map.of("spruce_planks", 2)));
        assertNull(plan(Map.of("spruce_planks", 1), Map.of("stone", 2), 7).rest(Map.of("stone", 2)), "the house takes no more bricks");
    }

    /** Logs in a pillar are out of the pack for a while. */
    @Test void lendsOnlyWoodThatNobodyWouldHaveToFetch() {
        var bill = Map.of("spruce_log", 2, "spruce_planks", 3);
        var pack = Map.of("spruce_log", 8);
        var two = new SupplyPlan(bill, bill, bill, here(Map.of("spruce_log", 13)), 2, ways(BOOK), null);
        assertTrue(two.lends(Map.of("spruce_log", 5), pack, "spruce_log"));
        assertFalse(two.lends(Map.of("spruce_log", 8), pack, "spruce_log"), "the block in hand stays in the pack");
        var alone = new SupplyPlan(bill, bill, bill, here(pack), 1, ways(BOOK), null);
        assertTrue(alone.lends(Map.of("spruce_log", 5), pack, "spruce_log"));
        assertFalse(alone.lends(Map.of("spruce_log", 6), pack, "spruce_log"), "somebody would go for a log");
        assertTrue(alone.lends(Map.of("spruce_log", 2, "spruce_planks", -1), pack, "spruce_log"), "two logs cut for a climb of seven");
        var early = plan(LODGE, Map.of("spruce_log", 40), 4);
        assertFalse(early.lends(Map.of("spruce_log", 5), Map.of("spruce_log", 40), null), "the house still takes every log");
    }
}
