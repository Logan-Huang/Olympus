package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MaterialTripTest {
    private static final BlockPos ORIGIN = new BlockPos(-65, 94, -2);
    private static final BlockPos FLOOR = new BlockPos(-47, 108, 12);
    private static final BlockPos DEPARTURE = new BlockPos(-48, 101, 27);
    private static SchematicBuild house;

    @BeforeAll static void setup() {
        ClickBench.start();
        house = site(ORIGIN, 13);
    }

    private static SchematicBuild site(BlockPos corner, int grade) {
        int area = 37 * 29;
        var cells = new short[area * (grade + 1)];
        cells[area * grade + area / 2] = 1;
        var model = new SchematicFile.Model("schem", 37, grade + 1, 29, List.of("minecraft:air", "minecraft:spruce_log"),
                cells, 1, 0, 0, 0, 1).withSections(null, grade);
        var plan = SchematicPlan.analyze("Studio-Site-return.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, corner, List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
    }

    @Test void onlyTheMatchingGradedOrderChangesTheReturn() {
        var claims = new Claims(null);
        var other = site(ORIGIN.west(80), 2);
        var flat = site(ORIGIN.east(80), 0);
        for (var build : List.of(other, flat, house)) claims.reserveYard(build, build.area());
        assertSame(house, MaterialTrip.timberSite(claims, ORIGIN));
        assertNull(MaterialTrip.timberSite(claims, flat.corner()));
        assertNull(MaterialTrip.timberSite(claims, ORIGIN.above()));
        claims.releaseYard(house);
        assertNull(MaterialTrip.timberSite(claims, ORIGIN));
    }

    @Test void aLoadedReturnNeedsTheWorkingFloorEvenWhenAlreadyBackAtDeparture() {
        var trail = new ArrayList<>(List.of(DEPARTURE, DEPARTURE.south(16)));
        for (var feet : List.of(DEPARTURE, FLOOR.below(13), FLOOR.below(2), FLOOR.above(2), FLOOR.east(7)))
            assertEquals(FLOOR, MaterialTrip.returnGoal(trail, feet, house, 56, 0));
        for (var feet : List.of(FLOOR, FLOOR.west(6).below(), FLOOR.north(5).above()))
            assertNull(MaterialTrip.returnGoal(trail, feet, house, 1, 4));
        assertNull(MaterialTrip.returnGoal(trail, DEPARTURE, house, 0, 0));
        assertNull(MaterialTrip.returnGoal(trail, DEPARTURE, null, 56, 0));
        assertEquals(DEPARTURE, trail.getFirst());
    }

    @Test void resumeAHaulFromTheEarlierLandingWithoutBacktrackingOrSkippingTheRidge() {
        var trail = new ArrayList<BlockPos>();
        for (int i = 0; i <= 128; i++) trail.add(DEPARTURE.south(i * 16));
        assertEquals(trail.get(127), MaterialTrip.returnGoal(trail, DEPARTURE.south(2048), house, 37, 0));
        var landing = trail.get(37);
        assertEquals(trail.get(127), MaterialTrip.returnGoal(trail, landing.below(3), house, 37, 0));
        assertEquals(trail.get(36), MaterialTrip.returnGoal(trail, landing.east(2), house, 37, 0));
        assertEquals(37, trail.size());
        assertEquals(trail.get(35), MaterialTrip.returnGoal(trail, landing, house, 37, 2));
        assertEquals(FLOOR, MaterialTrip.returnGoal(trail, landing, house, 37, 3));
        assertEquals(FLOOR, MaterialTrip.returnGoal(List.of(DEPARTURE), landing, house, 37, 0));
    }

    @Test void anEmptyScoutMustActuallyFailTwiceAndPaceInOnePocket() {
        var bank = new MaterialTrip.EmptyReturn();
        var low = new BlockPos(264, 63, 136);
        for (int tick = 1; tick < HoleWatch.Stay.PACING; tick++)
            bank.walking(low.offset(tick % 3 - 1, 0, -tick % 2), true);
        assertFalse(bank.stuck(2));
        bank.walking(low, true);
        assertFalse(bank.stuck(1));
        assertTrue(bank.stuck(2));
        bank.walking(low.above(), false); // a jump is not a landing
        assertTrue(bank.stuck(2));
        bank.walking(low.above(), true);
        assertFalse(bank.stuck(2));
    }

    @Test void aDetourPastTheBreadcrumbEarnsAnotherAttempt() {
        var bank = new MaterialTrip.EmptyReturn();
        for (int tick = 0; tick < HoleWatch.Stay.PACING; tick++) bank.walking(DEPARTURE, true);
        bank.walking(DEPARTURE.north(4), true);
        assertTrue(bank.stuck(2));
        bank.walking(DEPARTURE.north(5), true);
        assertFalse(bank.stuck(2));
    }
}
