package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class BayHouseTest {
    @Test void everyGalleryHasRealSupportAndASafeWorkingAisleInAllFourRotations() {
        var shapes = new HashSet<List<Blueprint.Block>>();
        for (String style : HouseStyle.STYLES) {
            if (style.equals("lodge") || style.equals("watchtower")) continue;
            var base = Blueprint.house(style, 11, 7, "birch", -1);
            assertTrue(shapes.add(base.blocks()), style);
            assertTrue(base.automatic());
            assertTrue(base.galleries() && !base.lodge());
            assertEquals(3, base.materials().get("torch"));
            assertTrue(base.materials().containsKey("spruce_planks"));
            assertTrue(base.blocks().size() > 190);
            for (int z = 0; z < base.depth(); ++z) {
                assertTrue(profile(base, 5, z) >= profile(base, 4, z), "Sunken crown in " + style);
                assertTrue(profile(base, 5, z) >= profile(base, 6, z), "Sunken crown in " + style);
            }
            for (int turn = 0; turn < 4; turn++) {
                var plan = base.rotate(turn);
                var layout = new BuildLayout(plan, false);
                assertTrue(layout.supported());
                assertEquals(base.blocks(), layout.local().blocks());
                assertEquals(plan.blocks(), Blueprint.receipt(plan.width(), plan.depth(), plan.blocks()).blocks());
                var budget = new HashMap<String, Integer>();
                for (int i = 0; i < 3; ++i) {
                    layout.cost(i).forEach((id, count) -> budget.merge(id, count, Integer::sum));
                    assertTrue(HouseTimber.reserve(layout.cost(i), List.of(), i == 0).logs() <= 64, style + " role " + i);
                    for (var block : layout.upper(i)) {
                        assertTrue(block.x() >= 1 && block.x() <= 9
                                && block.y() <= (BayHouse.spires(style) && block.x() == 5 ? 6 : 5));
                        assertTrue(base.supports(block).stream().anyMatch(
                                b -> b.x() == block.x() && (b.z() == block.z() && b.y() == block.y() - 1
                                        || block.y() == 3 && b.y() == 3 && b.z() == block.z() + 1)
                                        && !b.item().endsWith("_slab") && !b.item().endsWith("_stairs")));
                    }
                }
                assertEquals(plan.materials(), budget);
            }
        }
        assertEquals(8, shapes.size());
        assertFalse(HouseStyle.accepts("watchtower", 11, 7, "oak", 0));
        assertFalse(HouseStyle.accepts("medieval", 11, 6, "oak", 0));
        assertFalse(HouseStyle.accepts("lodge", 11, 7, "oak", 0));
    }

    @Test void steeperGablesKeepTheOldReceiptAndRequireEveryNewSupport() {
        for (var style : List.of("nordic", "gothic")) {
            var old = Blueprint.receipt(11, 7, HighHall.raise(11, 7, BayHouse.generate(style, "birch")));
            assertEquals(5, old.surveyTop());
            var plan = Blueprint.house(style, 11, 7, "birch", 0);
            assertEquals(6, plan.surveyTop());
            assertEquals(old.blocks().size() + 21, plan.blocks().size());
            for (int z = 0; z < 7; z++) {
                assertTrue(profile(plan, 5, z) > profile(plan, 4, z));
                assertTrue(profile(plan, 4, z) > profile(plan, 3, z));
                assertTrue(profile(plan, 6, z) > profile(plan, 7, z));
            }
            assertEquals(2, plan.blocks().stream().filter(b -> b.y() == 6 && b.role() == Blueprint.Role.RAILING).count());
            assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(11, 7, plan.blocks().stream()
                    .filter(b -> b.y() != 5 || b.x() != 5 || b.z() != 2).toList()));
        }
    }

    private static int profile(Blueprint plan, int x, int z) {
        return plan.blocks().stream().filter(b -> b.x() == x && b.z() == z)
                .mapToInt(b -> 2 * b.y() + (b.item().endsWith("_slab") ? 1 : 2)).max().orElseThrow();
    }

    @Test void permitsObservedFootingsAndMissingLampsButNeverExtraWallsOrFloatingFrames() {
        for (var wood : CraftPlan.woods()) {
            var plan = Blueprint.house("medieval", 11, 7, wood, -1)
                    .onFootings(List.of(new Blueprint.Block(1,-1,1,"oak_planks", Blueprint.Role.FOUNDATION)));
            assertFalse(plan.litColumns(Set.of()).materials().containsKey("torch"));
            assertEquals(1, plan.litColumns(Set.of(5)).materials().get("torch"));
            assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(11,7,plan.blocks().stream()
                    .filter(b -> b.role() != Blueprint.Role.WINDOW).toList()));
            assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(11,7,plan.blocks().stream()
                    .map(b -> b.role() == Blueprint.Role.WINDOW ? new Blueprint.Block(b.x(),b.y(),b.z(),
                            "iron_bars",b.role()) : b).toList()));
        }
    }

    @Test void stoneIsBudgetedByWorkerWithoutSpendingReservationsOrOpeningTheChimney() {
        var base = Blueprint.house("medieval", 11, 7, "birch", 0);
        for (int turn = 0; turn < 4; ++turn) {
            var layout = new BuildLayout(base.rotate(turn), false);
            var stock = List.of(new CraftPlan.Stack("cobblestone", 32),
                    new CraftPlan.Stack("reserved:minecraft:cobbled_deepslate", 64));
            var left = BayHouse.stone(layout.local(), layout.columns(1), stock);
            assertTrue(left.size() > 6 && left.size() <= 24);
            assertTrue(left.keySet().stream().allMatch(b -> b.x() < 5));
            var actual = new BuildLayout(layout.stonework(left), false);
            assertEquals(left.size(), actual.cost(1).get("cobblestone"));
            assertEquals(6, actual.local().blocks().stream()
                    .filter(b -> b.x() == 1 && b.z() == 6 && b.item().equals("cobblestone")).count());
            assertFalse(actual.cost(2).containsKey("cobblestone"));
            assertTrue(BayHouse.stone(layout.local(), layout.columns(1),
                    List.of(new CraftPlan.Stack("cobblestone", 8), stock.getLast())).isEmpty());
            var illegal = new HashMap<>(left);
            illegal.put(layout.local().door(), "cobblestone");
            assertThrows(IllegalArgumentException.class, () -> layout.stonework(illegal));
        }
    }

    @Test void newRusticRoofHasARaisedCenterAlongItsWholeLength() {
        var roof = Blueprint.house("rustic", 5, 5, "birch", 0);
        for (int z = 0; z < roof.depth(); ++z) {
            assertTrue(roof.blocks().contains(new Blueprint.Block(2, 3, z, "birch_planks", Blueprint.Role.ROOF)));
            assertTrue(roof.blocks().contains(new Blueprint.Block(2, 4, z, "birch_slab", Blueprint.Role.ROOF)));
        }
    }

    @Test void settlementGrowsAfterTheStarterAndProgressesToALodge(@TempDir Path root) {
        var starter = Blueprint.starter("birch");
        try (var town = new Settlement(root.resolve("town.json"), null)) {
            town.record(complete(starter, "Starter base", 0));
            town.expand(5);
            for (int i = 1; i <= 5; ++i) {
                var next = town.next();
                assertTrue(next.plan().galleries());
                assertEquals(i == 4, next.plan().lodge());
                assertEquals("birch_door", next.plan().door().item());
                town.record(complete(next.plan(), next.name(), i * 16));
                town.assigned();
            }
        }
        try (var town = new Settlement(root.resolve("town.json"), null)) {
            assertEquals(6, town.completed().size());
        }
    }

    @Test void onlyUnclaimedPlotsReceiveAnotherSurveyAfterTheThirdCrew() {
        assertEquals(600, Settlement.surveyDelay(1, false));
        assertEquals(600, Settlement.surveyDelay(2, true));
        assertEquals(-1, Settlement.surveyDelay(3, false));
        assertEquals(2400, Settlement.surveyDelay(3, true));
        assertEquals(3600, Settlement.surveyDelay(4, true));
        assertEquals(6000, Settlement.surveyDelay(40, true));
        assertEquals(1, Settlement.homesFor(3, false));
        assertEquals(5, Settlement.homesFor(15, false));
        assertEquals(8, Settlement.homesFor(15, true));
    }

    @Test void twoEmptySurveysCanCommissionASmallerStudioHomeWithoutEditingAQueuedPlan(@TempDir Path root) {
        try (var town = new Settlement(root.resolve("town.json"), null)) {
            var first = Blueprint.cottage("hearth", 7, 7, "birch", -1);
            town.record(complete(first, "Hearth house", 0));
            town.expand(1);
            assertEquals(11, town.next(1).plan().width());
            var compact = StudioHouses.commission(town.next(2), List.of("birch"));
            assertEquals("Tide house", compact.name());
            assertTrue(compact.preview().automatic());
            assertTrue(compact.expansion());
            assertEquals(7, compact.plan().width());
            assertEquals(7, compact.plan().depth());
            assertEquals("birch_door", compact.plan().door().item());
            assertEquals(11, town.next().plan().width());
            assertEquals(1, town.pending());
        }
    }

    private static ProjectJournal.Entry complete(Blueprint plan, String name, int x) {
        return new ProjectJournal.Entry(1,name,"built",x,70,0,plan.width(),plan.depth(),
                List.of("Atlas","Hermes","Ares"),plan.blocks(), IntStream.range(0,plan.blocks().size()).boxed().toList());
    }
}
