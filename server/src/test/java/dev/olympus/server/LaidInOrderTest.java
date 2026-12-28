package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lays the example designs block by block in the order of the plan, on grass, with the clicks that vanilla answers. A block
 * that is covered up before its turn, or that has nothing to click on when it comes, is found here without a server.
 */
class LaidInOrderTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    @Test void everyBlockOfAnExampleHasAClickWhenItsTurnComes() throws IOException {
        for (var name : List.of("mossmere", "cottage", "teahouse", "lodge", "keep", "lighthouse", "villa", "baths", "aurelia")) {
            SchematicPlan plan;
            try (var in = LaidInOrderTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
                plan = SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), List.of(), Map.of());
            }
            assertEquals(List.of(), lay(plan), name);
            assertTrue(hanging(plan) > 0, name + " has something that hangs from the block above it");
        }
    }

    /** Blocks that come before the one below them. Both would stand still if the upper one waited for the lower one. */
    private static int hanging(SchematicPlan plan) {
        var at = new HashMap<Integer, Integer>();
        for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).mode() == SchematicPlan.Mode.PLACE) at.put(plan.targets.get(t).cell(), t);
        int count = 0;
        for (int t : at.values()) {
            var lower = at.get(plan.targets.get(t).cell() - plan.width() * plan.length());
            if (lower == null || plan.rank[lower] < plan.rank[t]) continue;
            // The last log of a row does not hang on the board over it. See CornerLogTest.
            if (plan.onlyEnds(lower)) continue;
            assertFalse(plan.waitsFor(t, lower));
            count++;
        }
        return count;
    }

    /** The cells without a click at their turn, nor when the rest stands. */
    private static List<String> lay(SchematicPlan plan) {
        var bench = new ClickBench();
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        for (int x = -4; x < plan.width() + 4; x++) for (int z = -4; z < plan.length() + 4; z++) {
            boolean inside = x >= 0 && z >= 0 && x < plan.width() && z < plan.length();
            bench.set(ORIGIN.offset(x, -1, z), grass);
            // A cell of the lowest layer that the drawing leaves alone keeps its ground.
            if (!inside || plan.model.cells()[z * plan.width() + x] < 0) bench.set(ORIGIN.offset(x, 0, z), grass);
        }
        var temps = new HashMap<Integer, List<BlockPos>>();
        for (var t : plan.temps) temps.computeIfAbsent(t.forTarget(), k -> new ArrayList<>()).add(ORIGIN.offset(t.x(), t.y(), t.z()));
        var planned = plan.targets.stream().map(t -> ORIGIN.offset(t.x(), t.y(), t.z())).collect(Collectors.toSet());
        var lost = new ArrayList<SchematicPlan.Target>();
        for (int t : plan.order) {
            var target = plan.targets.get(t);
            var want = plan.state(target);
            var pos = ORIGIN.offset(target.x(), target.y(), target.z());
            var added = temps.getOrDefault(t, List.of()).stream().filter(at -> bench.get(at).isAir()).toList();
            for (var at : added) bench.set(at, Blocks.DIRT.defaultBlockState());
            // Double chests have a rule of their own, and the other modes click on what stands already.
            if (target.mode() == SchematicPlan.Mode.PLACE && !plan.chestPairs.containsKey(target.cell())
                    && !click(bench, target.item(), want, pos) && !propped(bench, planned, target.item(), want, pos))
                lost.add(target);
            else bench.set(pos, want);
            var partner = SchematicPlan.partner(want, pos);
            if (partner != null) bench.set(partner, want);
            for (var at : added) if (bench.get(at).is(Blocks.DIRT)) bench.set(at, Blocks.AIR.defaultBlockState());
        }
        // The builder comes back to a cell when something changes beside it. An upside-down stair with its steps to the wall
        // behind it can only be clicked from below, at the block above, and that one is laid later.
        assertTrue(lost.size() <= Math.max(1, plan.targets.size() / 10_000), "Hardly a block is left for later: " + lost);
        return lost.stream().filter(t -> !click(bench, t.item(), plan.state(t), ORIGIN.offset(t.x(), t.y(), t.z())))
                .map(t -> t.x() + "," + t.y() + "," + t.z() + " " + BlockStateParser.serialize(plan.state(t))).toList();
    }

    /** At most eight clicks, for petals and candles that are added one by one. */
    private static boolean click(ClickBench bench, String item, BlockState want, BlockPos pos) {
        var rules = PlaceableTest.rules(want);
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item)));
        for (int i = 0; i < 8; i++) {
            var step = new BlockState[1];
            var whole = new boolean[1];
            bench.shots(stack, pos, want, shot -> {
                if (bench.get(pos).isAir() && !ClickSpots.follows(want, shot.state(), shot.eye(), pos)) return false;
                var progress = SchematicRules.progress(rules, PlaceableTest.rules(shot.state()));
                if (progress == SchematicRules.Progress.PARTIAL) step[0] = shot.state();
                return whole[0] = progress == SchematicRules.Progress.COMPLETE;
            });
            if (whole[0]) return true;
            if (step[0] == null || step[0] == bench.get(pos)) return false;
            bench.set(pos, step[0]);
        }
        return false;
    }

    /** A builder may put one more temporary block beside a cell, where the plan has nothing. See the helper of SchematicBuild. */
    private static boolean propped(ClickBench bench, Set<BlockPos> planned, String item, BlockState want, BlockPos pos) {
        if (!SchematicPlan.standsAlone(want)) return false;
        for (var side : ClickSpots.sides(want)) {
            var beside = pos.relative(side);
            if (!bench.get(beside).isAir() || planned.contains(beside)) continue;
            bench.set(beside, Blocks.DIRT.defaultBlockState());
            boolean found = click(bench, item, want, pos);
            bench.set(beside, Blocks.AIR.defaultBlockState());
            if (found) return true;
        }
        return false;
    }
}
