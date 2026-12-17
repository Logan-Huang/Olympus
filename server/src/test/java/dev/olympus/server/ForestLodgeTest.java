package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ForestLodgeTest {
    @Test void eachRotationRetainsThreePeaksAndTheFiveLampLocations() {
        var canonical = Blueprint.house("lodge", 15, 9, "spruce", -1);
        assertTrue(canonical.automatic());
        assertEquals(500, canonical.blocks().size());
        assertEquals(5, canonical.materials().get("torch"));
        assertEquals(26, canonical.blocks().stream().filter(b -> b.role() == Blueprint.Role.WINDOW).count());
        for (int angle = 0; angle < 4; ++angle) {
            var rotated = canonical.rotate(angle);
            var layout = new BuildLayout(rotated, false);
            assertTrue(layout.supported());
            assertEquals(canonical.blocks(), layout.local().blocks());
            var reduced = rotated.litColumns(Set.of(1, 7, 13));
            assertEquals(3, reduced.materials().get("torch"));
            assertEquals(canonical.litColumns(Set.of(1, 7, 13)).blocks(), reduced.rotate(-angle).blocks());
            assertEquals(495, rotated.litColumns(Set.of()).blocks().size());
        }
        for (var wood : CraftPlan.woods()) assertEquals(500, Blueprint.house("lodge", 15, 9, wood, 0).blocks().size());
    }

    @Test void strictReceiptChecksRejectDamagedOrUnapprovedStructures() {
        var plan = Blueprint.house("lodge", 15, 9, "spruce", 1);
        var cells = new ArrayList<>(plan.blocks());
        cells.removeIf(b -> b.y() == 7);
        assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(9, 15, cells));
        cells.clear();
        cells.addAll(plan.blocks());
        cells.replaceAll(b -> b.role() == Blueprint.Role.LIGHT
                ? new Blueprint.Block(b.x(), b.y(), b.z(), "lava_bucket", b.role()) : b);
        assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(9, 15, cells));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("lodge", 7, 7, "oak", 0));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.house("nordic", 15, 9, "oak", 0));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.fromJson(plan.toJson()));
    }

    @Test void fullLodgeWithFootingsFitsTheDurableRecord(@TempDir Path root) throws Exception {
        var original = Blueprint.house("lodge", 15, 9, "dark_oak", 0);
        var plan = original.onFootings(IntStream.range(0, 12).mapToObj(i ->
                new Blueprint.Block(i, -1, 3, "dark_oak_planks", Blueprint.Role.FOUNDATION)).toList());
        assertEquals(512, plan.blocks().size());
        var file = root.resolve("project.json");
        var entry = new ProjectJournal.Entry(1, "Forest lodge", "built", 10, 71, 10, 15, 9,
                List.of("Atlas", "Hermes", "Athena"), plan.blocks(), IntStream.range(0, 512).boxed().toList());
        assertTrue(entry.covers(17, 78, 12));
        try (var journal = new ProjectJournal(file)) { journal.record(entry); }
        assertTrue(Files.size(file) < 65536);
        try (var journal = new ProjectJournal(file)) {
            assertEquals(entry, journal.latest());
            assertEquals(512, journal.restored().completed());
        }
    }
}
