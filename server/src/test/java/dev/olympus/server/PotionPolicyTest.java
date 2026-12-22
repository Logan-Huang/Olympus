package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class PotionPolicyTest {
    @Test void lavaAlwaysCallsForFireResistanceUnlessItIsActive() {
        assertTrue(PotionPolicy.fire(true, false, 0, 20, 0));
        assertTrue(PotionPolicy.fire(true, false, 300, 20, PotionPolicy.STILL_ACTIVE));
        // Still covered: a second bottle would be wasted.
        assertFalse(PotionPolicy.fire(true, false, 300, 20, PotionPolicy.STILL_ACTIVE + 1));
    }

    @Test void aShortBurnIsWalkedOffButALongOneIsNot() {
        // Eight seconds of burning, the length a fire block or lava sets, is worth a bottle.
        assertTrue(PotionPolicy.fire(false, false, 160, 20, 0));
        assertTrue(PotionPolicy.fire(false, false, PotionPolicy.LONG_BURN, 20, 0));
        // A second or two left at full health is not.
        assertFalse(PotionPolicy.fire(false, false, 40, 20, 0));
        // The same short burn at low health is.
        assertTrue(PotionPolicy.fire(false, false, 40, 6, 0));
        assertFalse(PotionPolicy.fire(false, false, 0, 2, 0));
        // Water puts the fire out by itself.
        assertFalse(PotionPolicy.fire(false, true, 160, 4, 0));
    }

    @Test void healingWaitsForARealFightAndLowHealth() {
        assertFalse(PotionPolicy.heal(6, 20, false, 10, 0), "not in a fight");
        assertTrue(PotionPolicy.heal(6, 20, true, 20, 5));
        assertTrue(PotionPolicy.heal(8, 20, true, 17, 0));
        // Full food and saturation regenerate quickly: wait for six.
        assertFalse(PotionPolicy.heal(8, 20, true, 20, 5));
        assertFalse(PotionPolicy.heal(10, 20, true, 6, 0));
        // A small gap is never worth a bottle, even with a low maximum.
        assertFalse(PotionPolicy.heal(6, 8, true, 6, 0));
    }

    @Test void theBottleFitsTheGap() {
        assertEquals("strong_healing", PotionPolicy.healing(List.of("healing", "strong_healing"), 12));
        assertEquals("healing", PotionPolicy.healing(List.of("healing", "strong_healing"), 6));
        assertEquals("strong_healing", PotionPolicy.healing(List.of("strong_healing"), 5));
        assertEquals("healing", PotionPolicy.healing(List.of("healing"), 14));
        assertNull(PotionPolicy.healing(List.of("fire_resistance", "water"), 14));
        assertEquals(4, PotionPolicy.heals("healing"));
        assertEquals(8, PotionPolicy.heals("strong_healing"));
        assertEquals(0, PotionPolicy.heals("strength"));
    }

    @Test void longBottlesAreKeptForPlannedTrips() {
        var both = List.of("long_fire_resistance", "fire_resistance");
        assertEquals("fire_resistance", PotionPolicy.emergencyFire(both));
        assertEquals("long_fire_resistance", PotionPolicy.plannedFire(both));
        assertEquals("long_fire_resistance", PotionPolicy.emergencyFire(List.of("long_fire_resistance")));
        assertEquals("fire_resistance", PotionPolicy.plannedFire(List.of("fire_resistance")));
        assertNull(PotionPolicy.emergencyFire(List.of("awkward", "healing")));
        assertNull(PotionPolicy.plannedFire(List.of()));
    }

    @Test void aBossGetsTheStrongestStrength() {
        assertEquals("strong_strength", PotionPolicy.strength(List.of("strength", "strong_strength", "long_strength")));
        assertEquals("long_strength", PotionPolicy.strength(List.of("strength", "long_strength")));
        assertEquals("strength", PotionPolicy.strength(List.of("strength")));
        assertNull(PotionPolicy.strength(List.of("fire_resistance")));
    }

    @Test void aPlannedDrinkWaitsUntilTheEffectRunsLow() {
        assertTrue(PotionPolicy.covered(PotionPolicy.PLANNED_MARGIN));
        assertTrue(PotionPolicy.covered(Integer.MAX_VALUE));
        assertFalse(PotionPolicy.covered(PotionPolicy.PLANNED_MARGIN - 1));
        assertFalse(PotionPolicy.covered(0));
    }
}
