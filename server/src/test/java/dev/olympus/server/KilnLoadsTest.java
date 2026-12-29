package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class KilnLoadsTest {
    private static final Cell LODGE = new Cell(0, 64, 0), COTTAGE = new Cell(23, 64, 17), OVEN = new Cell(-6, 64, 3), STAND = new Cell(-5, 64, 3);
    private static final java.util.function.Predicate<String> ANY = kind -> false;
    private final KilnLoads loads = new KilnLoads();
    private final Object first = new Object(), second = new Object();

    private KilnLoads.Kiln load(Cell at, Cell site, String product, int pieces, int now) {
        var kiln = loads.learn(at, site, STAND, false, now);
        loads.closed(kiln, product, 0, pieces, STAND, now);
        return kiln;
    }

    @Test void aLoadCountsAsBeingSmeltedUntilSomebodyCanCollectIt() {
        load(OVEN, LODGE, "glass", 16, 100);
        assertEquals(16, loads.smelting(LODGE, "glass", 100));
        assertEquals(16, loads.smelting(LODGE, "glass", 100 + 7 * 200 + 50));
        assertNull(loads.ripe(LODGE, "glass", OVEN, 100 + 7 * 200 + 50));
        // Eight are done: they are worth a walk and the other eight still count.
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 1710));
        assertEquals(8, loads.smelting(LODGE, "glass", 1710));
        assertEquals(0, loads.smelting(LODGE, "glass", 3310));
        assertEquals(0, loads.smelting(COTTAGE, "glass", 100));
        assertEquals(0, loads.smelting(LODGE, "stone", 100));
    }

    @Test void aFurnaceThatAMateFilledFirstIsStillTheCrews() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        // Two set out with an empty furnace in mind, one with stone and one with sand. Nobody else comes near it.
        assertFalse(KilnMenu.mate("stone", false, kiln.product(), kiln.total()));
        loads.closed(kiln, "glass", 0, 16, STAND, 100);
        assertTrue(KilnMenu.mate("stone", false, kiln.product(), kiln.total()));
        assertTrue(KilnMenu.mate("glass", false, kiln.product(), kiln.total()));
        // Whoever came to add to the glass finds what it expects, unless the glass has made room for stone.
        assertFalse(KilnMenu.mate("glass", true, kiln.product(), kiln.total()));
        assertTrue(KilnMenu.mate("stone", true, kiln.product(), kiln.total()));
        assertEquals(16, loads.smelting(LODGE, "glass", 100));
    }

    @Test void whoeverGetsNoNearerLosesTheFurnaceToTheNextOne() {
        boolean[] stalls = {false};
        KilnLoads.Visitor pond = () -> stalls[0];
        var kiln = load(OVEN, LODGE, "glass", 15, 0);
        assertTrue(loads.visit(kiln, pond));
        assertFalse(loads.visit(kiln, first));
        assertNull(loads.done(LODGE, STAND, 4000), "somebody is on the way to it");
        stalls[0] = true;
        assertSame(kiln, loads.done(LODGE, STAND, 4000));
        assertTrue(loads.visit(kiln, first));
        assertFalse(loads.visit(kiln, pond));
        assertFalse(loads.leave(kiln, pond), "it says nothing about a furnace that it never saw");
        assertTrue(loads.leave(kiln, first));
    }

    /** Whoever asks for the nearest one and whoever counts them must see the same. */
    @Test void aFurnaceOfSomebodyWhoGetsNoNearerCountsAsFreeEverywhere() {
        boolean[] stalls = {false};
        KilnLoads.Visitor pond = () -> stalls[0];
        var done = load(OVEN, LODGE, "glass", 15, 0);
        var cooks = load(new Cell(-6, 64, 4), LODGE, "stone", 16, 3700);
        var bare = loads.learn(new Cell(-6, 64, 5), LODGE, STAND, false, 0);
        for (var kiln : java.util.List.of(done, cooks, bare)) assertTrue(loads.visit(kiln, pond));
        int now = 4000;
        assertEquals(0, loads.smelting(LODGE, "stone", now), "it counts as that one's");
        assertNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, now));
        assertNull(loads.adds(LODGE, "stone", 64, now));
        assertEquals("", loads.passed(LODGE, OVEN, now));
        assertEquals(0, loads.empty(LODGE, now));
        assertEquals(0, loads.cold(LODGE, now));
        assertNull(loads.free(LODGE, STAND, now));
        stalls[0] = true;
        assertEquals(16, loads.smelting(LODGE, "stone", now), "it burns for the house again");
        assertSame(done, loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, now));
        assertSame(cooks, loads.adds(LODGE, "stone", 64, now));
        assertEquals("glass:15/1", loads.passed(LODGE, OVEN, now).split(" ")[0]);
        assertEquals(1, loads.empty(LODGE, now));
        assertEquals(1, loads.cold(LODGE, now));
        assertSame(bare, loads.free(LODGE, STAND, now));
        assertTrue(loads.visited(OVEN), "nobody packs it up under that one");
    }

    @Test void nobodyWaitsForTheOneWhoGetsNoNearer() {
        boolean[] stalls = {false};
        KilnLoads.Visitor pond = () -> stalls[0];
        assertTrue(loads.visit(load(OVEN, LODGE, "stone", 16, 3700), pond));
        assertTrue(loads.soon(LODGE, first, 3750), "somebody is on the way to it");
        stalls[0] = true;
        assertFalse(loads.soon(LODGE, first, 3750), "sixteen stones take a while");
    }

    /** What a round along all of them would bring, for {@link FireLeave}. */
    @Test void whatLiesDoneInTheRow() {
        load(OVEN, LODGE, "glass", 8, 100);
        load(new Cell(-6, 64, 4), LODGE, "stone", 4, 100);
        load(new Cell(-6, 64, 5), COTTAGE, "stone", 4, 100);
        assertEquals(new KilnLoads.Ready(0, true), loads.ready(LODGE, 150));
        assertEquals(new KilnLoads.Ready(4, true), loads.ready(LODGE, 510), "two of each");
        assertEquals(new KilnLoads.Ready(8, true), loads.ready(LODGE, 910), "the stones are through");
        assertEquals(new KilnLoads.Ready(12, false), loads.ready(LODGE, 1710));
        assertEquals(new KilnLoads.Ready(0, false), loads.ready(new Cell(90, 64, 0), 1710));
    }

    /** A house takes smooth sandstone, clay bricks and cracked ones, too. */
    @Test void whateverComesOutOfTheFireIsThereWhileItBurns() {
        var all = new java.util.TreeMap<String, Integer>();
        for (var product : FieldMaterials.furnace()) if (SmeltPlan.loads(product)) {
            load(new Cell(-6, 64, all.size()), LODGE, product, 8, 100);
            all.put(product, 8);
        }
        assertTrue(all.keySet().containsAll(java.util.List.of("stone", "glass", "smooth_sandstone", "terracotta", "brick", "nether_brick", "smooth_stone", "cracked_stone_bricks")));
        assertEquals(all, loads.holding(LODGE));
        all.forEach((product, pieces) -> assertEquals(pieces, loads.holding(LODGE, product), product));
        assertEquals(Map.of(), loads.holding(COTTAGE));
    }

    /** The builder is up on the wall and asks before it climbs down. */
    @Test void whatTheOthersHaveOrFetchIsNoWorkAtTheFurnaces() {
        load(OVEN, LODGE, "glass", 8, 0);
        assertEquals("sand", lacks("glass", Map.of(), 20, 8, 0));
        assertEquals("", lacks("glass", Map.of(), 20, 8, 12), "the others have the sand");
        assertEquals("", lacks("glass", Map.of(), 8, 8, 0), "all of it burns already");
        assertNull(lacks("glass", Map.of("sand", 1), 20, 8, 12), "its own sand goes in");
        assertEquals("cobblestone", lacks("stone_bricks", Map.of("cobblestone", 3), 20, 0, 12));
        assertNull(lacks("stone_bricks", Map.of("cobblestone", 4), 20, 0, 20));
        assertNull(lacks("stone_bricks", Map.of("stone", 4), 20, 0, 20), "it can cut bricks");
        assertNull(lacks("oak_planks", Map.of(), 20, 0, 0));
        assertNull(lacks("cracked_stone_bricks", Map.of(), 20, 0, 0), "the bricks for it can be made here");
        assertNull(SiteKiln.lacks(loads, COTTAGE, STAND, "stone_bricks", Map.of(), 20, 0, 0, raw -> 20, 4, 10), "no furnace stands there yet");
        // Done glass is worth the way, and so is sand that nobody touches for minutes.
        assertNull(SiteKiln.lacks(loads, LODGE, STAND, "glass", Map.of(), 20, 0, 0, raw -> 20, 4, 1700));
        var bare = new KilnLoads();
        assertEquals("", SiteKiln.lacks(bare, COTTAGE, STAND, "glass", Map.of(), 20, 0, 0, raw -> 20, 4, 10));
        assertEquals("sand", SiteKiln.lacks(bare, COTTAGE, STAND, "glass", Map.of(), 20, 0, 0, raw -> 20, 4, 9000));
    }

    @Test void woodForColdStonesAndAFurnaceAreWorkThereAsWell() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 8, 0, STAND, 0);
        assertEquals("", lacks("stone_bricks", Map.of(), 20, 8, 20));
        assertNull(lacks("stone_bricks", Map.of("oak_log", 1), 20, 8, 20), "it lights them");
        assertEquals("", lacks("stone_bricks", Map.of("furnace", 1, "cobblestone", 1), 20, 8, 20));
        waits(Map.of("stone", 20));
        assertNull(lacks("stone_bricks", Map.of("cobblestone", 1), 20, 8, 20), "the wall waits, so one stone goes in too");
        assertNull(lacks("stone_bricks", Map.of("furnace", 1), 20, 8, 20), "no other furnace is empty");
        assertEquals("", lacks("stone_bricks", Map.of(), 20, 8, 20));
    }

    private String lacks(String item, Map<String, Integer> pack, int outstanding, int burning, int others) {
        return SiteKiln.lacks(loads, LODGE, STAND, item, pack, outstanding, 0, burning, raw -> others, 4, 10);
    }

    @Test void glassForPanesIsNotTornApart() {
        load(OVEN, LODGE, "glass", 6, 0);
        int three = 3 * 200 + 50, six = 6 * 200 + 50;
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, three), "glass blocks are laid one by one");
        loads.paned(LODGE, true);
        assertNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, three), "three make no pane, and the other three would go into another pack");
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of("glass", 3), STAND, OVEN, three), "with three in the pack they do");
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, six));
        loads.paned(COTTAGE, true);
        loads.paned(LODGE, false);
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, three));
    }

    /** After a restart nobody knows what is in a furnace. Whoever opened the first one was thrown off the work by an error of the rule for panes. */
    @Test void aFurnaceOfUnknownContentIsOpenedLikeAnyOther() {
        var kiln = loads.learn(OVEN, LODGE, STAND, true, 0);
        assertTrue(kiln.unseen());
        assertNull(kiln.product());
        waits(Map.of("stone", 8));
        assertFalse(loads.early(kiln, "stone", 2, 0, 100));
        assertTrue(loads.early(kiln, "stone", 4, 0, 100));
        assertTrue(loads.early(kiln, "glass", 8, 0, 100));
    }

    /** What is left over at the end comes along all the same. Nothing burns behind it. */
    @Test void aRestOfGlassIsTakenAlong() {
        loads.paned(LODGE, true);
        load(OVEN, LODGE, "glass", 2, 0);
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), STAND, OVEN, 2 * 200 + 50));
    }

    /** Three in a row and one round the corner, two pieces done in each of them and the wall waiting for neither product. */
    @Test void whoeverIsAtTheRowEmptiesAllOfIt() {
        Cell a = new Cell(-6, 64, 3), b = new Cell(-6, 64, 4), c = new Cell(-6, 65, 5), far = new Cell(-6, 64, 20);
        load(a, LODGE, "stone", 8, 0);
        load(b, LODGE, "glass", 8, 0);
        load(c, LODGE, "stone", 8, 0);
        load(far, LODGE, "stone", 8, 0);
        int now = 2 * 200 + 50;
        assertNull(loads.ripe(LODGE, null, a, now), "none of them is worth a walk by itself");
        var seen = new java.util.HashSet<Cell>();
        for (var next : java.util.List.of(a, b, c)) {
            assertEquals(next, loads.along(LODGE, seen, Map.of("stone", seen.isEmpty() ? 0 : 2), next, next, now).at);
            seen.add(next);
        }
        assertNull(loads.along(LODGE, seen, Map.of(), c, c, now), "the last one is a walk away, and nobody goes round twice");
        assertNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), a, a, 150), "nothing is done yet");
        assertNull(loads.along(COTTAGE, new java.util.HashSet<>(), Map.of(), a, a, now), "those are another crew's");
        loads.visit(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), a, a, now), first);
        assertEquals(b, loads.along(LODGE, new java.util.HashSet<>(), Map.of(), a, a, now).at, "a mate stands at the nearest");
    }

    /** Seven in a line, and somebody comes to the third: over to the nearer end and back past all of them. The next nearest one each time went to and fro. */
    @Test void whoeverEmptiesTheWholeRowWalksPastItOnce() {
        for (int i = 0; i < 7; i++) load(new Cell(-6 + i, 64, 3), LODGE, "glass", 8, 0);
        assertEquals(java.util.List.of(-6, -5, -4, -3, -2, -1, 0), swept(-4));
        assertEquals(java.util.List.of(0, -1, -2, -3, -4, -5, -6), swept(-2));
        assertEquals(-4, loads.along(LODGE, java.util.Set.of(), Map.of(), new Cell(-4, 64, 4), new Cell(-4, 64, 4), 450).at.x(), "a few on the way to a block are the nearest ones");
    }

    /** Three with four finished stones each and a fourth without wood, and the wall is short of exactly those twelve. Nobody lights the last four, and nobody
     * leaves the others. At a lodge of the 26th everybody took what was done in one furnace and went home. */
    @Test void whatIsDoneGoesToTheWallAlthoughNobodyLightsTheRest() {
        for (int i = 0; i < 3; i++) load(new Cell(-6 + i, 64, 3), LODGE, "stone", 4, 0);
        loads.closed(loads.learn(new Cell(-3, 64, 3), LODGE, STAND, false, 0), "stone", 0, 4, 0, STAND, 0);
        loads.counts(LODGE, Map.of("stone", 12), Map.of());
        assertNull(loads.dark(LODGE, ANY, OVEN, 900), "twelve are done");
        assertEquals("stone:12/3 enough with these", loads.passed(LODGE, new Cell(-6, 64, 4), 900));
        assertEquals(java.util.List.of(-6, -5, -4), emptied(900));
        assertEquals(4, loads.holding(LODGE, "stone"), "only the unlit ones are left");
        assertEquals("", loads.passed(LODGE, new Cell(-6, 64, 4), 900));
    }

    /** The packs have all that the wall still takes. Nobody carries more there, whether or not something lies unlit. */
    @Test void finishedPiecesThatNobodyNeedsStayWhereTheyAre() {
        for (int i = 0; i < 3; i++) load(new Cell(-6 + i, 64, 3), LODGE, "stone", 4, 0);
        loads.counts(LODGE, Map.of("stone", 8), Map.of("stone", 8));
        assertEquals("stone:12/3 enough in the packs", loads.passed(LODGE, new Cell(-6, 64, 4), 900));
        assertEquals(java.util.List.of(), emptied(900));
        loads.counts(LODGE, Map.of("stone", 9), Map.of("stone", 8));
        assertEquals(java.util.List.of(-6, -5, -4), emptied(900), "one is missing");
    }

    /** Somebody opens a furnace when a piece is 150 ticks in the fire. That one is done 50 ticks later and not 200, and those on top of it 200 each from there. */
    @Test void openingAFurnaceDoesNotStartThePieceInItAnew() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 1000);
        loads.closed(kiln, "stone", 0, 4, 3, 150, STAND, 1000);
        assertEquals(0, kiln.ready(1054));
        assertEquals(1, kiln.ready(1055), "five ticks to spare, as for the first one");
        assertEquals(1, kiln.ready(1254));
        assertEquals(2, kiln.ready(1255));
        assertEquals(3, kiln.ready(5000), "the fourth has no wood");
        assertFalse(loads.lies(kiln, 1100), "somebody was there a moment ago, whatever the arrow says");
        assertTrue(loads.lies(kiln, 1101));
        loads.closed(kiln, "stone", 0, 4, 4, 0, STAND, 1000);
        assertEquals(0, kiln.ready(1204), "it had gone out");
        assertEquals(1, kiln.ready(1205));
        loads.closed(kiln, "stone", 0, 4, 4, 999, STAND, 1000);
        assertEquals(0, kiln.ready(1004), "nothing is done at the visit that the result slot does not show");
    }

    /** No room for panes in the pack, and the first furnace has some. The stones behind it come along all the same. */
    @Test void aFullPackPassesWhatItHasNoRoomForAndGoesOn() {
        load(new Cell(-6, 64, 3), LODGE, "glass", 4, 0);
        load(new Cell(-5, 64, 3), LODGE, "stone", 4, 0);
        var here = new Cell(-6, 64, 4);
        assertEquals(-5, loads.along(LODGE, java.util.Set.of(), Map.of(), here, here, true, kiln -> kiln.product().equals("stone"), 900).at.x());
    }

    /** One builder goes past the row and takes out what is done, until the round ends. */
    private java.util.List<Integer> emptied(int now) {
        var way = new java.util.ArrayList<Integer>();
        var here = new Cell(-6, 64, 4);
        int pack = 0;
        for (KilnLoads.Kiln next; (next = loads.along(LODGE, new java.util.HashSet<>(), Map.of("stone", pack), here, here, true, kiln -> true, now)) != null; ) {
            way.add(next.at.x());
            pack += next.ready(now);
            here = new Cell(next.at.x(), 64, 4);
            loads.closed(next, null, 0, 0, 0, STAND, now);
        }
        return way;
    }

    private java.util.List<Integer> swept(int from) {
        var seen = new java.util.HashSet<Cell>();
        var way = new java.util.ArrayList<Integer>();
        var here = new Cell(from, 64, 4);
        for (var next = loads.along(LODGE, seen, Map.of(), here, here, true, kiln -> true, 450); next != null; next = loads.along(LODGE, seen, Map.of(), here, here, true, kiln -> true, 450)) {
            way.add(next.at.x());
            seen.add(next.at);
            here = new Cell(next.at.x(), 64, 4);
        }
        return way;
    }

    /** Somebody at the furnaces has five seconds for one that is worth a walk, and for one that wants wood. */
    @Test void whatNobodyComesForIsAnybodysAgain() {
        var kiln = load(OVEN, LODGE, "stone", 16, 0);
        assertNotNull(loads.ripe(LODGE, "stone", OVEN, 3205));
        assertFalse(loads.lies(kiln, 3205));
        assertTrue(loads.lies(kiln, 3305));
        loads.closed(kiln, "stone", 0, 8, 0, STAND, 4000);
        assertFalse(loads.lies(kiln, 4100));
        assertTrue(loads.lies(kiln, 4101));
        loads.closed(kiln, "stone", 0, 8, 8, STAND, 4200);
        assertFalse(loads.lies(kiln, 4400), "it burns");
    }

    /** Six in a line, two blocks apart. Whoever came for the first goes on to the third and no further, wherever they stand by then. */
    @Test void aRoundStaysCloseToTheFurnaceItBeganAt() {
        var row = new java.util.ArrayList<Cell>();
        for (int i = 0; i < 6; i++) row.add(new Cell(-6, 64, 3 + 2 * i));
        for (var at : row) load(at, LODGE, "glass", 8, 0);
        var round = new KilnRound();
        round.been(row.get(0), true);
        for (int i = 1; i < 3; i++) {
            var next = loads.along(LODGE, round.seen(), Map.of(), row.get(i - 1), round.first(), 450);
            assertEquals(row.get(i), next.at);
            round.been(next.at, false);
        }
        assertNull(loads.along(LODGE, round.seen(), Map.of(), row.get(2), round.first(), 450));
        round.been(row.get(2), true);
        assertEquals(row.get(2), round.first(), "the next brick begins a new round");
        assertEquals(java.util.Set.of(row.get(2)), round.seen());
        round.seen().addAll(row);
        assertFalse(round.full(true), "those left alone cost no time");
        for (int i = 1; i < KilnRound.SHORT; i++) round.been(new Cell(i, 70, 0), false);
        assertTrue(round.full(true));
        assertFalse(round.full(false));
        for (int i = KilnRound.SHORT; i < KilnRound.MOST; i++) round.been(new Cell(i, 70, 0), false);
        assertTrue(round.full(false));
    }

    /** At a lodge of the 26th 128 of 332 looks into a furnace took nothing: the round went there for two stones, and the menu wanted eight. */
    @Test void aRoundLeavesTheOddStonesInTheFire() {
        int[] stones = {2, 1, 1, 3, 2};
        var row = new java.util.ArrayList<Cell>();
        for (int i = 0; i < stones.length; i++) {
            row.add(new Cell(-6, 64, 3 + i));
            load(row.get(i), LODGE, "stone", 8, 600 - 200 * stones[i]);
        }
        int now = 650, pack = 0;
        var seen = new java.util.HashSet<Cell>();
        var been = new java.util.ArrayList<Cell>();
        for (var next = loads.along(LODGE, seen, Map.of(), row.get(0), row.get(0), now); next != null;
                next = loads.along(LODGE, seen, Map.of("stone", pack), next.at, row.get(0), now)) {
            been.add(next.at);
            seen.add(next.at);
            pack += next.ready(now);
        }
        assertEquals(java.util.List.of(row.get(0), row.get(2), row.get(3), row.get(4)), been, "one of nine is odd, and the first furnace with one keeps it");
        assertEquals(8, pack);
    }

    @Test void oneThatIsThroughComesOutInAnyCase() {
        load(OVEN, LODGE, "stone", 3, 0);
        assertNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), OVEN, OVEN, 450), "two of three done, and it burns");
        assertEquals(OVEN, loads.along(LODGE, new java.util.HashSet<>(), Map.of(), OVEN, OVEN, 900).at, "the next load wants its place");
    }

    @Test void threeLooseStonesStayInTheFire() {
        load(OVEN, LODGE, "stone", 8, 0);
        int now = 3 * 200 + 50;
        assertNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of(), OVEN, OVEN, now));
        assertNotNull(loads.along(LODGE, new java.util.HashSet<>(), Map.of("stone", 1), OVEN, OVEN, now), "with the one in the pack they are a brick");
    }

    @Test void whatTheWallStandsStillForGoesThereFirst() {
        waits(Map.of("glass", 9));
        assertTrue(loads.owed(LODGE, Map.of("glass", 8)));
        assertFalse(loads.owed(LODGE, Map.of("glass", 7, "stone", 30)));
        assertFalse(loads.owed(COTTAGE, Map.of("glass", 8)));
    }

    @Test void stoneComesOutInWholeLoads() {
        load(OVEN, LODGE, "stone", 16, 0);
        assertNull(loads.ripe(LODGE, "stone", OVEN, 3000));
        assertEquals(16, loads.smelting(LODGE, "stone", 3000));
        assertNotNull(loads.ripe(LODGE, "stone", OVEN, 3205));
    }

    /** At tick 13,900 of an ordinary house 73 stones lay done in the furnaces, and the wall stood for want of 57. */
    @Test void stoneComesOutEarlyWhenTheWallWaitsForIt() {
        load(OVEN, LODGE, "stone", 16, 0);
        assertFalse(loads.early(LODGE, "stone", 8));
        waits(Map.of("stone", 20));
        assertTrue(loads.hurried(LODGE, "stone"));
        assertFalse(loads.hurried(LODGE, "glass"));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 800), "three are no brick");
        assertEquals(4, loads.ripe(LODGE, "stone", OVEN, 810).ready(810));
        assertEquals(12, loads.smelting(LODGE, "stone", 810), "somebody can fetch the four");
        assertEquals(8, loads.ripe(LODGE, "stone", OVEN, 1610).ready(1610));
        assertEquals(8, loads.smelting(LODGE, "stone", 1610), "the other eight still burn");
        assertNull(loads.ripe(COTTAGE, "stone", OVEN, 1610));
        waits(Map.of());
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1610), "the wall has other work again");
        // Glass goes in block by block and never waited for the rest.
        assertTrue(loads.early(LODGE, "glass", 8));
    }

    /** In the middle of eight lodges of the 26th 228 walks brought 374 panes. */
    @Test void panesComeByTheLoad() {
        var beside = new Cell(OVEN.x(), OVEN.y(), OVEN.z() + 1);
        load(OVEN, LODGE, "glass", 2, 0);
        load(beside, LODGE, "glass", 16, 0);
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 410), "both in this one are done, and nobody has said that they can wait");
        loads.panes(LODGE, 40, false);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 410), "four in the row are no load");
        assertEquals(18, loads.smelting(LODGE, "glass", 410), "nobody counts on them yet");
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 1210), "two here and six beside them");
        assertEquals(10, loads.smelting(LODGE, "glass", 1210));
        loads.panes(LODGE, 3, false);
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 410), "the house takes no more than three");
        loads.panes(LODGE, 40, false);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 410));
        loads.panes(LODGE, 40, true);
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 410), "each of the last ones counts");
    }

    @Test void theLastPanesInTheFireNeedNoLoad() {
        loads.panes(LODGE, 40, false);
        load(OVEN, LODGE, "glass", 3, 0);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 410));
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 610), "no more of them burn, and the wall waits");
    }

    @Test void nobodyGoesForPanesAloneWhileBricksBurn() {
        var far = new Cell(OVEN.x() + 20, OVEN.y(), OVEN.z());
        loads.panes(LODGE, 40, false);
        load(OVEN, LODGE, "glass", 8, 0);
        load(far, LODGE, "stone", 16, 0);
        waits(Map.of("stone", 20, "glass", 20));
        assertNull(loads.ripe(LODGE, "glass", OVEN, 1610));
        assertSame(loads.at(OVEN), loads.along(LODGE, new java.util.HashSet<>(), Map.of(), OVEN, OVEN, 1610), "whoever is there for a brick has them");
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 3205), "the stones are through");
        waits(Map.of("glass", 20));
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 1610), "the wall takes no bricks now");
        assertNull(loads.ripe(LODGE, "stone", far, 3000), "stones are asked for as before");
    }

    /** One has the stones and another one the wood. Nobody waits for the other one, and nobody fetches what lies there raw. */
    @Test void stonesWithoutWoodWaitForWhoeverHasSome() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 8, 0, STAND, 0);
        assertSame(kiln, loads.dark(LODGE, ANY, OVEN, 0));
        assertNull(loads.dark(COTTAGE, ANY, OVEN, 0));
        assertNull(loads.free(LODGE, OVEN, 0));
        assertEquals(8, loads.cold(LODGE));
        assertEquals(8, loads.smelting(LODGE, "stone", 5000), "nobody brings the same eight again");
        assertNull(loads.ripe(LODGE, null, OVEN, 5000));
        assertFalse(loads.soon(LODGE, first, 5000), "no fire, so it is not about to be empty");
        // Another one has four more. The next furnace is for what is left over.
        assertSame(kiln, loads.adds(LODGE, "stone", 16, 5000));
        assertNull(loads.adds(LODGE, "stone", 8, 5000));
        assertNull(loads.adds(LODGE, "glass", 16, 5000));
        loads.closed(kiln, "stone", 0, 12, 12, STAND, 5000);
        assertNull(loads.adds(LODGE, "stone", 8, 5000 + 3 * 200 + 5), "nine lie there");
        assertNull(loads.dark(LODGE, ANY, OVEN, 5000));
        assertEquals(0, loads.cold(LODGE));
        assertNotNull(loads.ripe(LODGE, "stone", OVEN, 5000 + 12 * 200 + 5));
    }

    /** The lodge of the 25th at 6,370: stones in fifteen furnaces, eight sand in each of the other five, and 29 more in the packs. */
    @Test void allTheFurnacesOfASiteAreThroughAtTheSameTime() {
        assertEquals(SmeltPlan.STACK, loads.share(LODGE, "glass", 100, 0), "nothing stands yet");
        for (int i = 0; i < 20; i++) loads.closed(loads.learn(new Cell(i, 64, 0), LODGE, STAND, false, 0), i < 15 ? "stone" : "glass", 0, i < 15 ? 7 : 8, STAND, 0);
        assertEquals(9, loads.share(LODGE, "glass", 29, 0), "174 in twenty");
        assertNull(loads.adds(LODGE, "glass", 9, 0), "nobody walks there for one");
        assertNotNull(loads.adds(LODGE, "glass", 12, 0));
        assertEquals(2, loads.share(LODGE, "glass", 29, 7 * 200 + 5), "fifteen are through, and one piece lies in each of the others");
        assertEquals(1, loads.share(LODGE, "glass", 15, 7 * 200 + 5));
        assertEquals(4, loads.share(LODGE, "stone", 2, 7 * 200 + 5), "bricks take four");
        assertEquals(16, loads.share(LODGE, "glass", 172, 0), "a long order");
        loads.learn(OVEN, COTTAGE, STAND, false, 0);
        assertEquals(40, loads.share(COTTAGE, "glass", 40, 0), "all of it into the only one");
    }

    /** The last bricks are in the wall, and four stones still lie there. No tree has to fall for them. */
    @Test void nobodyLightsWhatTheHouseNoLongerTakes() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 4, 0, STAND, 0);
        loads.learn(new Cell(OVEN.x() + 1, OVEN.y(), OVEN.z()), LODGE, STAND, false, 0);
        assertEquals(4, loads.due(LODGE), "an empty one beside it holds nothing");
        loads.counts(LODGE, Map.of(), Map.of());
        assertNull(loads.dark(LODGE, ANY, OVEN, 0));
        assertEquals(0, loads.due(LODGE));
        assertEquals(4, loads.cold(LODGE), "they are still there for whoever clears the furnace");
        assertEquals(0, loads.cold(LODGE, "glass"));
        loads.counts(LODGE, Map.of("stone", 4), Map.of());
        assertSame(kiln, loads.dark(LODGE, ANY, OVEN, 0));
        assertEquals(4, loads.due(LODGE));
    }

    /** The wall stands, eight stones lie unlit, and somebody comes with sand. The furnace is theirs. Stones that somebody still needs stay, and so does a fire. */
    @Test void stonesThatNobodyNeedsMakeRoomForTheSand() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 8, 0, STAND, 0);
        assertNull(loads.stale(LODGE, "glass", OVEN, 100), "nobody has counted yet");
        loads.counts(LODGE, Map.of("stone", 8, "glass", 4), Map.of());
        assertNull(loads.stale(LODGE, "glass", OVEN, 100), "the wall takes them");
        loads.counts(LODGE, Map.of("glass", 4), Map.of());
        assertNull(loads.free(LODGE, OVEN, 100));
        assertNull(loads.done(LODGE, OVEN, 100));
        assertSame(kiln, loads.stale(LODGE, "glass", OVEN, 100));
        assertNull(loads.stale(LODGE, "stone", OVEN, 100), "more of the same goes on top");
        assertNull(loads.stale(COTTAGE, "glass", OVEN, 100));
        loads.closed(kiln, "stone", 0, 8, 4, STAND, 200);
        assertNull(loads.stale(LODGE, "glass", OVEN, 300), "four of them burn");
        assertSame(kiln, loads.stale(LODGE, "glass", OVEN, 200 + 5 * SmeltPlan.COOK_TICKS));
    }

    /** Which furnace holds what is not known after a restart. The first look into it tells. */
    @Test void aFurnaceOfUnknownContentIsNotClearedOut() {
        loads.learn(OVEN, LODGE, STAND, true, 0);
        loads.counts(LODGE, Map.of("glass", 4), Map.of());
        assertNull(loads.stale(LODGE, "glass", OVEN, 100));
    }

    @Test void woodForFourOfTwelveBurnsFourAndTheRestWaits() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 12, 4, STAND, 0);
        kiln.burns("oak_planks", 700);
        assertNull(loads.dark(LODGE, ANY, OVEN, 700), "it burns, and the slot takes one kind of wood");
        assertSame(kiln, loads.dark(LODGE, java.util.Set.of("oak_planks")::contains, OVEN, 700));
        assertSame(kiln, loads.dark(LODGE, ANY, OVEN, 701), "the last board has left the slot, and any other kind goes in");
        assertSame(kiln, loads.adds(LODGE, "stone", 16, 700), "stones go on top of a fire as well");
        assertNull(loads.ripe(LODGE, "stone", OVEN, 700));
        assertSame(kiln, loads.dark(LODGE, ANY, OVEN, 805));
        assertEquals(4, loads.ripe(LODGE, "stone", OVEN, 805).ready(9000));
        assertEquals(8, loads.smelting(LODGE, "stone", 9000));
        assertEquals("stone done:4 burning:0 lost:0 unlit:8", loads.fire(LODGE, 9000));
    }

    /** Ten of nineteen furnaces stood for 600 ticks with 165 stones beside them, since what burned was enough for the open cells. */
    @Test void stonesGoIntoOneMoreFurnaceWhileTheWallHasOtherWork() {
        load(OVEN, LODGE, "stone", 16, 0);
        loads.hurry(LODGE, Map.of(), Map.of("stone", 80), java.util.Set.of("stone"));
        assertTrue(loads.hurried(LODGE, "stone"));
        assertFalse(loads.hurried(LODGE, "glass"));
        assertFalse(loads.waits(LODGE, "stone"));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1610), "nobody leaves the wall for half a load");
        assertFalse(loads.gives(LODGE, "glass", 40, 1610), "and sand may go in as well");
        loads.hurry(LODGE, Map.of("stone", 20), Map.of("stone", 80), java.util.Set.of("stone"));
        assertTrue(loads.waits(LODGE, "stone"));
        waits(Map.of());
        assertFalse(loads.hurried(LODGE, "stone"));
    }

    /** The numbers of bot20 at a house of the 26th: the nearest table lay away from the row. */
    @Test void theTableOnTheWayToTheRowIsTheShorterOne() {
        var row = new Cell(158, 63, 220);
        loads.learn(row, LODGE, STAND, false, 0);
        var pit = new Cell(183, 71, 208);
        var above = new Cell(181, 72, 192);
        var beside = new Cell(156, 63, 218);
        assertTrue(Math.hypot(above.x() - pit.x(), above.z() - pit.z()) < Math.hypot(beside.x() - pit.x(), beside.z() - pit.z()), "the nearest one was taken");
        assertTrue(loads.by(LODGE, pit, beside) < loads.by(LODGE, pit, above) - 15, loads.by(LODGE, pit, beside) + " and " + loads.by(LODGE, pit, above));
        assertEquals(5, loads.by(new Cell(900, 64, 900), new Cell(0, 64, 0), new Cell(3, 64, 4)), 1e-9, "without a furnace it is the way to the table");
    }

    /** Tables stood 11 to 27 blocks from the row at two lodges of the 26th, and everybody walked there with the stones for a furnace. */
    @Test void whoeverHasWoodForATableUsesOneAtHandOrAtTheRowOnly() {
        loads.learn(OVEN, LODGE, STAND, false, 0);
        var pit = new Cell(OVEN.x() + 30, OVEN.y(), OVEN.z());
        assertTrue(SiteKiln.handy(loads, LODGE, pit, new Cell(OVEN.x() + 4, OVEN.y(), OVEN.z() - 2)), "beside the furnaces, where the way leads anyway");
        assertTrue(SiteKiln.handy(loads, LODGE, pit, new Cell(pit.x() + 5, pit.y(), pit.z())), "a few steps from here");
        assertFalse(SiteKiln.handy(loads, LODGE, pit, new Cell(OVEN.x() + 15, OVEN.y(), OVEN.z())), "from neither");
        assertFalse(SiteKiln.handy(loads, new Cell(900, 64, 900), pit, new Cell(OVEN.x() + 4, OVEN.y(), OVEN.z())), "the furnaces of somebody else");
        assertTrue(SiteKiln.benches(Map.of("oak_log", 1)));
        assertTrue(SiteKiln.benches(Map.of("spruce_planks", 4)));
        assertFalse(SiteKiln.benches(Map.of("oak_planks", 3, "cobblestone", 40)), "they walk to the one that stands");
    }

    /** Four furnaces were set down for panes by somebody with 24 stones in the pack, who then went off with those. */
    @Test void whoeverHasStonesGoesOnWithThemWhileEnoughBurnForTheOpenCells() {
        loads.hurry(LODGE, Map.of("glass", 8), Map.of("stone", 80, "glass", 90), java.util.Set.of("stone"));
        assertEquals("stone", loads.first(LODGE, true));
        assertEquals("glass", loads.first(LODGE, false), "the furnace of somebody without stones is for the panes");
        loads.hurry(LODGE, Map.of("stone", 20, "glass", 8), Map.of("stone", 80, "glass", 90), java.util.Set.of());
        assertEquals("stone", loads.first(LODGE, false));
        loads.hurry(LODGE, Map.of("glass", 8), Map.of("glass", 90), java.util.Set.of());
        assertEquals("glass", loads.first(LODGE, true), "the house takes no more stones");
        loads.hurry(LODGE, Map.of(), Map.of("stone", 80), java.util.Set.of("stone"));
        assertEquals("stone", loads.first(LODGE, false));
        waits(Map.of());
        assertNull(loads.first(LODGE, true));
    }

    /** Five in turn were sent to set their furnace down, got no place for it, and were sent again two ticks later. */
    @Test void nobodyIsSentWithAFurnaceWhileAMateBringsTheLastOne() {
        assertFalse(loads.full(LODGE, 1, 1, 10));
        assertTrue(loads.install(LODGE, 1, 1, 10, true));
        assertTrue(loads.full(LODGE, 2, 1, 20));
        assertFalse(loads.full(LODGE, 1, 1, 20), "the own place does not count");
        assertFalse(loads.full(COTTAGE, 2, 1, 20), "another house");
        assertFalse(loads.full(LODGE, 2, 2, 20), "there is a second place");
        for (int now : new int[] {20, 1_209, 1_210, 1_300}) {
            boolean full = loads.full(LODGE, 2, 1, now);
            assertEquals(!full, loads.install(LODGE, 2, 1, now, true), "asking and going say the same at " + now);
        }
    }

    /** The house that the designer offers first takes 105 smooth sandstone, and nobody set a furnace down for them. */
    @Test void theWallWaitsForWhateverComesOutOfTheFire() {
        loads.hurry(LODGE, Map.of("glass", 8, "smooth_sandstone", 40, "terracotta", 8), Map.of("glass", 90, "smooth_sandstone", 105), java.util.Set.of("stone"));
        assertEquals(java.util.List.of("smooth_sandstone", "glass", "terracotta"), loads.waits(LODGE));
        assertEquals("smooth_sandstone", loads.first(LODGE, false), "most of the open cells take it");
        assertEquals("stone", loads.first(LODGE, true), "with stones in the pack the next furnace is for them");
        loads.hurry(LODGE, Map.of("smooth_sandstone", 40, "stone", 4), Map.of(), java.util.Set.of());
        assertEquals("stone", loads.first(LODGE, false), "bricks hold up the rest");
        waits(Map.of());
        assertTrue(loads.waits(LODGE).isEmpty());
    }

    /** The lodge of the 25th: four windows and 56 bricks could be set, and 52 of the first 160 pieces in the fire were panes. */
    @Test void whatBurnsGoesByTheCellsThatWaitForIt() {
        loads.hurry(LODGE, Map.of("stone", 56, "glass", 4), Map.of("stone", 200, "glass", 100), java.util.Set.of());
        assertTrue(loads.gives(LODGE, "glass", 5, 0));
        assertFalse(loads.gives(LODGE, "glass", 3, 0), "nobody has enough for a brick");
        assertFalse(loads.gives(LODGE, "stone", 5, 0));
        for (int i = 0; i < 6; i++) load(next(i), LODGE, "stone", 8, 0);
        assertTrue(loads.gives(LODGE, "glass", 40, 0), "48 bricks for 56 cells");
        load(next(6), LODGE, "stone", 8, 0);
        assertFalse(loads.gives(LODGE, "glass", 40, 0), "now the windows have their turn");
        load(next(7), LODGE, "glass", 8, 0);
        assertTrue(loads.gives(LODGE, "glass", 40, 0), "and then the rest of the bricks");
        loads.hurry(LODGE, Map.of("stone", 56, "glass", 4), Map.of("glass", 92), java.util.Set.of());
        assertFalse(loads.gives(LODGE, "glass", 40, 0), "all of them are in the fire, and forty stones are left over");
        waits(Map.of("glass", 4));
        assertFalse(loads.gives(LODGE, "glass", 40, 0), "the wall waits for panes alone");
    }

    /** Whoever has the stones may be on a pillar or without a way. The fire does not wait for them. */
    @Test void aFurnaceThatStandsEmptyTakesTheSand() {
        waits(Map.of("stone", 56, "glass", 4));
        loads.learn(OVEN, LODGE, STAND, false, 100);
        assertTrue(loads.gives(LODGE, "glass", 40, 299));
        assertFalse(loads.gives(LODGE, "glass", 40, 300));
    }

    /** Somebody who brings wood to a furnace that went out does not know what lies in it. That ended the server of a lodge at tick 8,519. */
    @Test void nobodyWaitsForAnUnknownPiece() {
        assertFalse(loads.waits(LODGE, null));
        assertFalse(loads.hurried(LODGE, null));
        waits(Map.of("stone", 20));
        assertFalse(loads.waits(LODGE, null));
        assertFalse(loads.hurried(LODGE, null));
    }

    /** Such a builder gives the last door away before the walk to the furnace. Whoever only goes to the stores of the house has no load at all. */
    @Test void whatTheWallDoesNotWaitForCanBeLeftForTheLastPiece() {
        var bricks = SupplyPlan.Load.visit("stone");
        assertTrue(loads.idles(LODGE, bricks), "nothing waits");
        waits(Map.of("glass", 4));
        assertTrue(loads.idles(LODGE, bricks));
        waits(Map.of("stone", 20));
        assertFalse(loads.idles(LODGE, bricks));
        assertFalse(loads.idles(LODGE, new SupplyPlan.Load(SupplyPlan.Work.GATHER, "cobblestone", 40)));
        assertFalse(loads.idles(LODGE, null));
    }

    private void waits(Map<String, Integer> open) { loads.hurry(LODGE, open, Map.of(), java.util.Set.of()); }

    private static Cell next(int i) { return new Cell(OVEN.x() + i, OVEN.y(), OVEN.z()); }

    /** Sixteen went one after the other to put a board under a single stone. */
    @Test void oneStoneOnTopOfAFireIsNoWalk() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 0, 9, 8, STAND, 0);
        assertNull(loads.dark(LODGE, ANY, OVEN, 700));
        assertSame(kiln, loads.dark(LODGE, ANY, OVEN, 1605), "now nothing burns in it, and one stone is worth a fire");
    }

    /** Three are through and two more have wood. Whoever looked in has seen that, and the next one stays away until they are done. */
    @Test void whatStillBurnsIsNotRipeAgainRightAfterTheVisit() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        loads.closed(kiln, "stone", 3, 5, 2, STAND, 100);
        assertNull(loads.ripe(LODGE, null, OVEN, 102));
        assertSame(kiln, loads.ripe(LODGE, null, OVEN, 505));
    }

    /** The lodge of the 25th: 24 stones in three furnaces of eight, and the wall stood for 64 bricks. */
    @Test void aRowOfFurnacesIsWorthTheWayTogether() {
        var second = new Cell(OVEN.x() + 2, OVEN.y(), OVEN.z());
        var far = new Cell(OVEN.x() + 24, OVEN.y(), OVEN.z());
        var first = load(OVEN, LODGE, "stone", 8, 0);
        var next = load(second, LODGE, "stone", 8, 200);
        load(far, LODGE, "stone", 8, 200);
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1010), "the wall has other work");
        waits(Map.of("stone", 20));
        assertSame(first, loads.ripe(LODGE, "stone", OVEN, 1010));
        assertSame(next, loads.ripe(LODGE, "stone", second, 1010));
        assertSame(loads.at(far), loads.ripe(LODGE, "stone", far, 1010), "four in a furnace on its own are a brick as well");
        // What is still to burn counts on, and what somebody can fetch does not.
        assertEquals(3 + 4 + 4, loads.smelting(LODGE, "stone", 1010));
        // Five are out of the first. The four next to it belong to the same round.
        loads.closed(first, "stone", 0, 3, STAND, 1020);
        assertSame(next, loads.ripe(LODGE, "stone", OVEN, 1030));
    }

    /** The first bricks go under the posts. Two and two in two furnaces are one, 400 ticks before four are done in either of them. */
    @Test void twoAndTwoAreABrick() {
        var second = new Cell(OVEN.x() + 2, OVEN.y(), OVEN.z());
        var far = new Cell(OVEN.x() + 24, OVEN.y(), OVEN.z());
        var first = load(OVEN, LODGE, "stone", 8, 0);
        var next = load(second, LODGE, "stone", 8, 0);
        load(far, LODGE, "stone", 8, 0);
        assertNull(loads.ripe(LODGE, "stone", OVEN, 410), "the wall has other work");
        waits(Map.of("stone", 20));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 390), "one and one");
        assertSame(first, loads.ripe(LODGE, "stone", OVEN, 410));
        assertNotSame(loads.at(far), loads.ripe(LODGE, "stone", far, 410), "two on their own are none");
        assertTrue(loads.early(first, "stone", 2, 0, 410));
        loads.closed(first, "stone", 0, 6, STAND, 415);
        assertNull(loads.ripe(LODGE, "stone", OVEN, 420), "nobody else goes for the other two");
        assertSame(next, loads.ripe(LODGE, "stone", OVEN, 2, 420), "but whoever has two takes them along");
        assertTrue(loads.early(next, "stone", 2, 2, 420));
        assertFalse(loads.early(next, "stone", 0, 3, 420), "nothing is done in it");
    }

    /** Whoever leaves now stands in front of it when the fourth one is done. */
    @Test void theWalkIsOverWhenThePiecesAreDone() {
        load(OVEN, LODGE, "stone", 8, 0);
        waits(Map.of("stone", 20));
        var twenty = new Cell(OVEN.x() + 20, OVEN.y(), OVEN.z());
        assertNull(loads.ripe(LODGE, "stone", twenty, 720));
        assertNotNull(loads.ripe(LODGE, "stone", twenty, 730));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 730), "from beside it there is nothing to walk");
        assertNull(loads.ripe(LODGE, "stone", new Cell(OVEN.x() + 400, OVEN.y(), OVEN.z()), 600), "nobody looks further ahead than one piece");
    }

    /** Six were done, the wall waited for one brick, and everybody stood until the last two were through. */
    @Test void theLastFurnaceIsWorthTheWayForOneBrick() {
        var last = load(OVEN, LODGE, "stone", 8, 0);
        waits(Map.of("stone", 20));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 800));
        assertSame(last, loads.ripe(LODGE, "stone", OVEN, 810));
        load(new Cell(OVEN.x() + 24, OVEN.y(), OVEN.z()), LODGE, "stone", 8, 800);
        assertSame(last, loads.ripe(LODGE, "stone", OVEN, 810), "more is on the fire, and the wall waits all the same");
    }

    /** Four people went to a furnace that others had been set down round, for eighteen stones. */
    @Test void nothingIsSetDownWherePeopleStandAtAFurnace() {
        loads.learn(OVEN, LODGE, STAND, false, 0);
        assertTrue(loads.shuts(STAND));
        assertTrue(loads.shuts(new Cell(STAND.x(), STAND.y() + 1, STAND.z())), "at the height of the head");
        assertFalse(loads.shuts(new Cell(STAND.x(), STAND.y() + 2, STAND.z())));
        assertFalse(loads.shuts(new Cell(STAND.x(), STAND.y() - 1, STAND.z())));
        assertFalse(loads.shuts(new Cell(STAND.x() + 1, STAND.y(), STAND.z())));
    }

    /** Somebody with 36 stones took two bricks out of one furnace and one each out of two others, and had the first stones in one 570 ticks after coming home. */
    @Test void aLoadGoesInBeforeTheBricksOfOthersComeOut() {
        loads.hurry(LODGE, Map.of("stone", 100), Map.of(), java.util.Set.of());
        load(OVEN, LODGE, "stone", 8, 0);
        var ripe = loads.ripe(LODGE, "stone", OVEN, 0, 900);
        assertNotNull(ripe);
        var far = new Cell(OVEN.x() + 12, 64, OVEN.z());
        assertTrue(loads.fillsFirst(LODGE, "stone", ripe, far, 36, true, 16, 900), "the stones pay for one more furnace");
        assertTrue(loads.fillsFirst(LODGE, "stone", ripe, far, 36, false, 16, 900), "four more fit on top");
        assertFalse(loads.fillsFirst(LODGE, "stone", ripe, far, 7, true, 16, 900), "a few stones wait");
        assertFalse(loads.fillsFirst(LODGE, "stone", ripe, STAND, 36, true, 16, 900), "within reach it comes out at once");
        assertFalse(loads.fillsFirst(LODGE, "stone", ripe, far, 36, false, 4, 900), "no furnace takes any, so what is done makes room");
        assertFalse(loads.fillsFirst(COTTAGE, "stone", ripe, far, 36, true, 16, 900), "nobody waits for it there");
    }

    @Test void theGroundForTheRowIsChosenOnce() {
        assertNull(loads.ground(LODGE, STAND, 100, () -> null));
        assertNull(loads.ground(LODGE, STAND, 100 + KilnLoads.LOOK - 1, () -> STAND), "nobody looks again so soon");
        assertEquals(STAND, loads.ground(LODGE, STAND, 100 + KilnLoads.LOOK, () -> STAND));
        assertEquals(STAND, loads.ground(LODGE, STAND, 5_000, () -> OVEN));
        assertEquals(OVEN, loads.ground(COTTAGE, STAND, 5_000, () -> OVEN));
    }

    /** Six of eight came home over a slope behind the house, saw no ground from there, and carried 48 stones to the trees. */
    @Test void fromAnotherSideOfTheHouseSomebodyLooksAgainSooner() {
        var behind = new Cell(STAND.x(), STAND.y() + 5, STAND.z() - KilnLoads.OFF - 10);
        assertNull(loads.ground(LODGE, behind, 100, () -> null));
        assertNull(loads.ground(LODGE, STAND, 100 + KilnLoads.ELSEWHERE - 1, () -> STAND));
        assertNull(loads.ground(LODGE, behind, 100 + KilnLoads.ELSEWHERE, () -> STAND), "nothing new to see from the same spot");
        assertEquals(STAND, loads.ground(LODGE, STAND, 100 + KilnLoads.ELSEWHERE, () -> STAND));
    }

    @Test void aColdFurnaceIsSeen() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 5084);
        assertEquals(1, loads.empty(LODGE, 5084));
        assertEquals(0, loads.cold(LODGE, 5283));
        assertEquals(1, loads.cold(LODGE, 5284));
        assertEquals(0, loads.cold(COTTAGE, 5284));
        assertTrue(loads.visit(kiln, first));
        assertEquals(0, loads.cold(LODGE, 5284), "somebody is on the way with stones");
        assertEquals(0, loads.empty(LODGE, 5284));
        loads.leave(kiln, first);
        loads.closed(kiln, "stone", 0, 12, STAND, 5300);
        assertEquals(0, loads.cold(LODGE, 6000));
    }

    @Test void aFurnaceThatIsDoneMakesRoomForAnything() {
        var stones = load(OVEN, LODGE, "stone", 8, 0);
        load(new Cell(-6, 64, 5), LODGE, "glass", 16, 0);
        assertNull(loads.done(LODGE, OVEN, 1600));
        assertSame(stones, loads.done(LODGE, OVEN, 1610));
        assertNull(loads.done(COTTAGE, OVEN, 1610));
        assertTrue(loads.visit(stones, first));
        assertNull(loads.done(LODGE, OVEN, 1610), "eight panes are ready in the other one, and eight more still burn there");
        assertNotNull(loads.done(LODGE, OVEN, 3210));
    }

    @Test void aHandfulWaitsForAFurnaceThatIsAboutDone() {
        assertFalse(loads.soon(LODGE, first, 0));
        load(OVEN, LODGE, "stone", 16, 0);
        assertFalse(loads.soon(LODGE, first, 1600));
        assertTrue(loads.soon(LODGE, first, 1610));
        assertFalse(loads.soon(COTTAGE, first, 1610));
        // Somebody else's furnace is on the way there. One's own is what the question is about.
        assertTrue(loads.install(COTTAGE, second, 8, 1610));
        assertTrue(loads.soon(COTTAGE, first, 1610));
        assertFalse(loads.soon(COTTAGE, second, 1610));
        assertFalse(loads.soon(COTTAGE, first, 1610 + 1200));
    }

    @Test void theCrewTakesAFurnaceThatOnlyBurnsOffItsCoal() {
        var kiln = load(OVEN, LODGE, "glass", 4, 0);
        assertTrue(loads.smelts(OVEN, true));
        assertFalse(loads.smelts(OVEN, false));
        // Four pieces are done after 800 ticks, and the coal under them burns for 800 more.
        loads.closed(kiln, "glass", 0, 0, STAND, 810);
        assertFalse(loads.smelts(OVEN, true));
        // The next load goes in, and half of it comes out.
        loads.closed(kiln, "glass", 0, 8, STAND, 900);
        assertTrue(loads.smelts(OVEN, true));
        loads.closed(kiln, "glass", 0, 4, STAND, 1710);
        assertTrue(loads.smelts(OVEN, true));
    }

    @Test void theWayToAFurnaceLeadsToWhereSomebodyLastStood() {
        var recorded = new Cell(-6, 64, 4);
        assertEquals(recorded, loads.stance(OVEN, recorded));
        var kiln = load(OVEN, LODGE, "glass", 8, 0);
        assertEquals(STAND, loads.stance(OVEN, recorded));
        var behind = new Cell(-7, 64, 3);
        loads.closed(kiln, "glass", 0, 0, behind, 1700);
        assertEquals(behind, loads.stance(OVEN, recorded));
    }

    @Test void aFireNobodyKnowsAnythingAboutIsLeftAlone() {
        assertTrue(loads.smelts(OVEN, true));
        // Seen after a restart, with or without a load of the crew, and one that has just been set down.
        loads.learn(OVEN, LODGE, STAND, true, 0);
        assertTrue(loads.smelts(OVEN, true));
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        assertTrue(loads.smelts(OVEN, true));
        // The crew emptied it, and then somebody found another player's things in it.
        loads.closed(kiln, "glass", 0, 0, STAND, 100);
        assertFalse(loads.smelts(OVEN, true));
        loads.taken(kiln, 200);
        assertTrue(loads.smelts(OVEN, true));
    }

    @Test void nobodyWaitsForAFurnaceOutOfReachOrInUse() {
        var kiln = load(OVEN, LODGE, "stone", 4, 0);
        loads.missed(kiln, 100);
        assertFalse(loads.soon(LODGE, first, 200));
        assertTrue(loads.soon(LODGE, first, 300));
        loads.taken(kiln, 300);
        assertFalse(loads.soon(LODGE, first, 400));
        assertTrue(loads.visit(kiln, second));
        assertTrue(loads.soon(LODGE, first, 400));
    }

    @Test void twoWorkersNeverGoToTheSameFurnace() {
        var kiln = load(OVEN, LODGE, "glass", 8, 0);
        var ripe = loads.ripe(LODGE, "glass", OVEN, 1700);
        assertSame(kiln, ripe);
        assertTrue(loads.visit(kiln, first));
        assertFalse(loads.visit(kiln, second));
        assertNull(loads.ripe(LODGE, "glass", OVEN, 1700));
        // They are the visitor's now and count as what that worker is fetching.
        assertEquals(0, loads.smelting(LODGE, "glass", 1000));
        assertFalse(loads.leave(kiln, second));
        assertNull(loads.ripe(LODGE, "glass", OVEN, 1700));
        assertTrue(loads.leave(kiln, first));
        assertEquals(8, loads.smelting(LODGE, "glass", 1000));
        assertSame(kiln, loads.ripe(LODGE, "glass", OVEN, 1700));
        loads.closed(kiln, "glass", 0, 0, STAND, 1700);
        assertSame(kiln, loads.free(LODGE, OVEN, 1700));
        assertNull(loads.free(COTTAGE, OVEN, 1700));
    }

    @Test void aFurnaceNobodyCanReachIsGivenUpAndItsPiecesAreOpenAgain() {
        var kiln = load(OVEN, LODGE, "glass", 8, 0);
        loads.missed(kiln, 1700);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 1800));
        // Not on offer for a moment, but still there. Nobody smelts them again in the meantime.
        assertEquals(8, loads.smelting(LODGE, "glass", 1800));
        assertNotNull(loads.ripe(LODGE, "glass", OVEN, 1900));
        assertEquals(0, loads.smelting(LODGE, "glass", 1900));
        // The second one in vain is the last for a while.
        loads.missed(kiln, 2100);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 2300));
        assertEquals(0, loads.smelting(LODGE, "glass", 2300));
        assertEquals(0, loads.holding(LODGE, "glass"));
        assertEquals(0, loads.count(LODGE, 2300), "Another furnace may take its place");
        assertFalse(loads.keeps(OVEN, 2300, site -> false), "Nobody waits for it at the end of the house");
        // The panes in it are still the crew's. Somebody looks again after a minute, then after two.
        assertSame(kiln, loads.ripe(LODGE, "glass", OVEN, 2100 + 1200));
        loads.missed(kiln, 3300);
        assertNull(loads.ripe(LODGE, "glass", OVEN, 3300 + 2399));
        assertSame(kiln, loads.ripe(LODGE, "glass", OVEN, 3300 + 2400));
        loads.closed(kiln, null, 0, 0, STAND, 5800);
        assertSame(kiln, loads.free(LODGE, OVEN, 5800));
        assertEquals(1, loads.count(LODGE, 5800));
    }

    @Test void theLogTellsWhatIsInTheFire() {
        load(OVEN, LODGE, "glass", 8, 0);
        assertEquals("", loads.fire(COTTAGE, 1000));
        assertEquals("glass done:4 burning:4 lost:0", loads.fire(LODGE, 1000));
        for (int i = 0; i < 2; i++) loads.missed(loads.at(OVEN), 1900 + 200 * i);
        assertEquals("glass done:0 burning:0 lost:8", loads.fire(LODGE, 2300));
    }

    @Test void anEmptyFurnaceNobodyCanReachIsForgotten() {
        var kiln = loads.learn(OVEN, LODGE, STAND, false, 0);
        for (int i = 0; i < 3; i++) loads.missed(kiln, 100 + 200 * i);
        assertFalse(loads.known(OVEN));
        assertFalse(loads.visit(kiln, first));
    }

    @Test void anotherPlayersThingsKeepTheFurnaceForAWhile() {
        var kiln = load(OVEN, LODGE, "glass", 8, 0);
        loads.taken(kiln, 100);
        assertEquals(0, loads.smelting(LODGE, "glass", 100));
        assertNull(loads.free(LODGE, OVEN, 1200));
        assertNotNull(loads.free(LODGE, OVEN, 1300));
    }

    @Test void afterARestartSomebodyLooksInsideFirst() {
        var kiln = loads.learn(OVEN, LODGE, STAND, true, 0);
        assertTrue(loads.loaded(OVEN));
        assertNull(loads.free(LODGE, OVEN, 0));
        assertSame(kiln, loads.ripe(LODGE, "stone", OVEN, 0));
        assertSame(kiln, loads.ripe(LODGE, "glass", OVEN, 0));
        loads.closed(kiln, "stone", 3, 5, STAND, 10);
        assertEquals(8, loads.smelting(LODGE, "stone", 10));
        assertNull(loads.ripe(LODGE, "glass", OVEN, 1100));
        assertEquals(8, loads.ripe(LODGE, "stone", OVEN, 1100).ready(1100));
    }

    @Test void theOtherSiteTakesOnlyWhatLongLiesThere() {
        load(OVEN, LODGE, "glass", 8, 0);
        assertNull(loads.ripe(COTTAGE, "glass", OVEN, 1700));
        assertNotNull(loads.ripe(COTTAGE, "glass", OVEN, 1600 + 2401));
    }

    @Test void theListStaysShortAndDropsEmptyFurnacesFirst() {
        var full = load(OVEN, LODGE, "glass", 8, 0);
        for (int i = 0; i < 2 * KilnLoads.LIMIT; i++) loads.learn(new Cell(i, 70, 0), LODGE, OVEN, false, 1 + i);
        assertEquals(KilnLoads.LIMIT, loads.count(LODGE, 200));
        assertTrue(loads.known(full.at));
        assertTrue(loads.keeps(OVEN, 100_000, site -> false));
        // An empty one stays for the site that uses it, and goes with the site.
        var spare = new Cell(2 * KilnLoads.LIMIT - 1, 70, 0);
        assertTrue(loads.keeps(spare, 200, LODGE::equals));
        assertFalse(loads.keeps(spare, 200, site -> false));
        assertEquals(1, loads.count(LODGE, 100_000));
    }

    @Test void anEmptyFurnaceIsFreeToPackOnceItsSiteHasEnded() {
        var kiln = load(OVEN, LODGE, "glass", 8, 0);
        assertTrue(loads.keeps(OVEN, 100, site -> false), "a load stays until somebody fetched it");
        loads.closed(kiln, null, 0, 0, OVEN, 200);
        assertTrue(loads.keeps(OVEN, 201, site -> true));
        assertFalse(loads.keeps(OVEN, 201, site -> false));
        assertTrue(loads.visit(kiln, this));
        assertTrue(loads.keeps(OVEN, 201, site -> false), "somebody is on the way");
    }

    @Test void aWholeCrewThatAsksAtOnceBringsNoMoreThanTheSiteMayHave() {
        load(OVEN, LODGE, "glass", 8, 0);
        int brought = 0;
        for (int i = 0; i < 25; i++) if (loads.install(LODGE, i, 6, 10)) brought++;
        assertEquals(5, brought);
        // Still on the way: the same worker may ask again and a newcomer may not. The other site has its own.
        assertTrue(loads.install(LODGE, 0, 6, 500));
        assertFalse(loads.install(LODGE, 24, 6, 500));
        assertTrue(loads.install(COTTAGE, 24, 6, 500));
        // One of them set it down.
        loads.learn(new Cell(1, 64, 1), LODGE, STAND, false, 600);
        loads.installed(0);
        assertFalse(loads.install(LODGE, 23, 6, 600));
        // Another furnace of the site has turned up, so this worker's own permit is worth nothing any more.
        loads.learn(new Cell(2, 64, 1), LODGE, STAND, false, 600);
        assertFalse(loads.install(LODGE, 1, 6, 600));
        loads.forget(loads.free(LODGE, new Cell(2, 64, 1), 600));
        // The others never came back with one.
        assertTrue(loads.install(LODGE, 23, 6, 1300));
    }

    @Test void aFurnaceInThePackDoesNotWaitForThoseThatAreStillToBeMade() {
        // Six may stand. Everybody has asked and nobody has the stones yet.
        for (int i = 0; i < 6; i++) assertTrue(loads.install(LODGE, i, 6, 0));
        assertFalse(loads.install(LODGE, 6, 6, 10));
        assertTrue(loads.install(LODGE, 7, 6, 10, true));
        // No more of them than the site may have either.
        for (int i = 8; i < 13; i++) assertTrue(loads.install(LODGE, i, 6, 10, true));
        assertFalse(loads.install(LODGE, 13, 6, 10, true));
        // The ones that stand leave no room for the others when they ask again.
        for (int i = 7; i < 13; i++) loads.placed(i, new Cell(i, 64, 1), STAND, 50);
        assertEquals(6, loads.count(LODGE, 50));
        assertFalse(loads.install(LODGE, 0, 6, 60));
        assertFalse(loads.install(LODGE, 0, 6, 60, true));
    }

    @Test void aFurnaceIsCountedFromTheMomentItStands() {
        assertTrue(loads.install(LODGE, first, 1, 0));
        loads.placed(first, OVEN, STAND, 50);
        assertNotNull(loads.free(LODGE, OVEN, 50));
        assertFalse(loads.install(LODGE, second, 1, 5000 - 2700));
        // One set down for something else belongs to no site.
        loads.placed(second, new Cell(3, 64, 3), STAND, 60);
        assertFalse(loads.known(new Cell(3, 64, 3)));
    }

    @Test void theSiteKnowsHowLongNobodyHasTouchedItsFurnaces() {
        assertEquals(0, loads.idle(LODGE, 100));
        assertEquals(400, loads.idle(LODGE, 500));
        load(OVEN, LODGE, "glass", 8, 600);
        assertEquals(50, loads.idle(LODGE, 650));
        assertEquals(0, loads.idle(COTTAGE, 650));
    }

    @Test void aFurnaceBelongsToTheSiteThatUsedItLast() {
        // Only the book knows it, as after a restart.
        assertTrue(loads.belongs(OVEN, LODGE, LODGE));
        assertFalse(loads.belongs(OVEN, LODGE, COTTAGE));
        // The crew next door has taken it over. The lodge neither packs it nor waits for it.
        load(OVEN, COTTAGE, "glass", 8, 0);
        assertFalse(loads.belongs(OVEN, LODGE, LODGE));
        assertTrue(loads.belongs(OVEN, LODGE, COTTAGE));
    }

    @Test void nobodyWalksToAFurnaceThatIsNotDone() {
        assertFalse(loads.cooking(OVEN, 0));
        load(OVEN, LODGE, "stone", 4, 0);
        assertTrue(loads.cooking(OVEN, 100));
        assertFalse(loads.cooking(OVEN, 4 * SmeltPlan.COOK_TICKS + 5));
        // Nobody knows what is in one from before a restart. Somebody has to go and look.
        loads.learn(OVEN, LODGE, STAND, true, 0);
        assertFalse(loads.cooking(OVEN, 0));
    }

    /** The last furnace of a lodge of the 25th: two stones done and four raw ones for which nobody had wood. */
    @Test void stonesWithoutWoodKeepNobodyFromTheFurnace() {
        var kiln = load(OVEN, LODGE, "stone", 4, 0);
        loads.closed(kiln, "stone", 2, 4, 0, STAND, 0);
        assertFalse(loads.cooking(OVEN, 1));
        loads.closed(kiln, "stone", 2, 4, 3, STAND, 0);
        assertTrue(loads.cooking(OVEN, 1));
        assertFalse(loads.cooking(OVEN, 3 * SmeltPlan.COOK_TICKS + 5));
    }

    /** At a lodge of the 25th somebody was refused five times on a slope, with a row on level ground thirty blocks away. */
    @Test void oneMoreFurnaceGoesToWhereMostOfThemStand() {
        var slope = new Cell(142, 64, 201);
        assertNull(loads.row(LODGE, slope));
        // One on the slope itself says nothing about its ground, and those of the neighbours are theirs.
        load(new Cell(141, 66, 199), LODGE, "stone", 8, 0);
        load(new Cell(150, 64, 201), COTTAGE, "stone", 8, 0);
        assertNull(loads.row(LODGE, slope));
        var alone = load(new Cell(140, 64, 210), LODGE, "stone", 8, 0);
        assertSame(alone, loads.row(LODGE, slope));
        load(new Cell(172, 65, 221), LODGE, "stone", 8, 0);
        load(new Cell(170, 64, 220), LODGE, "stone", 8, 0);
        var near = load(new Cell(168, 64, 221), LODGE, "stone", 8, 0);
        assertSame(near, loads.row(LODGE, slope));
        assertFalse(loads.better(LODGE, slope, near, 0), "all of them burn");
        loads.closed(alone, null, 0, 0, STAND, 0);
        assertTrue(loads.better(LODGE, slope, near, 0), "one on the way has room now");
        assertFalse(loads.better(LODGE, new Cell(167, 64, 219), near, 0), "nobody turns back for it");
        assertTrue(loads.better(LODGE, slope, new KilnLoads().learn(near.at, LODGE, STAND, false, 0), 0), "it is gone");
    }

    @Test
    void aFurnaceIsBesideTheOthersWithinSoManyBlocks() {
        var loads = new KilnLoads();
        var site = new Cell(0, 64, 0);
        assertFalse(loads.beside(site, site, 16));
        assertTrue(loads.install(site, "Hades", 4, 0));
        loads.placed("Hades", new Cell(5, 64, 0), new Cell(5, 64, 1), 10);
        assertTrue(loads.beside(site, new Cell(21, 64, 0), 16));
        assertFalse(loads.beside(site, new Cell(22, 64, 0), 16));
        assertFalse(loads.beside(new Cell(90, 64, 0), new Cell(5, 64, 0), 16));
    }
}
