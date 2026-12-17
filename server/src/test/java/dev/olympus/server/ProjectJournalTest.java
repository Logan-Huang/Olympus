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
