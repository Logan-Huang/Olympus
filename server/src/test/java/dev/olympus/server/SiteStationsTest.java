package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteStationsTest {
    private static final BlockPos FOOT = new BlockPos(6, -51, 7), TOP = FOOT.above(5);

    @Test void aReplacementCannotInheritOrReleaseSomeoneElsesSection() {
        var stations = new SiteStations(2);
        int first = stations.join(), second = stations.join();
        stations.keep(first, new int[]{0, 1}, 120);
        stations.keep(second, new int[]{1}, 130);
        stations.leave(first, new int[]{0, 1});
        int replacement = stations.join();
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
}
