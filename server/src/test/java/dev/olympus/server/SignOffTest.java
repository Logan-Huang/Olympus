package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SignOffTest {
    @Test void nobodyOnTheWayHomeHoldsTheHouse() {
        for (var way : new SignOff.Way[]{SignOff.Way.NONE, SignOff.Way.OTHER, SignOff.Way.ERRAND, SignOff.Way.KILN}) assertFalse(SignOff.holds(false, false, way), way.name());
    }

    @Test void theHouseWaitsForWorkAndForWhoeverIsShutInOrInADoor() {
        assertTrue(SignOff.holds(true, false, SignOff.Way.NONE));
        assertTrue(SignOff.holds(false, true, SignOff.Way.NONE));
        assertTrue(SignOff.holds(false, false, SignOff.Way.DOOR));
        assertTrue(SignOff.holds(false, false, SignOff.Way.CLIMB));
    }

    @Test void whoeverIsUpOnTheHouseComesDownAfterTheSignOff() {
        assertTrue(SignOff.goesOn(SignOff.DOWN, true, () -> false));
        assertFalse(SignOff.goesOn(SignOff.DOWN + 1, true, () -> true));
        assertTrue(SignOff.goesOn(SignOff.STEP, false, () -> true), "in the middle of a jump");
        assertFalse(SignOff.goesOn(1, false, () -> false));
        assertFalse(SignOff.goesOn(SignOff.STEP + 1, false, () -> true));
    }

    /** The feet of whoever steps off an edge are over the yard before the body falls. */
    @Test void aStepOffTheRoofIsTakenToItsEnd() {
        assertTrue(SignOff.up(0, 5, false));
        assertTrue(SignOff.up(1, 5, true));
        assertFalse(SignOff.up(1, 5, false), "on a bank beside the house");
        assertFalse(SignOff.up(0, 2, false));
        assertFalse(SignOff.up(1, 0, true), "down");
    }

    @Test void anErrandEndsWithTheLastBlock() {
        assertTrue(SignOff.ends(SignOff.Way.ERRAND, false, false, false, 0));
    }

    @Test void aWalkEndsOnceSomebodyHasSeenTheWholeHouse() {
        assertFalse(SignOff.ends(SignOff.Way.OTHER, false, true, false, SignOff.REST));
        assertTrue(SignOff.ends(SignOff.Way.OTHER, false, true, false, SignOff.REST + 1));
        assertTrue(SignOff.ends(SignOff.Way.OTHER, false, true, true, 0));
        assertFalse(SignOff.ends(SignOff.Way.OTHER, true, false, true, 900), "something still lies about");
        assertTrue(SignOff.ends(SignOff.Way.OTHER, true, true, false, 0), "shut in, where no walk opens the door");
    }

    @Test void aFurnaceIsLeftOnlyByWhoeverIsShutIn() {
        assertFalse(SignOff.ends(SignOff.Way.KILN, false, false, true, 900));
        assertTrue(SignOff.ends(SignOff.Way.KILN, true, false, false, 0));
        assertFalse(SignOff.ends(SignOff.Way.KILN, false, true, true, 900), "taken along after the sign-off");
    }

    @Test void nobodyIsStoppedInADoorOrOnTheWayDown() {
        for (var way : new SignOff.Way[]{SignOff.Way.NONE, SignOff.Way.DOOR, SignOff.Way.CLIMB}) assertFalse(SignOff.ends(way, true, true, true, 900), way.name());
    }
}
