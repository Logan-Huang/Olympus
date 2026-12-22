package dev.olympus.server;

import dev.olympus.server.HuntEthics.Candidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class HuntEthicsTest {
    private static Candidate wild(String species, double distance) {
        return new Candidate(species, true, true, true, distance);
    }

    @Test void keepsTheLastTwoWildAdultsOfASpecies() {
        var pair = List.of(wild("pig", 10), wild("pig", 12));
        assertEquals(-1, HuntEthics.choose(pair, 40));
        assertEquals("pig", HuntEthics.spared(pair, 40));
        var three = List.of(wild("pig", 10), wild("pig", 12), wild("pig", 14));
        assertEquals(0, HuntEthics.choose(three, 40));
        assertNull(HuntEthics.spared(three, 40));
        // Babies and penned or named animals are not wild breeding stock.
        var padded = List.of(wild("cow", 8), wild("cow", 9),
                new Candidate("cow", false, false, false, 5), new Candidate("cow", true, false, false, 6));
        assertEquals(-1, HuntEthics.choose(padded, 40));
        // Pigs stay; a third cow further away may be taken.
        var mixed = List.of(wild("pig", 5), wild("pig", 6), wild("cow", 30), wild("cow", 31), wild("cow", 33));
        assertEquals(2, HuntEthics.choose(mixed, 40));
    }

    @Test void neverPicksKeptOrIneligibleOrDistantAnimals() {
        var penned = new Candidate("cow", true, false, false, 4);
        var resting = new Candidate("cow", true, true, false, 5);
        var far = wild("cow", 60);
        var seen = List.of(penned, resting, far, wild("cow", 20), wild("cow", 21));
        assertEquals(3, HuntEthics.choose(seen, 40));
        assertEquals(-1, HuntEthics.choose(List.of(penned, resting, far, wild("cow", 70)), 40));
        assertEquals(-1, HuntEthics.choose(List.of(wild("horse", 3), wild("horse", 4), wild("horse", 5)), 40));
    }

    @Test void emptyHandedHunterCanCatchASingleWildAdultButStillPrefersASurplus() {
        var cow = wild("cow", 4);
        assertEquals(-1, HuntEthics.choose(List.of(cow), 40));
        assertEquals(0, HuntEthics.choose(List.of(cow), 40, true));
        assertEquals(-1, HuntEthics.choose(List.of(cow, wild("cow", 10)), 40, true));
        assertEquals(1, HuntEthics.choose(List.of(cow, wild("sheep", 20), wild("sheep", 21),
                wild("sheep", 22)), 40, true));
        assertEquals(-1, HuntEthics.choose(List.of(new Candidate("cow", true, false, false, 2),
                new Candidate("sheep", false, true, true, 4), new Candidate("pig", true, true, false, 1),
                wild("chicken", 44)), 40, true));
    }

    @Test void prefersMoreFoodPerKillAndStopsAtTwo() {
        var seen = List.of(wild("chicken", 6), wild("chicken", 7), wild("chicken", 8),
                wild("cow", 18), wild("cow", 19), wild("cow", 20));
        assertEquals(3, HuntEthics.choose(seen, 40));
        assertTrue(HuntEthics.another(0, 0));
        assertTrue(HuntEthics.another(1, 2));
        assertFalse(HuntEthics.another(1, 3));
        assertFalse(HuntEthics.another(2, 0));
    }

    @Test void daylightTripsWhenHungryNightOnlyWhenDesperateAndArmed() {
        assertTrue(HuntEthics.permit(true, 10, 20, false, true));
        assertFalse(HuntEthics.permit(true, 10, 20, true, false), "combat disabled");
        assertFalse(HuntEthics.permit(true, 18, 20, true, true), "not hungry");
        assertFalse(HuntEthics.permit(true, 10, 6, true, true), "too hurt");
        assertFalse(HuntEthics.permit(false, 10, 20, true, true), "night, merely hungry");
        assertFalse(HuntEthics.permit(false, 5, 20, false, true), "night, unarmed");
        assertTrue(HuntEthics.permit(false, 5, 20, true, true));
    }

    @Test void aPatientNobodyHelpedLooksForAnAnimalByDay() {
        assertTrue(HuntEthics.rescue(true, 17, 4.7f, true, 300));
        assertFalse(HuntEthics.rescue(true, 17, 4.7f, true, 299), "a helper may still come");
        assertFalse(HuntEthics.rescue(true, 17, 0.5f, true, 300), "the worst wounds wait longer");
        assertTrue(HuntEthics.rescue(true, 17, 0.5f, true, 1200));
        assertFalse(HuntEthics.rescue(false, 17, 4.7f, true, 5000), "never at night");
        assertFalse(HuntEthics.rescue(true, 18, 4.7f, true, 5000), "already healing");
        assertFalse(HuntEthics.rescue(true, 17, 4.7f, false, 5000), "combat disabled");
    }
}
