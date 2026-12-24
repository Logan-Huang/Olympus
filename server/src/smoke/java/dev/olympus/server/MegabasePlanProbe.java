package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Checks of large drawings that need the real blocks and nobody to build them: the sections of a base as jobs of their own,
 * and what the analysis of up to a quarter of a million blocks costs. Everything is off the server thread, as in play. Then a small
 * base goes up in the same world, see {@link MegabaseProbe}. {@code -PlabCase=plan} runs only the checks.
 */
public final class MegabasePlanProbe implements SiteLab {
    private static final int CHECKS = 12_000;
    private final MegabaseProbe base = new MegabaseProbe();
    private CompletableFuture<Void> work;
    private boolean checked;

    @Override public int limit() { return CHECKS + base.limit(); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (checked) return base.tick(server, command);
        if (work == null) work = CompletableFuture.runAsync(() -> {
            theApprovedIdentityIsTheOneTheScheduleChecks();
            aBridgeHangsOnItsTowers();
            theSecondVisitKnowsTheFloor();
            aTerraceStartsOnTheSlope();
            aFullSizeBaseIsCutQuickly();
            costGrowsWithTheBlocksAndNotFaster();
        });
        if (!work.isDone()) return false;
        work.join();
        Olympus.LOG.info("LAB_CHECKS passed");
        checked = true;
        return "plan".equals(System.getProperty("olympus.test.labCase"));
    }

    private static void assertEquals(Object want, Object got) { SiteStage.check(want.equals(got), "Expected " + want + ", got " + got); }
    private static void assertTrue(boolean ok) { SiteStage.check(ok, "Not true"); }
    private static void assertTrue(boolean ok, String message) { SiteStage.check(ok, message); }
    private static void assertFalse(boolean bad) { SiteStage.check(!bad, "Not false"); }

