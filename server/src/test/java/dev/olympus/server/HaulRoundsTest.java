package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HaulRoundsTest {
    @Test void theSameLandingAgainAndAgainIsGivenUp() {
        var rounds = new HaulRounds();
        assertFalse(rounds.begins(0, 0, 0, 0));
        assertFalse(rounds.begins(1, 0, 0, 200));
        assertFalse(rounds.begins(0, 1, 2, 400));
        assertFalse(rounds.resting(500));
        assertTrue(rounds.begins(0, 0, 1, 600));
        assertTrue(rounds.resting(600));
        assertTrue(rounds.resting(600 + HaulRounds.REST - 1));
        assertFalse(rounds.resting(600 + HaulRounds.REST));
        assertFalse(rounds.begins(0, 0, 1, 7000), "Counts afresh after the rest");
    }

    @Test void aTripThatGetsSomewhereIsNotCounted() {
        var rounds = new HaulRounds();
        for (int i = 0; i < 20; i++) assertFalse(rounds.begins(0, i * 8, 0, i * 300));
    }

    @Test void tripsFarApartInTimeHaveNothingToDoWithEachOther() {
        var rounds = new HaulRounds();
        for (int i = 0; i < 20; i++) assertFalse(rounds.begins(0, 0, 0, i * HaulRounds.LATER));
    }
}
