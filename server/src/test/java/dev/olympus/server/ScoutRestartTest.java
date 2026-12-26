package dev.olympus.server;

import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Running construction receipts and the world's separate timber search history. */
class ScoutRestartTest {
    private static final String LOG = "spruce_log";
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    private static void open(Claims claims, SchematicArchive receipts, SchematicPlan plan, SchematicArchive.Site saved) {
        claims.drawn(receipts);
        var build = new SchematicBuild(plan, ORIGIN, List.of(new Agent("Iris", "Iris")),
                null, receipts, List.of(), saved);
        claims.reserveYard(build, build.area());
        build.checkpoint();
        assertTrue(build.active());
        if (saved != null) assertTrue(build.matches(saved));
    }

    private static float yaw(ForageMap map, int heading) {
        return 90f * heading + map.expeditionOffset(LOG, heading);
    }

    private static SchematicPlan drawing() {
        ClickBench.start();
        var cells = new short[5 * 4 * 5];
        cells[12] = 1;
        var model = new SchematicFile.Model("schem", 5, 4, 5, List.of("minecraft:air", "minecraft:spruce_log"),
                cells, 1, 0, 0, 0, 1);
        return SchematicPlan.analyze("Studio-Site-scout.schem", model, List.of(), Map.of());
    }

    private static Set<Float> launch(Claims before, SchematicPlan plan, Path file) {
        var used = new HashSet<Float>();
        try (var receipts = new SchematicArchive(file)) {
            open(before, receipts, plan, null);
            var map = before.vision.forage;
            // Recorded heading order through 22:12 Eastern. No successful spruce return.
            for (char direction : "NESWNESSNWWESNESNWEWNESWESESW".toCharArray()) {
                int heading = "SWNE".indexOf(direction);
                assertTrue(used.add(yaw(map, heading)));
                map.departed(LOG, heading);
            }
            assertEquals(29, used.size());
            // A synthetic visible trunk gives a direction without spending or resetting a sweep.
            before.vision.fieldSource(Blocks.SPRUCE_LOG.defaultBlockState(), ORIGIN.east(80), 100);
        }
        return used;
    }

    @Test void sameWorldRunningOrderKeepsNextUnusedBearingButRequiresFreshSight(@TempDir Path dir) {
        var plan = drawing();
        var file = dir.resolve("receipts.json");
        var before = new Claims(null);
        var book = new ForageMap.SearchBook();
        before.vision.forage.open(book);
        var used = launch(before, plan, file);
        var prior = before.vision.forage;
        assertEquals(new ForageMap.Patch(LOG, 80, 64, 0, 100), prior.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 101));
        var encoded = ForageMap.SearchBook.CODEC.encodeStart(JsonOps.INSTANCE, book).getOrThrow();

        try (var receipts = new SchematicArchive(file)) {
            var saved = receipts.resume(plan.fingerprint, 0, 64, 0);
            assertNotNull(saved);
            assertTrue(saved.running());
            var fresh = new Claims(null);
            var map = fresh.vision.forage;
            map.open(ForageMap.SearchBook.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
            open(fresh, receipts, plan, saved);

            // Query at the same tick as before reload so expiry cannot hide an old report.
            assertNull(map.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 101));
            int heading = map.freeHeading(LOG, 0, 0);
            float next = yaw(map, heading);
            assertEquals(213.75f, next);
            assertEquals(yaw(prior, prior.freeHeading(LOG, 0, 0)), next);
            assertFalse(used.contains(next));
            map.departed(LOG, heading);

            fresh.vision.fieldSource(Blocks.SPRUCE_LOG.defaultBlockState(), ORIGIN.east(80), 102);
            var report = map.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 103, new ForageMap.Dispatch());
            assertEquals(new ForageMap.Patch(LOG, 80, 64, 0, 102), report);
            map.checked(LOG, report, 103);
            assertNull(map.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 104));
        }
    }

    @Test void legacyUnboundRunningOrderReplaysSixSweepsInEveryQuadrant(@TempDir Path dir) {
        var plan = drawing();
        var file = dir.resolve("receipts.json");
        var before = new Claims(null);
        var used = launch(before, plan, file);
        try (var receipts = new SchematicArchive(file)) {
            var saved = receipts.resume(plan.fingerprint, 0, 64, 0);
            assertNotNull(saved);
            assertTrue(saved.running());
            before.drawn(receipts);
            var same = before.vision.forage;
            assertNotNull(same.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 101));
            assertEquals(213.75f, yaw(same, same.freeHeading(LOG, 2, 0)));
            assertFalse(used.contains(213.75f));

            // Fresh Claims without a search book, same drawing and yard. With one scout at
            // a time, any initial quadrant repeats the first six angles per quadrant.
            for (int first = 0; first < 4; first++) {
                var fresh = new Claims(null);
                open(fresh, receipts, plan, saved);
                var map = fresh.vision.forage;
                assertNull(map.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 101));
                var replayed = new HashSet<Float>();
                for (int i = 0; i < 24; i++) {
                    int heading = map.freeHeading(LOG, first, 0);
                    assertTrue(replayed.add(yaw(map, heading)));
                    map.departed(LOG, heading);
                }
                assertTrue(used.containsAll(replayed));
            }
            same.found(LOG);
            assertTrue(same.localFirst(LOG));
            assertEquals(0f, same.expeditionOffset(LOG, 2));
            assertNotNull(same.lead(LOG, 0, 0, 0, 0, MaterialTrip.RANGE, 102));
        }
    }
}
