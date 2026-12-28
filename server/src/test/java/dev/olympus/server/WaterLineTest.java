package dev.olympus.server;

import dev.olympus.server.WaterLine.Seen;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterLineTest {
    /** A look from a shore where the water begins one block on, with the far bank at this block. */
    private static WaterLine.End look(double goal, double turn, int bank) {
        return WaterLine.follow(1, WaterLine.near(goal), WaterLine.beyond(goal, turn), k -> k < bank ? Seen.WATER : Seen.BANK);
    }

    @Test void aGoalOnLandIsLookedAtAsFarAsTwoBlocksBehindIt() {
        for (double goal = 4; goal < 60; goal += 0.25) {
            int last = 0;
            for (int k = 1; k < goal + 2; k++) last = k;
            assertEquals(last, WaterLine.near(goal), "goal " + goal);
        }
        assertEquals(new WaterLine.End(Seen.BANK, 25, false), look(25.5, 0, 25));
        assertEquals(new WaterLine.End(Seen.BANK, 27, false), look(25.5, 0, 27));
    }

    /** At a lake on seed 2 the goal lay in the water and the bank 4 to 12 blocks behind it: 228 looks ended just behind the goal. */
    @Test void behindAGoalInTheWaterTheNextBankCounts() {
        assertEquals(new WaterLine.End(Seen.BANK, 35, true), look(25, 0, 35));
        assertEquals(new WaterLine.End(Seen.BANK, 48, true), look(25, 0, 48));
    }

    @Test void aBankFartherFromTheGoalThanThisOneDoesNot() {
        var end = look(25, 0, 49);
        assertEquals(Seen.WATER, end.seen());
        assertTrue(end.afloat());
        assertEquals(Seen.WATER, look(7, 0, 26).seen());
    }

    @Test void besideAGoalInTheWaterTheLookGoesOnAsLongAsItNearsTheGoal() {
        double turn = Math.toRadians(38);
        int last = WaterLine.beyond(25, turn);
        assertTrue(last > WaterLine.near(25), "the bank beside lies farther off than the goal");
        double off = Math.hypot(last * Math.cos(turn) - 25, last * Math.sin(turn));
        assertTrue(off < 25, "and still nearer to it, " + off);
        assertEquals(WaterLine.near(25), WaterLine.beyond(25, Math.toRadians(72)));
    }

    @Test void whatHidesOrClosesTheWaterEndsTheLook() {
        for (var seen : new Seen[]{Seen.WALL, Seen.CLOSED, Seen.HIDDEN, Seen.UNLOADED})
            assertEquals(new WaterLine.End(seen, 6, false), WaterLine.follow(1, 27, 48, k -> k == 6 ? seen : Seen.WATER));
    }

    @Test void aLookThatEndsBeforeTheGoalKnowsNothingAboutIt() {
        assertFalse(WaterLine.follow(1, WaterLine.near(80), WaterCrossing.REACH, k -> Seen.WATER).afloat());
        assertTrue(WaterLine.follow(1, WaterLine.near(30), WaterLine.beyond(30, 0), k -> Seen.WATER).afloat());
    }
}
