package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CellChainTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    @Test void theLongestWayCounts() {
        // 0 <- 1 <- 2 <- 3, and 4 waits for 0 alone.
        assertArrayEquals(new int[]{3, 2, 1, 0, 0}, CellChain.lengths(new int[]{0, 1, 2, 3, 4}, new int[][]{{}, {0}, {1, 0}, {2}, {0}}));
        // The order of the plan decides, not the number of the cell. Two that wait for each other are no endless row.
        assertArrayEquals(new int[]{0, 1}, CellChain.lengths(new int[]{1, 0}, new int[][]{{1}, {0}}));
    }

    /** A gable post of four bricks with a beam of three logs from its top to another one, boards on the beam, and a low wall beside it. */
    @Test void aPostOfTheGableComesBeforeTheLowWall() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x : new int[]{0, 4}) for (int y = 0; y < 4; y++) blocks.put(new BlockPos(x, y, 0), "minecraft:stone_bricks");
        for (int x = 1; x < 4; x++) blocks.put(new BlockPos(x, 3, 0), "minecraft:oak_log[axis=x]");
        for (int x = 0; x < 5; x++) blocks.put(new BlockPos(x, 4, 0), "minecraft:oak_planks");
        for (int x = 0; x < 5; x++) blocks.put(new BlockPos(x, 0, 2), "minecraft:stone_bricks");
        var plan = plan(5, 5, 3, blocks);
        var chain = CellChain.of(plan, beneath(plan));
        int foot = Math.max(chain[at(plan, 0, 0, 0)], chain[at(plan, 4, 0, 0)]);
        // Three bricks over it, two logs from there, and the board on the second one. The third log has a face at the other post.
        assertEquals(6, foot);
        assertEquals(3, Math.max(chain[at(plan, 0, 3, 0)], chain[at(plan, 4, 3, 0)]));
        assertEquals(5, Math.min(chain[at(plan, 0, 0, 0)], chain[at(plan, 4, 0, 0)]));
        for (int x = 0; x < 5; x++) assertEquals(0, chain[at(plan, x, 0, 2)]);
    }

    private static int at(SchematicPlan plan, int x, int y, int z) {
        for (int t = 0; t < plan.targets.size(); t++) { var c = plan.targets.get(t); if (c.x() == x && c.y() == y && c.z() == z) return t; }
        throw new AssertionError(x + "," + y + "," + z);
    }

    private static int[] beneath(SchematicPlan plan) {
        var out = new int[plan.targets.size()];
        for (int t = 0; t < out.length; t++) {
            out[t] = -1;
            for (int b = 0; b < out.length; b++) if (plan.targets.get(b).cell() == plan.targets.get(t).cell() - plan.width() * plan.length() && plan.waitsFor(t, b)) out[t] = b;
        }
        return out;
    }

    private static SchematicPlan plan(int w, int h, int l, Map<BlockPos, String> blocks) {
        var palette = new ArrayList<>(List.of("minecraft:air"));
        palette.addAll(new LinkedHashSet<>(blocks.values()));
        var cells = new short[w * h * l];
        blocks.forEach((at, id) -> cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) palette.indexOf(id));
        return SchematicPlan.analyze("chain", new SchematicFile.Model("schem", w, h, l, palette, cells, blocks.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1), List.of(), Map.of());
    }
}
