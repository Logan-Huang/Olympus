package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class ClimbStepsTest {
    private static final Map<String, Integer> NONE = Map.of();
    private static final Map<String, String> SAWN = Map.of("oak_log", "oak_planks", "birch_log", "birch_planks", "spruce_log", "spruce_planks");

    private static ClimbSteps.Climb of(Map<String, Integer> ground, Map<String, Integer> wood, int height, Predicate<Map<String, Integer>> lends) {
        return ClimbSteps.of(ground, wood, SAWN, height, log -> 64, lends);
    }

    private static void saws(int planks, ClimbSteps.Climb climb) {
        assertFalse(climb.ready());
        assertEquals("oak_planks", climb.planks());
        assertEquals(planks, climb.cut());
        assertTrue(climb.steps().isEmpty());
    }

    @Test void twoLogsAreCutForAClimbOfSeven() {
        saws(8, of(NONE, Map.of("oak_log", 5), 7, taken -> taken.equals(Map.of("oak_log", 2, "oak_planks", -1))));
        saws(4, of(NONE, Map.of("oak_log", 5), 4, taken -> taken.equals(Map.of("oak_log", 1, "oak_planks", 0))));
    }

    @Test void aLogThatTheLastCellsTakeDoesNotGoUnderTheSaw() {
        var wood = Map.of("oak_log", 3);
        saws(4, ClimbSteps.of(NONE, wood, SAWN, 4, log -> 1, taken -> true));
        assertNull(ClimbSteps.of(NONE, wood, SAWN, 4, log -> 0, taken -> true));
        // Two would have to be cut, and one can be spared.
        assertNull(ClimbSteps.of(NONE, wood, SAWN, 7, log -> 1, taken -> true));
        // Whole ones come back with the pillar.
        assertEquals(java.util.List.of("oak_log", "oak_log"), ClimbSteps.of(NONE, wood, SAWN, 2, log -> 0, taken -> true).steps());
    }

    @Test void thenThePlanksCarryIt() {
        var climb = of(NONE, Map.of("oak_log", 3, "oak_planks", 8), 7, taken -> taken.equals(Map.of("oak_planks", 7)));
        assertTrue(climb.ready());
        assertEquals(java.util.Collections.nCopies(7, "oak_planks"), climb.steps());
    }

    @Test void planksOfThePackSaveALog() {
        saws(4, of(NONE, Map.of("oak_log", 5, "oak_planks", 3), 7, taken -> taken.equals(Map.of("oak_log", 1, "oak_planks", 3))));
    }

    @Test void planksOfTheHouseStayInThePack() {
        saws(8, of(NONE, Map.of("oak_log", 5, "oak_planks", 9), 7, taken -> taken.getOrDefault("oak_planks", 0) <= 0));
    }

    @Test void wholeLogsWhereTheHouseTakesThemAsTheyAre() {
        var climb = of(NONE, Map.of("oak_log", 8), 5, taken -> !taken.containsKey("oak_planks"));
        assertEquals(List.of("oak_log", "oak_log", "oak_log", "oak_log", "oak_log"), climb.steps());
    }

    @Test void tooLittleWoodIsNoClimb() {
        assertNull(of(NONE, Map.of("oak_log", 1), 5, taken -> true));
        assertNull(of(NONE, NONE, 5, taken -> true));
    }

    @Test void whatTheHouseNeedsStaysInThePack() {
        assertNull(of(NONE, Map.of("oak_log", 5), 5, taken -> taken.get("oak_log") < 2));
    }

    @Test void earthComesFirstThenRockThenWood() {
        var ground = new LinkedHashMap<String, Integer>();
        ground.put("dirt", 2);
        ground.put("cobblestone", 1);
        assertEquals(List.of("dirt", "dirt", "cobblestone", "oak_planks", "oak_planks"), of(ground, Map.of("oak_planks", 5), 5, taken -> taken.equals(Map.of("oak_planks", 2))).steps());
        assertEquals(List.of("dirt", "dirt", "cobblestone"), of(ground, NONE, 3, taken -> fail()).steps());
    }

    @Test void aPackThatOwesEarthHasNoneToSpare() {
        assertEquals(List.of("oak_planks"), of(Map.of("dirt", -3), Map.of("oak_planks", 2), 1, taken -> true).steps());
    }

    @Test void noTripStartsOnTopOfAColumn() {
        assertTrue(ClimbSteps.downFirst(true, false));
        assertFalse(ClimbSteps.downFirst(true, true), "what the hand makes up there needs no trip");
        assertFalse(ClimbSteps.downFirst(false, false), "nothing to go down");
    }

    @Test void theBlockForUpThereIsNoStep() {
        assertEquals(Map.of("dirt", 9, "oak_planks", 2), ClimbSteps.without(Map.of("dirt", 10, "oak_planks", 2), "dirt"));
        assertEquals(Map.of("dirt", 10, "oak_planks", 1), ClimbSteps.without(Map.of("dirt", 10, "oak_planks", 2), "oak_planks"), "a plank costs no step of earth");
        assertEquals(Map.of("dirt", 10), ClimbSteps.without(Map.of("dirt", 10), "cobblestone"));
        assertNull(of(ClimbSteps.without(Map.of("dirt", 10), "dirt"), NONE, 10, taken -> true), "ten blocks are nine steps and the block itself");
        assertEquals(10, of(ClimbSteps.without(Map.of("dirt", 11), "dirt"), NONE, 10, taken -> true).steps().size());
    }

    @Test void asksNineTimesAtMost() {
        var asked = new ArrayList<Map<String, Integer>>();
        var wood = Map.of("oak_log", 9, "birch_log", 8, "spruce_log", 7, "oak_planks", 3, "birch_planks", 2, "spruce_planks", 2);
        assertNull(of(NONE, wood, 6, taken -> { asked.add(taken); return false; }));
        assertTrue(asked.size() <= 9, asked.toString());
    }

    @Test void whoeverWalksOffTheirColumnIsOnTheGround() {
        var foot = new BlockPos(173, 65, 203);
        assertFalse(ClimbSteps.left(foot.above(), foot, true), "on top of it");
        assertTrue(ClimbSteps.left(new BlockPos(172, 64, 202), foot, false), "in the ditch beside it");
        assertTrue(ClimbSteps.left(foot.east(), foot, true), "on the floor of the house beside it");
        assertTrue(ClimbSteps.left(foot, foot, false), "somebody else took it away");
    }

    @Test void onTheHouseItIsStillTheWayDown() {
        var foot = new BlockPos(0, 64, 0);
        assertFalse(ClimbSteps.left(new BlockPos(9, 68, 0), foot, true), "along the wall");
        assertFalse(ClimbSteps.left(new BlockPos(2, 65, 1), foot, false), "a bank next to it");
        assertTrue(ClimbSteps.left(new BlockPos(3, 65, 0), foot, false), "off over the hill");
    }
}
