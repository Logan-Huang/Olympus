package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** Whatever a design may name, vanilla lets somebody place it in that state with ordinary clicks. */
final class PlaceableTest {
    /** What may stand beside the cell. The first one that works is enough. */
    private static final List<String> SOILS = List.of("stone", "grass_block", "farmland", "sand", "soul_sand", "crimson_nylium", "end_stone", "oak_log", "jungle_log", "clay");

    @BeforeAll static void registry() { ClickBench.start(); }

    /** Every combination of the properties a design may choose for this block. */
    static List<BlockState> choices(String id, Map<String, List<String>> props) {
        var states = List.of(id);
        for (var p : props.entrySet()) {
            var more = new ArrayList<String>();
            for (var s : states) for (var v : p.getValue()) more.add(s + (s.contains("[") ? "," : "[") + p.getKey() + "=" + v);
            states = more;
        }
        return states.stream().map(s -> ClickBench.state(s.contains("[") ? s + "]" : s)).toList();
    }

    static SchematicRules.State rules(BlockState state) { return SchematicRules.State.parse(BlockStateParser.serialize(state)); }

    @Test void everyBlockOfTheTableHasALegalClickForEveryStateItOffers() {
        var refused = new TreeMap<String, Object>();
        var bench = new ClickBench();
        // Blocks of one class with the same choices answer a click the same way. One of them is enough.
        var clicked = new HashSet<String>();
        BlockFamilies.rows().forEach((id, row) -> {
            var open = new LinkedHashSet<BlockState>();
            for (var state : choices(id, row.props())) {
                var entry = SchematicPlan.classify(id, state, item -> true);
                String why = SchematicPlan.unplaceable(state);
                if (why != null || entry.mode() == SchematicPlan.Mode.SECONDARY) refused.put(id, state + " " + why);
                else if (entry.mode() == SchematicPlan.Mode.PLACE) open.add(state);
            }
            if (open.isEmpty() || !clicked.add(open.iterator().next().getBlock().getClass().getName() + row.props())) return;
            click(bench, open);
            if (!open.isEmpty()) refused.put(id, open.stream().map(s -> BlockStateParser.serialize(s).replace("minecraft:" + id, "")).toList());
        });
        assertEquals(Map.of(), refused);
    }

    /** The drawing puts lanterns only below these. The game refuses the others. */
    @Test void aLanternHangsBelowAClosedUnderside() {
        var holds = List.of("stone", "oak_slab[type=bottom]", "oak_slab[type=double]", "oak_stairs[half=bottom]", "oak_fence", "cobblestone_wall", "iron_chain[axis=y]", "glass");
        var drops = List.of("oak_slab[type=top]", "oak_stairs[half=top]", "iron_chain[axis=x]", "oak_leaves", "torch");
        for (String above : holds) assertTrue(hangs(above), above);
        for (String above : drops) assertFalse(hangs(above), above);
    }

    private static boolean hangs(String above) {
        var bench = new ClickBench();
        bench.set(ClickBench.CELL.above(), ClickBench.state(above));
        var found = new boolean[1];
        bench.shots(new ItemStack(net.minecraft.world.item.Items.LANTERN), ClickBench.CELL, shot -> found[0] |= shot.state().getValue(net.minecraft.world.level.block.LanternBlock.HANGING));
        return found[0];
    }

    /** What the plan and the standing places expect of a block must never hide a click that the game accepts, nor leave the
     * builder without a hint when only one way to look will do. */
    @Test void theBuilderAsksTheSidesAndTurnsTheWayThatVanillaAnswers() {
        var wrong = new TreeMap<String, String>();
        var seen = new HashSet<String>();
        BlockFamilies.rows().forEach((id, row) -> {
            for (var want : choices(id, row.props())) {
                var entry = SchematicPlan.classify(id, want, item -> true);
                String kind = want.getBlock().getClass().getSimpleName() + BlockStateParser.serialize(want).replaceAll("^[^\\[]*", "");
                // A second candle or petal goes onto the first.
                if (entry.mode() != SchematicPlan.Mode.PLACE || kind.matches(".*(amount|candles|layers)=[2-8].*") || !seen.add(kind)) continue;
                var sides = new TreeSet<Direction>();
                var looks = new TreeSet<Direction>();
                for (var side : Direction.values()) for (var soil : List.of("stone", "grass_block", "jungle_log")) {
                    if (sides.contains(side)) break;
                    var bench = new ClickBench();
                    bench.set(ClickBench.CELL.relative(side), ClickBench.state(soil));
                    bench.shots(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(entry.item()))), ClickBench.CELL, shot -> {
                        if (SchematicRules.progress(rules(want), rules(shot.state())) == SchematicRules.Progress.NONE) return false;
                        sides.add(side);
                        looks.add(shot.look());
                        return looks.size() == 4;
                    });
                }
                if (sides.isEmpty()) continue;
                int look = ClickSpots.look(want);
                if (ClickSpots.turned(want) && !sides.equals(new TreeSet<>(ClickSpots.sides(want))) || !ClickSpots.sides(want).containsAll(sides) || look >= 0 && !looks.contains(Direction.values()[look]) || look < 0 && looks.size() == 1)
                    wrong.put(kind, "clicks " + sides + " looking " + looks + ", expected " + ClickSpots.sides(want) + " looking " + (look < 0 ? "any way" : Direction.values()[look]));
            }
        });
        assertEquals(Map.of(), wrong);
    }

    /** Strike every state off the list that a click reaches. A stack is reached from the one below it. */
    private static void click(ClickBench bench, Set<BlockState> open) {
        var entry = SchematicPlan.classify("", open.iterator().next(), item -> true);
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(entry.item())));
        var reached = new ArrayList<BlockState>();
        for (var soil : SOILS) for (int extra = 0; extra < 3; extra++) for (var side : Direction.values()) {
            if (open.isEmpty()) return;
            ground(bench, soil, extra, side);
            bench.shots(stack, ClickBench.CELL, shot -> hit(open, reached, shot.state()));
        }
        // Counts go up one by one, at most eight times: the layers of snow.
        for (int step = 0; step < 8 && !open.isEmpty(); step++) {
            var from = List.copyOf(reached);
            reached.clear();
            for (var state : from) {
                ground(bench, "grass_block", 0, Direction.DOWN);
                bench.set(ClickBench.CELL, state);
                bench.shots(stack, ClickBench.CELL, shot -> hit(open, reached, shot.state()));
            }
        }
    }

    private static boolean hit(Set<BlockState> open, List<BlockState> reached, BlockState state) {
        boolean near = false;
        for (var it = open.iterator(); it.hasNext(); ) {
            var progress = SchematicRules.progress(rules(it.next()), rules(state));
            if (progress == SchematicRules.Progress.COMPLETE) it.remove();
            near |= progress != SchematicRules.Progress.NONE;
        }
        if (near && !reached.contains(state)) reached.add(state);
        return open.isEmpty();
    }

    private static void ground(ClickBench bench, String soil, int extra, Direction side) {
        bench.clear();
        if (extra == 1) bench.set(ClickBench.CELL.below(), ClickBench.state(soil));
        if (extra == 2) bench.set(ClickBench.CELL.above(), ClickBench.state(soil));
        bench.set(ClickBench.CELL.relative(side), ClickBench.state(soil));
    }
}