    private static final List<String> PALETTE = List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:spruce_planks",
            "minecraft:lantern[hanging=false,waterlogged=false]", "minecraft:wall_torch[facing=east]", "minecraft:grass_block[snowy=false]");

    /** Two towers with a bridge between them at y=5, and a lamp and a torch on the bridge. */
    private static SchematicFile.Model towers() {
        int w = 24, h = 12, l = 8;
        var cells = new short[w * h * l];
        int blocks = 0;
        for (int y = 0; y < 9; y++) for (int z = 0; z < 8; z++) for (int x = 0; x < w; x++) {
            int tx = x < 8 ? x : x - 16;
            if (tx >= 0 && tx < 8 && (y % 8 == 0 || tx == 0 || tx == 7 || z == 0 || z == 7)) { cells[(y * l + z) * w + x] = 1; blocks++; }
        }
        for (int x = 8; x < 16; x++) for (int z = 3; z < 5; z++) { cells[(5 * l + z) * w + x] = 2; blocks++; }
        cells[(6 * l + 3) * w + 12] = 3;
        cells[(7 * l + 3) * w + 8] = 4;
        for (int z = 2; z < 6; z++) for (int x = 2; x < 6; x++) cells[(0 * l + z) * w + x] = 5;
        for (int z = 2; z < 6; z++) for (int x = 2; x < 6; x++) { cells[(1 * l + z) * w + x] = 1; blocks++; }
        String sections = "[" + row("West", "tower", 3, 0, 0, 0, 8, 12, 8) + "," + row("East", "tower", 3, 16, 0, 0, 8, 12, 8)
                + "," + row("Bridge", "bridge", 4, 8, 5, 3, 8, 3, 2) + "]";
        return new SchematicFile.Model("schem", w, h, l, PALETTE, cells, blocks + 2, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1, sections, 0);
    }

    private static String row(String name, String kind, int phase, int x, int y, int z, int w, int h, int d) {
        return "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"phase\":" + phase + ",\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z
                + ",\"width\":" + w + ",\"height\":" + h + ",\"depth\":" + d + "}";
    }

    private static void theApprovedIdentityIsTheOneTheScheduleChecks() {
        var model = towers();
        var preview = SchematicPlan.analyze("Two.schem", model, List.of(), Map.of());
        var outline = MegabaseLoader.outline(MegabasePlan.of(model), Map.of(), List.of());
        assertEquals(preview.fingerprint, outline.fingerprint());
        assertEquals(preview.targets.size(), outline.targets().stream().mapToInt(Integer::intValue).sum());
        assertEquals(3, preview.master.sections.size());
        assertEquals(0, preview.master.model.cells().length);
        var all = new java.util.TreeMap<String, Integer>();
        for (var bill : outline.bills()) bill.forEach((item, n) -> all.merge(item, n, Integer::sum));
        assertEquals(new java.util.TreeMap<>(preview.bill), all);
        // The turf below the floor of a tower turns to earth, whichever job looks at it.
        assertTrue(all.containsKey("dirt") && !all.containsKey("grass_block"), all.toString());
        var plain = new SchematicFile.Model("schem", model.width(), model.height(), model.length(), PALETTE, model.cells(), model.specified(), 0, 0, model.dataVersion(), 1);
        assertFalse(preview.fingerprint.equals(SchematicPlan.analyze("Two.schem", plain, List.of(), Map.of()).fingerprint));
    }

    private static void aBridgeHangsOnItsTowers() {
        var plan = MegabasePlan.of(towers());
        var bridge = plan.steps.stream().filter(s -> s.section() == 2).findFirst().orElseThrow();
        var job = MegabaseLoader.job(plan, "Two.schem", Map.of(), List.of(), bridge, false, null).plan();
        assertFalse(job.grounded);
        assertEquals("Two.schem#2 Bridge", job.name);
        assertEquals("Bridge of Two", StudioDesigns.title(job.name));
        // Nothing needs a column of earth from the ground, and the first planks touch a tower.
        assertEquals(List.of(), job.temps);
        var first = job.targets.get(job.order[0]);
        assertTrue(first.x() == 0 || first.x() == 7, "first at " + first);
        // The torch hangs on the wall of the west tower, which is not in this drawing.
        assertEquals(18, job.targets.size());
        assertEquals(0, job.report.unsupported());
    }

    private static void theSecondVisitKnowsTheFloor() {
        var plan = MegabasePlan.of(towers());
        var whole = plan.steps.stream().filter(s -> s.section() == 0 && !s.ground()).findFirst().orElseThrow();
        var job = MegabaseLoader.job(plan, "Two.schem", Map.of(), List.of(), whole, true, null);
        assertEquals(64, job.laid().cardinality());
        for (int t = job.laid().nextSetBit(0); t >= 0; t = job.laid().nextSetBit(t + 1)) assertEquals(0, job.plan().targets.get(t).y());
    }

    private static void aTerraceStartsOnTheSlope() {
        var plan = MegabasePlan.of(towers());
        var floor = plan.steps.stream().filter(s -> s.section() == 0 && s.ground()).findFirst().orElseThrow();
        var drop = new int[64];
        for (int i = 0; i < 64; i++) drop[i] = i % 8;
        var job = MegabaseLoader.job(plan, "Two.schem", Map.of(), List.of(), floor, false, drop);
        assertEquals(7, job.deep());
        assertEquals(64 + Arrays.stream(drop).sum(), job.plan().targets.size());
        assertEquals(List.of(), job.plan().temps);
        assertEquals(0, job.plan().report.unsupported());
        assertTrue(job.laid().isEmpty());
    }

    /** The largest drawing Studio writes: 256 x 256 x 128. Its cells may not cost seconds for each section. */
    private static void aFullSizeBaseIsCutQuickly() {
        int side = 256, height = 128;
        var cells = new short[side * side * height];
        var rows = new java.util.ArrayList<String>();
        int blocks = 0;
        for (int i = 0; i < 25; i++) {
            int x0 = i % 5 * 50, z0 = i / 5 * 50;
            rows.add(row("Hall " + i, "hall", 3, x0, 0, z0, 40, 30, 40));
            for (int y = 0; y < 30; y++) for (int z = z0; z < z0 + 40; z++) for (int x = x0; x < x0 + 40; x++)
                if (y % 5 == 0 || x == x0 || z == z0 || x == x0 + 39 || z == z0 + 39) { cells[(y * side + z) * side + x] = 1; blocks++; }
        }
        for (int x = 0; x < side; x++) for (int z = 45; z < side; z += 50) { cells[z * side + x] = 1; blocks++; }
        var model = new SchematicFile.Model("schem", side, height, side, PALETTE, cells, blocks, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1, "[" + String.join(",", rows) + "]", 0);
        long from = System.nanoTime();
        var plan = MegabasePlan.of(model);
        long read = System.nanoTime();
        var outline = MegabaseLoader.outline(plan, Map.of(), List.of());
        long outlined = System.nanoTime();
        var job = MegabaseLoader.job(plan, "Big.schem", Map.of(), List.of(), plan.steps.getLast(), false, null);
        long cut = System.nanoTime();
        assertEquals(blocks, outline.targets().stream().mapToInt(Integer::intValue).sum());
        Olympus.LOG.info(String.format("LAB_SCALE base blocks=%d sections=%d steps=%d read=%dms outline=%dms job=%dms jobBlocks=%d", blocks,
                plan.sections.size(), plan.steps.size(), (read - from) / 1_000_000, (outlined - read) / 1_000_000, (cut - outlined) / 1_000_000, job.plan().targets.size()));
    }

    /** Rooms of 8 x 8 in storeys of 4, with walls, floors, windows, torches and furniture. */
    static SchematicFile.Model city(int side, int height) {
        var palette = List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:spruce_planks", "minecraft:glass_pane",
                "minecraft:wall_torch[facing=east]", "minecraft:crafting_table", "minecraft:spruce_stairs[facing=west,half=bottom]");
        var cells = new short[side * side * height];
        int blocks = 0;
        for (int y = 0; y < height; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
            int s = y % 4, rx = x % 8, rz = z % 8;
            int c = s == 0 ? 2 : rx == 0 || rz == 0 ? s == 2 && (rx == 4 || rz == 4) ? 3 : 1 : s == 2 && rx == 1 && rz == 3 ? 4
                    : s == 1 && rx == 6 && rz == 6 ? 5 : s == 1 && rx == 2 && rz == 6 ? 6 : 0;
            if (x == side - 1 && c == 4) c = 0;
            cells[(y * side + z) * side + x] = (short) c;
            if (c != 0) blocks++;
        }
        return new SchematicFile.Model("schem", side, height, side, palette, cells, blocks, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
    }

    private static void costGrowsWithTheBlocksAndNotFaster() {
        SchematicPlan.analyze("warm", city(32, 16), List.of(), Map.of());
        double small = 0, large = 0;
        for (int[] size : new int[][]{{40, 12}, {80, 16}, {128, 24}, {160, 24}}) {
            var model = city(size[0], size[1]);
            System.gc();
            long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            long from = System.nanoTime();
            var plan = SchematicPlan.analyze("city", model, List.of(), Map.of());
            double ms = (System.nanoTime() - from) / 1e6;
            System.gc();
            long kept = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() - used;
            int n = plan.targets.size();
            if (small == 0) small = ms / n;
            large = ms / n;
            assertEquals(n, (int) Arrays.stream(plan.order).distinct().count());
            Olympus.LOG.info(String.format("LAB_SCALE blocks=%d volume=%d analyse=%.0fms per1000=%.1fms kept=%.1fMB temps=%d", n,
                    model.cells().length, ms, 1000 * ms / n, kept / 1e6, plan.temps.size()));
        }
        // Eight times the blocks may not cost more than thrice as much each, on a busy machine as well.
        assertTrue(large < 3 * small + 0.05, "per block " + small + " ms, then " + large + " ms");
    }
}
