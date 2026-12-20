package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Procurement.Kind;
import dev.olympus.server.Procurement.Site;
import dev.olympus.server.Procurement.Step;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ProcurementTest {
    private static List<Kind> kinds(List<Step> steps) { return steps.stream().map(Step::kind).toList(); }

    @Test void stonePickaxeFromAnEmptyPack() {
        var steps = Procurement.plan("stone_pickaxe", 1, List.of(), Site.NONE);
        var crafted = steps.stream().filter(s -> s.kind() == Kind.CRAFT).map(Step::item).toList();
        assertTrue(crafted.containsAll(List.of("planks", "sticks", "crafting_table", "wooden_pickaxe", "stone_pickaxe")),
                steps.toString());
        assertTrue(crafted.indexOf("crafting_table") < crafted.indexOf("wooden_pickaxe"), steps.toString());
        int quarry = steps.indexOf(new Step(Kind.QUARRY, "cobblestone", 3));
        assertTrue(quarry > steps.indexOf(new Step(Kind.CRAFT, "wooden_pickaxe", 1)), steps.toString());
        assertEquals(new Step(Kind.CRAFT, "stone_pickaxe", 1), steps.getLast());
        // The first action chops every log the order needs at once: 9 planks, so 3 logs.
        int logs = steps.stream().filter(s -> s.kind() == Kind.CHOP).mapToInt(Step::count).sum();
        assertEquals(3, logs, steps.toString());
        assertEquals(new Step(Kind.CHOP, ItemNames.LOGS, 3), Procurement.next("stone_pickaxe", 1, List.of(), Site.NONE));
        // With the logs carried, all twelve planks come from one visit to the grid.
        assertEquals(new Step(Kind.CRAFT, "planks", 3),
                Procurement.next("stone_pickaxe", 1, List.of(new Stack("oak_log", 3)), Site.NONE));
        assertEquals("chop wood, quarry stone and craft it", Procurement.summary(steps, 1));
    }

    @Test void stonePickaxeWithAWoodenOneSkipsTheWoodTier() {
        var steps = Procurement.plan("stone_pickaxe", 1,
                List.of(new Stack("wooden_pickaxe", 1), new Stack("stick", 2), new Stack("cobblestone", 5)),
                new Site(true, false, 1));
        assertEquals(List.of(new Step(Kind.CRAFT, "stone_pickaxe", 1)), steps);
    }

    @Test void oakPlanksNeedOakLogs() {
        var steps = Procurement.plan("oak_planks", 32, List.of(), Site.NONE);
        assertEquals(List.of(new Step(Kind.CHOP, "oak_log", 8), new Step(Kind.CRAFT, "planks", 8)), steps);
        // Birch logs in the pack are not oak.
        steps = Procurement.plan("oak_planks", 32, List.of(new Stack("birch_log", 20)), Site.NONE);
        assertEquals(new Step(Kind.CHOP, "oak_log", 8), steps.getFirst());
        steps = Procurement.plan("oak_planks", 32, List.of(new Stack("oak_log", 3), new Stack("oak_planks", 4)), Site.NONE);
        assertEquals(List.of(new Step(Kind.CHOP, "oak_log", 4), new Step(Kind.CRAFT, "planks", 7)), steps);
    }

    @Test void genericWoodTakesAnySpecies() {
        assertEquals(List.of(new Step(Kind.CHOP, ItemNames.LOGS, 16)), Procurement.plan(ItemNames.LOGS, 16, List.of(), Site.NONE));
        assertTrue(Procurement.plan(ItemNames.LOGS, 16, List.of(new Stack("spruce_log", 16)), Site.NONE).isEmpty());
        assertEquals(List.of(new Step(Kind.CRAFT, "planks", 2)),
                Procurement.plan(ItemNames.PLANKS, 8, List.of(new Stack("birch_log", 3)), Site.NONE));
    }

    @Test void torchesUseCharcoalWhenNoCoalIsCarried() {
        var steps = Procurement.plan("torch", 4, List.of(), Site.NONE);
        assertTrue(kinds(steps).contains(Kind.SMELT), steps.toString());
        assertEquals(new Step(Kind.CRAFT, "torch", 1), steps.getLast());
        assertEquals(List.of(new Step(Kind.CRAFT, "torch", 1)),
                Procurement.plan("torch", 4, List.of(new Stack("coal", 1), new Stack("stick", 1)), Site.NONE));
    }

    @Test void repliesSayWhatHappens() {
        assertEquals("go mining for diamonds", Procurement.summary(Procurement.plan("diamond", 3, List.of(), Site.NONE), 3));
        assertEquals("chop wood and craft them", Procurement.summary(Procurement.plan("oak_planks", 32, List.of(), Site.NONE), 32));
        assertEquals("chop wood", Procurement.summary(Procurement.plan(ItemNames.LOGS, 16, List.of(), Site.NONE), 16));
        assertEquals("chop wood, quarry stone, smelt charcoal and craft them",
                Procurement.summary(Procurement.plan("torch", 4, List.of(), Site.NONE), 4));
        assertEquals("chop wood, quarry stone, mine raw iron and smelt them",
                Procurement.summary(Procurement.plan("iron_ingot", 3, List.of(), Site.NONE), 3));
    }

    @Test void oresAreMined() {
        assertEquals(List.of(new Step(Kind.MINE, "diamond", 3)), Procurement.plan("diamond", 3, List.of(), Site.NONE));
        var iron = Procurement.plan("iron_ingot", 3, List.of(), Site.NONE);
        assertTrue(kinds(iron).containsAll(List.of(Kind.CHOP, Kind.QUARRY, Kind.MINE, Kind.SMELT)), iron.toString());
        assertTrue(iron.contains(new Step(Kind.MINE, "raw_iron", 3)), iron.toString());
        assertEquals(new Step(Kind.SMELT, "iron_ingot", 3), iron.getLast());
        // A stone pickaxe and a furnace in reach leave only the mining and the smelting.
        var ready = Procurement.plan("iron_ingot", 3, List.of(new Stack("stone_pickaxe", 1), new Stack("coal", 1)),
                new Site(false, true, 2));
        assertEquals(List.of(new Step(Kind.MINE, "raw_iron", 3), new Step(Kind.SMELT, "iron_ingot", 3)), ready);
    }

    @Test void smeltingCountsFuel() {
        var steps = Procurement.plan("stone", 8, List.of(new Stack("cobblestone", 8), new Stack("furnace", 1)), Site.NONE);
        // 8 items need 1600 ticks of heat: six planks from two logs.
        assertEquals(List.of(new Step(Kind.CHOP, ItemNames.LOGS, 2), new Step(Kind.CRAFT, "planks", 2),
                new Step(Kind.SMELT, "stone", 8)), steps);
    }

    @Test void unknownRoutesFailHonestly() {
        var none = Procurement.route("emerald");
        assertNotNull(none);
        assertEquals(Kind.FAIL, none.kind());
        assertNotNull(Procurement.route(ItemNames.FOOD));
        assertNull(Procurement.route("stone_pickaxe"));
        assertNull(Procurement.route("diamond"));
        assertNull(Procurement.route("oak_planks"));
        assertNull(Procurement.route("torch"));
        assertNull(Procurement.route("chest"));
        assertNull(Procurement.route("furnace"));
        assertNull(Procurement.route("iron_pickaxe"));
        assertNull(Procurement.route("bucket"));
        assertNull(Procurement.route("shield"));
    }

    @Test void largeOrdersStayBounded() {
        var steps = Procurement.plan("chest", 64, List.of(), Site.NONE);
        assertFalse(steps.isEmpty());
        assertTrue(steps.size() < 160, Integer.toString(steps.size()));
        assertNotEquals(Kind.FAIL, steps.getFirst().kind(), steps.getFirst().reason());
    }
}
