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

    /** The panes of a lodge of the 25th came to nothing for want of sand. What lies in the fire and in the packs counts, and not a grain less is enough. */
    /** At a lodge the wall stopped waiting between two looks, and the builder left the crew with an error on the way to no furnace. */
    @Test void aVisitToTheFurnacesIsForSomething() {
        assertNull(SupplyPlan.Load.visit(null));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.SMELT, "stone", 0), SupplyPlan.Load.visit("stone"));
    }

    private static final List<Recipe> JOINER = java.util.stream.Stream.concat(BOOK.stream(), java.util.stream.Stream.of(
            new Recipe("sticks", Kind.CRAFT, "stick", 4, 1, 2, List.of(PLANK, PLANK)),
            new Recipe("fence", Kind.CRAFT, "spruce_fence", 3, 3, 2, List.of(PLANK, List.of("stick"), PLANK, PLANK, List.of("stick"), PLANK)),
            new Recipe("brick_stairs", Kind.CRAFT, "stone_brick_stairs", 4, 3, 3, List.of(List.of("stone_bricks"), NONE, NONE, List.of("stone_bricks"), List.of("stone_bricks"), NONE,
                    List.of("stone_bricks"), List.of("stone_bricks"), List.of("stone_bricks"))),
            new Recipe("door", Kind.CRAFT, "spruce_door", 3, 2, 3, List.of(PLANK, PLANK, PLANK, PLANK, PLANK, PLANK)))).toList();

    /** @param open what could be laid now */
    private static SupplyPlan joiner(Map<String, Integer> open, Map<String, Integer> soon, Map<String, Integer> stock) {
        return new SupplyPlan(open, soon, soon, here(stock), 25, ways(JOINER), null);
    }

    @Test void theBoardsForTheLastDoorsComeOutOfTheOtherPacks() {
        var open = Map.of("spruce_door", 3, "spruce_planks", 28);
        assertEquals(new SupplyPlan.Parts("spruce_planks", 6, 3), joiner(open, open, Map.of("spruce_planks", 51)).parts("spruce_door", 3, Map.of(), false));
        assertEquals(new SupplyPlan.Parts("spruce_planks", 4, 3), joiner(open, open, Map.of("spruce_planks", 51)).parts("spruce_door", 3, Map.of("spruce_planks", 2), false));
        assertEquals(new SupplyPlan.Parts("spruce_log", 2, 3), joiner(open, open, Map.of("spruce_planks", 0, "spruce_log", 12)).parts("spruce_door", 3, Map.of(), false));
        assertNull(joiner(open, open, Map.of("spruce_planks", 33)).parts("spruce_door", 3, Map.of(), false), "a cell that is open now takes one of them");
        assertEquals(new SupplyPlan.Parts("", 0, 3), joiner(open, open, Map.of("spruce_planks", 51)).parts("spruce_door", 3, Map.of("spruce_planks", 6), false), "its own pack pays");
        assertNull(joiner(open, open, Map.of("spruce_planks", 33)).parts("spruce_door", 3, Map.of("spruce_planks", 6), false), "and the wall needs what is in it");
        assertNull(joiner(open, open, Map.of()).parts("spruce_door", 3, Map.of(), false));
    }

    /** Boards for the last doors are in the pack of a mate and in the store at home: the mate comes first. */
    @Test void nobodyGoesHomeForBoardsThatAMateHas() {
        var open = Map.of("spruce_door", 3, "spruce_planks", 28);
        var home = Map.of("spruce_planks", 64);
        var mate = joiner(open, open, Map.of("spruce_planks", 51));
        assertEquals(new SupplyPlan.Parts("spruce_planks", 6, 3), mate.parts("spruce_door", 3, Map.of(), false), "asks for six of them");
        assertFalse(mate.parts(home).containsKey("spruce_planks"), "and no visit is due");
        var few = joiner(open, open, Map.of("spruce_planks", 20));
        assertNull(few.parts("spruce_door", 3, Map.of(), false), "the open cells take all that the mate has");
        assertEquals(14, few.parts(home).get("spruce_planks"), "then one brings the rest of the 34 from home");
    }

    @Test void aPieceForLaterLeavesTheNextCoursesTheirBoards() {
        var soon = Map.of("spruce_door", 3, "spruce_planks", 60);
        assertEquals(List.of("spruce_door"), joiner(Map.of(), soon, Map.of("spruce_planks", 51)).benched());
        assertNull(joiner(Map.of("spruce_planks", 10), soon, Map.of("spruce_planks", 51)).parts("spruce_door", 3, Map.of(), true));
        assertEquals(new SupplyPlan.Parts("spruce_planks", 6, 3), joiner(Map.of("spruce_planks", 10), soon, Map.of("spruce_planks", 66)).parts("spruce_door", 3, Map.of(), true));
        assertEquals(0, joiner(Map.of(), soon, Map.of("spruce_door", 3)).missing("spruce_door"));
    }

    @Test void logsAreSawnBeforeTheBenchTakesThem() {
        var doors = Map.of("spruce_door", 3);
        var plan = joiner(doors, doors, Map.of("spruce_log", 5));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "spruce_planks", 8), plan.step("spruce_door", 3, Map.of("spruce_log", 2)));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "spruce_door", 3), plan.step("spruce_door", 3, Map.of("spruce_planks", 8)));
        assertNull(plan.step("spruce_door", 3, Map.of("spruce_log", 1)), "it does not pay for one turn");
        // Fewer came than it had asked for.
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "spruce_stairs", 4), plan.step("spruce_stairs", 16, Map.of("spruce_planks", 9)));
        assertEquals("stick", plan.step("spruce_fence", 3, Map.of("spruce_planks", 6)).item());
        assertNull(plan.step("stone_brick_stairs", 4, Map.of("cobblestone", 40)), "out of the fire");
    }

    @Test void everyPieceFromTheBenchAndNothingFromTheFire() {
        var stairs = Map.of("spruce_stairs", 17);
        assertEquals(new SupplyPlan.Parts("spruce_planks", 30, 17), joiner(stairs, stairs, Map.of("spruce_planks", 40)).parts("spruce_stairs", 17, Map.of(), false));
        assertEquals(new SupplyPlan.Parts("spruce_planks", 12, 8), joiner(stairs, stairs, Map.of("spruce_planks", 20)).parts("spruce_stairs", 17, Map.of(), false), "half of them");
        assertEquals(new SupplyPlan.Parts("spruce_planks", 6, 4), joiner(stairs, stairs, Map.of("spruce_planks", 10)).parts("spruce_stairs", 17, Map.of(), false), "one turn at the bench");
        var fence = Map.of("spruce_fence", 3);
        assertEquals(new SupplyPlan.Parts("spruce_planks", 6, 3), joiner(fence, fence, Map.of("spruce_planks", 9)).parts("spruce_fence", 3, Map.of(), false), "with the boards for the sticks");
        var bricks = Map.of("stone_bricks", 4, "stone_brick_stairs", 4);
        assertNull(joiner(bricks, bricks, Map.of("stone", 40, "stone_bricks", 40)).parts("stone_bricks", 4, Map.of(), false), "that takes no bench");
        assertNull(joiner(bricks, bricks, Map.of("stone_bricks", 40)).parts("stone_brick_stairs", 4, Map.of(), false), "out of the fire");
    }

    /** The second seed at tick 10,400: 34 panes open, everything else laid, and everybody at the site with nothing to do. */
    private static Load atAStand(int out, int counted, int places, int idle, Map<String, Integer> held) {
        var stock = new Stock(held, held, Map.of(), Map.of("sand", 16 * counted), Map.of(), 0, Map.of("sand", out), 0, 0,
                Map.of("sand", new SupplyPlan.Sent(counted, 16 * counted)), Map.of(), 0, List.of(), places > 0 ? Map.of("sand", places) : Map.of(), idle);
        var open = Map.of("glass", 34);
        return new SupplyPlan(open, open, open, stock, 25, ways(BOOK), null).next(held, load -> true);
    }

    @Test void whenTheWallStandsStillEverybodyGoesForWhatItWaitsFor() {
        assertEquals(new Load(Work.GATHER, "sand", 16, true), atAStand(4, 4, 3, 15, Map.of()));
        assertEquals("sand", atAStand(12, 12, 1, 12, Map.of()).item(), "however many are out");
        assertNull(atAStand(4, 4, 0, 15, Map.of()), "nobody knows another place");
        assertNull(atAStand(4, 4, 3, 7, Map.of()), "a few between two blocks are no standstill");
        assertNull(atAStand(4, 4, 3, 15, Map.of("glass", 2)), "whoever has a pane stays");
    }

    @Test void whoeverIsLostKeepsNobodyFromAKnownPlace() {
        assertNotNull(atAStand(6, 1, 2, 0, Map.of()), "one of six still counts, and three are due");
        assertNull(atAStand(6, 1, 0, 0, Map.of()), "as before without a place");
    }

    /** At the order: the bill is known, and the sand lies in many small places. */
    @Test void aFewSetOutForPoorBedsBeforeAnythingElse() {
        int left = 0;
        for (int out = 0; out < 8; out++) {
            var stock = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("sand", out), 0, 0, Map.of("sand", new SupplyPlan.Sent(out, 16 * out)), Map.of("sand", 2), 0,
                    List.of("sand"), Map.of("sand", 8 - out), 0);
            var bill = Map.of("glass", 74, "spruce_planks", 300);
            if (new SupplyPlan(Map.of(), bill, bill, stock, 25, ways(BOOK), null).next(Map.of(), load -> true).item().equals("sand")) left++;
        }
        assertEquals(5, left, "a fifth of the crew");
    }

    @Test void sandIsOwedUntilEveryPaneIsCovered() {
        var panes = Map.of("glass", 84);
        assertTrue(plan(panes, Map.of(), 5).owed("sand"));
        assertTrue(plan(panes, Map.of("sand", 40, "glass", 43), 5).owed("sand"));
        assertFalse(plan(panes, Map.of("sand", 40, "glass", 44), 5).owed("sand"));
        assertFalse(plan(panes, Map.of(), 5).owed("sandstone"));
    }

    /** Trips for sandstone brought 280 sand home. The plan sent the next ones for all of it again, and the sand went into the fire for panes. */
    @Test void fourSandInThePacksAreASandstone() {
        var sand = List.of("sand");
        var book = java.util.stream.Stream.concat(BOOK.stream(), java.util.stream.Stream.of(
                new Recipe("sandstone", Kind.CRAFT, "sandstone", 1, 2, 2, List.of(sand, sand, sand, sand)),
                new Recipe("smooth_sandstone", Kind.SMELT, "smooth_sandstone", 1, 0, 0, List.of(List.of("sandstone"))))).toList();
        var walls = Map.of("smooth_sandstone", 40, "glass", 10);
        var none = plan(walls, walls, Map.of(), 5, book);
        assertEquals(Map.of("sandstone", 40, "sand", 10), without(none.gather(), "cobblestone"));
        var some = plan(walls, walls, Map.of("sand", 110), 5, book);
        assertEquals(Map.of("sandstone", 15), without(some.gather(), "cobblestone"), "ten are the panes, and twenty-five stones come out of the rest");
        assertEquals(new Load(SupplyPlan.Work.CRAFT, "sandstone", 25), some.next(Map.of("sand", 110), load -> load.item().equals("sandstone")));
        assertEquals(new Load(SupplyPlan.Work.SMELT, "smooth_sandstone", 25), plan(walls, walls, Map.of("sandstone", 25), 5, book).next(Map.of("sandstone", 25), load -> load.item().endsWith("sandstone")));
        assertEquals(Map.of("sandstone", 40), without(plan(Map.of("smooth_sandstone", 40), Map.of("smooth_sandstone", 40), Map.of("sand", 3), 5, book).gather(), "cobblestone"), "three are none");
    }

    private static Map<String, Integer> without(Map<String, Integer> all, String item) {
        var rest = new java.util.HashMap<>(all);
        rest.remove(item);
        return rest;
    }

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

    /** Seven packs with ten stones each, none of them enough for a furnace and its load. */
    @Test void theStonesOfTheOthersAreTheFirstLoadOfAFurnace() {
        var bill = Map.of("stone_bricks", 88);
        var many = new Stock(Map.of("cobblestone", 70), Map.of("cobblestone", 70), Map.of(), Map.of(), Map.of(), 0, OUT, 9);
        assertEquals(1, new SupplyPlan(bill, bill, bill, many, 10, ways(BOOK), null).own(Map.of("cobblestone", 10, "oak_planks", 9)));
        // Alone at the site with ten, and with seven there is no furnace to be made at all.
        var alone = new Stock(Map.of("cobblestone", 10), Map.of("cobblestone", 10), Map.of(), Map.of(), Map.of(), 0, OUT, 9);
        assertEquals(0, new SupplyPlan(bill, bill, bill, alone, 10, ways(BOOK), null).own(Map.of("cobblestone", 10, "oak_planks", 9)));
        assertEquals(0, new SupplyPlan(bill, bill, bill, many, 10, ways(BOOK), null).own(Map.of("cobblestone", 7, "oak_planks", 9)));
    }

    @Test void allLoadsOfStoneTogetherAreWhatTheHouseLacks() {
        assertEquals(64, SupplyPlan.share(202, 3));
        assertEquals(51, SupplyPlan.share(202, 4));
        assertEquals(48, SupplyPlan.share(100, 6), "a stair for each is worth no less");
        assertEquals(52, SupplyPlan.share(52, 5), "and the last one takes the rest");
        assertEquals(20, SupplyPlan.share(20, 2), "somebody goes for the last twenty");
        assertEquals(47, SupplyPlan.share(47, 2), "a rest of fifteen comes along");
        assertEquals(48, SupplyPlan.share(48, 2));
        assertEquals(63, SupplyPlan.share(63, 2));
        assertEquals(48, SupplyPlan.share(64, 2));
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

    @Test void nobodyDigsMoreThanTheHouseLacks() {
        // A crew of 25 with pickaxes for all of them. Loads of half a stack are for a lodge, and a small house gets no hole for each head.
        for (int bill : new int[]{12, 20, 40, 47, 56, 90, 130, 202, 342}) {
            var all = Map.of("cobblestone", bill, "spruce_log", 60);
            var out = setOut(Map.of("spruce_log", 4), all, 25).stream().filter(l -> l.item().equals("cobblestone")).toList();
            assertEquals(bill, out.stream().mapToInt(Load::count).sum(), bill + " " + out);
            assertTrue(out.size() <= Math.ceilDiv(bill, 48), bill + " " + out);
        }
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
        assertEquals(new Load(Work.GATHER, "cobblestone", 60), new SupplyPlan(all, all, all, lost, 4, ways(BOOK), null).next(Map.of(), l -> true));
        var sent = Map.of("cobblestone", new SupplyPlan.Sent(1, 60));
        var there = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, sent, Map.of());
        assertNull(new SupplyPlan(all, all, all, there, 4, ways(BOOK), null).next(Map.of(), l -> true));
        var full = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, Map.of("cobblestone", new SupplyPlan.Sent(1, 10)), Map.of("cobblestone", 1));
        assertNull(new SupplyPlan(all, all, all, full, 4, ways(BOOK), null).next(Map.of(), l -> true));
    }

    @Test void nobodyGoesPastThePlanForTheStonesOfOneCell() {
        var bricks = Map.of("stone_bricks", 60);
        assertFalse(new SupplyPlan(bricks, bricks, bricks, here(Map.of("cobblestone", 20)), 10, ways(BOOK), null).quarried(0), "forty are missing");
        var there = new SupplyPlan(bricks, bricks, bricks, here(Map.of("cobblestone", 30, "stone", 30)), 10, ways(BOOK), null);
        assertTrue(there.quarried(0), "in the packs and in the fire");
        assertFalse(there.quarried(SupplyPlan.PATIENCE + 1), "and nobody burns them");
        var sent = Map.of("cobblestone", new SupplyPlan.Sent(2, 64));
        var out = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 2), 0, 0, sent, Map.of());
        assertTrue(new SupplyPlan(bricks, bricks, bricks, out, 10, ways(BOOK), null).quarried(5000), "two are on the way with them");
    }

    /** Somebody set out for one cell while all but seven stones were on the way, and brought 64. */
    @Test void whoeverGoesForOneCellBringsWhatThePlanStillTakes() {
        var bricks = Map.of("stone_bricks", 100);
        var most = Map.of("cobblestone", 8);
        var sent = Map.of("cobblestone", new SupplyPlan.Sent(2, 93));
        var out = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, most, 0, 0, sent, Map.of());
        assertEquals(7, new SupplyPlan(bricks, bricks, bricks, out, 25, ways(BOOK), null).fetch(56));
        var all = Map.of("cobblestone", new SupplyPlan.Sent(3, 102));
        var paid = new SupplyPlan(bricks, bricks, bricks, new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, most, 0, 0, all, Map.of()), 25, ways(BOOK), null);
        assertEquals(SupplyPlan.HANDFUL, paid.fetch(1), "nothing is due, and the cell takes one");
        assertEquals(24, paid.fetch(24));
        assertEquals(64, paid.fetch(300));
    }

    /** One of two diggers fell into a cave with thirty stones in the pack. Once the crew leaves that one out, somebody goes for the rest. */
    @Test void aLostDiggerDoesNotHoldUpTheHouse() {
        var bricks = Map.of("stone_bricks", 100);
        assertTrue(new SupplyPlan(bricks, bricks, bricks, dug(30, new SupplyPlan.Sent(2, 70)), 10, ways(BOOK), null).quarried(0), "while both count");
        var alone = new SupplyPlan(bricks, bricks, bricks, dug(0, new SupplyPlan.Sent(1, 50)), 10, ways(BOOK), null);
        assertFalse(alone.quarried(0));
        assertEquals("cobblestone", alone.next(Map.of(), load -> ToolWood.rock(load.item())).item());
    }

    private static Stock dug(int packs, SupplyPlan.Sent sent) {
        return new Stock(Map.of(), Map.of("cobblestone", packs), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", sent.heads()), 0, 0, Map.of("cobblestone", sent), Map.of());
    }

    @Test void scoutsForSandCountUntilTheyAreHome() {
        var panes = Map.of("glass", 96);
        for (int out = 0; out < 4; out++) {
            // Nobody has brought any for so long that the crew counts on none of them.
            var stock = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("sand", out), 0, 0, Map.of(), Map.of("sand", 2));
            var load = new SupplyPlan(panes, panes, panes, stock, 24, ways(BOOK), null).next(Map.of(), l -> true);
            if (out < 2) assertEquals(new Load(Work.GATHER, "sand", 48), load, "half of it for each of two");
            else assertNull(load);
        }
    }

    @Test void aStoneThatIsJustBeingLaidSendsNobody() {
        var one = Map.of("cobblestone", 1, "spruce_log", 3);
        assertEquals(0, new SupplyPlan(one, one, one, here(Map.of("spruce_log", 3)), 10, ways(BOOK), null).rockHeads());
        var out = new Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, Map.of("cobblestone", 1), 0, 0, Map.of("cobblestone", new SupplyPlan.Sent(1, 0)), Map.of());
        assertEquals(1, new SupplyPlan(one, one, one, out, 10, ways(BOOK), null).rockHeads(), "somebody is out for it");
        var eight = Map.of("cobblestone", 8, "spruce_log", 300);
        assertEquals(1, new SupplyPlan(eight, eight, eight, here(Map.of()), 10, ways(BOOK), null).rockHeads());
    }

    /** Eight of 25 went at four lodges, and the bricks held up the walls. */
    @Test void moreGoForStonesThatStillHaveToBurn() {
        int bricks = heads(Map.of("stone_bricks", 400, "spruce_planks", 2400)), plain = heads(Map.of("cobblestone", 400, "spruce_planks", 2400));
        assertTrue(bricks > plain && bricks <= 10, bricks + " and " + plain);
        assertEquals(1, heads(Map.of("stone_bricks", 20, "spruce_planks", 1200)), "a few come along as before");
    }

    private static int heads(Map<String, Integer> bill) { return new SupplyPlan(bill, bill, bill, here(Map.of()), 25, ways(BOOK), null).rockHeads(); }

    /** Every kind that the site can smelt, and not stones and panes alone. The crew would dig for smooth sandstone and burn it once more. */
    @Test void nobodyFetchesOrBurnsWhatIsInTheFireAlready() {
        for (var product : FieldMaterials.furnace()) if (SmeltPlan.loads(product)) {
            String raw = SmeltPlan.product(product).raw().getFirst();
            var book = List.of(new Recipe(product, Kind.SMELT, product, 1, 0, 0, List.of(List.of(raw))));
            var routes = SchematicMaterials.routes(book, java.util.Set.of(raw), SchematicPlan.SKILLS);
            var loads = new KilnLoads();
            var site = new SchematicRoute.Cell(0, 64, 0);
            var bill = Map.of(product, 16);
            var none = new SupplyPlan(bill, bill, bill, here(loads.holding(site)), 5, routes, null);
            assertEquals(16, none.smelting(product), product);
            assertNotNull(none.next(Map.of(), l -> true), product);
            loads.closed(loads.learn(new SchematicRoute.Cell(3, 64, 0), site, site, false, 0), product, 0, 16, site, 0);
            var burns = new SupplyPlan(bill, bill, bill, here(loads.holding(site)), 5, routes, null);
            assertEquals(0, burns.smelting(product), product);
            assertNull(burns.next(Map.of(), l -> true), product);
            assertEquals(Map.of(product, 16), burns.hurry(loads.holding(site)), product + " is still in the fire");
        }
    }

    @Test void theWallTellsWhatItWaitsForOutOfTheFire() {
        var open = Map.of("stone_bricks", 64);
        assertEquals(Map.of("stone", 64), new SupplyPlan(open, LODGE, LODGE, here(Map.of("stone", 22)), 25, ways(BOOK), null).hurry(Map.of("stone", 22)));
        assertEquals(Map.of(), new SupplyPlan(open, LODGE, LODGE, here(Map.of("stone", 86)), 25, ways(BOOK), null).hurry(Map.of("stone", 22)), "enough in the packs");
        assertEquals(Map.of(), new SupplyPlan(Map.of("spruce_planks", 4), LODGE, LODGE, here(Map.of()), 25, ways(BOOK), null).hurry(Map.of()));
    }

    /** The end of a lodge of the 25th: 22 bricks open, 24 smelted stones one or two to a pack, ninety stones and eleven empty furnaces. */
    @Test void stonesThatLieThereAnywayAreBurntOnTop() {
        var open = Map.of("stone_bricks", 22);
        var packs = Map.of("stone", 24, "cobblestone", 90, "spruce_planks", 100);
        var plan = new SupplyPlan(open, open, open, here(packs), 25, ways(BOOK), null);
        assertEquals(SupplyPlan.SPARE, plan.smelting("stone"));
        assertEquals(java.util.Set.of("stone"), plan.hurry(Map.of()).keySet(), "the wall waits as long as they are not burnt");
        assertEquals(new Load(Work.SMELT, "stone", SupplyPlan.SPARE), plan.next(Map.of("cobblestone", 40, "spruce_planks", 30), load -> true));
        assertEquals(Map.of(), plan.gather());
        // Once they are, nobody burns any more. And for the last three blocks a handful is enough.
        assertEquals(0, plan(open, Map.of("stone", 56, "cobblestone", 58, "spruce_planks", 100), 25).smelting("stone"));
        assertEquals(8, plan(Map.of("stone_bricks", 3), Map.of("cobblestone", 58, "spruce_planks", 100), 25).spare());
        assertEquals(0, plan(Map.of("spruce_planks", 3), Map.of("cobblestone", 58, "spruce_planks", 100), 25).spare(), "no bricks left");
    }

    /** A lodge of the 26th beside a full storehouse: all the bricks were there, some of them still in the chest, and 46 stones went through the fire. */
    @Test void nobodyBurnsStonesForBricksThatLieThere() {
        var bill = Map.of("stone_bricks", 60);
        var packs = Map.of("stone_bricks", 46, "cobblestone", 80, "spruce_planks", 200);
        var stored = new SupplyPlan(bill, bill, bill, new Stock(packs, packs, Map.of(), Map.of("stone_bricks", 14), Map.of("stone_bricks", 14), 0, OUT, 4), 25, ways(BOOK), null);
        assertEquals(0, stored.spare());
        assertEquals(0, stored.smelting("stone"));
        assertEquals(Map.of(), stored.hurry(Map.of()), "the wall waits for the chest and not for the fire");
        assertNull(stored.fire(Map.of("cobblestone", 32, "spruce_planks", 20), load -> true));
        // Five are missing: two times four stones, and twice as many on top as for any five.
        var few = Map.of("stone_bricks", 55, "cobblestone", 80, "spruce_planks", 200);
        assertEquals(16, plan(bill, few, 25).spare());
        assertEquals(24, plan(bill, few, 25).smelting("stone"));
    }

    /** Two lodges of the 26th: the plan counted on the odd stones, the upper floor still took logs, and the last ones went into the fire 1,800 ticks late. */
    @Test void forStonesThatMakeNoBrickOthersBurnWhateverTheWoodIsFor() {
        var all = Map.of("stone_bricks", 24, "spruce_planks", 100);
        var packs = Map.of("stone", 26, "cobblestone", 60, "spruce_planks", 12);
        assertEquals(0, new SupplyPlan(all, all, all, here(packs), 25, ways(BOOK), null).smelting("stone"));
        var plan = odd(all, packs, 14);
        assertEquals(16, plan.spare());
        assertEquals(14, plan.smelting("stone"), "two of them lie there");
        assertEquals(java.util.Set.of("stone"), plan.hurry(Map.of("stone", 0)).keySet());
        assertEquals(new Load(Work.SMELT, "stone", 8), plan.next(Map.of("cobblestone", 8, "spruce_planks", 8), load -> load.work() == Work.SMELT));
        // No more than the bricks take, and none that somebody would have to dig.
        assertEquals(4, odd(Map.of("stone_bricks", 3), Map.of("cobblestone", 60), 20).spare());
        assertEquals(0, odd(all, Map.of("stone", 26), 14).spare());
        assertEquals(12, odd(all, Map.of("stone", 12, "cobblestone", 24), 14).spare(), "twelve are for the wall anyway");
        assertEquals(Map.of("spruce_log", 25), odd(all, Map.of("stone", 26, "cobblestone", 5), 14).gather(), "only the wood for the boards");
    }

    private static SupplyPlan odd(Map<String, Integer> bill, Map<String, Integer> packs, int odd) {
        return new SupplyPlan(bill, bill, bill, new Stock(packs, packs, Map.of(), Map.of(), Map.of(), 0, OUT, 0, 0, Map.of(), Map.of(), odd), 25, ways(BOOK), null);
    }

    @Test void nobodyDigsOrFellsATreeForTheStonesOnTop() {
        var all = Map.of("stone_bricks", 100, "spruce_planks", 60);
        assertEquals(40, plan(all, Map.of("cobblestone", 60, "spruce_planks", 200), 25).gather().get("cobblestone"));
        assertEquals(0, plan(all, Map.of("cobblestone", 60, "spruce_planks", 200), 25).spare());
        assertEquals(12, plan(all, Map.of("cobblestone", 114, "spruce_planks", 200), 25).spare());
        assertEquals(0, plan(all, Map.of("cobblestone", 164, "spruce_planks", 60), 25).spare(), "the wall takes all the boards");
        assertEquals(8, plan(all, Map.of("cobblestone", 164, "spruce_planks", 66), 25).spare());
        // Eight stones that become a furnace burn no more.
        var stock = Map.of("cobblestone", 114, "spruce_planks", 200);
        assertEquals(4, new SupplyPlan(Map.of(), all, all, new Stock(stock, stock, Map.of(), Map.of(), Map.of(), 0, OUT, 1), 25, ways(BOOK), null).spare());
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

    private static boolean dry(String item, int boards, int back) {
        var stock = new Stock(Map.of("spruce_planks", boards, "stone_bricks", 9), Map.of("spruce_planks", boards, "spruce_log", 90), Map.of("spruce_log", back), Map.of("spruce_log", 60), Map.of(), 0, OUT, 0);
        return new SupplyPlan(Map.of("spruce_planks", 100, "stone_bricks", 40), LODGE, LODGE, stock, 25, ways(BOOK), null).dry(item);
    }

    @Test void freeCellsCallForTheirWoodAlthoughThereAreBricksToLay() {
        assertTrue(dry("spruce_log", 0, 0));
        assertTrue(dry("spruce_log", 20, 12));
        assertFalse(dry("spruce_log", 20, 24), "two are on the way home already");
        assertFalse(dry("spruce_log", 90, 0), "less than a tree is lacking");
        assertFalse(dry("cobblestone", 0, 0), "only for wood");
    }

    private static boolean thin(int logs, int back, int away) {
        var here = Map.of("spruce_log", logs, "spruce_planks", 60);
        var stock = new Stock(here, here, Map.of("spruce_log", back), Map.of("spruce_log", 60), Map.of(), 0, OUT, 0);
        return new SupplyPlan(Map.of("spruce_log", 13), Map.of("spruce_log", 60, "spruce_planks", 40), LODGE, stock, 25, ways(BOOK), null).thin("spruce_log", away);
    }

    @Test void theCallGoesOutBeforeTheLastLogIsLaid() {
        assertFalse(thin(50, 0, 40), "they last for longer than that way");
        assertTrue(thin(20, 0, 40));
        assertFalse(thin(20, 26, 40), "one is on the way already, and the others go on cutting");
        assertFalse(thin(20, 0, 20), "from here it is still early enough");
        assertTrue(thin(20, 0, 90));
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
        // Four hundred stones, and two trees each for eighty-three logs and one tree on top.
        assertTrue(ten.get("spruce_log") <= 96 && ten.get("cobblestone") <= 400, ten.toString());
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
        assertTrue(partial.burns(Map.of("clay_ball", 4, "coal", 1)), "the wall waits, and four are one block");
        assertFalse(partial.burns(Map.of("clay_ball", 3, "coal", 1)), "still below one block");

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
        // Twelve are missing, and somebody stood 900 ticks with six stones in the pack.
        assertEquals(new Load(Work.CRAFT, "stone_bricks", 4), plan(Map.of("stone_bricks", 12), Map.of("stone", 6), 10).next(Map.of("stone", 6), l -> true));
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
        // Four of the six belong at the rock, and three loads are all that the house takes.
        assertEquals(new Load(Work.GATHER, "cobblestone", 48), new SupplyPlan(now, all, all, here(Map.of()), 6, ways(BOOK), null).next(Map.of(), l -> true));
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

    /** What one is sent for while so many logs are on the way already. */
    private static Load trees(Map<String, Integer> house, Map<String, Integer> packs, int coming) {
        var stock = new Stock(packs, packs, Map.of(), Map.of("spruce_log", coming), Map.of(), 0, Map.of("spruce_log", coming / 12), 0);
        return new SupplyPlan(Map.of(), house, house, stock, 25, ways(BOOK), null).next(Map.of(), l -> true);
    }

    @Test void theFirstToLeaveComeBackSoonAndTheOthersBringMore() {
        var house = Map.of("spruce_planks", 500, "spruce_log", 250);
        // 235 boards at the site last for a third of the time that four trees take.
        assertTrue(trees(house, Map.of("spruce_planks", 155, "spruce_log", 20), 0).count() < 24);
        assertEquals(24, trees(house, Map.of("spruce_planks", 155, "spruce_log", 20), 132).count());
        // Eleven are out for all that this one takes.
        assertNull(trees(Map.of("spruce_log", 220), Map.of("spruce_log", 56), 132));
    }

    @Test void aCellThatOthersAreOutForClosesNoErrand() {
        var logs = new Load(Work.GATHER, "spruce_log", 12);
        assertFalse(SupplyPlan.shut(logs, 140, 140, 101), "only a word about one cell");
        assertTrue(SupplyPlan.shut(logs, 500, 140, 101), "nothing found there meanwhile");
        assertFalse(SupplyPlan.shut(logs, 100, 0, 101));
        assertTrue(SupplyPlan.shut(new Load(Work.CRAFT, "spruce_log", 12), 140, 140, 101));
    }

    @Test void aPackIsWorthWhatTheHouseTakesOfIt() {
        // The next course is all stone, and the boards are for the one above it.
        var house = Map.of("spruce_planks", 40, "spruce_log", 6, "stone_bricks", 90);
        var plan = new SupplyPlan(Map.of("stone_bricks", 9), Map.of("stone_bricks", 58), house, here(Map.of()), 10, ways(BOOK), null);
        assertEquals(40, plan.ahead(Map.of("spruce_planks", 57)));
        assertEquals(9, plan.ahead(Map.of("spruce_planks", 3, "spruce_log", 12, "cobblestone", 30)));
        assertEquals(0, plan.ahead(Map.of("cobblestone", 30)));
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
        // Whole trees, two of them at least while the site has no wood, and three quarters of a stack at the most.
        assertEquals(12, new SupplyPlan(Map.of(), due, due, here(Map.of()), 25, ways(BOOK), null).next(Map.of(), l -> true).count());
        var rest = Map.of("spruce_log", 40);
        assertEquals(10, new SupplyPlan(Map.of(), rest, rest, here(Map.of()), 25, ways(BOOK), null).next(Map.of(), l -> true).count());
        assertEquals(48, new SupplyPlan(Map.of(), due, due, here(Map.of()), 2, ways(BOOK), null).next(Map.of(), l -> true).count());
        // What each fells later is known to whoever weighs an axe.
        assertEquals(8, new SupplyPlan(Map.of(), due, due, here(Map.of()), 25, ways(BOOK), "spruce_log").again());
        assertEquals(24, new SupplyPlan(Map.of(), due, due, here(Map.of()), 2, ways(BOOK), "spruce_log").again());
        var few = Map.of("spruce_log", 5);
        assertEquals(5, new SupplyPlan(Map.of(), few, few, here(Map.of()), 25, ways(BOOK), null).next(Map.of(), l -> true).count());
    }

    /** What the next one brings who leaves for a house of so many blocks that still lacks so many logs, with so many of them at the site and so many people out. */
    private static int wood(int due, int blocks, int logs, int out) {
        var all = Map.of("spruce_log", due + logs, "stone_bricks", blocks);
        var have = Map.of("spruce_log", logs, "stone_bricks", blocks);
        var stock = new Stock(have, have, Map.of(), Map.of(), Map.of(), 0, out == 0 ? OUT : Map.of("spruce_log", out), 0);
        return new SupplyPlan(Map.of(), all, all, stock, 25, ways(BOOK), "spruce_log").next(Map.of(), load -> load.item().equals("spruce_log")).count();
    }

    @Test void inALargeHouseNobodyLeavesForTwoTreesWhileMoreIsDue() {
        assertEquals(24, wood(60, 600, 200, 0), "at a lodge of the 25th this was two trips of 1,900 ticks each");
        // Short of wood: the first three bring two trees, since they are called with those anyway.
        assertEquals(12, wood(190, 600, 50, 2));
        assertEquals(24, wood(190, 600, 50, 3));
    }

    /** The loads of those who leave one after the other for the last logs, while so many are out already and still bring so many. */
    private static List<Integer> last(int due, int out, int coming) {
        var all = Map.of("spruce_log", due);
        var loads = new java.util.ArrayList<Integer>();
        for (int k = 0; k < 9; k++) {
            var way = coming == 0 ? Map.<String, Integer>of() : Map.of("spruce_log", coming);
            var stock = new Stock(Map.of(), Map.of(), Map.of(), way, Map.of(), 0, out == 0 ? OUT : Map.of("spruce_log", out), 0);
            var load = new SupplyPlan(Map.of(), all, all, stock, 25, ways(BOOK), "spruce_log").next(Map.of(), l -> l.item().equals("spruce_log"));
            if (load == null) break;
            loads.add(load.count());
            coming += load.count();
            out++;
        }
        return loads;
    }

    @Test void theLastWoodComesInSmallLoadsAtOnce() {
        assertEquals(List.of(8, 8), last(16, 0, 0), "two were sent for all sixteen, and each took a large tree");
        assertEquals(List.of(12, 12, 12), last(36, 0, 0), "nobody brings all of it alone");
        assertEquals(List.of(5), last(5, 0, 0));
        assertEquals(List.of(10, 10), last(24, 3, 4), "three come home with full packs, which are no reason to wait");
        assertEquals(List.of(), last(24, 2, 24));
    }

    /** Logs that nobody has or brings for a house of so many blocks that takes a hundred more than there are at the site. */
    private static int missing(int blocks, int crew, int coming) {
        var all = Map.of("spruce_log", 300, "birch_log", 4, "stone_bricks", blocks);
        var have = Map.of("spruce_log", 200, "birch_log", 3, "stone_bricks", blocks);
        var stock = new Stock(have, have, Map.of(), Map.of("spruce_log", coming), Map.of(), 0, OUT, 0);
        return new SupplyPlan(Map.of(), Map.of("stone_bricks", 9), all, stock, crew, ways(BOOK), null).gather().getOrDefault("spruce_log", 0);
    }

    @Test void aLargeHouseGetsALoadOfWoodOnTopWhileItIsStillLow() {
        assertEquals(124, missing(400, 25, 0));
        assertEquals(24, missing(400, 25, 100), "somebody goes for it with the others");
        assertEquals(0, missing(400, 25, 130));
        assertEquals(100, missing(100, 25, 0), "the last third of the house lays what there is");
        assertEquals(106, missing(400, 9, 0), "one tree for a small crew");
        assertEquals(100, missing(400, 5, 0));
    }

    /** Whether somebody leaves for 63 logs with three out for 24 each, of whom so many still count. */
    private static boolean leaves(int counting) {
        var all = Map.of("spruce_log", 63, "stone_bricks", 300);
        var here = Map.of("stone_bricks", 300, "spruce_planks", 760);
        var stock = new Stock(here, here, Map.of(), Map.of("spruce_log", counting * 20), Map.of(), 0, Map.of("spruce_log", 3), 0, 0, Map.of("spruce_log", new SupplyPlan.Sent(counting, counting * 20)), Map.of());
        var load = new SupplyPlan(Map.of(), Map.of(), all, stock, 25, ways(BOOK), null).next(Map.of(), l -> true);
        return load != null && load.work() == Work.GATHER && load.item().equals("spruce_log");
    }

    @Test void somebodyLeavesForTheLoadOfWhoeverIsLost() {
        assertFalse(leaves(3));
        assertTrue(leaves(2), "the lodge of the 26th: one of the three found no tree for 2,000 ticks");
    }

    @Test void whoIsLostInTheWoodsCountsForOneOfTheLastLoads() {
        // Nobody knows what the two still bring.
        assertEquals(List.of(), last(24, 2, 0));
        assertEquals(12, last(36, 2, 0).getFirst());
    }

    @Test void oneTreeIsEnoughOnlyForASiteWithoutWood() {
        var bill = Map.of("spruce_planks", 200);
        assertTrue(plan(bill, Map.of("stone_bricks", 60, "spruce_planks", 23), 25).bare());
        assertFalse(plan(bill, Map.of("spruce_log", 5, "birch_planks", 4), 25).bare());
        var logs = Map.of("spruce_log", 12);
        assertFalse(new SupplyPlan(Map.of(), bill, bill, new Stock(Map.of(), logs, logs, Map.of(), Map.of(), 0, OUT, 0), 25, ways(BOOK), null).bare(), "somebody was called home with some");
        assertTrue(new SupplyPlan(Map.of(), bill, bill, new Stock(Map.of(), logs, Map.of(), logs, Map.of(), 0, OUT, 0), 25, ways(BOOK), null).bare(), "nobody knows when those come");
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
        assertEquals(120, plan(courses, LODGE, Map.of("spruce_planks", 100, "spruce_log", 15, "birch_log", 0), 25, BOOK).firewood(false));
        // Wood of any kind burns, and stones do not.
        assertEquals(24, plan(courses, LODGE, Map.of("birch_log", 16, "cobblestone", 64), 25, BOOK).firewood(false));
        assertTrue(plan(LODGE, Map.of("spruce_planks", 200), 25).firewood(false) < SupplyPlan.PLENTY, "the house itself takes all of it");
    }

    @Test void twoStonesAreTheRestOfABrickThatTheHouseStillNeeds() {
        var plan = plan(Map.of("stone_bricks", 1), Map.of("stone", 4), 7);
        assertNull(plan.next(Map.of("stone", 2), load -> true), "the four on the site cover it, and nobody can make it");
        assertEquals(Map.entry("stone", 4), plan.rest(Map.of("stone", 2)));
        assertNull(plan.rest(Map.of("stone", 4)), "that one makes it alone");
        assertNull(plan.rest(Map.of("spruce_planks", 2)));
        assertNull(plan(Map.of("spruce_planks", 1), Map.of("stone", 2), 7).rest(Map.of("stone", 2)), "the house takes no more bricks");
        // Raw ones go into the fire by fours.
        var raw = plan(Map.of("stone_bricks", 4), Map.of("cobblestone", 4), 7);
        assertEquals(Map.entry("cobblestone", 4), raw.rest(Map.of("cobblestone", 1)));
        assertNull(raw.rest(Map.of("cobblestone", 4)));
        assertNull(plan.rest(Map.of("cobblestone", 1)), "nothing has to burn any more");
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

    /** Cobblestone in a column is out of the pack for a while, and the furnaces wait for it. */
    @Test void theHouseLacksStoneUntilThereIsEnoughForAllItsBricks() {
        var bricks = Map.of("stone_bricks", 8, "spruce_planks", 4);
        assertTrue(plan(bricks, Map.of("cobblestone", 7, "spruce_planks", 60), 4).lacksInAll("cobblestone"));
        assertFalse(plan(bricks, Map.of("cobblestone", 8, "spruce_planks", 60), 4).lacksInAll("cobblestone"));
        assertFalse(plan(bricks, Map.of("stone_bricks", 8, "spruce_planks", 60), 4).lacksInAll("cobblestone"));
        assertFalse(plan(Map.of("spruce_planks", 4), Map.of(), 4).lacksInAll("cobblestone"));
    }

    /** At a lodge of the 25th eleven of fifteen furnaces burnt panes for later while sixty-five cells waited for bricks. */
    @Test void panesForLaterGiveWayToTheStonesThatTheWallWaitsFor() {
        var open = Map.of("stone_bricks", 60, "glass", 8);
        var all = Map.of("stone_bricks", 200, "glass", 90);
        assertTrue(new SupplyPlan(open, all, all, here(Map.of("cobblestone", 50, "sand", 40, "glass", 8)), 25, ways(BOOK), null).yields("glass", 3, 0), "eight panes are there or burn");
        assertFalse(new SupplyPlan(open, all, all, here(Map.of("cobblestone", 50, "sand", 40, "glass", 8, "spruce_planks", 60)), 25, ways(BOOK), null).yields("glass", 13, 0), "furnaces and boards for both");
        assertTrue(new SupplyPlan(open, all, all, here(Map.of("cobblestone", 50, "sand", 40, "glass", 8, "spruce_planks", 30)), 25, ways(BOOK), null).yields("glass", 13, 0), "fifty stones take thirty-four boards");
        assertFalse(new SupplyPlan(open, all, all, here(Map.of("cobblestone", 50, "sand", 40)), 25, ways(BOOK), null).yields("glass", 3, 0), "the wall waits for panes, too");
        assertFalse(new SupplyPlan(open, all, all, here(Map.of("sand", 40, "glass", 8)), 25, ways(BOOK), null).yields("glass", 3, 0), "no stones at the site");
        assertTrue(new SupplyPlan(open, all, all, here(Map.of("sand", 40, "glass", 8, "spruce_planks", 9)), 25, ways(BOOK), null).yields("glass", 3, 24), "they lie in the furnaces and wait for wood");
        assertFalse(new SupplyPlan(open, all, all, here(Map.of("sand", 40, "glass", 8, "spruce_planks", 60)), 25, ways(BOOK), null).yields("glass", 3, 24), "wood for both");
        assertFalse(new SupplyPlan(open, all, all, here(Map.of("cobblestone", 50, "sand", 40, "glass", 8)), 25, ways(BOOK), null).yields("stone", 3, 0));
    }

    /** Whoever has stones for the fire does not walk to the trees past boards that nobody can lay yet. */
    @Test void theFireTakesTheBoardsForLaterCoursesWhenTheWallWaitsForIt() {
        var plan = new SupplyPlan(Map.of("spruce_planks", 10, "stone_bricks", 60), Map.of("spruce_planks", 200, "stone_bricks", 100), Map.of("spruce_planks", 400, "stone_bricks", 200),
                here(Map.of("spruce_planks", 110)), 25, ways(BOOK), null);
        assertEquals(98, plan.firewood(true), "ten boards are three logs");
        assertTrue(plan.firewood(false) < 0);
    }
}
