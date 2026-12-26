package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpruceTripReportTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void unrelatedTripsSkipEvenTheBaselineReads() {
        for (String item : new String[]{"timber", "birch_log", "spruce_leaves", "moss_block"})
            assertNull(SpruceTripReport.start(null, item, true, true, false));
        assertNull(SpruceTripReport.start(null, "spruce_log", false, true, false));
        assertNull(SpruceTripReport.start(null, "spruce_log", true, false, false));
        assertNull(SpruceTripReport.start(null, "spruce_log", true, true, true));
    }

    private static OutcropSight.Find sight(Block block, int x, int z) {
        var pos = new BlockPos(x, 72, z);
        return new OutcropSight.Find(pos, block.defaultBlockState(), Vec3.atCenterOf(pos));
    }

    @Test void assignmentsAndLocalHandoffsRemainIndependentAcrossRetries() {
        var trip = new SpruceTripReport(19, 5);
        var leaf = new ForageMap.Patch("spruce_leaves", -8, 89, -1, 10);
        trip.report(leaf);
        trip.report(new ForageMap.Patch("spruce_log", -1, 64, -8, 500));
        trip.report(new ForageMap.Patch("spruce_leaves", 0, 89, -1, 510));
        trip.handoff(sight(Blocks.SPRUCE_LOG, -7, -4), leaf);
        trip.handoff(sight(Blocks.SPRUCE_LEAVES, -1, -8), leaf);
        trip.handoff(sight(Blocks.SPRUCE_LEAVES, -1, -9), leaf);
        trip.handoff(sight(Blocks.SPRUCE_LOG, -1, -2), null);
        trip.failedApproach();
        trip.failedApproach();
        trip.outOfRange(true);
        trip.outOfRange(false);
        trip.gathered(true, 0);
        trip.retired();
        trip.gathered(true, 0);
        trip.gatherRejected();
        trip.gathered(false, 0);
        trip.gatherRejected();
        trip.gathered(true, 4);
        assertEquals("reportSquares=2 repeatReports=1 untrackedReports=0 stemHandoffs=2 leafHandoffs=2 onReportSquare=2"
                + " failedApproaches=2 shortApproaches=1 heightRejects=1 gatherRejects=2"
                + " emptyBare=2 emptyOther=1 paidGathers=1 bareRetired=1 mined=5 picked=4", trip.finish(24, 9));
        assertNull(trip.finish(30, 10));
        trip.end(null, null, 0, 0); // A stop following a turn does not even reread the receipts.
    }

    @Test void anInterruptedHandoffDoesNotProveAnEmptySurveyOrAPickup() {
        var trip = new SpruceTripReport(1, 3);
        trip.handoff(sight(Blocks.SPRUCE_LOG, 0, 0), null);
        assertTrue(trip.finish(2, 3).endsWith("gatherRejects=0 emptyBare=0 emptyOther=0 paidGathers=0 bareRetired=0 mined=1 picked=0"));
    }

    @Test void distinctStorageIsBoundedAndNeverCountsOverflowAsARepeat() {
        var trip = new SpruceTripReport(0, 0);
        for (int i = 0; i < 12; i++) trip.report(new ForageMap.Patch("spruce_leaves", 0, 80, i * 8, i));
        trip.report(new ForageMap.Patch("spruce_log", 7, 65, 7, 30));
        assertTrue(trip.finish(0, 0).startsWith("reportSquares=8 repeatReports=1 untrackedReports=4 stemHandoffs=0 leafHandoffs=0 "));
    }
}
