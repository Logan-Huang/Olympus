package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HoleDutyTest {
    @Test void theSiteLooksAfterItsBuilders() {
        assertTrue(HoleDuty.site(true, false, 0, false));
        assertTrue(HoleDuty.site(true, false, 5, false));
    }

    @Test void whoeverIsOutForSomethingIsAnybodyAsSoonAsTheWallIsBehind() {
        assertFalse(HoleDuty.site(true, true, 5, false));
        // Between the walls and up on a pillar the site has the better way.
        assertTrue(HoleDuty.site(true, true, 0, false));
        assertTrue(HoleDuty.site(true, true, 2, true));
    }

    @Test void farFromTheHouseTheSiteHasNoSay() {
        assertFalse(HoleDuty.site(false, false, 40, false));
        assertFalse(HoleDuty.site(false, true, 40, false));
        assertFalse(HoleDuty.site(false, false, 40, true));
    }
}
