package dev.olympus.server;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScoutMealRetryTest {
    private final Agent scout = new Agent("bot19", "bot19");
    private final MealRequests meals = new MealRequests();
    private final ConstructionJob.Approaches approaches = new ConstructionJob.Approaches();
    private final Map<String, Integer> pack = Map.of("clay_ball", 16, "sand", 6);

    private CrewBalance.Site site(int clay) {
        var bill = Map.of("bricks", 4);
        return new CrewBalance.Site(4, 25, bill, bill, Map.of("clay_ball", clay), Map.of(CrewBalance.State.WORKING, 1), false);
    }

    @Test void scoutRejoinKeepsTheFirstOfferFreeWithoutShorteningTheBlockedWalkCooldown() {
        assertTrue(meals.ready(scout, 50, true));
        approaches.failed(scout, 3577);
        int bearing = meals.tripBearing(scout);
        for (int tick = 3580; tick <= 4180; tick += 10) {
            int now = tick;
            assertTrue(meals.waitForCrew(scout, now, 3697, 12, 15.6f, true,
                    () -> MealRequests.recentApproach(scout, now, 111, approaches) && MealRequests.needsCarrier(site(0), pack)));
            assertEquals(now >= 4177, approaches.ready(scout, now));
        }
        assertTrue(meals.ready(scout, 4180, true));
        assertTrue(meals.overdue(scout, 4180));
        assertEquals(bearing, meals.tripBearing(scout));
        assertFalse(meals.waitForCrew(scout, 4220, 3697, 12, 15.6f, true,
                () -> MealRequests.recentApproach(scout, 4220, 111, approaches)));
    }

    @Test void aSecondBlockedShiftCannotRenewTheSameMealWait() {
        assertTrue(meals.waitForCrew(scout, 3580, 3697, 12, 15.6f, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 4190, 4307, 12, 15.6f, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 4297, 3697, 12, 15.6f, true, () -> true));
        meals.ready(scout, 4500, false);
        assertTrue(meals.ready(scout, 4900, true));
        assertTrue(meals.waitForCrew(scout, 5300, 5410, 12, 15.6f, true, () -> true));
    }

    @Test void lostReserveOrUrgencyReleasesImmediatelyAndRestockedCrewWithinOneReview() {
        assertTrue(meals.waitForCrew(scout, 3580, 3697, 12, 15.6f, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 3581, 3697, 11, 15.6f, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 3582, 3697, 6, 10, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 3583, 3697, 12, 13, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 3584, 3697, 12, 15.6f, false, () -> true));
        assertTrue(meals.waitForCrew(scout, 3599, 3697, 12, 15.6f, true, () -> fail("Repeated pack scan")));
        assertFalse(meals.waitForCrew(scout, 3600, 3697, 12, 15.6f, true, () -> MealRequests.needsCarrier(site(16), pack)));
    }

    @Test void spareRoomAndOtherWorkersOrSitesDoNotQualify() {
        var other = new Agent("Atlas", "Atlas");
        approaches.failed(scout, 3577);
        assertFalse(MealRequests.recentApproach(other, 3580, 111, approaches));
        assertFalse(MealRequests.recentApproach(scout, 3580, 111, new ConstructionJob.Approaches()));
        assertFalse(MealRequests.recentApproach(scout, 3580, CrewStock.NEAR, approaches));
        assertFalse(meals.waitForCrew(scout, 3580, 0, 12, 15.6f, true, () -> true));
        assertFalse(meals.waitForCrew(scout, 3697, 3697, 12, 15.6f, true, () -> true));
        assertTrue(site(0).room() > 0);
        assertFalse(MealRequests.needsCarrier(site(0), Map.of("sand", 6, "iron_ingot", 7)));
        assertTrue(MealRequests.needsCarrier(site(0), Map.of("bricks", 1)));
    }
}
