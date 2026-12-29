package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteStationsTest {
    private static final BlockPos FOOT = new BlockPos(6, -51, 7), TOP = FOOT.above(5);

    @Test void aReplacementCannotInheritOrReleaseSomeoneElsesSection() {
        var stations = new SiteStations(2);
        int first = stations.claimant(), second = stations.claimant();
        stations.keep(first, new int[]{0, 1}, 120);
        stations.keep(second, new int[]{1}, 130);
        stations.leave(first, new int[]{0, 1});
        int replacement = stations.claimant();
        assertFalse(stations.others(replacement, 0, 40));
        assertTrue(stations.others(replacement, 1, 40));
        assertFalse(stations.others(second, 1, 40));
        stations.leave(replacement, new int[]{1});
        assertTrue(stations.others(first, 1, 129));
        assertFalse(stations.others(first, 1, 130));
    }

    /** The pillar that leads to a place counts as a change beside it, so the ban is set again once it stands. */
    @Test void aClimbThatGaveNothingIsNotRepeatedBecauseOfItsOwnPillar() {
        var stations = new SiteStations(1);
        stations.poor(TOP, 0);
        for (int y = 0; y < 5; y++) stations.changed(FOOT.above(y));
        assertFalse(stations.isPoor(TOP, 60));
        stations.poor(TOP, 60);
        assertTrue(stations.isPoor(TOP, 120));
        // A block laid near it is a reason to go up again.
        stations.changed(TOP.offset(-2, 0, -2));
        assertFalse(stations.isPoor(TOP, 121));
    }

    /** Helpers come and go. Whoever comes after one that has left does not get its cells, and the others keep their own. */
    @Test void theCellsOfABuilderStayWithItWhenAnotherOneLeaves() {
        var stations = new SiteStations(4);
        int first = stations.claimant(), second = stations.claimant();
        stations.keep(first, new int[]{0, 1}, 300);
        stations.keep(second, new int[]{2, 3}, 300);
        stations.leave(first, new int[]{0, 1});
        int third = stations.claimant();
        assertFalse(stations.others(second, 0, 10));
        assertFalse(stations.others(second, 2, 10));
        assertTrue(stations.others(third, 2, 10));
        assertFalse(stations.others(third, 2, 300));
    }

    @Test void theBeginningOfARowStaysFreeForTheFeet() {
        var stations = new SiteStations(2);
        int first = stations.claimant(), second = stations.claimant();
        stations.keepFeet(SiteStations.NOBODY, 0, 100, 160);
        assertTrue(stations.forFeet(first, 0, 120));
        assertFalse(stations.comes(first, 0, 120), "it is free to go there");
        stations.keepFeet(first, 0, 120, 400);
        assertTrue(stations.comes(second, 0, 130));
        assertFalse(stations.forFeet(first, 0, 130));
        stations.keepFeet(SiteStations.NOBODY, 0, 140, 200);
        assertTrue(stations.comes(second, 0, 300), "still kept for the one who comes");
        assertFalse(stations.forFeet(second, 0, 400));
        assertFalse(stations.forFeet(second, 1, 130));
    }

    @Test void aRowThatNobodyLaysDoesNotKeepTheRoofOpenForGood() {
        var stations = new SiteStations(1);
        int now = 1_000;
        for (; now < 1_000 + SiteStations.VACANT; now += 40) {
            stations.keepFeet(SiteStations.NOBODY, 0, now, now + 60);
            assertTrue(stations.forFeet(0, 0, now));
        }
        stations.keepFeet(SiteStations.NOBODY, 0, now, now + 60);
        assertFalse(stations.forFeet(0, 0, now));
    }
}
