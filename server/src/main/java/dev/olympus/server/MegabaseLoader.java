package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reads the drawing of a base and prepares the job for one section, on a thread of its own. The whole drawing is kept only
 * while a section is being cut from it: 256 x 256 x 128 cells are 17 MB, and hours lie between two sections.
 */
final class MegabaseLoader implements AutoCloseable {
    /** What the scheduler knows about a base without holding its cells. */
    record Outline(MegabasePlan plan, List<Integer> targets, List<Map<String, Integer>> bills,
                   List<Map<String, Integer>> floors, String fingerprint) {}
    /**
     * One job, analysed.
     * @param laid cells a crew has finished already
     * @param deep layers of a terrace below the box of the section
     */
    record Job(MegabasePlan.Step step, SchematicPlan plan, BitSet laid, int deep) {}

    private final Path config;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
            .name("Olympus megabase").priority(Thread.MIN_PRIORITY).factory());
    private java.lang.ref.SoftReference<MegabasePlan> last = new java.lang.ref.SoftReference<>(null);
    private String lastKey;

    MegabaseLoader(Path config) { this.config = config; }

    CompletableFuture<Outline> outline(String file, Map<String, String> swaps, List<SchematicMaterials.Recipe> recipes) {
        return CompletableFuture.supplyAsync(() -> outline(plan(file), swaps, recipes), worker);
    }

    CompletableFuture<Job> job(String file, Map<String, String> swaps, List<SchematicMaterials.Recipe> recipes,
                               MegabasePlan.Step step, boolean floorLies, int[] drop) {
        return CompletableFuture.supplyAsync(() -> job(plan(file), file, swaps, recipes, step, floorLies, drop), worker);
    }

    private MegabasePlan plan(String file) {
        try {
            var path = BlueprintLibrary.locate(config, file);
            String key = file + "/" + java.nio.file.Files.size(path) + "/" + java.nio.file.Files.getLastModifiedTime(path).toMillis();
            var known = last.get();
            if (known != null && key.equals(lastKey)) return known;
            var plan = MegabasePlan.of(SchematicFile.read(path));
            if (plan == null) throw new IllegalArgumentException("The drawing has no sections any more");
            last = new java.lang.ref.SoftReference<>(plan);
            lastKey = key;
            return plan;
        } catch (IOException missing) {
            throw new IllegalArgumentException("Restore the drawing " + file + " in the blueprint folder", missing);
        }
    }

    private static java.util.function.Predicate<String> sourcing(List<SchematicMaterials.Recipe> recipes) {
        return SchematicMaterials.sourcing(SchematicPlan.executable(recipes), SchematicPlan.SOURCES, SchematicPlan.SKILLS);
    }

    private static SchematicPlan.Entry[] entries(MegabasePlan plan, Map<String, String> swaps, java.util.function.Predicate<String> own) {
        var palette = plan.model.palette();
        var out = new SchematicPlan.Entry[palette.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = SchematicPlan.classify(palette.get(i), SchematicPlan.parse(palette.get(i), plan.model.dataVersion(), swaps), own);
        return out;
    }

    static Outline outline(MegabasePlan plan, Map<String, String> swaps, List<SchematicMaterials.Recipe> recipes) {
        var own = sourcing(recipes);
        var drawn = entries(plan, swaps, own);
        // The bill is about what gets built: earth, not turf, below a wall. The wall can belong to another section.
        var settled = SchematicPlan.settled(plan.model, drawn, SchematicPlan.Beside.NOTHING, own);
        var entries = settled.entries();
        var targets = new ArrayList<Integer>();
        var bills = new ArrayList<Map<String, Integer>>();
        var floors = new ArrayList<Map<String, Integer>>();
        for (int i = 0; i < 2 * plan.sections.size(); i++) {
            boolean floor = i % 2 == 0;
            var counts = new int[entries.length];
            plan.count(i / 2, floor, settled.model().cells(), counts);
            var bill = new TreeMap<String, Integer>();
            int total = 0;
            for (int c = 0; c < counts.length; c++) {
                var e = entries[c];
                if (counts[c] == 0 || e.mode() == SchematicPlan.Mode.AIR || e.mode() == SchematicPlan.Mode.SKIP
                        || e.mode() == SchematicPlan.Mode.SECONDARY) continue;
                bill.merge(e.item(), counts[c] * e.units(), Integer::sum);
                if (e.mode() == SchematicPlan.Mode.POT) bill.merge(e.extra(), counts[c], Integer::sum);
                if (e.waterlogged()) bill.merge("water_bucket", counts[c], Integer::sum);
                total += e.waterlogged() ? 2 * counts[c] : counts[c];
            }
            (floor ? floors : bills).add(Map.copyOf(bill));
            if (!floor) targets.add(total);
        }
        return new Outline(plan.outline(), List.copyOf(targets), List.copyOf(bills), List.copyOf(floors), SchematicPlan.fingerprint(plan.model, drawn));
    }

    /** The file name and the number of the section tell its receipts from those of an ordinary build. */
    static String name(String file, int section, String title) { return file + "#" + section + " " + title; }
    static String prefix(String file, int section) { return file + "#" + section + " "; }
    /** No blueprint file can have such a name. */
    static boolean owns(String receipt) { return receipt.indexOf('#') > 0; }

    /** @param drop missing ground for each column, or null where the usual footing is enough */
    static Job job(MegabasePlan plan, String file, Map<String, String> swaps, List<SchematicMaterials.Recipe> recipes,
                   MegabasePlan.Step step, boolean floorLies, int[] drop) {
        var s = plan.sections.get(step.section());
        var entries = entries(plan, swaps, sourcing(recipes));
        // What the next section will have there counts as support. Until it stands the crew waits with that one block.
        int deep = drop == null ? 0 : java.util.Arrays.stream(drop).max().orElse(0);
        var beside = new SchematicPlan.Beside() {
            @Override public net.minecraft.world.level.block.state.BlockState at(int x, int y, int z) {
                if (drop != null && y < deep) return x >= 0 && z >= 0 && x < s.width() && z < s.depth() && y < deep - drop[z * s.width() + x]
                        ? net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState() : null;
                int bx = s.x() + x, by = s.y() + y - deep, bz = s.z() + z;
                var m = plan.model;
                if (bx < 0 || by < 0 || bz < 0 || bx >= m.width() || by >= m.height() || bz >= m.length()) return null;
                short c = m.cells()[m.index(bx, by, bz)];
                return c < 0 || entries[c].mode() == SchematicPlan.Mode.AIR || entries[c].mode() == SchematicPlan.Mode.SKIP
                        || s.holds(bx, by, bz) && plan.owns(step.section(), bx, by, bz) ? null : entries[c].state();
            }
            @Override public boolean ground() { return !plan.hangs(step.section()); }
        };
        var cut = plan.cut(step);
        var job = SchematicPlan.analyze(name(file, step.section(), s.name()), deep == 0 ? cut : MegabasePlan.onTerrace(cut, drop), recipes, swaps, beside);
        var laid = new BitSet(job.targets.size());
        if (floorLies && deep == 0 && !step.ground()) for (int t = 0; t < job.targets.size(); t++)
            if (job.targets.get(t).y() == plan.bottom(step.section()) && job.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) laid.set(t);
        return new Job(step, job, laid, deep);
    }

    @Override public void close() { worker.shutdownNow(); }
}
