package dev.olympus.server;

import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** How much of a house still goes up when one kind of material never comes. What hangs on a kind that the crew has to look for keeps everybody waiting. */
class RareKindTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    /** The materials that are gathered, and the blocks that need them. */
    private static final Map<String, Predicate<String>> KINDS = new LinkedHashMap<>();
    static {
        for (var wood : List.of("oak", "spruce", "birch", "dark_oak", "mangrove", "cherry", "acacia")) KINDS.put(wood, name("(stripped_)?" + wood + "_(log|wood|planks|slab|stairs|fence|fence_gate|door|trapdoor|pressure_plate)"));
        KINDS.put("mud", name("mud_.*|packed_mud"));
        KINDS.put("moss", name("moss.*"));
        KINDS.put("sand, glass", name("glass.*|.*_glass(_pane)?"));
        KINDS.put("sandstone", name(".*sandstone.*"));
        KINDS.put("clay", name("bricks|brick_.*|flower_pot"));
        KINDS.put("iron", name("lantern|iron_.*|.*weighted_pressure_plate|.*anvil|cauldron|blast_furnace|smithing_table|stonecutter|soul_lantern"));
        KINDS.put("gravel", name("gravel|coarse_dirt|.*_concrete"));
        KINDS.put("rock", name("cobblestone.*|stone.*|furnace|smoker"));
        KINDS.put("andesite", name(".*andesite.*"));
        KINDS.put("deepslate", name(".*deepslate.*"));
    }

    private static Predicate<String> name(String pattern) { return Pattern.compile(pattern).asMatchPredicate(); }

    static SchematicPlan plan(String name) throws IOException {
        var own = Path.of("src/smoke/resources/designs/" + name + ".schem");
        try (var in = Files.exists(own) ? Files.newInputStream(own) : RareKindTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            return SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of());
        }
    }

    /** The default house without spruce, mud and moss, which nobody found near the site of the 26th. While the walls waited for the floor it was 1,183 and 919. */
    @Test void theDefaultHouseGrowsWithoutWhatNobodyFinds() throws IOException {
        var plan = plan("default");
        assertEquals(1807, laid(plan, KINDS.get("spruce")).cardinality());
        assertEquals(1458, laid(plan, KINDS.get("spruce").or(KINDS.get("mud")).or(KINDS.get("moss"))).cardinality());
    }

    /** Lamps, carpets, flowers and ladders hang on the wall they are fixed to. More than that would be a wall that waits for a piece somewhere else. */
    @Test void hardlyAnythingElseHangsOnOneKind() throws IOException {
        for (var name : List.of("default", "small", "tiny", "mossmere", "lodge", "cottage", "keep", "lighthouse")) {
            var plan = plan(name);
            int all = plan.targets.size();
            assertEquals(all, laid(plan, item -> false).cardinality(), name + " can be laid at all");
            KINDS.forEach((kind, uses) -> {
                // Rock lies under every site, and the posts of the wall stand on it.
                if (kind.equals("rock") || kind.equals("andesite")) return;
                int own = (int) plan.targets.stream().filter(t -> uses.test(t.item())).count();
                int hang = all - own - laid(plan, uses).cardinality();
                assertTrue(hang <= 100, name + " without " + kind + ": " + hang + " other blocks hang on it");
            });
        }
    }

    /**
     * The blocks that go in when none of this kind comes. A cell waits for what it has to, for the one below it when the crew does not pass that one by, and
     * for a face to click on: a block beside it, a temporary one where the plan has nothing, or earth in the open cell of the kind that is missing.
     */
    static BitSet laid(SchematicPlan plan, Predicate<String> never) {
        int n = plan.targets.size(), plane = plan.width() * plan.length();
        var at = new int[plan.model.cells().length];
        Arrays.fill(at, -1);
        for (int t = 0; t < n; t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) at[plan.targets.get(t).cell()] = t;
        var gone = new BitSet(n);
        for (int t = 0; t < n; t++) gone.set(t, never.test(plan.targets.get(t).item()));
        var helped = new HashSet<Integer>();
        for (var temp : plan.temps) helped.add(temp.forTarget());
        var done = new BitSet(n);
        for (boolean on = true; on; ) {
            on = false;
            for (int t = done.nextClearBit(0); t < n; t = done.nextClearBit(t + 1)) {
                if (gone.get(t) || !Arrays.stream(plan.deps[t]).allMatch(done::get)) continue;
                int below = plan.targets.get(t).cell() - plane, b = below < 0 ? -1 : at[below];
                if (b >= 0 && b != t && plan.waitsFor(t, b) && !done.get(b) && !(gone.get(b) && passes(plan, at, b))) continue;
                if (!faced(plan, at, done, gone, helped, t)) continue;
                done.set(t);
                on = true;
            }
        }
        return done;
    }

    /** See SchematicBuild.passes: no wall goes on over a door, a liquid, a tile of the floor that nobody gets at from the yard, or the end of a row of logs. */
    private static boolean passes(SchematicPlan plan, int[] at, int b) {
        var target = plan.targets.get(b);
        if (target.mode() != SchematicPlan.Mode.PLACE || plan.state(target).getBlock() instanceof DoorBlock || plan.onlyEnds(b)) return false;
        if (plan.stage[b] != SchematicOrder.FOUNDATION) return true;
        for (int side = 0; side < 4; side++) {
            int x = target.x() + (side == 0 ? 1 : side == 1 ? -1 : 0), z = target.z() + (side == 2 ? 1 : side == 3 ? -1 : 0);
            if (x < 0 || z < 0 || x >= plan.width() || z >= plan.length() || at[z * plan.width() + x] < 0) return true;
        }
        return false;
    }

    private static boolean faced(SchematicPlan plan, int[] at, BitSet done, BitSet gone, java.util.Set<Integer> helped, int t) {
        var target = plan.targets.get(t);
        var want = plan.state(target);
        if (target.y() == 0 || target.mode() != SchematicPlan.Mode.PLACE || helped.contains(t)) return true;
        for (var side : ClickSpots.sides(want)) {
            int beside = target(plan, at, target.x() + side.getStepX(), target.y() + side.getStepY(), target.z() + side.getStepZ());
            if (beside < 0) { if (SchematicPlan.standsAlone(want)) return true; continue; }
            if (done.get(beside)) return true;
            int under = target(plan, at, target.x() + side.getStepX(), target.y() + side.getStepY() - 1, target.z() + side.getStepZ());
            boolean carried = under >= 0 && done.get(under);
            if (carried && want.hasProperty(BlockStateProperties.AXIS) && plan.state(plan.targets.get(beside)) == want) return true;
            // Earth in the open cell of a piece that comes late.
            if (gone.get(beside) && SchematicPlan.standsAlone(want)) {
                var other = plan.targets.get(beside);
                for (var way : net.minecraft.core.Direction.values()) {
                    int next = target(plan, at, other.x() + way.getStepX(), other.y() + way.getStepY(), other.z() + way.getStepZ());
                    if (next >= 0 && next != t && done.get(next)) return true;
                }
            }
        }
        return false;
    }

    private static int target(SchematicPlan plan, int[] at, int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x >= plan.width() || y >= plan.height() || z >= plan.length() ? -1 : at[(y * plan.length() + z) * plan.width() + x];
    }
}
