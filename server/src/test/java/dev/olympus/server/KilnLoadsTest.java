package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class KilnLoadsTest {
    private static final Cell LODGE = new Cell(0, 64, 0), COTTAGE = new Cell(23, 64, 17), OVEN = new Cell(-6, 64, 3), STAND = new Cell(-5, 64, 3);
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
        loads.hurry(LODGE, java.util.Set.of("stone"));
        assertTrue(loads.hurried(LODGE, "stone"));
        assertFalse(loads.hurried(LODGE, "glass"));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1500), "seven are not worth the way");
        assertEquals(8, loads.ripe(LODGE, "stone", OVEN, 1610).ready(1610));
        assertEquals(8, loads.smelting(LODGE, "stone", 1610), "the other eight still burn");
        assertNull(loads.ripe(COTTAGE, "stone", OVEN, 1610));
        loads.hurry(LODGE, java.util.Set.of());
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1610), "the wall has other work again");
        // Glass goes in block by block and never waited for the rest.
        assertTrue(loads.early(LODGE, "glass", 8));
    }

    /** The lodge of the 25th: 24 stones in three furnaces of eight, and the wall stood for 64 bricks. */
    @Test void aRowOfFurnacesIsWorthTheWayTogether() {
        var second = new Cell(OVEN.x() + 2, OVEN.y(), OVEN.z());
        var far = new Cell(OVEN.x() + 24, OVEN.y(), OVEN.z());
        var first = load(OVEN, LODGE, "stone", 8, 0);
        var next = load(second, LODGE, "stone", 8, 200);
        load(far, LODGE, "stone", 8, 200);
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1010), "the wall has other work");
        loads.hurry(LODGE, java.util.Set.of("stone"));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 1000), "four here and three there");
        assertSame(first, loads.ripe(LODGE, "stone", OVEN, 1010));
        assertSame(next, loads.ripe(LODGE, "stone", second, 1010));
        assertNotSame(loads.at(far), loads.ripe(LODGE, "stone", far, 1010), "four in a furnace on its own are not worth the way");
        // What is still to burn counts on, and what somebody can fetch does not.
        assertEquals(3 + 4 + 8, loads.smelting(LODGE, "stone", 1010));
        // Five are out of the first. The four next to it belong to the same round.
        loads.closed(first, "stone", 0, 3, STAND, 1020);
        assertSame(next, loads.ripe(LODGE, "stone", OVEN, 1030));
        assertTrue(loads.early(next, "stone", 4, 1420));
        assertFalse(loads.early(next, "stone", 4, 1421), "that round is over");
    }

    @Test void whoFillsAFurnaceTakesNothingOutOfTheNextOne() {
        var second = new Cell(OVEN.x() + 1, OVEN.y(), OVEN.z());
        load(OVEN, LODGE, "stone", 8, 0);
        load(second, LODGE, "stone", 8, 800);
        loads.hurry(LODGE, java.util.Set.of("stone"));
        assertNull(loads.ripe(LODGE, "stone", OVEN, 900), "the other one has only just been lit");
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
        loads.missed(kiln, 1900);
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
        for (int i = 0; i < 3; i++) loads.missed(loads.at(OVEN), 1700 + 200 * i);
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
}
