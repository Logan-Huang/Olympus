package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class ProjectJournalTest {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private static final Blueprint PLAN = Blueprint.starter("oak");

    private static ProjectJournal.Entry entry(String state, List<Integer> receipts) {
        return new ProjectJournal.Entry(1, "Starter base", state, 4, 65, -8, 3, 4,
                CREW, PLAN.blocks(), receipts);
    }

    @Test void parallelReceiptsKeepThePrimaryAndEachRepairSite(@TempDir Path dir) {
        var file = dir.resolve("olympus-project.json");
        var first = entry("building", List.of(0));
        var other = new ProjectJournal.Entry(1, "Second", "building", 23, 65, -8, 3, 4,
                CREW, PLAN.blocks(), List.of(0, 1));
        try (var journal = new ProjectJournal(file)) {
            journal.record(first);
            journal.parallel(other);
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(first, journal.latest());
            assertEquals(first, journal.forRepair(4, 65, -8));
            assertTrue(journal.reserved(23, 65, -8));
            assertEquals(other, journal.forRepair(23, 65, -8));
        }
    }

    @Test void housesInterruptedByAShutdownAreTakenUpInTurn(@TempDir Path dir) {
        var file = dir.resolve("olympus-project.json");
        var plan = StudioHouses.commission(Settlement.foundingHome(15, 0), List.of("spruce")).plan();
        java.util.function.BiFunction<String, List<Integer>, ProjectJournal.Entry> house = (state, receipts) ->
                new ProjectJournal.Entry(1, "Hearth house", state, 40, 70, 0, 7, 7, CREW, plan.blocks(), receipts, null, true);
        assertTrue(house.apply("building", List.of(0)).interrupted());
        // The owner stopped it, nothing stands yet, or it is no house.
        assertFalse(house.apply("halted", List.of(0)).interrupted());
        assertFalse(house.apply("building", List.of()).interrupted());
        assertFalse(entry("building", List.of(0)).interrupted());
        var beside = house.apply("building", List.of(0, 1));
        try (var journal = new ProjectJournal(file)) {
            journal.record(entry("building", List.of(0)));
            journal.parallel(beside);
            assertThrows(IllegalStateException.class, () -> journal.adopt(beside));
            journal.record(entry("built", IntStream.range(0, 32).boxed().toList()));
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(beside, journal.interruptedBeside());
            journal.adopt(beside);
            assertEquals(beside, journal.latest());
            assertNull(journal.interruptedBeside());
            // The finished home is still on record.
            assertTrue(journal.reserved(4, 65, -8));
        }
    }

    @Test void interruptedSupplyRetainsTheOriginalTimberAndOrientation(@TempDir Path dir) {
        var file = dir.resolve("olympus-project.json");
        var plan = StudioHouses.commission(Settlement.foundingHome(15, 0), List.of("spruce")).plan().rotate(1);
        try (var journal = new ProjectJournal(file)) {
            journal.record(new ProjectJournal.Entry(1, "Hearth house", "building", 1, 104, -24,
                    7, 7, CREW, plan.blocks(), List.of(), null, true));
        }
        try (var journal = new ProjectJournal(file)) {
            var saved = journal.latest();
            assertTrue(saved.verified().isEmpty());
            var layout = saved.siteLayout();
            assertTrue(layout.lockedWood());
            assertEquals(plan.blocks(), layout.plan().blocks());
            assertEquals("spruce_door", layout.plan().door().item());
            assertEquals("interrupted before shutdown", journal.restored().status());
        }
        assertThrows(IllegalArgumentException.class, () -> entry("building", List.of()).siteLayout());
    }

    @Test void roofRecoveryAcceptsOnlyOneOutstandingPitchedSideInAnyRotation() {
        for (int turns = 0; turns < 4; turns++) {
            // Previous saves include the shallow 5 × 5 cap. Recreate that receipt, including its old gaps.
            var old = Blueprint.house("rustic", 5, 5, "birch", 0).blocks().stream()
                    .filter(b -> b.y() < 3 || b.y() == 3 && b.z() != 0 && b.z() != 4)
                    .map(b -> b.y() == 3 && b.x() == 2
                            ? new Blueprint.Block(2, 3, b.z(), "birch_slab", b.role()) : b).toList();
            var plan = Blueprint.receipt(5, 5, old).rotate(turns);
            var layout = new BuildLayout(plan, true);
            var gaps = layout.upper(2).stream().map(layout::world).toList();
            var done = new java.util.ArrayList<Integer>();
            for (int i = 0; i < plan.blocks().size(); i++) if (!gaps.contains(plan.blocks().get(i))) done.add(i);
            var saved = new ProjectJournal.Entry(1, "Rustic house", "halted", 0, 64, 0, 5, 5, CREW, plan.blocks(), done);
            var all = IntStream.range(0, plan.blocks().size()).boxed().toList();
            var finished = new ProjectJournal.Entry(1, "Rustic house", "built", 0, 64, 0, 5, 5, CREW, plan.blocks(), all);
            assertThrows(IllegalArgumentException.class, () -> RoofRecovery.Strip.from(finished));
            var strip = RoofRecovery.Strip.from(saved);
            assertEquals(2, strip.side());
            assertEquals(java.util.Set.copyOf(gaps), strip.gaps());
            var both = new java.util.ArrayList<>(done);
            both.remove(Integer.valueOf(plan.blocks().indexOf(layout.world(layout.upper(1).getFirst()))));
            assertThrows(IllegalArgumentException.class, () -> RoofRecovery.Strip.from(
                    new ProjectJournal.Entry(1, "Rustic house", "halted", 0, 64, 0, 5, 5, CREW, plan.blocks(), both)));
            done.removeFirst();
            assertThrows(IllegalArgumentException.class, () -> RoofRecovery.Strip.from(
                    new ProjectJournal.Entry(1, "Rustic house", "halted", 0, 64, 0, 5, 5, CREW, plan.blocks(), done)));
        }
        assertThrows(IllegalArgumentException.class, () -> RoofRecovery.Strip.from(null));
        assertThrows(IllegalArgumentException.class, () -> RoofRecovery.Strip.from(entry("building", List.of())));
    }

    @Test void aRestartRestoresOnlyProvenCellsAndNoRunningWork(@TempDir Path root) {
        var file = root.resolve("olympus-project.json");
        try (var journal = new ProjectJournal(file)) {
            assertNull(journal.restored());
            journal.record(entry("building", List.of(0)));
            journal.record(entry("building", List.of(0, 2)));
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(2, journal.restored().completed());
            assertTrue(journal.restored().status().startsWith("interrupted"));
            var b = PLAN.blocks().get(2);
            assertEquals(b, journal.latest().receipt(4 + b.x(), 65 + b.y(), -8 + b.z()));
            var absent = PLAN.blocks().get(1);
            assertThrows(IllegalArgumentException.class, () ->
                    journal.latest().receipt(4 + absent.x(), 65 + absent.y(), -8 + absent.z()));
        }
    }

    @Test void finishedHousesOutliveNewWorkButAuthorityExpires(@TempDir Path root) {
        var file = root.resolve("olympus-project.json");
        var built = entry("built", IntStream.range(0, PLAN.blocks().size()).boxed().toList());
        try (var journal = new ProjectJournal(file)) {
            var town = journal.settlement();
            assertThrows(IllegalStateException.class, town::next);
            assertThrows(IllegalArgumentException.class, () -> town.expand(6));
            town.expand(3);
            assertTrue(town.next().plan().automatic());
            town.assigned();
            assertEquals(2, town.pending());
            journal.record(built);
            journal.record(built);
            assertEquals(1, town.buildings().size());
            journal.record(new ProjectJournal.Entry(1, "Starter base", "building", 60, 68, 50, 3, 4,
                    CREW, PLAN.blocks(), List.of(1)));
            assertEquals(built, journal.forRepair(4, 65, -8));
            // Builders may clear wild plants from the house they work on, never from a finished one.
            assertTrue(journal.underConstruction(61, 68, 51));
            assertFalse(journal.underConstruction(4, 65, -8));
            assertFalse(journal.underConstruction(7, 65, -8));
        }
        try (var journal = new ProjectJournal(file)) {
            assertEquals(0, journal.settlement().pending());
            assertEquals(1, journal.settlement().buildings().size());
            assertTrue(journal.reserved(4, 65, -8));
            assertTrue(journal.reserved(61, 68, 51));
            assertFalse(journal.reserved(7, 65, -8));
            assertEquals(built, journal.forRepair(4, 65, -8));
            assertThrows(IllegalArgumentException.class, () -> journal.forRepair(800, 65, -8));
        }
    }

    @Test void rejectUnprovenCompletionDuplicatedReceiptsAndDamagedFiles(@TempDir Path root) throws IOException {
        assertThrows(IllegalArgumentException.class, () -> entry("built", List.of(2)));
        assertThrows(IllegalArgumentException.class, () -> entry("building", List.of(1, 1)));
        assertThrows(IllegalArgumentException.class, () -> entry("building", List.of(-1)));
        assertThrows(IllegalArgumentException.class, () -> entry("run", List.of()));
        assertEquals(32, entry("built", IntStream.range(0, 32).boxed().toList()).view().completed());
        var file = Files.writeString(root.resolve("olympus-project.json"), "{}");
        assertThrows(IllegalStateException.class, () -> new ProjectJournal(file));
        assertEquals("{}", Files.readString(file));
    }
}
