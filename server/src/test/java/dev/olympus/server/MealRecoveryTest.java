package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class MealRecoveryTest {
    @Test void levelMealPassUsesTheHandoffPitchAtTheFailedFieldDistance() {
        var feet = new Vec3(4, -51, 7);
        var goal = feet.add(1.803931, 0, 0);
        var point = MealRun.tossPoint(feet, feet.y + 1.62, goal, false);
        assertEquals(0.46, (feet.y + 1.62 - point.y) / 1.803931, 1e-6);
        assertTrue(point.y > goal.y + 0.6);
        assertTrue(MealRun.tossPoint(feet, feet.y + 1.62, goal, true).y > point.y);
        var close = feet.add(0, 0, 1);
        assertEquals(close.add(0, 1.08, 0), MealRun.tossPoint(feet, feet.y + 1.62, close, false));
        var step = goal.add(0, .5, 0);
        assertEquals(step.add(0, .18, 0), MealRun.tossPoint(feet, feet.y + 1.62, step, true));
    }

    @Test void onlyOneConfirmedSelfPickupCanFundAnotherToss() {
        var sent = new MealRun.Receipt(1, 0, 5, 8);
        var returned = new MealRun.Receipt(1, 0, 6, 8);
        assertFalse(sent.delivered(returned));
        assertTrue(sent.canRetry(returned, false));
        assertFalse(returned.canRetry(new MealRun.Receipt(1, 0, 7, 8), true));
        var caught = new MealRun.Receipt(0, 1, 6, 9);
        assertTrue(returned.delivered(caught));
        assertFalse(returned.canRetry(caught, false));
        for (var ambiguous : List.of(sent, new MealRun.Receipt(0, 0, 5, 8), new MealRun.Receipt(1, 0, 7, 8),
                new MealRun.Receipt(1, 0, 6, 9), new MealRun.Receipt(1, 1, 6, 9),
                new MealRun.Receipt(0, 1, 5, 8), new MealRun.Receipt(0, 1, 6, 9))) {
            assertFalse(sent.canRetry(ambiguous, false));
            assertFalse(sent.delivered(ambiguous));
        }
    }

    @Test void aBusyDrawingCanOfferWorkToEveryFreeResident() {
        var roster = Roster.SLOTS.stream().map(slot -> new Agent(slot, slot)).toList();
        var volunteers = roster.subList(AgentManager.SITE_CREW, roster.size());
        var yard = new CrewBalance.Site(17 * 18, roster.size(), Map.of("spruce_log", 117),
                Map.of("spruce_log", 117), Map.of(), Map.of(CrewBalance.State.WORKING, AgentManager.SITE_CREW), false);
        var offers = CrewBalance.offers(List.of(yard), volunteers.stream()
                .map(a -> new CrewBalance.Free<>(a, Map.of(), new int[]{8})).toList());
        assertEquals(25, roster.size());
        assertEquals(20, offers.size(), "every non-core resident gets a site offer");
        var shifts = new SupplyRoster();
        assertFalse(AgentManager.kitchenOpen(3, shifts));
        assertTrue(AgentManager.kitchenOpen(roster.size(), shifts));
        var cook = volunteers.getFirst();
        shifts.start(cook, cook.id(), SupplyRoster.Duty.FOOD);
        assertFalse(AgentManager.kitchenOpen(roster.size(), shifts));
        shifts.finish(cook, cook.id());
        assertTrue(AgentManager.kitchenOpen(roster.size(), shifts));
    }

    @Test void aKitchenVolunteerCanCarryOakWhileTheSiteNeedsSpruceAndMangrove() {
        var yard = new CrewBalance.Site(17 * 18, 25, Map.of("spruce_log", 1),
                Map.of("spruce_log", 117, "mangrove_slab", 2), Map.of("spruce_log", 116), Map.of(), false);
        var reserve = AgentManager.kitchenReserve(List.of(yard));
        assertFalse(reserve.contains("oak_log"));
        assertEquals(Set.of("spruce_log", "mangrove_log", "mangrove_planks"), reserve);
    }

    @Test void nineteenHungryResidentsAndNoYardCookLeaveOneDistantVolunteer() {
        var residents = new java.util.ArrayList<AgentManager.Cook>();
        for (int i = 0; i < 25; i++) {
            var agent = new Agent(Roster.SLOTS.get(i), "bot" + (i + 1));
            residents.add(switch (agent.alias()) {
                case "bot7" -> new AgentManager.Cook(agent, 17.98f, 16, false);
                case "bot15", "bot18", "bot24" -> new AgentManager.Cook(agent, 20, 18, false);
                case "bot21", "bot23" -> new AgentManager.Cook(agent, 18, 15, false);
                case "bot5" -> new AgentManager.Cook(agent, 9.33f, 16, true);
                default -> new AgentManager.Cook(agent, 7, 8, true);
            });
        }
        assertEquals(19, residents.stream().filter(c -> MealPolicy.low(c.food(), c.health())).count());
        // The two builders and the resident surfacing are already occupied.
        var busy = Set.of("bot15", "bot18", "bot24");
        var free = residents.stream().filter(c -> !busy.contains(c.agent().alias())).toList();
        assertEquals(List.of(residents.get(6)), AgentManager.kitchenOrder(free));
        assertTrue(AgentManager.kitchenOrder(free.stream().filter(AgentManager.Cook::nearby).toList()).isEmpty());
    }

    @Test void aFreeYardCookStillGoesFirstAndDistantTurnsStayInOrder() {
        var first = new AgentManager.Cook(new Agent("Apollo", "First"), 14, 16, false);
        var second = new AgentManager.Cook(new Agent("Atlas", "Second"), 20, 20, false);
        var yard = new AgentManager.Cook(new Agent("Hermes", "Yard"), 14, 16, true);
        assertEquals(List.of(yard, first, second), AgentManager.kitchenOrder(List.of(first, yard, second)));
    }

    @Test void aDistantCookOnlyStartsAShortHarvestInDaylight() {
        var yard = new BlockPos(-47, 107, 12);
        assertFalse(AgentManager.localHarvest(6000, yard.north(64), yard));
        assertTrue(AgentManager.localHarvest(10999, yard.north(65), yard));
        assertFalse(AgentManager.localHarvest(11000, yard.north(228), yard));
        assertFalse(AgentManager.localHarvest(18000, yard.north(228), null));
        assertTrue(AgentManager.localHarvest(24000, yard.north(228), null));
    }

    @Test void theKitchenSparesOpenDeliveriesAndFuturePostsAcrossSites() {
        var yard = new CrewBalance.Site(80, 5, Map.of("glass_pane", 1, "oak_log", 2),
                Map.of("glass_pane", 1, "oak_log", 2, "bricks", 10), Map.of("oak_log", 2), Map.of(), false);
        var shed = new CrewBalance.Site(35, 3, Map.of(), Map.of("stripped_dark_oak_wood", 1), Map.of(), Map.of(), false);
        assertEquals(Set.of("glass_pane", "dark_oak_log", "dark_oak_wood", "stripped_dark_oak_wood"),
                AgentManager.kitchenReserve(List.of(yard, shed)));
    }

    @Test void aReturningCookAndThePatientShareOneCatchUpWindow() {
        var received = new java.util.ArrayList<RationMeeting>();
        assertNull(MealRun.shareWhenNear(null, null, 2));
        assertNull(MealRun.shareWhenNear(null, received::add, 52 * 52));
        assertNull(MealRun.shareWhenNear(null, received::add, 4.51 * 4.51));
        assertTrue(received.isEmpty());
        var donor = MealRun.shareWhenNear(null, received::add, 4.5 * 4.5);
        assertEquals(1, received.size());
        var patient = received.getFirst();
        assertSame(patient, donor);
        assertTrue(donor.offerCatchUp(20));
        assertSame(patient, MealRun.shareWhenNear(donor, received::add, 3 * 3));
        assertEquals(1, received.size());
        assertTrue(patient.catchingUp());
        assertTrue(donor.waitForCatch(21, false));
        assertFalse(donor.waitForCatch(22, true));
        assertFalse(patient.catchingUp());
    }

    @Test void briefCoverResetsEmergencyEligibilityWithoutRetryingTheSameBlockedRoute() {
        var requests = new MealRequests();
        var patient = new Agent("Demeter", "Recipient");
        var donor = new Agent("Hermes", "Donor");
        var other = new Agent("Atlas", "Other");
        assertTrue(requests.ready(patient, 1, true));
        requests.start(patient);
        requests.finish(patient, donor, 210, false);
        assertTrue(requests.overdue(patient, 210));
        assertFalse(requests.ready(patient, 211, false));
        assertTrue(requests.ready(patient, 231, true));
        assertFalse(requests.overdue(patient, 231));
        assertFalse(requests.canBring(donor, patient, 231));
        assertTrue(requests.canBring(other, patient, 231));
        assertTrue(requests.canBring(donor, patient, 410));
        requests.start(patient);
        requests.finish(patient, other, 260, true);
        assertTrue(requests.canBring(donor, patient, 261));
    }

    @Test void onlyAnActualFailedTripChangesThatResidentsNextBearing() {
        var requests = new MealRequests();
        var scout = new Agent("Hermes", "Hungry");
        var other = new Agent("Atlas", "Other");
        int initial = requests.tripBearing(scout), neighbour = requests.tripBearing(other);
        requests.tripFinished(scout, 1, false);
        assertEquals(initial, requests.tripBearing(scout));
        var tried = new java.util.HashSet<Integer>();
        for (int i = 0; i < Roster.SLOTS.size(); ++i) {
            assertTrue(tried.add(requests.tripBearing(scout)));
            requests.tripStarted(scout);
            requests.tripFinished(scout, i * 3601, false);
            assertEquals(neighbour, requests.tripBearing(other));
        }
        assertEquals(initial, requests.tripBearing(scout));
        requests.tripStarted(scout);
        requests.tripFinished(scout, 100000, false);
        assertNotEquals(initial, requests.tripBearing(scout));
        requests.tripStarted(scout);
        requests.tripFinished(scout, 104000, true);
        assertEquals(initial, requests.tripBearing(scout));
    }

    @Test void anExposedDistantWorkerCanApproachTheCrewInShortLegs() {
        var here = new BlockPos(-289, 109, -373);
        var yard = new BlockPos(-56, 94, 31);
        var leg = RecoverySearch.yardLeg(here, yard, true);
        assertNotNull(leg);
        assertEquals(48, Math.sqrt(here.distSqr(leg)), 1);
        assertEquals(here.getY(), leg.getY());
        assertTrue(leg.distSqr(yard) < here.distSqr(yard));
        assertNull(RecoverySearch.yardLeg(here, yard, false));
        assertNull(RecoverySearch.yardLeg(here, yard.below(2), true));
        assertNull(RecoverySearch.yardLeg(here, here.east(1024), true));
        assertEquals(yard, RecoverySearch.yardLeg(yard.east(150), yard, false));
    }

    @Test void aDonorWaitsForOneShortCloseApproach() {
        var meeting = new RationMeeting();
        assertFalse(meeting.catchingUp());
        assertTrue(meeting.offerCatchUp(20));
        assertTrue(meeting.waitForCatch(99, false));
        assertFalse(meeting.waitForCatch(100, false));
        assertFalse(meeting.catchingUp());
        assertFalse(meeting.offerCatchUp(101));
        var reached = new RationMeeting();
        assertTrue(reached.offerCatchUp(20));
        assertFalse(reached.waitForCatch(21, true));
        assertFalse(reached.catchingUp());
    }

    @Test void anOpenWoundThatCannotHealIsWorthAStop() {
        // Below 18 food nothing heals. Above it, or barely scratched, the work goes on.
        assertTrue(FieldMeal.needed(17, 13, 2, 0));
        assertTrue(FieldMeal.needed(17, 16, 1, 0));
        assertFalse(FieldMeal.needed(17, 17, 2, 0));
        assertFalse(FieldMeal.needed(18, 5, 2, 0));
        assertTrue(FieldMeal.needed(12, 20, 2, 0));
        assertFalse(FieldMeal.needed(12, 5, 0, 0), "nothing to cook");
        assertFalse(FieldMeal.needed(12, 5, 2, 1), "a meal is ready");
    }

    @Test void rawMeatWaitsForAMinuteBeforeItIsEatenForAWound() {
        assertTrue(MealPolicy.sore(17, 16));
        assertFalse(MealPolicy.sore(18, 14));
        assertFalse(MealPolicy.sore(17, 17));
        assertFalse(MealPolicy.endured(1199));
        assertTrue(MealPolicy.endured(1200));
    }

    @Test void aHealthyMinerCanUseAReserveBeforeStarving() {
        assertFalse(MealPolicy.stranded(3, 18, 599));
        assertTrue(MealPolicy.stranded(3, 18, 600));
        assertTrue(MealPolicy.stranded(6, 18, 600));
        assertFalse(MealPolicy.stranded(7, 18, 1200));
    }

    @Test void allowARescueWindowBeforeRiskingHungerAtSeventeen() {
        assertFalse(MealPolicy.stranded(17, 3, 599));
        assertTrue(MealPolicy.stranded(17, 3, 600));
        assertFalse(MealPolicy.stranded(18, 3, 600));
        assertFalse(MealPolicy.stranded(17, 7, 600));
    }

    @Test void repeatedFailedRoutesLeaveTimeForLocalForaging() {
        var first = MealPolicy.Miss.after(null, 40);
        assertFalse(first.ready(239));
        assertTrue(first.ready(240));
        var second = MealPolicy.Miss.after(first, 300);
        assertFalse(second.ready(699));
        assertTrue(second.ready(700));
        var third = MealPolicy.Miss.after(second, 720);
        var fourth = MealPolicy.Miss.after(third, 1560);
        assertEquals(1200, fourth.delay());
        assertEquals(200, MealPolicy.Miss.after(fourth, 4800).delay());
    }

    @Test void aRunNeedsAMealInThePackOrAReserve() {
        assertTrue(MealPolicy.runs(7, true, true));
        assertFalse(MealPolicy.runs(6, true, false), "vanilla stops a sprint at six");
        assertTrue(MealPolicy.runs(10, false, false));
        assertFalse(MealPolicy.runs(9, false, false));
        // Running alone never makes a traveller hungry enough to turn back.
        for (int food = 0; food <= 20; food++)
            if (MealPolicy.runs(food, false, true)) assertFalse(MealPolicy.low(food, 20), "food " + food);
    }
}
