package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.olympus.server.AgentManager.KitchenPrep.*;
import static org.junit.jupiter.api.Assertions.*;

class FirstHouseKitchenTest {
    @BeforeAll static void start() { ClickBench.start(); }

    @Test void anEmergencyPortionAndOrdinaryProductionAreDifferentAtDawn() {
        // Two rotten flesh in a departing scout's pack. The nearby patient
        // qualifies for emergency food, but this is no ordinary meal stock.
        var pack = List.of(new ItemStack(Items.ROTTEN_FLESH, 2));
        assertTrue(MealPolicy.critical(7, 5.74f));
        assertEquals(-1, MealRun.ration(pack, true, false, ignored -> true));
        assertEquals(0, MealRun.ration(pack, false, true, ignored -> true));
        var shifts = new SupplyRoster();
        assertTrue(AgentManager.kitchenOpen(25, shifts));
        assertTrue(shifts.open(new SupplyRoster.Needs(25, 230, 2, 11, 595, 0, false), SupplyRoster.Duty.FOOD));
    }

    private final AgentManager.Cook yard = new AgentManager.Cook(new Agent("Demeter", "Near"), 20, 20, true);
    private final AgentManager.Cook baker = new AgentManager.Cook(new Agent("Hermes", "Far"), 20, 18, false);
    private final AgentManager.KitchenTurns turns = new AgentManager.KitchenTurns();
    private final AgentManager.Cook farmer = new AgentManager.Cook(new Agent("Apollo", "Field"), 14, 16, true, FIELD);
    private final AgentManager.Cook local = new AgentManager.Cook(new Agent("Atlas", "Bake"), 20, 20, true, MEAL);

    @Test void onlyAnOverdueUnansweredRequestJustifiesPriority() {
        var requests = new MealRequests();
        var patient = yard.agent();
        assertFalse(AgentManager.unanswered(requests, patient, 200));
        assertTrue(requests.ready(patient, 300, true));
        assertFalse(AgentManager.unanswered(requests, patient, 499));
        assertTrue(AgentManager.unanswered(requests, patient, 500));
        requests.start(patient);
        assertFalse(AgentManager.unanswered(requests, patient, 501));
        requests.finish(patient, baker.agent(), 510, false);
        assertFalse(AgentManager.unanswered(requests, patient, 529));
        assertTrue(AgentManager.unanswered(requests, patient, 530));
        requests.ready(patient, 531, false);
        assertFalse(AgentManager.unanswered(requests, patient, 531));
    }

    @Test void firstHouseFieldPriorityRequiresAFreeRememberedAisleAndSpaceForThePaidKit() {
        var work = new VillageWork();
        var feet = new BlockPos(13, 107, 52);
        var site = new RiversideGarden.Site(new BlockPos(13, 80, -14), Direction.NORTH, false);
        var pack = Map.of("birch_log", 5, "dirt", 2);
        java.util.function.BooleanSupplier available = () ->
                work.kitchenField(farmer.agent(), feet, feet, 300, site.center()::equals);
        assertEquals(SURVEY, AgentManager.kitchenPrep(pack, 34, available));
        var garden = work.gardenFor(yard.agent());
        garden.restore(site.plots().stream().map(p -> new FieldNotes.Point(p.getX(), p.getY(), p.getZ())).toList(), false);
        assertEquals(FIELD, AgentManager.kitchenPrep(pack, 34, available));
        assertEquals(FIELD, AgentManager.kitchenPrep(Map.of("oak_planks", 4), 4, available));
        assertEquals(FIELD, AgentManager.kitchenPrep(Map.of("crafting_table", 1), 3, available));
        assertEquals(SURVEY, AgentManager.kitchenPrep(pack, 3, available));
        assertEquals(SURVEY, AgentManager.kitchenPrep(Map.of(), 36, available));
        assertFalse(work.kitchenField(farmer.agent(), feet, feet, 300, ignored -> false));
        assertFalse(work.kitchenField(farmer.agent(), feet, feet.north(65), 300, ignored -> true));
        assertFalse(work.kitchenField(farmer.agent(), feet.above(14), feet, 300, ignored -> true));
        assertFalse(work.kitchenField(farmer.agent(), feet.south(60), feet, 300, ignored -> true));
        garden.dispatch(300);
        assertEquals(SURVEY, AgentManager.kitchenPrep(pack, 34, available));
    }

    @Test void daylightPrioritizesFoodAndThenTheEquippedVolunteerOverAnEmptyHand() {
        assertEquals(MEAL, AgentManager.kitchenPrep(Map.of("wheat", 3, "crafting_table", 1), 2, () -> false));
        assertEquals(MEAL, AgentManager.kitchenPrep(Map.of("chicken", 3, "coal", 1), 2, () -> false));
        assertEquals(SURVEY, AgentManager.kitchenPrep(Map.of("chicken", 3), 2, () -> false));
        assertNull(turns.select(List.of(), 199, true, a -> true));
        assertEquals(local, turns.select(List.of(yard, farmer, local), 200, true, a -> true));
        turns.surveyed(local.agent(), 200, true);
        turns.failed(local.agent(), 205);
        assertEquals(farmer, turns.select(List.of(yard, farmer, local), 240, true, a -> true));
        assertEquals(yard, turns.select(List.of(yard, farmer, local), 280, false, a -> true));
    }

