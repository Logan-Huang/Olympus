package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeadStairTest {
    @Test void nobodyIsSentUpTheSameStairAgainRightAway() {
        var stair = new DeadStair();
        assertFalse(stair.near(208, 58, 138, 100), "nothing tried yet");
        stair.failed(100);
        assertTrue(stair.near(208, 58, 138, 105));
        assertTrue(stair.near(210, 60, 137, 1_000), "a few steps away it is the same stair");
        assertFalse(stair.near(208, 58, 150, 1_000), "from elsewhere it is worth a try");
        assertFalse(stair.near(208, 58, 138, 100 + DeadStair.REST), "and later on, too");
    }

    @Test void onlyASearchThatFoundNoWayOutCounts() {
        assertTrue(DeadStair.says("following the stairs home no visible way out at 208, 58, 138"));
        assertFalse(DeadStair.says("following the stairs home lost the haul route"));
        assertFalse(DeadStair.says("hauling mining supplies home no visible way out"));
    }
}
