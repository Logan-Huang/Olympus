package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DistantMealTest {
    private final Agent hunter = new Agent("Daedalus", "Daedalus");
    private final MealRequests meals = new MealRequests();

    private void returned(String status, boolean empty) {
        assertTrue(meals.ready(hunter, 100, true));
        meals.start(hunter);
        meals.tripStarted(hunter);
        meals.huntEnded(hunter, 3809, status, empty);
    }

    @Test void theDistantOfferFallsNineTicksBeforeOrdinaryLocalForage() {
        int initial = meals.tripBearing(hunter);
        returned("failed", true);
        int bearing = meals.tripBearing(hunter);
        assertNotEquals(initial, bearing);
        assertFalse(meals.ready(hunter, 3820, true));
        var action = new Meal();
        assertSame(action, meals.beforeDeparture(hunter, 3820, 663, () -> action));
        assertNull(meals.beforeDeparture(hunter, 3820, 663, () -> fail("Second offer scanned twice")));
        meals.start(hunter);
        meals.finish(hunter, hunter, 3821, false);
        assertNull(meals.beforeDeparture(hunter, 3822, 663, () -> fail("Failed pickup renewed the exception")));
        assertFalse(meals.ready(hunter, 3840, true));
        assertTrue(meals.ready(hunter, 3841, true));
        assertEquals(bearing, meals.tripBearing(hunter));
    }

    @Test void blockedOrBareReturnsAllowImmediateRecruitmentAndPreserveOrdinaryRetry() {
        returned("failed", true);
        assertNull(meals.beforeDeparture(hunter, 3820, 663, () -> null));
        assertNull(meals.beforeDeparture(hunter, 3821, 663, () -> fail("No repeated look")));
        assertFalse(meals.ready(hunter, 3828, true));
        assertTrue(meals.ready(hunter, 3829, true));
    }

    @Test void aNearbyOfferAnotherResidentAndAnExpiredWindowDoNotSearch() {
        returned("failed", true);
        assertNull(meals.beforeDeparture(hunter, 3820, CrewStock.NEAR, () -> fail("Local offer")));
        assertNull(meals.beforeDeparture(new Agent("Atlas", "Atlas"), 3820, 663, () -> fail("Other worker")));
        assertNull(meals.beforeDeparture(hunter, 3829, 663, () -> fail("Ordinary forage resumed")));
    }

    @Test void noExceptionForCancellationSuccessOrFailureAwayFromHome() {
        for (String status : new String[]{"cancelled", "succeeded", "failed"}) {
            var requests = new MealRequests();
            requests.start(hunter);
            requests.tripStarted(hunter);
            requests.huntEnded(hunter, 3809, status, !status.equals("failed"));
            assertNull(requests.beforeDeparture(hunter, 3820, 663, () -> fail(status)));
        }
    }

    @Test void losingHungerEligibilityOrAcceptingOtherHelpClosesTheWindow() {
        returned("failed", true);
        assertFalse(meals.ready(hunter, 3810, false));
        assertNull(meals.beforeDeparture(hunter, 3820, 663, () -> fail("Lost request")));
        meals.start(hunter);
        meals.tripStarted(hunter);
        meals.huntEnded(hunter, 8000, "failed", true);
        meals.start(hunter);
        assertNull(meals.beforeDeparture(hunter, 8001, 663, () -> fail("Active handoff")));
    }
}
