package dev.olympus.server;

import net.minecraft.core.BlockPos;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ForageMapTest {
    private static ForageMap.SearchBook reload(ForageMap.SearchBook book) {
        var saved = ForageMap.SearchBook.CODEC.encodeStart(JsonOps.INSTANCE, book).getOrThrow();
        return ForageMap.SearchBook.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
    }

    @Test void restartAfterInterruptedTripsKeepsEachWorldsNextWideBearing() {
        var book = new ForageMap.SearchBook();
        var before = new ForageMap();
        before.open(book);
        String log = "mangrove_log";
        before.localDeparture("spruce_log", 1);
        for (int i = 0; i < 9; i++) before.departed(log, i % 4);
        before.departed("oak_log", 2);
        var saved = reload(book);
        var after = new ForageMap();
        after.open(saved);
        assertEquals(1, after.freeHeading(log, 3, 0));
        assertEquals(1024, after.reach(log));
        assertTrue(after.localFirst("spruce_log"));
        for (int h = 0; h < 4; h++)
            assertEquals(before.expeditionOffset(log, h), after.expeditionOffset(log, h));
        after.found(log);
        var later = new ForageMap();
        later.open(reload(saved));
        assertTrue(later.localFirst(log));
        assertNotEquals(0f, later.expeditionOffset("oak_log", 2));
        var other = new ForageMap();
        other.open(new ForageMap.SearchBook());
        assertEquals(0f, other.expeditionOffset("oak_log", 2));
    }

    @Test void anAttemptIsNotEvidenceAgainstAnObservedStemBeyondTheFirstThousandBlocks() {
        var map = new ForageMap();
        map.open(new ForageMap.SearchBook());
        String log = "mangrove_log";
        for (int i = 0; i < 4; i++) map.departed(log, i);
        assertNull(map.lead(log, 0, 0, 0, 0, 4096, 99));
        map.remember(log, 4096, 72, 0, 100);
        assertFalse(map.sighted(log, 0, 0, 1024, 101));
        assertEquals(4096, map.lead(log, 0, 0, 0, 0, MaterialTrip.KNOWN, 101).x());
        assertNull(map.lead(log, 0, 0, -1, 0, MaterialTrip.KNOWN, 101));
    }

    @Test void aLoneMangroveScoutKeepsExploringAcrossScoutChangesAndSpruceReturns() {
        var map = new ForageMap();
        String item = "mangrove_log";
        var bearings = new java.util.HashSet<Float>();
        // Wrenstep recorded five east/south/west/north cycles and one more east departure.
        for (int i = 0; i < 21; i++) {
            int heading = map.freeHeading(item, 3 - i, 0);
            assertEquals((3 + i) % 4, heading);
            assertTrue(bearings.add(90f * heading + map.expeditionOffset(item, heading)),
                    "repeated bearing on departure " + (i + 1));
            map.departed(item, heading);
            map.found("spruce_log");
        }
        assertEquals(MaterialTrip.RANGE, map.reach(item));
    }

    @Test void repeatedVacancyGetsANewAngleAndUntriedDirectionsComeFirstWhenFree() {
        var map = new ForageMap();
        String item = "mangrove_log";
        for (int i = 0; i < 8; i++) map.localDeparture(item, i % 4);
        var angles = new java.util.HashSet<Float>();
        for (int i = 0; i < 8; i++) {
            int free = map.freeHeading(item, 2, 0b1011);
            assertEquals(2, free);
            float angle = map.expeditionOffset(item, free);
            if (i == 0) assertEquals(0f, angle);
            assertTrue(angle > -45 && angle < 45);
            assertTrue(angles.add(angle));
            assertEquals(angle, map.expeditionOffset(item, free), "a speculative look spends nothing");
            map.departed(item, free);
        }
        for (int heading : new int[] {3, 0, 1}) {
            assertEquals(heading, map.freeHeading(item, 1, 0));
            assertEquals(0f, map.expeditionOffset(item, heading));
            map.departed(item, heading);
        }
        assertEquals(3, map.freeHeading(item, 1, 0));
        assertEquals(0f, map.expeditionOffset("spruce_log", 2));
        map.found(item);
        assertEquals(0f, map.expeditionOffset(item, 2));
    }

    @Test void mangroveRootsGiveDirectionsOnlyAndAnEmptyRootPatchCannotHideAFreshTree() {
        var map = new ForageMap();
        map.remember("mud", 12, 62, 0, 50);
        map.remember("rooted_dirt", 13, 62, 0, 50);
        assertFalse(map.sighted("mangrove_log", 0, 0, 4096, 50));
        for (String kind : new String[] {"mangrove_roots", "muddy_mangrove_roots"}) {
            map = new ForageMap();
            map.remember(kind, -1040, 63, 0, 50);
            assertFalse(map.sighted("spruce_log", 0, 0, 4096, 51));
            assertFalse(map.sighted("timber", 0, 0, 4096, 51));
            assertFalse(map.sighted("mangrove_log", 0, 0, 1000, 51));
            var roots = map.lead("mangrove_log", 0, 0, 0, 0, 4096, 51);
            assertEquals(kind, roots.item());
            assertFalse(roots.byRoots("mangrove_log", -1029, 0));
            assertTrue(roots.byRoots("mangrove_log", -1032, 6));
            assertFalse(roots.byRoots("mangrove_roots", -1032, 6));
            map.checked("mangrove_log", roots, 52);
            assertFalse(map.sighted("mangrove_log", 0, 0, 4096, 53));
            map.remember("mangrove_leaves", -1039, 77, 0, 54);
            assertEquals("mangrove_leaves", map.lead("mangrove_log", 0, 0, 0, 0, 4096, 55).item());
            map.remember("mangrove_log", -1038, 69, 0, 56);
            assertEquals("mangrove_log", map.lead("mangrove_log", 0, 0, 0, 0, 4096, 57).item());
            assertFalse(map.sighted("mangrove_log", 0, 0, 4096, 36057));
        }
    }

    @Test void staggeredSiteScoutsPreferDifferentCanopiesThenTheirOwnBearing() {
        var map = new ForageMap();
        var first = new ForageMap.Dispatch();
        var second = new ForageMap.Dispatch();
        var third = new ForageMap.Dispatch();
        String log = "spruce_log";
        map.remember("spruce_leaves", -380, 91, -420, 90);
        map.remember("spruce_leaves", 550, 87, -90, 91);
        assertEquals(-380, map.lead(log, -45, 26, -45, 26, 4096, 100, first).x());
        // A fresh glimpse in the same eight-block square is still the same canopy.
        map.remember("spruce_leaves", -379, 94, -419, 230);
        assertEquals(550, map.lead(log, -42, 9, -42, 9, 4096, 240, second).x());
        assertNull(map.lead(log, -39, 11, -39, 11, 4096, 1280, third));
        assertTrue(map.sighted(log, -39, 11, 4096, 1281));
        assertEquals(-379, map.lead(log, -39, 11, -39, 11, 4096, 1282).x());
        map.release(first);
        assertEquals(-379, map.lead(log, -39, 11, -39, 11, 4096, 1283, third).x());
    }

    @Test void oneDistantCanopyReopensEvenIfItsFirstScoutNeverFinishes() {
        var map = new ForageMap();
        var first = new ForageMap.Dispatch();
        var next = new ForageMap.Dispatch();
        var last = new ForageMap.Dispatch();
        String log = "spruce_log";
        map.remember("spruce_leaves", 480, 82, 24, 99);
        var only = map.lead(log, 0, 0, 0, 0, 4096, 100, first);
        assertNotNull(only);
        assertNull(map.lead(log, 1, 0, 1, 0, 4096, 101, next));
        assertNull(map.lead(log, 2, 0, 2, 0, 4096, 102, last));
        assertEquals(only, map.lead(log, 20, 0, 0, 0, 4096, 1600, first));
        assertNull(map.lead(log, 1, 0, 1, 0, 4096, 1699, next));
        assertEquals(only, map.lead(log, 1, 0, 1, 0, 4096, 1700, next));
        map.release(first); // A late cancellation cannot release the successor.
        assertNull(map.lead(log, 2, 0, 2, 0, 4096, 1701, last));
        map.release(next);
        assertEquals(only, map.lead(log, 2, 0, 2, 0, 4096, 1702, last));
    }

    @Test void aCanopyAssignmentLeavesLocalChecksOtherWoodsAndDirectTrunksAvailable() {
        var map = new ForageMap();
        String log = "spruce_log";
        map.remember("spruce_leaves", 320, 81, 0, 100);
        var leaf = map.lead(log, 0, 0, 0, 0, 4096, 101);
        assertNotNull(leaf);
        assertEquals(leaf, map.lead(log, 0, 0, 0, 0, 4096, 102, new ForageMap.Dispatch()));
        assertEquals(leaf, map.lead(log, 310, 0, 0, 0, 4096, 103, new ForageMap.Dispatch()));
        assertEquals(leaf, map.lead("timber", 0, 0, 0, 0, 4096, 104));
        assertNull(map.lead("timber", 0, 0, 0, 0, 4096, 105));
        map.remember("birch_leaves", 321, 80, 0, 106);
        assertEquals("birch_leaves", map.lead("birch_log", 0, 0, 0, 0, 4096, 107, new ForageMap.Dispatch()).item());
        assertNull(map.lead(log, 0, 0, 0, 0, 4096, 108, new ForageMap.Dispatch()));
        map.remember(log, 322, 73, 0, 109);
        for (int i = 0; i < 3; i++)
            assertEquals(log, map.lead(log, i, 0, i, 0, 4096, 110 + i, new ForageMap.Dispatch()).item());
    }

    @ParameterizedTest
    @ValueSource(strings = {"mangrove", "spruce"})
    void aNewStemReportSurvivesAnEmptyCanopyCheckForTheNextScout(String wood) {
        var map = new ForageMap();
        String log = wood + "_log";
        map.remember(wood + "_leaves", 320, 81, 0, 100);
        var canopy = map.lead(log, 0, 0, 0, 0, MaterialTrip.KNOWN, 101);
        map.checked(log, canopy, 1800);
        map.remember(wood + "_leaves", 321, 80, 0, 1810);
        assertFalse(map.sighted(log, 0, 0, MaterialTrip.KNOWN, 1811));

        // The empty-handed scout sees an upright trunk on the way back.
        map.remember(log, 322, 73, 0, 1820);
        assertTrue(map.sighted(log, 0, 0, MaterialTrip.KNOWN, 3500));
        var stem = map.lead(log, 4, 0, 4, 0, MaterialTrip.KNOWN, 3501);
        assertEquals(new ForageMap.Patch(log, 322, 73, 0, 1820), stem);
        map.checked(log, stem, 5200);
        map.remember(log, 322, 73, 0, 5300);
        assertFalse(map.sighted(log, 0, 0, MaterialTrip.KNOWN, 5301));
        assertTrue(map.sighted(log, 0, 0, MaterialTrip.KNOWN, 7600));
    }

    @Test void cuttingTheReportedLogRetiresBothHoldersButNotANewSighting() {
        var map = new ForageMap();
        String log = "spruce_log";
        map.remember(log, 212, -50, 260, 878);
        var a = map.lead(log, 100, 372, 100, 372, 4096, 900, new ForageMap.Dispatch());
        var b = map.lead(log, 95, 407, 96, 372, 4096, 901, new ForageMap.Dispatch());
        assertNotNull(a);
        assertEquals(a, b);
        assertFalse(map.retired(a));
        map.retireLog(log, 212, -50, 260, 953);
        assertTrue(map.retired(a));
        assertTrue(map.retired(b));
        map.remember(log, 212, -50, 260, 952);
        assertNull(map.lead(log, 100, 372, 100, 372, 4096, 954, new ForageMap.Dispatch()));

        // A newly witnessed replacement need not wait out the ordinary 100-tick refresh interval.
        map.remember(log, 212, -50, 260, 955);
        map.retireLog(log, 212, -50, 260, 953);
        var fresh = map.lead(log, 100, 372, 100, 372, 4096, 956, new ForageMap.Dispatch());
        assertEquals(new ForageMap.Patch(log, 212, -50, 260, 955), fresh);
        assertFalse(map.retired(fresh));
        assertTrue(map.retired(a));
    }

    /** The same report without the other columns of its square. */
    static ForageMap.Patch one(ForageMap.Patch p) { return new ForageMap.Patch(p.item(), p.x(), p.y(), p.z(), p.seen()); }

    @Test void cuttingAnOlderReportLeavesTheNextTreeOrHigherLogInTheSameSquare() {
        String log = "spruce_log";
        for (var next : java.util.List.of(new ForageMap.Patch(log, 213, -50, 260, 200),
                new ForageMap.Patch(log, 212, -49, 260, 200), new ForageMap.Patch(log, 212, -50, 261, 200))) {
            var map = new ForageMap();
            map.remember(log, 212, -50, 260, 100);
            var first = map.lead(log, 0, 0, 0, 0, 4096, 101);
            map.remember(log, next.x(), next.y(), next.z(), next.seen());
            map.retireLog(log, 212, -50, 260, 201);
            assertTrue(map.retired(first));
            assertFalse(map.retired(next));
            assertEquals(next, one(map.lead(log, 0, 0, 0, 0, 4096, 202)));
        }
    }

    @Test void cuttingSpruceDoesNotGiveTheSquareACooldownOrRetireFoliageOrOtherSpecies() {
        var map = new ForageMap();
        map.remember("spruce_leaves", 214, -47, 261, 60);
        map.remember("birch_log", 212, -50, 260, 65);
        map.remember("spruce_log", 212, -50, 260, 70);
        map.retireLog("spruce_log", 212, -50, 260, 71);
        var leaf = map.lead("spruce_log", 0, 0, 0, 0, 4096, 72, new ForageMap.Dispatch());
        assertEquals(new ForageMap.Patch("spruce_leaves", 214, -47, 261, 60), leaf);
        assertFalse(map.retired(leaf));
        assertEquals("birch_log", map.lead("birch_log", 0, 0, 0, 0, 4096, 72).item());
        map.remember("spruce_log", 213, -50, 260, 73);
        assertEquals("spruce_log", map.lead("spruce_log", 0, 0, 0, 0, 4096, 74).item());
    }

    @Test void detailsExpandPastTheYardAndSweepNewCountryUntilTheItemReturns() {
        var map = new ForageMap();
        String item = "spore_blossom";
        assertTrue(map.localFirst(item));
        for (int i = 0; i < 16; i++) {
            assertEquals(0f, map.offset(item));
            map.departed(item, i % 4);
            assertFalse(map.localFirst(item));
        }
        assertEquals(4096, map.reach(item));
        assertEquals(45f, map.offset(item));
        for (int i = 0; i < 4; i++) map.departed(item, i);
        assertEquals(22.5f, map.offset(item));
        assertTrue(map.localFirst("sand"));
        map.found(item);
        assertTrue(map.localFirst(item));
        assertEquals(0f, map.offset(item));
    }

    @Test void oneDirectionUntilDepartureThenRotateAcrossTheTeam() {
        var map = new ForageMap();
        assertEquals(3, map.heading("pink_tulip", -1));
        assertEquals(3, map.heading("pink_tulip", -1));
        map.departed("pink_tulip", 3);
        assertEquals(0, map.heading("pink_tulip", 2));
        assertEquals(2, map.heading("spruce_log", 2));
        map.departed("pink_tulip", 0);
        assertEquals(1, map.heading("pink_tulip", 3));
    }

    @Test void nobodyGoesTwiceAsFarBeforeAllFourDirectionsWereEmpty() {
        var map = new ForageMap();
        for (int i = 0; i < 4; i++) {
            assertEquals(256, map.reach("spruce_log"));
            map.departed("spruce_log", i);
        }
        assertEquals(512, map.reach("spruce_log"));
        assertEquals(256, map.reach("sand"));
        for (int i = 0; i < 40; i++) map.departed("spruce_log", i);
        assertEquals(MaterialTrip.RANGE, map.reach("spruce_log"));
        map.found("spruce_log");
        assertEquals(256, map.reach("spruce_log"));
    }

    @Test void seekExactSpeciesFirstThenNearbyHabitatWithoutRevivingAnEmptyPatch() {
        var map = new ForageMap();
        map.remember("oak_leaves", 3, 70, 0, 100);
        map.remember("spruce_log", 24, 70, 0, 100);
        map.remember("spruce_leaves", 36, 70, -8, 100);
        var best = map.lead("spruce_leaves", 0, 0, 0, 0, 96, 101);
        assertEquals(36, best.x());
        map.checked("spruce_leaves", best, 102);
        var tree = map.lead("spruce_leaves", 0, 0, 0, 0, 96, 103);
        assertEquals("spruce_log", tree.item());
        map.checked("spruce_leaves", tree, 104);
        assertNull(map.lead("spruce_leaves", 0, 0, 0, 0, 96, 105));
        assertEquals(best, map.lead("spruce_leaves", 0, 0, 0, 0, 96, 3000));
    }

    @Test void onlyANewerExactFloweringShrubCanOverrideACheckedMossHint() {
        var map = new ForageMap();
        String shrub = "flowering_azalea";
        map.remember("moss_carpet", 160, 64, 0, 100);
        var hint = map.lead(shrub, 0, 0, 0, 0, 256, 101);
        map.remember(shrub, 161, 64, 0, 150);
        map.checked(shrub, hint, 150);
        map.remember("flowering_azalea_leaves", 162, 68, 0, 151);
        assertFalse(map.sighted(shrub, 0, 0, 256, 152));
        map.remember(shrub, 163, 64, 0, 153);
        map.remember(shrub, 164, 64, 0, 154);
        assertFalse(map.sighted(shrub, 0, 0, 162, 155));
        assertEquals(new ForageMap.Patch(shrub, 163, 64, 0, 153), one(map.lead(shrub, 0, 0, 0, 0, 163, 155)));
        assertFalse(map.sighted(shrub, 0, 0, 256, 36154));
    }

    @Test void aLateMossCheckCannotShortenAnEarlierFailedShrubCheck() {
        var map = new ForageMap();
        String shrub = "flowering_azalea";
        map.remember("moss_block", 160, 64, 0, 100);
        var hint = map.lead(shrub, 0, 0, 0, 0, 256, 101);
        map.remember(shrub, 163, 65, 0, 200);
        var direct = map.lead(shrub, 0, 0, 0, 0, 256, 201);
        assertEquals(shrub, direct.item());
        map.checked(shrub, direct, 300);
        map.checked(shrub, hint, 350);
        map.remember(shrub, 164, 65, 0, 400);
        assertFalse(map.sighted(shrub, 0, 0, 256, 2699));
        assertTrue(map.sighted(shrub, 0, 0, 256, 2700));
        assertFalse(map.sighted(shrub, 0, 0, 160, 2749));
        assertTrue(map.sighted(shrub, 0, 0, 160, 2750));
    }

    @Test void relatedFlowerAndMossSightingsHelpButDoNotOutliveExpiryOrRange() {
        var map = new ForageMap();
        map.remember("red_tulip", -125, 73, 50, 220);
        map.remember("moss_block", 150, 73, 0, 220);
        map.remember("white_wool", 50, 73, 0, 220);
        assertEquals("red_tulip", map.lead("pink_tulip", 0, 0, 0, 0, 256, 221).item());
        assertEquals("moss_block", map.lead("flowering_azalea", 0, 0, 0, 0, 256, 221).item());
        assertNull(map.lead("flowering_azalea", 150, 0, 0, 0, 100, 221));
        assertNull(map.lead("white_wool", 0, 0, 0, 0, 256, 3900));
        assertNull(map.lead("azalea", 0, 0, 0, 0, 256, 36500));
    }

    @Test void aPlaceThatWasGivenUpIsLeftAloneAndTheNextOneTaken() {
        var map = new ForageMap();
        var notes = new GivenUpTrees();
        java.util.UUID athena = new java.util.UUID(0, 1), apollo = new java.util.UUID(0, 2), ares = new java.util.UUID(0, 3);
        map.remember("oak_log", 98, 70, 1, 10);
        map.remember("oak_log", 200, 64, 0, 10);
        java.util.function.Function<java.util.UUID, ForageMap.Patch> asks = who -> map.lead("oak_log", 0, 0, 0, 0, 256, 500, p -> notes.closed(new BlockPos(p.x(), 0, p.z()), 500, who, 24));
        assertEquals(98, asks.apply(athena).x());
        notes.add(ForageMap.square(98, 1), 400, athena);
        assertEquals(200, asks.apply(athena).x());
        assertEquals(98, asks.apply(apollo).x(), "one failure is not enough for the others");
        // Somebody sees the next tree of the same wood.
        map.remember("oak_log", 113, 72, 16, 420);
        assertEquals(200, asks.apply(athena).x());
        notes.add(ForageMap.square(113, 16), 450, apollo);
        assertEquals(200, asks.apply(ares).x());
    }

    /** One came home from a beach with nine of 105 sandstones, went there again for eleven, and again for one. */
    @Test void nobodyGoesAgainWhereThereWasNextToNothing() {
        var map = new ForageMap();
        map.remember("sandstone", 60, 64, 0, 100);
        map.remember("sandstone", 60, 64, 20, 100);
        map.remember("sandstone", 60, 64, 60, 100);
        map.remember("sand", 64, 64, 0, 100);
        map.spend("sandstone", new BlockPos(61, 63, 2), 200);
        assertEquals(60, map.lead("sandstone", 0, 0, 0, 0, 200, 300).z(), "what lies close to it is the same place");
        assertNotNull(map.lead("sand", 0, 0, 0, 0, 200, 300), "nobody has asked it for sand");
        map.spend("sandstone", new BlockPos(60, 64, 60), 400);
        assertFalse(map.sighted("sandstone", 0, 0, 200, 500), "nor the sand beside it, so somebody looks for another place");
        assertFalse(map.sighted("sandstone", 0, 0, 200, 20_000), "it does not grow back");
    }

    /** On seed 4 17 of a crew went to the same felled oaks 33 times, one after the other. */
    @Test void aFelledGroveIsClosedForEverybody() {
        var map = new ForageMap();
        map.remember("oak_log", 60, 70, 0, 100);
        map.remember("oak_leaves", 52, 74, 4, 100);
        map.remember("oak_log", 82, 70, 0, 100);
        map.spend("oak_log", new BlockPos(58, 64, 2), 200);
        assertEquals(82, map.lead("oak_log", 0, 0, 0, 0, 200, 300).x(), "the wood goes on behind it");
        map.remember("oak_leaves", 50, 74, 2, 400);
        map.spend("oak_log", new BlockPos(80, 64, 2), 500);
        assertFalse(map.sighted("oak_log", 0, 0, 200, 600), "nor for the leaves that still hang there, so the scouts go out");
        map.remember("oak_log", 58, 70, 90, 700);
        assertEquals(90, map.lead("oak_log", 0, 0, 0, 0, 200, 800).z());
    }

    @Test void aThirdOfALoadIsWorthAnotherWay() {
        assertTrue(MaterialTrip.little(1, 105, 16) && MaterialTrip.little(1, 9, 64) && MaterialTrip.little(4, 31, 64) && MaterialTrip.little(21, 420, 64));
        assertFalse(MaterialTrip.little(30, 54, 64) || MaterialTrip.little(2, 3, 64) || MaterialTrip.little(8, 20, 64));
        assertFalse(MaterialTrip.little(9, 105, 16) || MaterialTrip.little(36, 420, 64), "more than half a stack of sand is a load");
    }
}
