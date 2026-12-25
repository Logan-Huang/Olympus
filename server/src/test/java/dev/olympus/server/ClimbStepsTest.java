package dev.olympus.server;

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
        return ClimbSteps.of(ground, wood, SAWN, height, lends);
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

    @Test void asksNineTimesAtMost() {
        var asked = new ArrayList<Map<String, Integer>>();
        var wood = Map.of("oak_log", 9, "birch_log", 8, "spruce_log", 7, "oak_planks", 3, "birch_planks", 2, "spruce_planks", 2);
        assertNull(of(NONE, wood, 6, taken -> { asked.add(taken); return false; }));
        assertTrue(asked.size() <= 9, asked.toString());
    }
}
