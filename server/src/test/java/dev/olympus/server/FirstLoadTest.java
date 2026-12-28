package dev.olympus.server;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FirstLoadTest {
    /** Six walk to the site, and all others bring what it lacks, until somebody is out for all of it. */
    @Test void ofASmallCrewSixGoStraight() {
        assertEquals(0, FirstLoad.logs(6, 440, 5, 0, 0, 0));
        assertEquals(12, FirstLoad.logs(7, 440, 6, 0, 0, 0));
        assertEquals(9, FirstLoad.logs(7, 9, 6, 0, 0, 0));
        assertEquals(6, FirstLoad.logs(7, 2, 6, 0, 0, 0), "Nobody fells half a tree");
        assertEquals(0, FirstLoad.logs(7, 0, 6, 0, 0, 0), "Nothing is lacking that nobody brings");
    }

    /** They set out one after the other, and the house counts what the ones before go for. How many went for logs, and how many logs they went for. */
    private static int[] wave(int crew, int due, int ground) {
        int straight = 0, out = 0, logs = 0;
        for (int i = 1; i <= crew; i++) {
            int load = FirstLoad.logs(i, due - logs, straight, out, ground, 0);
            if (load == 0) straight++; else out++;
            logs += load;
        }
        return new int[] {out, logs};
    }

    @Test void tenOfTwentyFiveFellAndSixGoOnToTheRock() {
        assertEquals(10, FirstLoad.fellers(25, 444, 0));
        assertArrayEquals(new int[] {16, 16 * 24 - 12}, wave(25, 444, FirstLoad.UNSEEN), "the first of them was one of seven");
        assertArrayEquals(new int[] {16, 16 * 24 - 12}, wave(25, 444, 5_000));
        assertEquals(6, wave(12, 444, FirstLoad.UNSEEN)[0]);
    }

    @Test void aHouseOfStoneSendsFewToTheTrees() {
        assertEquals(3, FirstLoad.fellers(25, 60, 0));
        assertEquals(3, FirstLoad.fellers(25, 12, 2));
        assertEquals(0, FirstLoad.fellers(25, 0, 0));
        assertArrayEquals(new int[] {3, 60}, wave(25, 60, FirstLoad.UNSEEN));
        assertEquals(0, wave(25, 0, FirstLoad.UNSEEN)[0]);
    }

    /** With the wave on its way whoever the ground has no work for brings one tree or two. */
    @Test void onLevelGroundMoreOfThemBringWood() {
        assertEquals(0, FirstLoad.logs(25, 60, 8, 16, FirstLoad.UNSEEN, 0));
        assertEquals(12, FirstLoad.logs(25, 60, 8, 16, 200, 0));
        assertEquals(0, FirstLoad.logs(25, 60, 8, 16, 950, 0));
    }

    @Test void whoeverHasWoodForAPickaxeIsWaitedFor() {
        assertEquals(24, FirstLoad.logs(25, 440, 6, 0, 0, 3));
        assertEquals(0, FirstLoad.logs(25, 440, 6, 0, 0, FirstLoad.ENOUGH));
    }

    @Test void theShareAtTheTreesIsKeptWhileTheGroundIsDug() {
        assertTrue(FirstLoad.woods(25, 300, 24, 9, false));
        assertFalse(FirstLoad.woods(25, 300, 24, 10, false));
        // Seven were out for other logs than these. At a lodge of the 25th nobody went for that until 3,200.
        assertTrue(FirstLoad.woods(25, 151, 24, 7, false));
        assertFalse(FirstLoad.woods(25, 0, 24, 0, false));
        assertTrue(FirstLoad.empty(Map.of("wooden_shovel", 1, "oak_planks", 3, "dirt", 40), item -> false));
        assertFalse(FirstLoad.empty(Map.of("oak_log", 2), item -> false), "the wall can use those");
        assertFalse(FirstLoad.empty(Map.of("cobblestone", 1), item -> false));
    }

    /** At a lodge of the 26th 22 of the last stairs went along to the trees for 1,929 ticks. */
    @Test void nobodyTakesPiecesOfTheHouseToTheTrees() {
        assertFalse(FirstLoad.empty(Map.of("oak_stairs", 22), "oak_stairs"::equals));
        assertTrue(FirstLoad.empty(Map.of("oak_stairs", 22), item -> false), "the house has all of its stairs");
        assertTrue(FirstLoad.empty(Map.of("glass", 2, "oak_stairs", 2), item -> true));
        // A board counts once, as wood and as a piece.
        assertTrue(FirstLoad.empty(Map.of("oak_planks", 4), item -> true));
    }

    @Test void fourMoreFollowForWholeLoads() {
        assertTrue(FirstLoad.woods(25, 90, 24, 10, true));
        assertTrue(FirstLoad.woods(25, 90, 24, 13, true));
        assertFalse(FirstLoad.woods(25, 90, 24, 14, true));
        assertFalse(FirstLoad.woods(25, 18, 18, 12, true), "no whole load is left");
        assertFalse(FirstLoad.woods(25, 90, 24, 10, false));
    }

    @Test void theSecondWaveWaitsForTheGround() {
        assertFalse(FirstLoad.second(397, 706, 3_000), "a lodge that waited for its ground");
        assertTrue(FirstLoad.second(149, 706, FirstLoad.SECOND));
        assertFalse(FirstLoad.second(149, 706, FirstLoad.SECOND - 1));
        assertTrue(FirstLoad.second(390, 2_400, 3_000), "a sixth of a large plot");
        assertTrue(FirstLoad.second(0, 0, 3_000));
    }

    @Test void ofASmallCrewAThirdGoes() {
        assertTrue(FirstLoad.woods(7, 300, 16, 1, false));
        assertFalse(FirstLoad.woods(7, 300, 16, 2, false));
        assertFalse(FirstLoad.woods(7, 20, 24, 1, false), "one of them brings all of it");
        assertTrue(FirstLoad.woods(4, 300, 16, 0, false));
        assertFalse(FirstLoad.woods(3, 300, 16, 0, false));
    }

    /** The pickaxe leaves a few logs. A whole load of wood, or stones for the fire, go home first. */
    @Test void whoeverHasNothingForTheSiteGoesToTheRockFirst() {
        assertTrue(FirstLoad.rock(Map.of("wooden_pickaxe", 1)));
        assertTrue(FirstLoad.rock(Map.of("wooden_pickaxe", 1, "oak_log", 2, "oak_planks", 3, "dirt", 40)));
        assertTrue(FirstLoad.rock(Map.of("wooden_pickaxe", 1, "oak_log", 4)));
        assertFalse(FirstLoad.rock(Map.of("wooden_pickaxe", 1, "oak_log", 4, "oak_planks", 1)));
        assertFalse(FirstLoad.rock(Map.of("wooden_pickaxe", 1, "cobblestone", 1)));
        assertFalse(FirstLoad.rock(Map.of("wooden_pickaxe", 1, "furnace", 1)));
    }

    /** A tree counts from where one stands and along the way. One in a protected spawn does not, and neither does one far off. */
    @Test void onlyTreesBesideTheWayAreWorthTheStop() {
        var map = new ForageMap();
        assertFalse(FirstLoad.beside(map, "oak_log", 0, 0, 0, 200, 100, at -> false));
        map.remember("oak_log", 10, 64, 30, 50);
        assertTrue(FirstLoad.beside(map, "oak_log", 0, 0, 0, 200, 100, at -> false));
        assertFalse(FirstLoad.beside(map, "oak_log", 0, 0, 0, 200, 100, at -> true));
        assertFalse(FirstLoad.beside(map, "birch_log", 0, 0, 0, 200, 100, at -> false));
        assertTrue(FirstLoad.beside(map, "oak_log", 0, -90, 0, 200, 100, at -> false), "Half way there");
        assertFalse(FirstLoad.beside(map, "oak_log", 0, -90, 200, -90, 100, at -> false));
    }

    @Test void sixGoToTheRockAtFirstAndTheOthersLater() {
        assertEquals(6, FirstLoad.diggers(10, 25, 10, false));
        assertEquals(10, FirstLoad.diggers(10, 25, 10, true));
        assertEquals(1, FirstLoad.diggers(1, 25, 10, false));
        assertEquals(2, FirstLoad.diggers(4, 8, 3, false));
        assertEquals(4, FirstLoad.diggers(4, 7, 2, false), "a small crew keeps its shares");
    }

    @Test void thePickaxeForTheFirstStonesIsMadeOnTheWay() {
        assertTrue(FirstLoad.picksHere(false, 20, Map.of("oak_log", 3)));
        assertTrue(FirstLoad.picksHere(false, 20, Map.of("oak_log", 1, "oak_planks", 5)));
        assertFalse(FirstLoad.picksHere(false, 20, Map.of("oak_log", 2)), "a mate at the site may have the rest");
        assertFalse(FirstLoad.picksHere(true, 20, Map.of("oak_log", 3)), "out from the site again");
        assertFalse(FirstLoad.picksHere(false, 10, Map.of("oak_log", 3)), "as good as there");
        assertTrue(FirstLoad.picksHere(false, 20, Map.of("oak_log", 7)));
        assertFalse(FirstLoad.picksHere(false, 20, Map.of("oak_log", 8)), "that wood goes to the wall first");
        assertFalse(FirstLoad.picksHere(false, 20, Map.of("oak_log", 3, "cobblestone", 8)));
    }

    @Test void aHouseOfStoneSendsTheOthersToTheRock() {
        assertEquals(13, FirstLoad.diggers(15, 25, 3, false));
        assertEquals(10, FirstLoad.diggers(10, 25, 3, false), "never more than the stones are worth");
    }

    @Test void bricksForFreeCellsAreLaidBeforeATrip() {
        var free = Map.of("stone_bricks", 15, "oak_planks", 12, "glass", 2);
        assertEquals(15, FirstLoad.fired(Map.of("stone_bricks", 24, "cobblestone", 3), free, item -> true));
        assertEquals(14, FirstLoad.fired(Map.of("stone_bricks", 12, "glass", 5), free, item -> true));
        assertEquals(12, FirstLoad.fired(Map.of("stone_bricks", 4, "stone", 11), free, item -> true), "two times four stones, and three make nothing");
        assertEquals(15, FirstLoad.fired(Map.of("stone", 135), free, item -> true));
        assertEquals(0, FirstLoad.fired(Map.of("oak_planks", 24), free, item -> true), "boards are laid by anybody, and the first stones take the longest");
        assertEquals(0, FirstLoad.fired(Map.of("stone_bricks", 24), Map.of("oak_planks", 12), item -> true), "no cell takes one now");
        assertEquals(2, FirstLoad.fired(Map.of("stone_bricks", 24, "glass", 5), free, item -> !item.equals("stone_bricks")), "tried in vain a moment ago");
    }
}
