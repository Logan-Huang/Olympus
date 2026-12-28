package dev.olympus.server;

import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The last log of a row under the edge of a roof, which the plan lays after the board over it. "mossmere" is the lodge of the building tests. */
class CornerLogTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    @Test void theBoardWaitsForTheLogUnderIt() throws IOException {
        var plan = plan("mossmere");
        var at = cells(plan);
        for (int x : new int[]{2, 23}) {
            int board = at[cell(plan, x, 8, 1)], log = at[cell(plan, x, 7, 1)];
            assertEquals("spruce_log", plan.targets.get(log).item());
            assertTrue(plan.rank[board] < plan.rank[log], "the plan lays the board at " + x + " first");
            assertTrue(plan.onlyEnds(log) && plan.waitsFor(board, log), "and it waits all the same");
        }
        // A log in the middle of the row and one of the other wall come first in the plan already.
        assertTrue(plan.waitsFor(at[cell(plan, 10, 8, 1)], at[cell(plan, 10, 7, 1)]));
        assertTrue(plan.waitsFor(at[cell(plan, 23, 8, 12)], at[cell(plan, 23, 7, 12)]));
        // A post keeps its sides, so nothing new waits for it.
        assertFalse(plan.onlyEnds(at[cell(plan, 23, 6, 1)]));
    }

    /** How many cells of each example wait for one that the plan lays later, and whether everything can still be laid. */
    @Test void nothingGoesRoundInAnyExample() throws IOException {
        var added = new LinkedHashMap<String, Integer>();
        for (var name : List.of("mossmere", "cottage", "teahouse", "lodge", "keep", "lighthouse", "villa", "baths", "aurelia")) {
            var plan = plan(name);
            var at = cells(plan);
            var waits = new int[plan.targets.size()];
            Arrays.fill(waits, -1);
            var plain = waits.clone();
            int more = 0;
            for (int t = 0; t < waits.length; t++) {
                int below = plan.targets.get(t).cell() - plan.width() * plan.length(), b = below < 0 ? -1 : at[below];
                if (b < 0 || b == t || !plan.waitsFor(t, b)) continue;
                waits[t] = b;
                if (plan.rank[b] < plan.rank[t]) plain[t] = b;
                else more++;
            }
            added.put(name, more);
            var before = laid(plan, at, plain);
            assertEquals(before, laid(plan, at, waits), name);
            assertEquals(waits.length, before.cardinality(), name + " can be laid at all");
        }
        assertEquals(Map.of("mossmere", 2, "cottage", 0, "teahouse", 0, "lodge", 0, "keep", 0, "lighthouse", 0, "villa", 0, "baths", 0, "aurelia", 0), added);
    }

    /**
     * What gets laid when every cell waits for what it has to and needs a face besides. That is a block beside it, a temporary one where the plan has
     * nothing, or one in the next cell of its row with something under it. The builders begin a row in these ways as well.
     */
    private static BitSet laid(SchematicPlan plan, int[] at, int[] waits) {
        var done = new BitSet(waits.length);
        Set<Integer> helped = new HashSet<>();
        for (var temp : plan.temps) helped.add(temp.forTarget());
        for (boolean on = true; on; ) {
            on = false;
            for (int t = done.nextClearBit(0); t < waits.length; t = done.nextClearBit(t + 1)) {
                if (waits[t] >= 0 && !done.get(waits[t]) || !Arrays.stream(plan.deps[t]).allMatch(done::get)) continue;
                var target = plan.targets.get(t);
                var want = plan.state(target);
                boolean face = target.y() == 0 || target.mode() != SchematicPlan.Mode.PLACE || helped.contains(t);
                if (!face) for (var side : ClickSpots.sides(want)) {
                    int x = target.x() + side.getStepX(), y = target.y() + side.getStepY(), z = target.z() + side.getStepZ();
                    boolean inside = x >= 0 && y >= 0 && z >= 0 && x < plan.width() && y < plan.height() && z < plan.length();
                    int beside = inside ? at[cell(plan, x, y, z)] : -1;
                    if (beside < 0) face = SchematicPlan.standsAlone(want);
                    else face = done.get(beside) || want.hasProperty(BlockStateProperties.AXIS) && plan.state(plan.targets.get(beside)) == want
                            && y > 0 && at[cell(plan, x, y - 1, z)] >= 0 && done.get(at[cell(plan, x, y - 1, z)]);
                    if (face) break;
                }
                if (face) { done.set(t); on = true; }
            }
        }
        return done;
    }

    private static int cell(SchematicPlan plan, int x, int y, int z) { return (y * plan.length() + z) * plan.width() + x; }

    /** The target in each cell, or -1. */
    private static int[] cells(SchematicPlan plan) {
        var at = new int[plan.model.cells().length];
        Arrays.fill(at, -1);
        for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) at[plan.targets.get(t).cell()] = t;
        return at;
    }

    private static SchematicPlan plan(String name) throws IOException {
        try (var in = CornerLogTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            return SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of());
        }
    }
}
