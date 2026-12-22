package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MiningLanesTest {
    @Test void turnBackBeforeHundredsOfBlocksButKeepFreshWallsFirst() {
        assertEquals(0, MiningLanes.distanceCost(42,8,1,0));
        assertEquals(2, MiningLanes.distanceCost(120,0,1,0));
        assertEquals(1, MiningLanes.distanceCost(120,0,0,1));
        assertEquals(0, MiningLanes.distanceCost(120,8,-1,0));
        assertEquals(0, MiningLanes.distanceCost(-8,-120,0,1));
    }

    @Test void splitParallelMinersAtDepthWithoutAbandoningUsefulStairs() {
        var lanes = new MiningLanes();
        for (int x=180; x<=208; x++) lanes.report(x, -58, 63);
        int same = lanes.overlap(191,-58,63,1,0);
        int beside = lanes.overlap(191,-58,62,1,0);
        int crossing = lanes.overlap(191,-58,59,0,1);
        assertTrue(same > beside && beside > crossing && crossing > 0);
        assertEquals(0,lanes.overlap(191,-58,62,0,-1));
        assertEquals(0,lanes.overlap(191,-58,58,1,0));
        assertEquals(0,lanes.overlap(191,-53,63,1,0));
        for (int z=0; z<=16; z++) lanes.report(42,16,z);
        assertEquals(0,lanes.overlap(42,16,0,0,1));
    }
}
