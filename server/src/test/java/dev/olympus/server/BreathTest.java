package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BreathTest {
    @Test void aRoofIsCutFiveTimesAsFastFromABlockUnderTheFeet() {
        // Stone, hardness 1.5, with a stone pickaxe and no enchantment.
        assertEquals(57, Breath.ticks(1.5, 4, true, 0.2, true), 1);
        assertEquals(282, Breath.ticks(1.5, 4, true, 0.2, false), 1);
        // By hand no breath is long enough for stone, but it is for earth.
        assertEquals(750, Breath.ticks(1.5, 1, false, 0.2, true), 1);
        assertEquals(75, Breath.ticks(0.5, 1, true, 0.2, true), 1);
        assertEquals(-1, Breath.ticks(-1, 8, true, 0.2, true), "bedrock");
    }

    @Test void oneStepIntoAFloodedShaftIsTakenBack() {
        // Athena: 25 blocks of water over the head, rock on top of them, and dry ground one step behind.
        assertEquals(Breath.Way.BACK, Breath.choose(-1, 7, 250));
    }

    @Test void underTheRoofThePickaxeIsNearerThanTheWayBack() {
        assertEquals(Breath.Way.CUT, Breath.choose(-1, 170, 67));
        // Without one the only way is back.
        assertEquals(Breath.Way.BACK, Breath.choose(-1, 170, 760));
    }

    @Test void nobodyLooksRoundWhileTheWayUpIsOpen() {
        var looks = new int[1];
        var there = new net.minecraft.core.BlockPos(3, 60, 0);
        java.util.function.UnaryOperator<net.minecraft.core.BlockPos> look = roof -> {
            looks[0]++;
            return there;
        };
        assertNull(Breath.beside(null, null, look), "open water above");
        assertEquals(0, looks[0]);
        assertNull(Breath.beside(null, there, look), "an opening of before does not outlive its roof");
        assertEquals(there, Breath.beside(there.above(), null, look));
        assertEquals(there, Breath.beside(there.above(), there, look));
        assertEquals(1, looks[0], "one look for one opening");
    }

    @Test void anOpeningBesideTheRoofComesFirst() {
        assertEquals(Breath.Way.ASIDE, Breath.choose(20, 170, 67));
        assertEquals(Breath.Way.UP, Breath.choose(-1, -1, -1), "nothing better is known");
        assertEquals(Breath.Way.CUT, Breath.choose(-1, -1, 760), "too long, but the only one");
    }

    /** bot23 held the jump key for five hundred ticks with a shoulder under a block, seven centimetres under the air. */
    @Test void upHasAnEndWhenTheEyesComeNoHigher() {
        assertEquals(-1, Breath.feel(Breath.NO_HIGHER - 1));
        assertEquals(0, Breath.feel(Breath.NO_HIGHER));
        var sides = new java.util.HashSet<Integer>();
        // A breath has 300 ticks. Every side gets its turn well before that.
        for (int tick = Breath.NO_HIGHER; tick < 200; tick++) sides.add(Breath.feel(tick));
        assertEquals(8, sides.size());
    }

    /** Daedalus had seven ticks to the air with 119 left, and laid four stones against the leak instead. */
    @Test void withHalfTheAirGoneTheNextBreathComesFirst() {
        assertTrue(Breath.first(true, 149, 300));
        assertFalse(Breath.first(true, 150, 300), "there is still time for a stone or two");
        assertFalse(Breath.first(false, 20, 300), "the head is out");
    }

    /** Persephone: the head under, the water up to the roof, the cut chosen, 221 ticks of air and two blocks of earth to stand on. */
    @Test void noStoneGoesAgainstALeakUnderARoofUntilTheHeadIsOut() {
        for (int air = 300; air > -20; air--) assertFalse(Breath.spares(true, true, air, 300));
        assertTrue(Breath.spares(false, true, 221, 300), "the head is out");
        // The way up is free: as before, until half the air is gone.
        assertTrue(Breath.spares(true, false, 221, 300));
        assertFalse(Breath.spares(true, false, 149, 300));
    }

    /** Artemis: afloat a fifth of a block over firm ground. Nothing can be set there, and nothing need be. */
    @Test void aFloorRightUnderTheFeetIsStoodOnForTheCut() {
        assertTrue(Breath.floor(false, 0, true));
        assertFalse(Breath.floor(false, 0, false), "open water below");
        assertFalse(Breath.floor(true, 0, true), "stands already");
        assertFalse(Breath.floor(false, 1, true), "a block has just been set");
    }
}
