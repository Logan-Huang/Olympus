package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StoneTripTest {
    private static StoneTrip.Promise after(int ticks, int stones, int pits) {
        var promise = new StoneTrip.Promise();
        run(promise, ticks, stones, pits);
        return promise;
    }
    private static void run(StoneTrip.Promise promise, int ticks, int stones, int pits) { for (int i = 0; i < ticks; i++) promise.tick(stones, pits); }

    @Test void nobodyReckonsWithSomebodyWhoHasDugNothingForAThousandTicks() {
        assertTrue(new StoneTrip.Promise().holds());
        assertTrue(after(StoneTrip.Promise.LATE, 0, 0).holds());
        var late = after(StoneTrip.Promise.LATE + 1, 0, 0);
        assertFalse(late.holds());
        run(late, 1, 3, 0);
        assertTrue(late.holds(), "the first stones are there");
        run(late, StoneTrip.Promise.LATE + 1, 3, 0);
        assertFalse(late.holds());
    }

    /** Three stones, and water in the pit. The other fifty came 2,100 ticks later. */
    @Test void aLostPitCountsForNothingUntilTheNextOneGivesStones() {
        var promise = after(500, 3, 0);
        run(promise, 1, 3, 1);
        assertFalse(promise.holds());
        run(promise, 300, 3, 1);
        assertFalse(promise.holds());
        // The lid takes two of them.
        run(promise, 10, 1, 1);
        assertFalse(promise.holds());
        run(promise, 1, 2, 1);
        assertTrue(promise.holds());
        run(promise, 1, 2, 2);
        assertFalse(promise.holds(), "the second one as well");
    }

    /** Two went to the cliff at the lake one after the other, and there was nothing to dig from its edge. */
    @Test void nobodyGoesToRockWhereAMateFoundNothing() {
        var pits = new StonePits();
        var home = new net.minecraft.core.BlockPos(159, 68, 198);
        var cliff = new net.minecraft.core.BlockPos(141, 64, 187);
        assertFalse(StoneTrip.open(home, null, at -> pits.isBare(at, 100)), "nobody has seen any");
        assertTrue(StoneTrip.open(home, cliff, at -> pits.isBare(at, 100)));
        assertFalse(StoneTrip.open(home, cliff.west(20), at -> pits.isBare(at, 100)), "too far for a few stones");
        pits.bare(cliff, 100);
        assertFalse(StoneTrip.open(home, cliff, at -> pits.isBare(at, 200)));
        assertTrue(StoneTrip.open(home, home.east(5), at -> pits.isBare(at, 200)));
    }

    /** The pond beside the lodge on seed 1: grass at 68, and rock at 64 in the bank, seen from the far side. */
    @Test void rockInTheBankOfAPondIsNotOpen() {
        var land = new LandMap();
        assertFalse(land.sunken(140, 64, 187, 69), "nobody has seen the ground there");
        land.seen(137, 62, 187, "water");
        assertFalse(land.sunken(140, 64, 187, 69));
        land.seen(141, 68, 186, "grass_block");
        assertTrue(land.sunken(140, 64, 187, 69));
        assertTrue(land.sunken(140, 64, 187, 66), "from the edge of the pond");
        assertFalse(land.sunken(140, 66, 187, 69), "a step down");
        // The hill to the north: the grass ends and the rock itself is the ground.
        land.seen(180, 73, 146, "stone");
        assertFalse(land.sunken(180, 72, 147, 74));
    }

    /** The meadow at 63 ends at a wall of rock with its edge at 80. */
    @Test void theFaceOfACliffIsOpenFromItsFoot() {
        var land = new LandMap();
        for (int x = 0; x < 4; x++) land.seen(x, 63, 0, "grass_block");
        land.seen(3, 80, 0, "stone");
        for (int y = 63; y <= 80; y++) assertFalse(land.sunken(3, y, 0, 64), "rock at " + y);
        // On a slope of one up for one along the rock that shows is under the feet of whoever goes over it.
        for (int x = 0; x < 16; x++) land.seen(20 + x, 63 + x, 0, "stone");
        for (int x = 0; x < 16; x++) assertFalse(land.sunken(20 + x, 63 + x, 0, 64 + x));
        assertFalse(land.sunken(35, 78, 0, 64), "from the foot of the slope");
        assertTrue(land.sunken(3, 70, 0, 81), "from the edge above nobody gets at the wall");
    }
}
