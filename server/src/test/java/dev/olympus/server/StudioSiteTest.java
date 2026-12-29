package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StudioSiteTest {
    // Owner's seed hillside: ground falls one block every two blocks south of z = 31.
    private static final DistrictLayout.Chart HILL = (x, z) -> z < 30 ? 94 : 94 - (z - 30) / 2;

    private static StudioSite.Origin pick(DistrictLayout.Chart chart, int standX, int standZ, int aheadX, int aheadZ, int w, int l,
                                          List<StudioSite.Area> buildings) {
        return pick(chart, standX, StudioSite.ANY, standZ, aheadX, aheadZ, w, l, buildings, (x, z) -> true);
    }

    private static StudioSite.Origin pick(DistrictLayout.Chart chart, int standX, int standY, int standZ, int aheadX, int aheadZ,
                                          int w, int l, List<StudioSite.Area> buildings, StudioSite.Allowed allowed) {
        var place = StudioSite.near(chart, standX, standY, standZ, aheadX, aheadZ, w, l, 0, buildings, allowed);
        return place == null ? null : place.origin();
    }

    /** For a house of 26 by 14 straight ahead at 0, 0, whose walls take so many stones. */
    private static StudioSite.Place house(DistrictLayout.Chart chart, int stones) {
        return StudioSite.near(chart, 0, 70, -20, 0, 0, 26, 14, stones, List.of(), (x, z) -> true);
    }

    @Test void levelGroundNearTheOwnerWinsOverASteepSlopeInFront() {
        // Standing at -10, 94, 27 facing south: the point ahead is 7 blocks south for a 9 x 9 design.
        var origin = pick((x, z) -> z < 30 ? 94 : 94 - (z - 30), -10, 94, 27, -10, 34, 9, 9, List.of(), (x, z) -> true);
        assertNotNull(origin);
        assertEquals(93, origin.y());
        assertTrue(origin.z() + 8 <= 32, "footprint should stay on the level bench, but for its last two rows: " + origin);
        assertFalse(coversOwner(origin), "the footprint covers the owner: " + origin);
    }

    @Test void aGentleSlopeInFrontIsLessWorkThanTheWayToLevelGround() {
        // 72 cells to dig and 18 to fill at the foot of the bench, against 81 cells nine blocks away.
        var place = StudioSite.near(HILL, -10, 94, 27, -10, 34, 9, 9, 0, List.of(), (x, z) -> true);
        assertEquals(new StudioSite.Place(new StudioSite.Origin(-14, 92, 29), 72, 18, 0, 0, 72 * 36 + 18 * 35 + 300), place);
        assertFalse(coversOwner(place.origin()), "the footprint covers the owner: " + place);
    }

    private static boolean coversOwner(StudioSite.Origin origin) {
        return -10 >= origin.x() - 1 && -10 <= origin.x() + 9 && 27 >= origin.z() - 1 && 27 <= origin.z() + 9;
    }

    @Test void aSearchInSmallStepsFindsTheSamePlot() {
        var reads = new int[1];
        DistrictLayout.Chart counted = (x, z) -> { reads[0]++; return HILL.feet(x, z); };
        var search = new StudioSite.Search(counted, -10, 94, 27, -10, 34, 9, 9, 0, List.of(), (x, z) -> true);
        assertEquals(0, reads[0], "Nothing is read before the first turn");
        int turns = 1;
        while (!search.within(0)) {
            assertTrue(reads[0] <= turns * (48 + 9), "One strip of the map in one turn");
            assertTrue(++turns < 200);
        }
        // 57 strips of the map, then 49 of plots.
        assertEquals(57 + 49, turns);
        assertEquals(StudioSite.near(HILL, -10, 94, 27, -10, 34, 9, 9, 0, List.of(), (x, z) -> true), search.place());
    }

    @Test void unmappedOrWetGroundGivesNoSite() {
        assertNull(pick((x, z) -> DistrictLayout.UNKNOWN, 0, 0, 0, -6, 7, 7, List.of()));
        assertNull(pick((x, z) -> DistrictLayout.WATER, 0, 0, 0, -6, 7, 7, List.of()));
    }

    /** The order of seed 2: the owner stands at -32, 63, 20 on the bank and looks south over a lake. */
    private static StudioSite.Search byTheLake(DistrictLayout.Chart chart) {
        var search = new StudioSite.Search(chart, -32, 63, 20, -32, 36, 26, 14, 0, List.of(), (x, z) -> true);
        int turns = 0;
        while (!search.within(0)) assertTrue(++turns < 400, "one strip in a turn, and never without an end");
        return search;
    }

    @Test void withALakeInFrontTheHouseGoesToTheLandBehindTheOwner() {
        var search = byTheLake((x, z) -> z > -10 ? DistrictLayout.WATER : 68);
        assertTrue(search.wide());
        assertEquals(new StudioSite.Origin(-44, 67, -23), search.place().origin(), "straight behind, with the last row on the bank");
        // Uneven at the bank and level six blocks further away. The sum has the way in it, here as in front of the owner.
        assertEquals(new StudioSite.Origin(-44, 67, -29), byTheLake((x, z) -> z > -10 ? DistrictLayout.WATER : z > -16 ? 68 + (x & 7) : 68).place().origin());
    }

    @Test void inTheMiddleOfALakeThereIsNoPlace() {
        assertNull(byTheLake((x, z) -> DistrictLayout.WATER).place());
        assertNull(byTheLake((x, z) -> z > -45 ? DistrictLayout.WATER : 68).place(), "land further away than anybody would look for the house");
    }

    /** As on seed 1. There the wider look changes nothing. */
    @Test void aPlotNearTheAskedPlaceIsTakenBeforeAnyFurtherAway() {
        DistrictLayout.Chart shore = (x, z) -> x < -36 ? 64 + (x & 3) : z < 4 ? 64 : DistrictLayout.WATER;
        var search = byTheLake(shore);
        assertFalse(search.wide(), "level ground behind the owner is not looked at");
        assertTrue(search.place().origin().x() + 25 < -36, "at " + search.place());
    }

    @Test void whereNobodyHasBeenTheHouseStaysInFront() {
        var search = byTheLake((x, z) -> z > 4 ? DistrictLayout.UNKNOWN : 64);
        assertNull(search.place());
        assertFalse(search.wide(), "the settlement behind the owner is not what was asked for");
    }

    @Test void onLevelGroundItStandsStraightAhead() {
        // The floor alone, 364 cells of it.
        assertEquals(new StudioSite.Place(new StudioSite.Origin(-12, 69, -6), 364, 0, 0, 0, 364 * 36), house((x, z) -> 70, 0));
    }

    @Test void aHouseOnASlopeGoesWhereTheLeastEarthMoves() {
        // A bank of one in three, with a shelf ten blocks wide and four blocks to the side of the point ahead.
        DistrictLayout.Chart bank = (x, z) -> x >= 4 && x < 14 ? 70 : 70 + Math.floorDiv(x < 4 ? x - 4 : x - 13, 3);
        var place = house(bank, 0);
        assertEquals(69, place.origin().y());
        assertTrue(place.origin().x() <= 4 && place.origin().x() + 26 >= 14, "the shelf lies under the house: " + place);
        assertTrue(place.dig() < 364 && place.fill() > 0, "the hollow under it is filled up: " + place);
        assertNull(house((x, z) -> DistrictLayout.UNKNOWN, 0));
        assertNull(house((x, z) -> 70 + 2 * x, 0), "that is a cliff");
    }

    @Test void levelGroundALittleFurtherAwayBeatsAHill() {
        // Two in three until sixteen blocks east of the point ahead, then a plain.
        DistrictLayout.Chart hill = (x, z) -> x < 16 ? 70 + (16 - x) * 2 / 3 : 70;
        var origin = house(hill, 0).origin();
        assertEquals(69, origin.y());
        assertTrue(origin.x() + 26 > 24 && origin.x() + 12 <= 2 * StudioSite.REACH, "still near the owner: " + origin);
    }

    @Test void aFewCellsAreNotWorthTheWay() {
        // Five cells stick out at the edge. A block to the east the ground is level.
        var place = house((x, z) -> x == -12 && z > 2 ? 71 : 70, 0);
        assertEquals(new StudioSite.Place(new StudioSite.Origin(-12, 69, -6), 364 + 5, 0, 0, 0, (364 + 5) * 36), place);
    }

    @Test void aWoodIsWorthGoingRound() {
        // Crowns over the half of the plot that lies to the west. Seven in ten columns have to be on the map at least.
        DistrictLayout.Chart wood = (x, z) -> x < -5 ? DistrictLayout.UNKNOWN : 70;
        var place = house(wood, 0);
        assertEquals(new StudioSite.Origin(-5, 69, -6), place.origin());
        assertEquals(0, place.crowns());
        // Two trees at the edge are not, against the way there.
        var trees = house((x, z) -> x == -12 && z >= -6 && z < 2 ? DistrictLayout.UNKNOWN : x < -12 ? 74 : x > 13 ? 60 : 70, 0);
        assertEquals(8, trees.crowns());
        assertEquals(364, trees.dig(), "The floor under a crown is dug as well");
    }

    /** Crowns everywhere, and the crew has seen the ground under those for which {@code seen} says so. */
    private static DistrictLayout.Chart wood(DistrictLayout.Chart ground, java.util.function.BiPredicate<Integer, Integer> seen) {
        return new DistrictLayout.Chart() {
            @Override public int feet(int x, int z) { return DistrictLayout.UNKNOWN; }
            @Override public int under(int x, int z) { return seen.test(x, z) ? ground.feet(x, z) : DistrictLayout.UNKNOWN; }
        };
    }

    @Test void inAWoodTheGroundCountsThatTheCrewHasSeenFromBelow() {
        DistrictLayout.Chart steps = (x, z) -> x < -5 ? 74 : 70;
        assertNull(house(wood(steps, (x, z) -> false), 0), "A map of leaves shows no plot");
        assertNull(StudioSite.here(wood(steps, (x, z) -> false), 70, 0, 0, 26, 14, List.of(), (x, z) -> true).origin());
        var place = house(wood(steps, (x, z) -> true), 0);
        assertEquals(new StudioSite.Origin(-5, 69, -6), place.origin(), "All of it on the lower step");
        assertEquals(364, place.crowns(), "The trees are still there to be felled");
        assertEquals(364 * 36 + 364 * 190 + 7 * 300, place.ticks());
        // Three in four columns do, one in two does not.
        assertNotNull(house(wood(steps, (x, z) -> (x + z & 3) != 0), 0));
        assertNull(house(wood(steps, (x, z) -> (x + z & 1) != 0), 0));
        assertEquals(new StudioSite.Origin(-12, 69, -6), StudioSite.here(wood((x, z) -> 70, (x, z) -> true), 70, 0, 0, 26, 14, List.of(), (x, z) -> true).origin());
    }

    @Test void aTreeCostsTheSameWhetherSomebodyHasSeenItsFootOrNot() {
        DistrictLayout.Chart copse = (x, z) -> x < -5 ? DistrictLayout.UNKNOWN : 70;
        var seen = new DistrictLayout.Chart() {
            @Override public int feet(int x, int z) { return copse.feet(x, z); }
            @Override public int under(int x, int z) { return 70; }
        };
        assertEquals(house(copse, 0), house(seen, 0), "The same plot at the same price");
    }

    @Test void theGroundUnderCrownsCountsOnlyWhereTheMapHasNoPlot() {
        java.util.function.Function<DistrictLayout.Chart, StudioSite.Search> look = chart -> new StudioSite.Search(chart, 0, 70, -20, 0, 0, 26, 14, 0, List.of(), (x, z) -> true);
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        var open = new StudioSite.Look(look.apply((x, z) -> 70), () -> { asked.incrementAndGet(); return look.apply((x, z) -> 80); });
        while (!open.within(1)) { }
        assertEquals(69, open.place().origin().y());
        assertFalse(open.wooded());
        assertEquals(0, asked.get(), "Nobody looks twice where there is a plot");
        // In a wood the first one ends with nothing. The order waits for the second, which has its own turns.
        var trees = new StudioSite.Look(look.apply(wood((x, z) -> 70, (x, z) -> false)), () -> { asked.incrementAndGet(); return look.apply(wood((x, z) -> 70, (x, z) -> true)); });
        while (!trees.within(1)) { }
        assertTrue(trees.wooded());
        assertEquals(1, asked.get());
        assertEquals(364, trees.place().crowns());
        var nothing = new StudioSite.Look(look.apply(wood((x, z) -> 70, (x, z) -> false)), () -> look.apply(wood((x, z) -> 70, (x, z) -> false)));
        while (!nothing.within(1)) { }
        assertNull(nothing.place());
    }

    @Test void rockIsGoodGroundForAHouseThatNeedsStone() {
        // Bare rock from fourteen blocks to the east, earth of the same height everywhere else.
        var ground = new DistrictLayout.Chart() {
            @Override public int feet(int x, int z) { return 70; }
            @Override public boolean rock(int x, int z) { return x >= 2; }
        };
        assertEquals(new StudioSite.Origin(-12, 69, -6), house(rockless(ground), 330).origin());
        var place = house(ground, 330);
        assertTrue(place.origin().x() > -12 && place.rock() > 168, "Stone saves a trip for it: " + place);
        assertTrue(place.rock() <= 330 + 14, "No further than for what the house takes: " + place);
        // A house of wood would only have the harder digging.
        assertEquals(new StudioSite.Origin(-12, 69, -6), house(ground, 0).origin(), "It has nothing to go there for");
    }

    private static DistrictLayout.Chart rockless(DistrictLayout.Chart chart) { return chart::feet; }

    @Test void stonesAreForTheWallsAndTheFurnaces() {
        assertEquals(0, StudioSite.stones(java.util.Map.of("oak_planks", 200, "dirt", 60), 5));
        assertEquals(40, StudioSite.stones(java.util.Map.of("cobblestone", 40), 5));
        // Sixty-four pieces for the bricks and eight furnaces of eight stones, which the glass needs as well.
        assertEquals(64 + 64, StudioSite.stones(java.util.Map.of("stone_bricks", 64), 5));
        assertEquals(64, StudioSite.stones(java.util.Map.of("glass", 20), 5));
    }

    @Test void hereIsTheVerySpotAndOnlyItsHeightFollowsTheGround() {
        // A bank right ahead, level ground everywhere else. "Near" goes there, "here" does not.
        DistrictLayout.Chart bank = (x, z) -> z >= -7 && z <= 7 && Math.abs(x) < 20 ? 70 + (z + 7) : 70;
        var near = house(bank, 0);
        assertNotEquals(-6, near.origin().z(), "better ground close by");
        assertEquals(new StudioSite.Spot(new StudioSite.Origin(-12, 77, -6), null),
                StudioSite.here(bank, 70, 0, 0, 26, 14, List.of(), (x, z) -> true));
    }

    @Test void hereSaysWhyNothingCanStandThere() {
        StudioSite.Allowed everywhere = (x, z) -> true;
        assertEquals("there is water or lava", StudioSite.here((x, z) -> x == 3 && z == 2 ? DistrictLayout.WATER : 70, 70, 0, 0, 9, 9,
                List.of(), everywhere).trouble());
        assertEquals("that ground is protected", StudioSite.here((x, z) -> 70, 70, 0, 0, 9, 9, List.of(), (x, z) -> x < 7).trouble());
        assertTrue(StudioSite.here((x, z) -> 70, 70, 0, 0, 9, 9, List.of(new StudioSite.Area(4, 4, 7, 7)), everywhere).trouble()
                .contains("another building"));
        assertTrue(StudioSite.here((x, z) -> 70 + 3 * x, 70, 0, 0, 9, 9, List.of(), everywhere).trouble().contains("steep"));
        assertTrue(StudioSite.here((x, z) -> 90, 70, 0, 0, 9, 9, List.of(), everywhere).trouble().contains("steep"), "a cliff top");
        // Nobody has looked there yet, which is no reason to refuse.
        assertEquals(new StudioSite.Spot(null, null), StudioSite.here((x, z) -> DistrictLayout.UNKNOWN, 70, 0, 0, 9, 9, List.of(), everywhere));
    }

    @Test void withoutAnOwnerNoColumnIsKeptFree() {
        DistrictLayout.Chart flat = (x, z) -> 65;
        assertEquals(new StudioSite.Origin(-3, 64, -3), pick(flat, StudioSite.ANY, 65, StudioSite.ANY, 0, 0, 7, 7,
                List.of(), (x, z) -> true));
    }

    @Test void aSearchReadsEachMappedColumnOnce() {
        var reads = new java.util.HashMap<Long, Integer>();
        DistrictLayout.Chart counted = (x, z) -> {
            reads.merge((long) x << 32 | z & 0xffffffffL, 1, Integer::sum);
            return 65 + Math.floorMod(x * 7 + z * 3, 5) / 4;
        };
        assertNotNull(StudioSite.level(counted, 40, 65, -20, 13, 48, List.of(), List.of(), (x, z) -> true));
        assertEquals(109 * 109, reads.size());
        assertTrue(reads.values().stream().allMatch(n -> n == 1));
        reads.clear();
        assertNotNull(pick(counted, 0, 0, 6, 0, 9, 7, List.of()));
        assertTrue(reads.values().stream().allMatch(n -> n == 1));
    }

    @Test void recordedBuildingsAreAvoided() {
        DistrictLayout.Chart flat = (x, z) -> 65;
        var free = pick(flat, 0, 0, 6, 0, 7, 7, List.of());
        assertNotNull(free);
        assertEquals(new StudioSite.Origin(3, 64, -3), free);
        var home = new StudioSite.Area(free.x(), free.z(), 7, 7);
        var other = pick(flat, 0, 0, 6, 0, 7, 7, List.of(home));
        assertNotNull(other);
        assertTrue(other.x() > home.x() + 8 || other.x() + 7 < home.x() - 2
                || other.z() > home.z() + 8 || other.z() + 7 < home.z() - 2, "overlaps " + other);
    }

    // Seed 8675309's shape: a bank rising to the south of the owner, a flat valley floor beyond the protected spawn.
    private static final DistrictLayout.Chart BANK = (x, z) -> z < 96 ? 64 : 64 + (z - 96) / 2;

    @Test void anotherCrewLooksOnTheLevelestMappedGround() {
        var spot = StudioSite.level(BANK, 16, StudioSite.ANY, 108, 13, 40, List.of(), List.of(), (x, z) -> true);
        assertEquals(64, spot.y());
        assertTrue(spot.z() <= 92, "still on the bank at " + spot);
    }

    @Test void itStaysOutOfTheProtectedSpawnAndPlacesAlreadyTried() {
        StudioSite.Allowed outside = (x, z) -> Math.max(Math.abs(x - 16), Math.abs(z - 80)) > 16;
        var tried = new java.util.ArrayList<StudioSite.Origin>();
        for (int i = 0; i < 4; i++) {
            var spot = StudioSite.level(BANK, 16, StudioSite.ANY, 108, 13, 48, tried, List.of(), outside);
            assertNotNull(spot);
            for (int dx : new int[]{-6, 6}) for (int dz : new int[]{-6, 6}) assertTrue(outside.at(spot.x() + dx, spot.z() + dz));
            for (var before : tried) assertTrue(Math.hypot(before.x() - spot.x(), before.z() - spot.z()) >= 10);
            tried.add(spot);
        }
    }

    @Test void unmappedOrWetGroundIsNoSite() {
        assertNull(StudioSite.level((x, z) -> DistrictLayout.UNKNOWN, 0, StudioSite.ANY, 0, 13, 24, List.of(), List.of(), (x, z) -> true));
        assertNull(StudioSite.level((x, z) -> DistrictLayout.WATER, 0, StudioSite.ANY, 0, 13, 24, List.of(), List.of(), (x, z) -> true));
        assertNull(StudioSite.level((x, z) -> 64 + x, 0, StudioSite.ANY, 0, 13, 24, List.of(), List.of(), (x, z) -> true));
    }

    @Test void aDesignKeepsAWorkingMarginClearOfProtectedGround() {
        StudioSite.Allowed outside = (x, z) -> z > 16;
        var origin = pick((x, z) -> 90, 0, 90, 20, 0, 28, 11, 11, List.of(), outside);
        assertTrue(origin.z() - 4 > 16, "margin at " + origin);
    }

    @Test void aCliffTopIsNotInFrontOfTheOwner() {
        // Seen live on seed 7028296076307901882: the owner stands in a valley at 73 that nobody has mapped, and the
        // only level ground on the map is the plateau 52 blocks overhead.
        DistrictLayout.Chart plateau = (x, z) -> x < 62 ? 126 : DistrictLayout.UNKNOWN;
        assertNull(pick(plateau, 66, 73, -24, 66, -16, 11, 11, List.of(), (x, z) -> true));
        assertNull(StudioSite.level(plateau, 66, 73, -24, 13, 48, List.of(), List.of(), (x, z) -> true));
        assertNotNull(pick(plateau, 50, 126, -24, 50, -16, 11, 11, List.of(), (x, z) -> true));
        assertNotNull(StudioSite.level(plateau, 50, 126, -24, 13, 48, List.of(), List.of(), (x, z) -> true));
    }

    @Test void aCrewLooksWhereThreeOfItAreTogether() {
        // Along a line: one resident alone beside the asked place, three of them further off.
        var order = StudioSite.company(List.of(10, 95, 100, 104), 0, (a, b) -> Math.abs(a - b));
        assertTrue(order.getFirst() >= 95);
        assertEquals(10, order.getLast());
        // With everybody equally close, the asked place decides.
        assertEquals(20, StudioSite.company(List.of(40, 30, 20), 0, (a, b) -> b == 0 ? a : 1).getFirst());
    }
}
