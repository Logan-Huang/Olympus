package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StudioSiteTest {
    // Owner's seed hillside: ground falls one block every two blocks south of z = 31.
    private static final DistrictLayout.Chart HILL = (x, z) -> z < 30 ? 94 : 94 - (z - 30) / 2;

    private static StudioSite.Origin found(String ground, StudioSite.Place place) {
        return place == null || !place.ground().equals(ground) ? null : place.origin();
    }

    private static StudioSite.Origin pick(DistrictLayout.Chart chart, int standX, int standZ, int aheadX, int aheadZ, int w, int l,
                                          List<StudioSite.Area> buildings) {
        return pick(chart, standX, StudioSite.ANY, standZ, aheadX, aheadZ, w, l, buildings, (x, z) -> true);
    }

    private static StudioSite.Origin pick(DistrictLayout.Chart chart, int standX, int standY, int standZ, int aheadX, int aheadZ,
                                          int w, int l, List<StudioSite.Area> buildings, StudioSite.Allowed allowed) {
        return found("level", StudioSite.near(chart, standX, standY, standZ, aheadX, aheadZ, w, l, buildings, allowed));
    }

    private static StudioSite.Origin further(DistrictLayout.Chart chart) {
        return found("further", StudioSite.near(chart, 0, 70, -20, 0, 0, 26, 14, List.of(), (x, z) -> true));
    }

    private static StudioSite.Origin slope(DistrictLayout.Chart chart) {
        return found("slope", StudioSite.near(chart, 0, 70, -20, 0, 0, 26, 14, List.of(), (x, z) -> true));
    }

    @Test void levelGroundNearTheOwnerWinsOverTheSlopeInFront() {
        // Standing at -10, 94, 27 facing south: the point ahead is 7 blocks south for a 9 x 9 design.
        var origin = pick(HILL, -10, 27, -10, 34, 9, 9, List.of());
        assertNotNull(origin);
        assertEquals(93, origin.y());
        assertTrue(origin.z() + 8 <= 31, "footprint should stay on the level bench: " + origin);
        assertFalse(-10 >= origin.x() - 1 && -10 <= origin.x() + 9 && 27 >= origin.z() - 1 && 27 <= origin.z() + 9,
                "the footprint covers the owner: " + origin);
    }

    @Test void aSearchInSmallStepsFindsTheSamePlot() {
        var reads = new int[1];
        DistrictLayout.Chart counted = (x, z) -> { reads[0]++; return HILL.feet(x, z); };
        var search = new StudioSite.Search(counted, -10, 94, 27, -10, 34, 9, 9, List.of(), (x, z) -> true);
        assertEquals(0, reads[0], "Nothing is read before the first turn");
        int turns = 1;
        while (!search.within(0)) {
            assertTrue(reads[0] <= turns * (48 + 9), "One strip of the map in one turn");
            assertTrue(++turns < 200);
        }
        // 57 strips of the map, then 49 of plots.
        assertEquals(57 + 49, turns);
        assertEquals(StudioSite.near(HILL, -10, 94, 27, -10, 34, 9, 9, List.of(), (x, z) -> true), search.place());
    }

    @Test void unmappedWetOrSteepGroundGivesNoSite() {
        assertNull(pick((x, z) -> DistrictLayout.UNKNOWN, 0, 0, 0, -6, 7, 7, List.of()));
        assertNull(pick((x, z) -> DistrictLayout.WATER, 0, 0, 0, -6, 7, 7, List.of()));
        // Six blocks of relief across any 7-wide footprint.
        assertNull(pick((x, z) -> 64 + x, 0, 0, 0, -6, 7, 7, List.of()));
    }

    @Test void aLargeHouseOnASlopeGoesWhereTheLeastEarthMoves() {
        // A bank of one in three, with a shelf ten blocks wide and four blocks to the side of the point ahead.
        DistrictLayout.Chart bank = (x, z) -> x >= 4 && x < 14 ? 70 : 70 + Math.floorDiv(x < 4 ? x - 4 : x - 13, 3);
        assertNull(pick(bank, 0, 70, -20, 0, 0, 26, 14, List.of(), (x, z) -> true), "nowhere level");
        var origin = slope(bank);
        assertNotNull(origin);
        assertEquals(69, origin.y());
        assertTrue(origin.x() <= 4 && origin.x() + 26 >= 14, "the shelf lies under the house: " + origin);
        assertNull(slope((x, z) -> DistrictLayout.UNKNOWN));
        assertNull(slope((x, z) -> 70 + 2 * x), "that is a cliff");
    }

    @Test void levelGroundALittleFurtherAwayBeatsAHill() {
        // Two in three until sixteen blocks east of the point ahead, then a plain.
        DistrictLayout.Chart hill = (x, z) -> x < 16 ? 70 + (16 - x) * 2 / 3 : 70;
        assertNull(pick(hill, 0, 70, -20, 0, 0, 26, 14, List.of(), (x, z) -> true), "nowhere level near");
        var origin = further(hill);
        assertNotNull(origin);
        assertEquals(69, origin.y());
        assertTrue(origin.x() + 12 <= 2 * StudioSite.REACH, "still near the owner: " + origin);
        assertNull(further((x, z) -> 70 + x / 2));
    }

    @Test void hereIsTheVerySpotAndOnlyItsHeightFollowsTheGround() {
        // A bank right ahead, level ground everywhere else. "Near" goes there, "here" does not.
        DistrictLayout.Chart bank = (x, z) -> z >= -7 && z <= 7 && Math.abs(x) < 20 ? 70 + (z + 7) : 70;
        var near = StudioSite.near(bank, 0, 70, -20, 0, 0, 26, 14, List.of(), (x, z) -> true);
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
