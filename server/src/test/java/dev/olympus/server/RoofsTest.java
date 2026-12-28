package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class RoofsTest {
    private static final Roofs.House HOUSE = new Roofs.House(148, 202, 174, 216, 63);

    private static boolean leadsRound(double x, double y, double z, double goalX, double goalY, double goalZ) {
        return !Roofs.closed(List.of(HOUSE), x, y, z, goalX, goalY, goalZ).isEmpty();
    }

    @Test void theWayFromGroundToGroundLeadsRoundTheHouse() {
        assertTrue(leadsRound(178.5, 68, 221.5, 145.5, 68, 199.5), "from the bank to the other side");
        assertTrue(leadsRound(207.5, 68, 230.5, 161.5, 63, 209.5), "to the ground floor");
        assertFalse(leadsRound(300.5, 68, 221.5, 145.5, 68, 199.5), "far away");
    }

    @Test void whoeverIsUpThereOrHasToGetThereWalksOverIt() {
        assertFalse(leadsRound(160.5, 72, 210.5, 145.5, 68, 199.5));
        assertFalse(leadsRound(178.5, 68, 221.5, 160.5, 72, 210.5));
    }

    @Test void theStepsBeforeTheDoorAreNotTheHouse() {
        assertFalse(HOUSE.over(160.5, 65, 202.5));
        assertTrue(HOUSE.over(160.5, 66, 202.5));
        assertFalse(HOUSE.over(174.5, 71, 210.5), "the bank beside it");
        assertEquals(List.of(), Roofs.closed(List.of(), 0, 64, 0, 9, 64, 9));
    }

    @Test void theRoofOpensOnlyWhenEveryWayRoundLeadsBack() {
        var round = new Roofs.Round();
        assertTrue(round.look(0, () -> List.of(HOUSE), 178.5, 68, 221.5, 145.5, 68, 199.5));
        double back = Double.POSITIVE_INFINITY;
        // For a tick or two that happens on every search.
        for (int tick = 1; tick <= 4; tick++) assertFalse(round.opens(tick, false, back));
        assertFalse(round.opens(5, false, 30));
        for (int tick = 6; tick <= 9; tick++) assertFalse(round.opens(tick, false, back));
        assertTrue(round.opens(10, false, back));
        assertEquals(List.of(), round.closed());
        // It stays open for this walk, and nobody opens it twice.
        assertFalse(round.look(11, () -> List.of(HOUSE), 178.5, 68, 221.5, 145.5, 68, 199.5));
        assertFalse(round.opens(12, true, back));
    }

    @Test void aWalkThatGivesUpBesideAHouseTriesTheRoofFirst() {
        var round = new Roofs.Round();
        assertFalse(round.opens(1, true, 0), "no house in the way");
        round.look(2, () -> List.of(HOUSE), 178.5, 68, 221.5, 145.5, 68, 199.5);
        assertTrue(round.opens(3, true, 0));
    }
}
