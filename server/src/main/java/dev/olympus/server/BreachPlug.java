package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Closes a hole in a wall for the night with earth or stone, where nobody can repair it before dark. The cells stay on the
 * damage record, and whoever repairs the wall takes the earth out first.
 */
final class BreachPlug implements Skill {
    private static final List<String> FILL = List.of("dirt", "cobblestone", "cobbled_deepslate");
    static final int MOST = 24;

    private final Tasks tasks;
    private final ArrayDeque<BlockPos> cells;
    private final Consumer<BlockPos> laid;
    private Skill action;
    private boolean placing;
    private int ticks, count;

    /** @param laid hears of every block at once, so that none is forgotten when this ends early */
    BreachPlug(Tasks tasks, List<BlockPos> cells, Consumer<BlockPos> laid) {
        this.tasks = tasks;
        this.laid = laid;
        this.cells = new ArrayDeque<>(cells);
    }

    /** Where a monster could walk in: open cells of a wall that stand on something, and the ones above them. Lowest first. */
    static List<BlockPos> openings(Function<BlockPos, BlockState> world, Map<BlockPos, BlockState> lost) {
        var out = new ArrayList<BlockPos>();
        for (var e : lost.entrySet()) {
            var feet = e.getKey();
            if (!wall(world, lost, feet) || !world.apply(feet.below()).isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) continue;
            out.add(feet);
            if (wall(world, lost, feet.above())) out.add(feet.above());
        }
        out.sort(Comparator.comparingInt(BlockPos::getY));
        return out;
    }

    private static boolean wall(Function<BlockPos, BlockState> world, Map<BlockPos, BlockState> lost, BlockPos pos) {
        var target = lost.get(pos);
        var now = world.apply(pos);
        return target != null && !target.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()
                && now.canBeReplaced() && now.getFluidState().isEmpty();
    }

    /** Blocks for this that the resident has with them. */
    static int carried(EntityPlayerMPFake p) {
        var held = StorageLedger.totals(MenuActions.inventory(p));
        return FILL.stream().mapToInt(id -> held.getOrDefault(id, 0)).sum();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 2400) return Outcome.FAILED;
        if (action != null) {
            var result = action.tick(p);
            if (result == Outcome.RUNNING) return result;
            action.stop(p);
            action = null;
            // A cell somebody stands in or nobody can click is left open. The next one may do.
            if (placing || result == Outcome.FAILED) {
                var cell = cells.poll();
                if (placing && result == Outcome.SUCCESS) {
                    count++;
                    laid.accept(cell);
                }
            }
            placing = false;
            return Outcome.RUNNING;
        }
        while (!cells.isEmpty() && !p.level().getBlockState(cells.peek()).canBeReplaced()) cells.poll();
        if (cells.isEmpty()) return count > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        var cell = cells.peek();
        if (!p.isWithinBlockInteractionRange(cell, 0)) {
            action = new Walk(cell, 2.75);
            return Outcome.RUNNING;
        }
        var held = StorageLedger.totals(MenuActions.inventory(p));
        var item = FILL.stream().filter(id -> held.getOrDefault(id, 0) > 0).findFirst().orElse(null);
        if (item == null) return count > 0 ? Outcome.SUCCESS : Outcome.FAILED;
        action = tasks.place(item, cell);
        placing = true;
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "closing a hole in the wall for the night, " + cells.size() + " cells left"; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (action != null) action.stop(p);
        action = null;
    }
}
