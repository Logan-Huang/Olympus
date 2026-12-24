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
        assertFalse(loads.known(OVEN));
        assertFalse(loads.visit(kiln, first));
        assertEquals(0, loads.smelting(LODGE, "glass", 1900));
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
}
