package dev.olympus.server;

import dev.olympus.server.MachineLayout.Action;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.MachineParts.Part;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class MachineLayoutTest {
    private record Cell(int x, int y, int z) {}

    @Test void fabricatesInDependencyOrderWithoutMutatingOriginalStacks() {
        var inventory = new ArrayList<>(Collections.nCopies(36, Stack.EMPTY));
        inventory.set(0, new Stack("oak_log", 10));
        inventory.set(1, new Stack("iron_ingot", 15));
        inventory.set(2, new Stack("cobblestone", 8));
        inventory.set(3, new Stack("stone", 6));
        inventory.set(4, new Stack("redstone", 10));
        inventory.set(5, new Stack("quartz", 1));
        inventory.set(6, new Stack("glowstone", 1));
        var bill = MachineLayout.smelter().stock();
        var plan = MachineParts.prepare(bill, inventory).orElseThrow();
        var parts = plan.stream().map(MachineParts.Batch::part).toList();
        assertTrue(parts.indexOf(Part.CHEST) < parts.indexOf(Part.HOPPER));
        assertTrue(parts.indexOf(Part.REDSTONE_TORCH) < parts.indexOf(Part.COMPARATOR));
        assertEquals(3, plan.get(parts.indexOf(Part.HOPPER)).times());
        assertEquals(5, plan.get(parts.indexOf(Part.REDSTONE_TORCH)).times());
        assertEquals(10, inventory.getFirst().count());
        for (var quartz : List.of(Stack.EMPTY, new Stack("reserved:minecraft:quartz", 1))) {
            inventory.set(5, quartz);
            assertTrue(MachineParts.prepare(bill, inventory).isEmpty());
            assertEquals(15, inventory.get(1).count());
        }
        assertFalse(CraftPlan.recipes().contains("hopper"));
        assertFalse(CraftPlan.materials().contains("comparator"));
    }

    @Test void noRareItemsAreManufacturedByTheCollector() {
        var inventory = new ArrayList<>(Collections.nCopies(36, Stack.EMPTY));
        inventory.set(0, new Stack("oak_log", 9));
        inventory.set(1, new Stack("iron_ingot", 5));
        inventory.set(2, new Stack("cobblestone", 12));
        inventory.set(3, new Stack("soul_sand", 1));
        inventory.set(4, new Stack("turtle_egg", 1));
        var bill = MachineLayout.collector(true).stock();
        assertTrue(MachineParts.prepare(bill, inventory).isEmpty());
        inventory.set(5, new Stack("wither_rose", 1));
        assertTrue(MachineParts.prepare(bill, inventory).isPresent());
        inventory.set(4, Stack.EMPTY);
        assertTrue(MachineParts.prepare(bill, inventory).isEmpty());
    }

    @Test void separateSmelterPortsAndIndicator() {
        var plan = MachineLayout.smelter();
        assertEquals(Map.of("furnace", 1, "barrel", 1, "hopper", 3, "comparator", 1,
                "repeater", 1, "redstone_lamp", 1), plan.stock());
        assertFalse(plan.steps().stream().anyMatch(s -> s.action() == Action.CUT));
        checkGeometry(plan);
    }

    @Test void onlyGoldNeedsTwoShallowCuts() {
        var gold = MachineLayout.collector(true);
        var mob = MachineLayout.collector(false);
        assertEquals(2, gold.steps().stream().filter(s -> s.action() == Action.CUT).count());
        assertFalse(mob.steps().stream().anyMatch(s -> s.action() == Action.CUT));
        assertEquals(1, gold.stock().get("wither_rose"));
        assertEquals(1, gold.stock().get("soul_sand"));
        assertFalse(gold.stock().containsKey("soul_campfire"));
        assertEquals(1, mob.stock().get("soul_campfire"));
        for (var farm : new MachineLayout[]{gold, mob}) {
            assertEquals(12, farm.stock().get("cobblestone"));
            assertEquals("turtle_egg", farm.steps().getLast().item());
            assertEquals(1, farm.steps().stream().filter(s -> s.action() == Action.OPEN).count());
            checkGeometry(farm);
        }
    }

    private static void checkGeometry(MachineLayout layout) {
        var placed = new HashSet<Cell>();
        var holes = new HashSet<Cell>();
        Cell stance = null;
        for (var step : layout.steps()) {
            var at = new Cell(step.x(), step.y(), step.z());
            switch (step.action()) {
                case WALK -> {
                    assertFalse(placed.contains(at));
                    stance = at;
                }
                case CUT -> {
                    assertEquals(-1, at.y);
                    assertTrue(holes.add(at));
                }
                case PLACE -> {
                    assertNotNull(stance);
                    assertTrue(placed.add(at));
                    assertFalse(step.x() == stance.x && step.z() == stance.z);
                    if (at.y < 0) assertTrue(holes.remove(at));
                }
                case OPEN -> assertTrue(placed.contains(at));
            }
        }
        assertTrue(holes.isEmpty());
        assertEquals(placed.size(), layout.stock().values().stream().mapToInt(Integer::intValue).sum());
    }
}
