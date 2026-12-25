package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What a building misses, as a small drawing of its own for the ordinary site crew. The missing cells are the work. What
 * still stands round them is known to the plan, only to hold them, and is never touched. All other cells stay unspecified.
 * Its lowest row is always that of the building, so that the footing below it is judged as for a new one.
 */
final class RepairPlan {
    /** Larger damage is done in turns, so that a drawing stays small and no crew walks round a whole castle. */
    static final int CELLS = 256, SPAN = 24;

    /**
     * One turn. beside is what stands round the missing cells now. given are floors that stand and are on the drawing all
     * the same, because snow is to be swept off them. work are the missing cells of this turn.
     */
    record Draft(String name, BlockPos origin, SchematicFile.Model model, Map<BlockPos, BlockState> beside, BitSet given, List<BlockPos> work) {
        SchematicPlan plan(List<SchematicMaterials.Recipe> recipes) {
            return SchematicPlan.analyze(name, model, recipes, Map.of(), (x, y, z) -> beside.get(origin.offset(x, y, z)));
        }
    }

    private RepairPlan() {}

    /**
     * @param lost  the building's missing blocks, in the order they can go back
     * @param wait  missing cells that this turn leaves alone
     * @param steps the crew's own temporary blocks from an earlier turn. The drawing reaches them, and cleanup takes them down
     * @param world the block that stands somewhere now
     * @param drawn whether a cell belongs to the building
     * @return null when there is nothing to do
     */
    static Draft draft(String name, BlockPos corner, Map<BlockPos, BlockState> lost, Predicate<BlockPos> wait, Collection<BlockPos> steps,
                       Function<BlockPos, BlockState> world, Predicate<BlockPos> drawn) {
        var work = new LinkedHashMap<BlockPos, BlockState>();
        BlockPos first = null;
        for (var e : lost.entrySet()) {
            var pos = e.getKey();
            if (wait.test(pos) || work.size() >= CELLS) continue;
            if (first == null) first = pos;
            if (!near(first, pos)) continue;
            work.put(pos, e.getValue());
            // A door or a bed goes in whole.
            for (var other : Direction.values()) {
                var half = pos.relative(other);
                if (lost.containsKey(half) && (half.equals(SchematicPlan.partner(e.getValue(), pos)) && !SchematicPlan.secondary(e.getValue())
                        || pos.equals(SchematicPlan.partner(lost.get(half), half)) && !SchematicPlan.secondary(lost.get(half))))
                    work.put(half, lost.get(half));
            }
        }
        var props = new ArrayList<BlockPos>();
        for (var step : steps) {
            if (first == null) first = step;
            if (near(first, step)) props.add(step);
        }
        if (first == null) return null;

        var cells = new HashMap<BlockPos, BlockState>(work);
        var beside = new HashMap<BlockPos, BlockState>();
        var given = new HashSet<BlockPos>();
        var air = Blocks.AIR.defaultBlockState();
        for (var pos : work.keySet()) for (var next : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            if (next.getY() < corner.getY() || cells.containsKey(next) || lost.containsKey(next)) continue;
            var state = world.apply(next);
            if (!stands(state)) continue;
            beside.put(next.immutable(), state);
        }
        for (var pos : work.keySet()) {
            // What slid down on top of a hole in the floor lies on its new block afterwards.
            for (var up = pos.above(); world.apply(up).getBlock() instanceof FallingBlock && !lost.containsKey(up) && !drawn.test(up); up = up.above()) {
                cells.put(up, air);
                beside.remove(up);
            }
            // It snows through a hole in the roof as long as it is open. The floor below is swept in the end.
            var floor = pos.below();
            while (floor.getY() >= corner.getY() && !lost.containsKey(floor) && (world.apply(floor).isAir() || world.apply(floor).is(Blocks.SNOW))) floor = floor.below();
            if (floor.getY() < corner.getY() || pos.getY() - floor.getY() < 3 || !work.containsKey(floor) && !(drawn.test(floor) && stands(world.apply(floor)))) continue;
            if (cells.putIfAbsent(floor, world.apply(floor)) == null) given.add(floor);
            for (int up = 1; up <= 2; up++) {
                cells.put(floor.above(up), air);
                beside.remove(floor.above(up));
            }
        }

        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1, y1 = corner.getY();
        for (var group : List.of(work.keySet(), props)) for (var pos : group) {
            x0 = Math.min(x0, pos.getX() - 1);
            z0 = Math.min(z0, pos.getZ() - 1);
            x1 = Math.max(x1, pos.getX() + 1);
            z1 = Math.max(z1, pos.getZ() + 1);
            y1 = Math.max(y1, pos.getY() + 1);
        }
        for (var pos : cells.keySet()) y1 = Math.max(y1, pos.getY());
        int width = x1 - x0 + 1, length = z1 - z0 + 1, height = y1 - corner.getY() + 1;
        var origin = new BlockPos(x0, corner.getY(), z0);
        var grid = new short[width * length * height];
        java.util.Arrays.fill(grid, (short) -1);
        var palette = new LinkedHashMap<String, Integer>();
        var givenCells = new BitSet(grid.length);
        for (var e : cells.entrySet()) {
            var at = e.getKey().subtract(origin);
            int cell = (at.getY() * length + at.getZ()) * width + at.getX();
            grid[cell] = palette.computeIfAbsent(BlockStateParser.serialize(e.getValue()), k -> palette.size()).shortValue();
            if (given.contains(e.getKey())) givenCells.set(cell);
        }
        return new Draft(name, origin, new SchematicFile.Model("repair", width, height, length, List.copyOf(palette.keySet()), grid, cells.size(), 0, 0, 0, 1),
                Map.copyOf(beside), givenCells, List.copyOf(work.keySet()));
    }

    private static boolean near(BlockPos first, BlockPos pos) {
        return Math.abs(pos.getX() - first.getX()) <= SPAN && Math.abs(pos.getZ() - first.getZ()) <= SPAN;
    }

    /** Something a block can be put against. Snow, sand and water in a breach are not. */
    private static boolean stands(BlockState state) {
        return !state.isAir() && !state.canBeReplaced() && state.getFluidState().isEmpty() && !state.is(Blocks.SNOW)
                && !state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }
}
