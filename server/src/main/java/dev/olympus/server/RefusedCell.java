package dev.olympus.server;

import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the crew knows of a cell nobody gets done, for the log. A cottage put off one board of its floor 1,492 times, and nothing said
 * what lay on it. Seven cells are looked up, and only those somebody of the crew has seen.
 */
final class RefusedCell {
    private RefusedCell() {}

    /** After ten times, after a hundred and after a thousand. */
    static boolean told(int times) { return times == 10 || times == 100 || times == 1_000; }

    static String look(BlockPos pos, Predicate<BlockPos> known, Function<BlockPos, BlockState> state) {
        var open = new StringBuilder();
        for (var side : Direction.values()) {
            var beside = pos.relative(side);
            // A crosshair goes through where there is no outline.
            if (known.test(beside) && state.apply(beside).getShape(EmptyBlockGetter.INSTANCE, beside).isEmpty())
                open.append(open.isEmpty() ? "" : " ").append(side.getName());
        }
        return "holds=" + name(pos, known, state) + " above=" + name(pos.above(), known, state) + " below=" + name(pos.below(), known, state)
                + " open=[" + open + "]";
    }

    private static String name(BlockPos pos, Predicate<BlockPos> known, Function<BlockPos, BlockState> state) {
        return known.test(pos) ? BuiltInRegistries.BLOCK.getKey(state.apply(pos).getBlock()).getPath() : "unseen";
    }
}