    @Test void onlyOneHandWaitsAcrossOptionalLaunchesAndAMissReleasesIt() {
        assertTrue(turns.check(200));
        assertEquals(yard, turns.select(List.of(yard), 200, true, a -> true));
        turns.surveyed(yard.agent(), 200, false);
        var candidates = List.of(baker, farmer, local);
        assertTrue(turns.check(220));
        assertNull(turns.select(candidates, 220, true, a -> true));
        assertEquals(local.agent(), turns.waiting(220));
        var volunteers = List.of(baker.agent(), farmer.agent(), local.agent());
        for (int launch = 0; launch < 3; launch++) {
            if (launch > 0) assertFalse(turns.check(220));
            var free = new HashSet<>(volunteers);
            var able = new HashSet<>(volunteers);
            var wanted = new HashSet<Agent>();
            turns.deferRecruitment(220, free, able, wanted);
            assertEquals(new HashSet<>(volunteers.subList(0, 2)), free);
            assertEquals(free, able);
            assertEquals(java.util.Set.of(local.agent()), wanted);
        }
        assertTrue(turns.check(240));
        assertEquals(local, turns.select(candidates, 240, true, a -> true));
        turns.surveyed(local.agent(), 240, false);
        assertNull(turns.waiting(240));
        assertTrue(turns.check(260));
        assertNull(turns.select(List.of(local), 260, true, a -> true));
        assertNull(turns.waiting(260));
        assertNull(turns.select(List.of(local), 439, true, a -> true));
        assertEquals(local, turns.select(List.of(local), 440, true, a -> true));
    }

    @Test void noHoldForNightfallUnsafeFootingOrLostEligibility() {
        assertTrue(turns.begin(100));
        assertTrue(turns.check(110));
        assertNull(turns.select(List.of(farmer, local), 110, true, a -> true));
        assertEquals(local.agent(), turns.waiting(110));
        assertTrue(turns.check(120));
        assertNull(turns.select(List.of(farmer), 120, true, a -> false));
        assertNull(turns.waiting(120));
        assertTrue(turns.check(130));
        assertNull(turns.select(List.of(local), 130, false, a -> true));
        assertNull(turns.waiting(130));
        assertEquals(baker, turns.select(List.of(baker), 140, true, a -> true));
    }

    @Test void theEquippedBakerGetsTheNextSurveyAfterAnEmptyYard() {
        var roster = List.of(baker.agent(), yard.agent());
        var free = Map.of(yard.agent(), yard, baker.agent(), baker);
        var pantry = List.of(new ItemStack(Items.WHEAT, 6), new ItemStack(Items.CRAFTING_TABLE));
        assertEquals(2, MealRequests.loaves(pantry, 2));
        assertTrue(CraftPlan.prepare("bread", 2, 3, pantry.stream().map(MenuActions::read).toList()).isPresent());
        assertTrue(turns.begin(100));
        assertEquals(yard, turns.order(roster, free, 100).getFirst());
        assertEquals(VillageWork.FieldWork.NONE, VillageWork.fieldWork(0, 0, false, false, false));
        turns.surveyed(yard.agent(), 100, false);
        assertFalse(turns.begin(100));
        assertFalse(turns.begin(139));
        assertTrue(turns.begin(140));
        assertEquals(List.of(baker, yard), turns.order(roster, free, 140));
    }

    @Test void quietExpiryRestoresYardPreferenceAndRotationStillRequiresFitness() {
        var hurt = new AgentManager.Cook(new Agent("Atlas", "Hurt"), 13, 20, false);
        var hungry = new AgentManager.Cook(new Agent("Apollo", "Hungry"), 20, 15, true);
        var roster = List.of(yard.agent(), hurt.agent(), hungry.agent(), baker.agent());
        var free = Map.of(yard.agent(), yard, hurt.agent(), hurt, hungry.agent(), hungry, baker.agent(), baker);
        turns.surveyed(yard.agent(), 100, false);
        assertEquals(List.of(baker, yard), turns.order(roster, free, 299));
        assertEquals(List.of(yard, baker), turns.order(roster, free, 300));
    }

    @Test void aSuccessfulSurveyKeepsOrRestoresThePreferredYardTurn() {
        var other = new AgentManager.Cook(new Agent("Atlas", "Other"), 14, 16, false);
        var roster = List.of(yard.agent(), baker.agent(), other.agent());
        var free = Map.of(yard.agent(), yard, baker.agent(), baker, other.agent(), other);
        turns.surveyed(yard.agent(), 100, false);
        turns.surveyed(baker.agent(), 140, true);
        assertEquals(yard, turns.order(roster, free, 180).getFirst());
        turns.surveyed(yard.agent(), 180, true);
        assertEquals(yard, turns.order(roster, free, 220).getFirst());
    }

    @Test void repeatedMissesReachEveryFreeResidentEvenAcrossSeveralExpiryWindows() {
        var roster = Roster.SLOTS.stream().map(slot -> new Agent(slot, slot)).toList();
        var free = new LinkedHashMap<Agent, AgentManager.Cook>();
        for (var agent : roster) free.put(agent, new AgentManager.Cook(agent, 20, 20, agent != roster.getLast(),
                agent == roster.getLast() ? SURVEY : FIELD));
        int tick = 0;
        for (var agent : roster) {
            assertTrue(turns.check(tick));
            var next = turns.select(turns.order(roster, free, tick), tick, true, a -> true);
            assertEquals(agent, next.agent());
            turns.surveyed(next.agent(), tick, false);
            tick += 40;
        }
        assertEquals(roster.getFirst(), turns.order(roster, free, tick).getFirst().agent());
    }
}
