package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ClimbFootTest {
    @Test void everyFootThatIsNotAboveIsEitherNearOrBelow() {
        for (int rise = -12; rise <= 1; rise++) assertTrue(ClimbFoot.near(rise) != ClimbFoot.below(rise), "" + rise);
        assertFalse(ClimbFoot.near(2));
        assertFalse(ClimbFoot.below(2));
    }

    /** The eave of the lodge lies eight blocks over the yard. */
    @Test void theYardLiesBelowTheEave() {
        assertTrue(ClimbFoot.aloft(8, 0));
        assertTrue(ClimbFoot.below(-8));
        assertFalse(ClimbFoot.near(-8));
        assertFalse(ClimbFoot.aloft(3, 0));
    }
}
