package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;
import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class HouseTimberTest {
    @Test void aSupplyRunAsksForActualBoardsAfterPreservingThePosts() {
        var cost = Map.of("oak_log", 3, "oak_planks", 10);
        var inventory = List.of(new CraftPlan.Stack("oak_log", 4), new CraftPlan.Stack("birch_planks", 3));
        var bill = HouseTimber.reserve(cost, inventory, false);
        assertEquals(1, bill.logs());
        assertEquals(3, bill.boardShortage(cost, inventory));
        var postOnly = Map.of("oak_log", 5);
        assertEquals(0, HouseTimber.reserve(postOnly, inventory, false).boardShortage(postOnly, inventory));
    }

    @Test void aBilledDepressionAndTwoIndependentRoofSlopesUseRealBatches() {
        var plan = Blueprint.house("medieval", 5, 5, "oak", -1)
                .onFootings(List.of(new Block(2, -1, 0, "oak_planks", Role.FOUNDATION)));
        var layout = new BuildLayout(plan, false);
        assertEquals(77, plan.blocks().size());
        assertEquals(5, HouseTimber.reserve(layout.cost(0), List.of(), true).logs());
        assertEquals(new HouseTimber(18, 8, 1, 1, 2, 0, 0, false, false),
                HouseTimber.reserve(layout.cost(1), List.of(), false));
        assertEquals(new HouseTimber(20, 10, 1, 1, 2, 1, 0, false, false),
                HouseTimber.reserve(layout.cost(2), List.of(), false));
        assertEquals(5, layout.upper(1).size());
        assertEquals(15, layout.upper(2).size());
        assertEquals(1, plan.blocks().stream().filter(b -> b.y() == -1).count());
        assertThrows(IllegalArgumentException.class, () -> Blueprint.fromJson(plan.toJson()));
        assertThrows(IllegalArgumentException.class, () -> plan.onFootings(List.of(plan.door())));
    }

    @Test void allCostsAreAssignedOnceEvenAfterRotation() {
        for (var style : HouseStyle.STYLES) {
            var plan = style.equals("lodge") ? Blueprint.house(style, 15, 9, "birch", 1)
                    : Blueprint.house(style, 7, 7, "birch", 1);
            var layout = new BuildLayout(plan, false);
            var total = new HashMap<String, Integer>();
            for (int i = 0; i < 3; ++i) {
                layout.cost(i).forEach((id, qty) -> total.merge(id, qty, Integer::sum));
                assertTrue(HouseTimber.reserve(layout.cost(i), List.of(), i == 0).logs() <= (plan.lodge() ? 128 : 64));
            }
            assertEquals(plan.materials(), total);
        }
    }

    @Test void inventoryPreferencesDoNotAuthorizeRenamedOrWrongMaterials() {
        var stock = List.of(new Stack("reserved:minecraft:oak_log", 63), new Stack("spruce_log", 10),
                new Stack("birch_log", 2), new Stack("oak_planks", 10), new Stack("iron_door", 1));
        assertEquals("spruce_log", HouseTimber.choose(new Block(0, 0, 0, "oak_log", Role.POST), stock));
        assertEquals("birch_log", HouseTimber.choose(new Block(0, 0, 0, "birch_log", Role.POST), stock));
        assertNull(HouseTimber.choose(new Block(0, 0, 0, "oak_door", Role.DOOR), stock));
        var budget = HouseTimber.reserve(Map.of("oak_door", 1, "oak_log", 14, "oak_planks", 4), stock, true);
        assertEquals(3, budget.logs());
        assertTrue(budget.door());
    }

    @Test void trimUsesOnlyAvailableLocalPlanksAndReservesExposedPanelsBeforeTheCeiling() {
        var layout = new BuildLayout(Blueprint.house("medieval", 5, 5, "oak", 3), false);
        var columns = layout.columns(1);
        var stock = List.of(new Stack("oak_planks", 6), new Stack("birch_planks", 3), new Stack("birch_planks", 5),
                new Stack("reserved:minecraft:spruce_planks", 64), new Stack("other:oak_planks", 64));
        var palette = HousePalette.plan(layout.local(), columns, stock);
        assertEquals(12, palette.boards().size());
        assertEquals(5, palette.boards().entrySet().stream()
                .filter(e -> e.getKey().role() == Role.TRIM && e.getValue().equals("birch_planks")).count());
        assertEquals(4, palette.boards().entrySet().stream()
                .filter(e -> e.getKey().role() == Role.WALL && e.getValue().equals("oak_planks")).count());
        assertEquals(6, palette.boards().values().stream().filter("oak_planks"::equals).count());
        assertTrue(palette.boards().keySet().stream().allMatch(b -> columns.contains(b.x())));
        var trim = new Block(1, 2, 0, "oak_planks", Role.TRIM);
        assertEquals("birch_planks", palette.target(trim).item());
        assertNull(HouseTimber.choose(palette.target(trim), List.of(new Stack("birch_log", 1))));
        assertEquals(HousePalette.PLAIN, HousePalette.plan(layout.local(), columns,
                List.of(new Stack("oak_planks", 32), new Stack("reserved:minecraft:spruce_planks", 12))));
    }

    @Test void limitedAccentBoardsFavorTheEntryAndWindowLintels() {
        var layout = new BuildLayout(Blueprint.house("medieval", 5, 5, "oak", -1), false);
        var palette = HousePalette.plan(layout.local(), layout.columns(1),
                List.of(new Stack("oak_planks", 64), new Stack("dark_oak_planks", 3)));
        for (var e : palette.boards().entrySet()) {
            var cell = e.getKey();
            boolean lintel = cell.role() == Role.TRIM && (cell.z() == 0 || cell.z() % 2 == 1);
            assertEquals(lintel ? "dark_oak_planks" : "oak_planks", e.getValue());
        }
    }

    @Test void watchtowerReceiptsReopenWithVerticalAccessIntact(@TempDir Path root) {
        var plan = Blueprint.house("watchtower", 7, 7, "dark_oak", 3);
        var file = root.resolve("project.json");
        try (var journal = new ProjectJournal(file)) {
            journal.record(new ProjectJournal.Entry(1, "Watchtower", "built", 10, 71, 10, 7, 7,
                    List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                    IntStream.range(0, plan.blocks().size()).boxed().toList()));
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(plan.materials(), journal.restored().materials());
            assertEquals(plan.blocks(), journal.latest().cells());
        }
    }
}
