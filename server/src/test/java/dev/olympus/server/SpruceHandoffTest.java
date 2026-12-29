package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpruceHandoffTest {
    private static final BlockPos FEET = new BlockPos(-42, 109, 13);

    @BeforeAll static void registry() { ClickBench.start(); }

    private static SchematicBuild yard(int logs) throws Exception {
        var palette = List.of("minecraft:air", "minecraft:spruce_log", "minecraft:cobbled_deepslate_stairs");
        var cells = new short[37 * 15 * 29];
        int floor = (13 * 29 + 14) * 37 + 14;
        for (int i = 0; i < logs; i++) cells[floor + i] = 1;
        cells[floor + logs] = 2;
        var model = new SchematicFile.Model("schem", 37, 15, 29, palette, cells, logs + 1, 0, 0, 0, 1)
                .withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-Spruce.schem", model, List.of(), Map.of());
        var build = new SchematicBuild(plan, new BlockPos(-65, 94, -2), List.of(new Agent("Atlas", "Atlas")),
                null, null, List.of(), null);
        set(build, "scannedAll", true);
        return build;
    }

    private static void set(Object owner, String name, Object value) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    private static boolean due(Skill worker, BlockPos feet, int now) throws Exception {
        var method = worker.getClass().getDeclaredMethod("spruceTurn", BlockPos.class, int.class);
        method.setAccessible(true);
        return (boolean) method.invoke(worker, feet, now);
    }

    @Test void aCarriedCourseLeavesRoomForOneNurseryAttemptAtTheHandoff() throws Exception {
        var build = yard(4);
        var atlas = build.member(new Agent("Atlas", "Atlas"));
        assertTrue(build.carriesCourse(Map.of("cobbled_deepslate_stairs", 19, "spruce_sapling", 1), t -> true));
        assertTrue(due(atlas, FEET, 100));
        assertFalse(due(atlas, FEET.above(), 100));
        assertFalse(due(atlas, FEET.below(5), 100));
        assertFalse(due(atlas, FEET.east(26), 100));
        assertFalse(due(yard(3).member(new Agent("Atlas", "Atlas")), FEET, 100));
        set(build, "cleanup", true);
        assertFalse(due(atlas, FEET, 100));
    }

    @Test void aSeedlessCarrierCanCheckAgainNextTickWithoutBookingAPlantingSearch() throws Exception {
        var build = yard(4);
        var worker = build.member(new Agent("Atlas", "Atlas"));
        var stairs = Map.of("cobbled_deepslate_stairs", 19);
        assertTrue(build.carriesCourse(stairs, t -> true));
        var search = worker.getClass().getDeclaredMethod("beginPlantSearch", String.class, Map.class, int.class);
        search.setAccessible(true);
        assertTrue(due(worker, FEET, 599));
        set(worker, "lastSpruceOffer", 599);
        assertEquals(false, search.invoke(worker, "spruce", stairs, 599));
        assertFalse(due(worker, FEET, 599));
        assertTrue(due(worker, FEET, 600));

        // A reserved seed is also unavailable for planting, but needn't be spent on a visit.
        set(build, "remaining", Map.of("spruce_log", 4, "spruce_sapling", 1));
        assertEquals(false, search.invoke(worker, "spruce", Map.of("spruce_sapling", 1), 600));
        assertTrue(due(worker, FEET, 601));
        assertEquals(true, search.invoke(worker, "spruce", Map.of("spruce_sapling", 2), 601));
        assertFalse(due(worker, FEET, 840));
        assertTrue(due(worker, FEET, 841));
    }

    @Test void aRetryClockNeverReservesAnIdleWorkerOrInterruptsAJob() throws Exception {
        var worker = yard(4).member(new Agent("Atlas", "Atlas"));
        var free = worker.getClass().getDeclaredMethod("canLeaveSite", BlockPos.class);
        free.setAccessible(true);
        for (int retry : new int[]{240, 600}) {
            set(worker, "nextPlant", retry);
            assertFalse(due(worker, FEET, retry - 1));
            assertEquals(true, free.invoke(worker, FEET));
            assertTrue(due(worker, FEET, retry));
        }
        for (var task : List.of("child", "repair")) {
            set(worker, task, new Walk(FEET, 1));
            assertFalse(due(worker, FEET, 601));
            set(worker, task, null);
        }
        for (var flag : List.of("fetching", "lent", "called", "descending", "ended")) {
            set(worker, flag, true);
            assertFalse(due(worker, FEET, 601), flag);
            set(worker, flag, false);
        }
        assertTrue(due(worker, FEET, 601));
    }
}
