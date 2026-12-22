package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class TownDesignTest {
    private static final List<String> CREW = List.of("Atlas", "Athena", "Apollo");

    @Test void worldsChooseOnceWithoutTerrainAndKeepTheStarter(@TempDir Path root) throws IOException {
        var preferred = TownDesign.preference(root);
        assertEquals(preferred, TownDesign.preference(root));
        assertEquals(preferred, TownDesign.preference(WorldIdentity.open(root)));
        assertNull(TownDesign.founding(preferred, 3, 0));
        assertNull(TownDesign.founding(preferred, 5, 2));
        var wide = TownDesign.founding(preferred, 6, 0);
        assertFalse(wide.expansion());
        assertEquals(11, wide.plan().width());
        assertEquals(wide.name(), TownDesign.founding(preferred, 6, 2).name());
        assertEquals(7, TownDesign.founding(preferred, 10, 2).plan().width());
        assertEquals(7, TownDesign.founding(preferred, 15, 0).plan().width());
        Files.writeString(root.resolve("olympus-world-id"), "damaged");
        assertNull(TownDesign.preference(root));
        assertEquals("damaged", Files.readString(root.resolve("olympus-world-id")));
        assertEquals("Hearth house", TownDesign.founding(null, 15, 0).name());
    }

    @Test void allFoundingProfilesReachTheRealCrewInEveryOrientation() {
        var profiles = new HashSet<String>();
        for (int i = 0; i < 64; i++) profiles.add(TownDesign.preference(new UUID(0, i)));
        assertTrue(profiles.containsAll(List.of("medieval", "japanese", "greek", "modern", "briar", "tide", "hearth")));
        assertFalse(profiles.contains("watchtower") || profiles.contains("lodge"));
        for (var style : profiles) for (int residents : List.of(6, 15)) {
            var plan = TownDesign.founding(style, residents, 0);
            var order = StudioHouses.commission(plan, List.of("birch"));
            assertEquals(0, order.snapshot().completed());
            assertTrue(order.snapshot().placedIndices().isEmpty());
            assertTrue(order.plan().automatic());
            for (int turn = 0; turn < 4; turn++) checkPayable(order, turn);
        }
        assertNotEquals(TownDesign.founding("japanese", 6, 0).plan().blocks(),
                TownDesign.founding("greek", 6, 0).plan().blocks());
    }

    private static void checkPayable(BlueprintLibrary.Selection order, int turn) {
        var site = order.plan().rotate(turn);
        var layout = new BuildLayout(site, false, order.lockedWood());
        assertTrue(layout.supported());
        var costs = new TreeMap<String, Integer>();
        for (int worker = 0; worker < 3; worker++) {
            var cost = layout.cost(worker);
            cost.forEach((id, n) -> costs.merge(id, n, Integer::sum));
            assertTrue(layout.reserve(cost, List.of(), worker == 0).logs() > 0);
        }
        assertEquals(site.materials(), costs);
        assertEquals(site.blocks(), Blueprint.receipt(site.width(), site.depth(), site.blocks()).blocks());
        for (var cell : site.blocks()) if (cell.y() > 0) assertFalse(site.supports(cell).isEmpty());
    }

    @Test void noPlansOrHaltedWorkAreCreditedAndReloadKeepsTheRealContract(@TempDir Path root) {
        var path = root.resolve("project.json");
        var house = Blueprint.cottage("japanese", 7, 7, "birch", 2);
        var first = complete("Japanese house", house, 0);
        var unfinished = Blueprint.cottage("greek", 11, 7, "oak", 1);
        var paid = new ProjectJournal.Entry(1, "Greek house", "halted", 28, 70, 0, 7, 11,
                CREW, unfinished.blocks(), List.of(1, 4), null, true);
        try (var journal = new ProjectJournal(path)) {
            var town = journal.settlement();
            assertThrows(IllegalStateException.class, () -> TownDesign.expansion(town, 0));
            town.expand(1);
            assertNull(TownDesign.expansion(town, 0));
            journal.record(first);
            var next = TownDesign.expansion(town, 0);
            assertEquals("Japanese house", next.name());
            assertEquals("birch_door", next.plan().door().item());
            assertTrue(next.expansion() && next.plan().automatic());
            assertEquals(11, next.plan().width());
            assertEquals(next.plan().blocks(), TownDesign.expansion(town, 1).plan().blocks());
            var compact = TownDesign.expansion(town, 2);
            assertEquals(next.name(), compact.name());
            assertEquals(7, compact.plan().width());
            assertEquals(11, next.plan().width());
            assertEquals(1, town.pending());
            journal.record(paid);
            assertEquals(List.of(first), town.completed());
            assertEquals(paid, journal.latest());
        }
        try (var journal = new ProjectJournal(path)) {
            var town = journal.settlement();
            assertEquals(0, town.pending());
            assertEquals(paid, journal.latest());
            assertTrue(journal.latest().siteLayout().lockedWood());
            assertEquals(unfinished.blocks(), journal.latest().siteLayout().plan().blocks());
            assertEquals(List.of(first), town.completed());
            town.expand(1);
            assertEquals("Japanese house", TownDesign.expansion(town, 0).name());
            assertEquals(paid, journal.latest());
        }
    }

    @Test void studioHandsAlternateAndManorsRemainAvailable(@TempDir Path root) {
        try (var town = new Settlement(root.resolve("town.json"), null)) {
            town.expand(3);
            town.record(complete("Tidewest house", Blueprint.cottage("tidewest", 7, 7, "birch", 1), 0));
            int[] widths = {11, 7, 15};
            for (int i = 0; i < widths.length; i++) {
                var choice = TownDesign.expansion(town, 0);
                assertEquals(i == 1 ? "Tidewest house" : "Tide house", choice.name());
                assertEquals(widths[i], choice.plan().width());
                assertEquals(i == 2 ? 9 : 7, choice.plan().depth());
                var order = StudioHouses.commission(choice, List.of("oak", "birch"));
                assertEquals("birch_door", order.plan().door().item());
                assertTrue(order.lockedWood());
                assertEquals(7, TownDesign.expansion(town, 3).plan().width());
                checkPayable(order, 1);
                town.assigned();
                town.record(complete(order.name(), order.plan().rotate(1), 24 * (i + 1)));
            }
        }
    }

    @Test void ordinarySurveysKeepTheFamilyWhileAnOwnerQueueKeepsItsOriginalPlan(@TempDir Path root) {
        var first = complete("Hearth house", Blueprint.cottage("hearth", 7, 7, "spruce", 0), 0);
        try (var town = new Settlement(root.resolve("town.json"), first)) {
            town.expand(1);
            var order = TownDesign.next(town, false, 2);
            assertFalse(order.allowStyleVote());
            assertEquals("Hearthwest house", order.selection().name());
            assertEquals(7, order.selection().plan().width());
            var owner = TownDesign.next(town, true, 2);
            assertTrue(owner.allowStyleVote());
            assertEquals(town.next().name(), owner.selection().name());
            assertEquals(town.next().plan().blocks(), owner.selection().plan().blocks());
            assertEquals(11, owner.selection().plan().width());
            assertEquals(1, town.pending());
            town.assigned();
            assertThrows(IllegalStateException.class, () -> TownDesign.next(town, false, 0));
            assertEquals(List.of(first), town.completed());
        }
    }

    @Test void mixedOrUnknownHistoriesRetainTheirQueueAndNames(@TempDir Path root) {
        try (var town = new Settlement(root.resolve("town.json"), null)) {
            town.expand(1);
            town.record(complete("Starter base", Blueprint.starter("oak"), 0));
            assertNull(TownDesign.expansion(town, 0));
            town.record(complete("Hearth house", Blueprint.cottage("hearth", 7, 7, "oak", 0), 20));
            town.record(complete("Tide house", Blueprint.cottage("tide", 7, 7, "oak", 0), 40));
            assertNull(TownDesign.expansion(town, 0));
            var legacy = TownDesign.next(town, false, 1);
            assertTrue(legacy.allowStyleVote());
            assertEquals("Briarwest house", legacy.selection().name());
            assertEquals(11, legacy.selection().plan().width());
            assertEquals(1, town.pending());
        }
        var custom = complete("Roman courtyard house", Blueprint.house("greek", 5, 5, "oak", 0), 0);
        try (var town = new Settlement(root.resolve("other.json"), custom)) {
            town.expand(1);
            assertNull(TownDesign.expansion(town, 2));
            assertEquals(List.of(custom), town.completed());
        }
    }

    private static ProjectJournal.Entry complete(String name, Blueprint plan, int x) {
        return new ProjectJournal.Entry(1, name, "built", x, 70, 0, plan.width(), plan.depth(), CREW,
                plan.blocks(), IntStream.range(0, plan.blocks().size()).boxed().toList());
    }
}
