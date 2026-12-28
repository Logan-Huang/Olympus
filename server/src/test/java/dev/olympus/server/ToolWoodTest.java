package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ToolWoodTest {
    @Test void twoDigTheStairByHandOnceEnoughAreOutForTheWood() {
        assertFalse(ToolWood.digs(false, 91, 3, 2, 0), "a third one goes for wood first");
        assertTrue(ToolWood.digs(false, 91, 3, 3, 0), "before the two who go in case somebody fails");
        assertTrue(ToolWood.digs(false, 91, 3, 5, 1));
        assertFalse(ToolWood.digs(false, 91, 3, 5, 2), "no more pits than a crew begins at once");
        assertTrue(ToolWood.digs(false, 20, 1, 5, 0));
        assertFalse(ToolWood.digs(false, 20, 1, 5, 1), "one hole for twenty stones");
        assertFalse(ToolWood.digs(true, 91, 3, 5, 0), "whoever has a pickaxe digs the stair as fast and the rock as well");
        assertFalse(ToolWood.digs(false, 3, 0, 1, 0), "for three stones nobody digs a stair ahead");
        assertFalse(ToolWood.digs(false, 91, 0, 0, 0), "without anybody out for wood no pickaxe ever comes");
    }

    @Test void anEmptyPackLacksThreeLogs() {
        assertEquals(3, ToolWood.logs(Map.of(), false), "nine boards with the bench");
        assertEquals(2, ToolWood.logs(Map.of(), true), "five boards beside a bench");
        assertEquals(2, ToolWood.logs(Map.of("crafting_table", 1), false));
    }

    @Test void whatIsInThePackCounts() {
        assertEquals(0, ToolWood.logs(Map.of("oak_log", 3), false));
        assertEquals(1, ToolWood.logs(Map.of("birch_log", 1, "oak_planks", 1), false));
        assertEquals(1, ToolWood.logs(Map.of("stick", 2), true));
        assertEquals(0, ToolWood.logs(Map.of("stick", 4, "spruce_planks", 3), true));
        assertEquals(3, ToolWood.logs(Map.of("cobblestone", 20), false), "stone needs a pickaxe first");
    }

    /** What lay in the packs at the lodge after 5,400 ticks, while eight walked to the trees for a pickaxe each. */
    private static final java.util.List<Map<String, Integer>> LODGE = java.util.List.of(Map.of("oak_planks", 52), Map.of("oak_planks", 40),
            Map.of("oak_planks", 24), Map.of("spruce_planks", 24, "cobblestone", 3), Map.of("oak_planks", 24), Map.of("oak_planks", 9), Map.of());

    @Test void nobodyFellsATreeForAPickaxeWithBoardsAtTheSite() {
        var none = java.util.List.<Map<String, Integer>>of();
        for (var own : java.util.List.<Map<String, Integer>>of(Map.of(), Map.of("oak_planks", 2), Map.of("stick", 1, "dirt", 40), Map.of("birch_log", 1))) {
            assertEquals(ToolWood.Way.GIFT, ToolWood.way(own, false, none, LODGE), "all of them are laying: " + own);
            assertEquals(ToolWood.Way.MATE, ToolWood.way(own, false, LODGE.subList(0, 2), LODGE), "who has the boards and nothing to do makes it: " + own);
        }
        for (var own : LODGE.subList(0, 6)) assertEquals(ToolWood.Way.MAKE, ToolWood.way(own, false, LODGE, LODGE));
    }

    @Test void aTreeOnlyWhenNoPackPaysForIt() {
        var few = java.util.List.of(Map.of("oak_planks", 6), Map.of("cobblestone", 40));
        assertEquals(ToolWood.Way.TREE, ToolWood.way(Map.of(), false, few, few), "nine boards with the bench");
        assertEquals(ToolWood.Way.GIFT, ToolWood.way(Map.of(), true, java.util.List.of(), few), "five beside one that stands");
        assertEquals(ToolWood.Way.GIFT, ToolWood.way(Map.of(), false, java.util.List.of(), java.util.List.of(Map.of("oak_log", 3))));
        assertEquals(ToolWood.Way.TREE, ToolWood.way(Map.of(), false, java.util.List.of(), java.util.List.of()), "the first one of an empty crew");
        assertEquals(9, ToolWood.boards(Map.of(), false));
        assertEquals(1, ToolWood.boards(Map.of("oak_log", 2), false));
    }

    @Test void threeLogsStayOutOfTheWall() {
        assertEquals(Map.of("oak_planks", 5), ToolWood.spare(Map.of("oak_log", 2, "oak_planks", 5)));
        assertEquals(Map.of("oak_log", 3), ToolWood.spare(Map.of("oak_log", 6)));
        assertEquals(Map.of("oak_log", 1, "cobblestone", 4), ToolWood.spare(Map.of("birch_log", 1, "oak_log", 3, "cobblestone", 4)));
        assertEquals(Map.of("dirt", 9), ToolWood.spare(Map.of("dirt", 9)));
        assertEquals(4, ToolWood.logs(Map.of("birch_log", 1, "oak_log", 3, "oak_planks", 8)));
    }

    @Test void onlyRockNeedsAPickaxe() {
        assertTrue(ToolWood.rock("cobblestone"));
        for (var item : new String[] {"sand", "dirt", "oak_log"}) assertFalse(ToolWood.rock(item), item);
    }

    /** What one craft after the other makes out of a pack. */
    private static java.util.List<String> crafts(Map<String, Integer> start, boolean bench) { return crafts(start, held -> ToolWood.step(held, bench)); }

    private static java.util.List<String> crafts(Map<String, Integer> start, java.util.function.Function<Map<String, Integer>, ToolWood.Step> next) {
        var held = new java.util.HashMap<>(start);
        var done = new java.util.ArrayList<String>();
        for (var step = next.apply(held); step != null && done.size() < 9; step = next.apply(held)) {
            done.add(step.recipe() + " " + step.times());
            switch (step.recipe()) {
                case "planks" -> { held.merge("oak_log", -step.times(), Integer::sum); held.merge("oak_planks", 4 * step.times(), Integer::sum); }
                case "sticks" -> { held.merge("oak_planks", -2 * step.times(), Integer::sum); held.merge("stick", 4 * step.times(), Integer::sum); }
                case "crafting_table" -> { held.merge("oak_planks", -4, Integer::sum); held.put("crafting_table", 1); }
                default -> { return done; }
            }
        }
        return done;
    }

    @Test void threeLogsBecomeAPickaxeInFourSteps() {
        assertEquals(java.util.List.of("planks 3", "sticks 1", "crafting_table 1", "wooden_pickaxe 1"), crafts(Map.of("oak_log", 3, "wooden_shovel", 1), false));
        assertEquals(java.util.List.of("planks 2", "sticks 1", "wooden_pickaxe 1"), crafts(Map.of("oak_log", 2), true));
        assertEquals(java.util.List.of("wooden_pickaxe 1"), crafts(Map.of("crafting_table", 1, "stick", 2, "oak_planks", 3), false));
        assertEquals(java.util.List.of(), crafts(Map.of("oak_log", 2), false), "nothing is begun that the wood does not pay for");
    }

    @Test void enoughWoodAlsoTakesTheBenchAndTheSticksToTheRock() {
        assertEquals(java.util.List.of("planks 3", "sticks 1", "crafting_table 1", "wooden_pickaxe 1"), crafts(Map.of("oak_log", 5, "wooden_shovel", 1), true), "the bench of the site stays there");
        assertEquals(java.util.List.of("sticks 1", "crafting_table 1", "wooden_pickaxe 1"), crafts(Map.of("stick", 2, "oak_planks", 9), true), "an axe has used up the first two sticks");
        assertEquals(java.util.List.of("wooden_pickaxe 1"), crafts(Map.of("stick", 2, "oak_planks", 8), true), "short of wood the wooden one will do");
        assertEquals(java.util.List.of("wooden_pickaxe 1"), crafts(Map.of("stick", 4, "crafting_table", 1, "oak_planks", 3), false));
        assertEquals(9, ToolWood.kit(Map.of()));
        assertEquals(0, ToolWood.kit(Map.of("birch_log", 2, "oak_planks", 1)));
    }

    @Test void twoLogsAtTheBenchOfTheSiteAreOneBoardShort() {
        assertEquals(1, ToolWood.bench(Map.of("wooden_pickaxe", 1, "stick", 2, "oak_planks", 3)));
        assertEquals(6, ToolWood.bench(Map.of("wooden_pickaxe", 1)));
        assertEquals(2, ToolWood.bench(Map.of("crafting_table", 1, "stick", 1)));
        assertEquals(0, ToolWood.bench(Map.of("crafting_table", 1, "stick", 2)));
        assertEquals(0, ToolWood.bench(Map.of("birch_log", 2)));
    }

    /** Three logs are twelve boards: three and one for the heads, four for eight sticks and four for the bench. */
    @Test void threeLogsPayForAShovelAsWell() {
        assertEquals(java.util.List.of("planks 3", "sticks 2", "crafting_table 1", "wooden_pickaxe 1"), crafts(Map.of("oak_log", 3), false));
        assertEquals(java.util.List.of("sticks 1", "wooden_pickaxe 1"), crafts(Map.of("stick", 4, "crafting_table", 1, "oak_planks", 6), false));
        assertTrue(ToolWood.shovel(Map.of("stick", 6, "crafting_table", 1, "oak_planks", 4)), "the last step makes both");
        assertFalse(ToolWood.shovel(Map.of("stick", 6, "crafting_table", 1, "oak_planks", 3)), "the pickaxe comes first");
        assertFalse(ToolWood.shovel(Map.of("stick", 4, "crafting_table", 1, "oak_planks", 5)), "and so do the sticks for the one of stone");
        assertFalse(ToolWood.shovel(Map.of("oak_log", 5, "stone_shovel", 1)), "one is enough");
        assertEquals(12, ToolWood.outfit(Map.of()));
        assertEquals(1, ToolWood.outfit(Map.of("birch_log", 2, "oak_planks", 3)));
    }

    @Test void theyStayOutOfTheWallAndOutOfGifts() {
        assertEquals(Map.of("oak_planks", 7), ToolWood.withoutKit(Map.of("crafting_table", 1, "stick", 2, "oak_planks", 7)));
        assertEquals(Map.of("crafting_table", 1, "stick", 3), ToolWood.withoutKit(Map.of("crafting_table", 2, "stick", 5)), "a second bench is for the house");
        assertEquals(Map.of("cobblestone", 3), ToolWood.withoutKit(Map.of("cobblestone", 3)));
        assertEquals(Map.of("oak_planks", 3), ToolWood.withoutKit(Map.of("stick", 2, "oak_planks", 7)), "the boards for the bench are kept as well");
        assertEquals(Map.of("oak_log", 1), ToolWood.withoutKit(Map.of("oak_planks", 3, "oak_log", 2)));
    }

    /** The house of the restart scene, with exactly its bill in three packs and no tree anywhere. */
    private static int rock(Map<String, Integer> stock) {
        var bill = Map.of("cobblestone", 77, "oak_planks", 68, "oak_log", 21, "oak_slab", 49);
        var book = java.util.List.of(new SchematicMaterials.Recipe("planks", SchematicMaterials.Kind.CRAFT, "oak_planks", 4, 0, 0, java.util.List.of(java.util.List.of("oak_log"))));
        return new SupplyPlan(Map.of(), bill, bill, new SupplyPlan.Stock(stock, stock, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0), 3,
                SchematicMaterials.routes(book, SchematicPlan.SOURCES, SchematicPlan.SKILLS), null).rock();
    }

    @Test void aCrewWithTheWholeBillMakesNoPickaxe() {
        assertEquals(0, rock(Map.of("cobblestone", 77, "oak_planks", 68, "oak_log", 21, "oak_slab", 49)));
        int flying = rock(Map.of("cobblestone", 76, "oak_planks", 68, "oak_log", 21, "oak_slab", 49));
        assertEquals(1, flying, "one stone is in no pack any more and not verified yet");
        assertFalse(ToolWood.early(flying));
        assertTrue(ToolWood.early(8));
    }

    @Test void nobodyCountsTheStoneBeforeTheCrewIsTogether() {
        int alone = rock(Map.of("cobblestone", 26, "oak_planks", 23, "oak_log", 7, "oak_slab", 17));
        assertEquals(51, alone, "two of three have not had their first turn");
        assertTrue(ToolWood.early(alone), "so only the time tells it from a crew without stone");
        var muster = new Muster();
        assertTrue(muster.waits(3, 1, 1000));
        assertTrue(muster.waits(3, 1, 1099));
        assertFalse(muster.waits(3, 1, 1100));
    }

    @Test void anAxePaysFromFourLogsOnAtTheBenchOfTheSite() {
        Map<String, Integer> none = Map.of(), handle = Map.of("stick", 2), table = Map.of("crafting_table", 1);
        assertFalse(ToolWood.axePays(3, none, true, false));
        assertTrue(ToolWood.axePays(4, none, true, false));
        assertFalse(ToolWood.axePays(6, none, false, false), "nine boards, and the bench is set up and packed again");
        assertTrue(ToolWood.axePays(7, none, false, false));
        assertTrue(ToolWood.axePays(6, table, false, false));
        assertFalse(ToolWood.axePays(3, handle, true, false), "90 ticks saved for 90 at the bench");
        assertFalse(ToolWood.axePays(10, none, true, true), "a mate loses the time, too");
        assertTrue(ToolWood.axePays(11, none, true, true));
        // The next way counts, too, but not for the last log of this one.
        assertTrue(ToolWood.axePays(ToolWood.axeLogs(3, 11), none, false, false));
        assertFalse(ToolWood.axePays(ToolWood.axeLogs(3, 0), none, false, false));
        assertFalse(ToolWood.axePays(ToolWood.axeLogs(1, 24), none, false, false));
    }

    @Test void stonesMakeABetterAxeBeforeALongLoad() {
        var stones = Map.of("cobblestone", 3, "stick", 2);
        assertFalse(ToolWood.stoneAxe(8, stones, true));
        assertTrue(ToolWood.stoneAxe(9, stones, true));
        assertFalse(ToolWood.stoneAxe(24, stones, false), "no boards for a bench");
        var boards = Map.of("cobblestone", 3, "oak_planks", 6);
        assertFalse(ToolWood.stoneAxe(12, boards, false));
        assertTrue(ToolWood.stoneAxe(24, boards, false));
        assertTrue(ToolWood.stoneAxe(12, boards, true));
        assertFalse(ToolWood.stoneAxe(24, Map.of("cobblestone", 2, "oak_planks", 6), true));
    }

    @Test void anAxeNeedsNoKitForTheRock() {
        assertEquals(java.util.List.of("planks 3", "sticks 1", "crafting_table 1", "wooden_axe 1"), crafts(Map.of("oak_log", 5), held -> ToolWood.axe(held, false)));
        assertEquals(java.util.List.of("planks 2", "sticks 1", "wooden_axe 1"), crafts(Map.of("oak_log", 5), held -> ToolWood.axe(held, true)));
        assertEquals(java.util.List.of("wooden_axe 1"), crafts(Map.of("oak_planks", 9, "stick", 2), held -> ToolWood.axe(held, true)));
        assertEquals(java.util.List.of(), crafts(Map.of("oak_log", 2), held -> ToolWood.axe(held, false)));
    }

    @Test void boardsFromAMateForAnAxeAreNotForTheWall() {
        assertEquals(Map.of("cobblestone", 4), ToolWood.withoutAxe(Map.of("oak_planks", 5, "cobblestone", 4)));
        assertEquals(Map.of("oak_planks", 3), ToolWood.withoutAxe(Map.of("oak_planks", 8)));
        assertEquals(Map.of("oak_planks", 5), ToolWood.withoutAxe(Map.of("oak_planks", 8, "stick", 2)));
        assertEquals(Map.of("oak_log", 1), ToolWood.withoutAxe(Map.of("oak_planks", 1, "oak_log", 2)), "one board and one log");
        assertEquals(Map.of("birch_log", 3), ToolWood.withoutAxe(Map.of("birch_log", 5)));
    }
}
