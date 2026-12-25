package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The order in which missing blocks can go back: walls and floors from the lowest row up, then what hangs on them or stands on
 * them, doors last. Works from the missing blocks alone and takes everything else for standing. Never reads a world.
 */
final class RepairOrder {
    private RepairOrder() {}

    static LinkedHashMap<BlockPos, BlockState> of(Map<BlockPos, BlockState> lost) {
        var needs = new HashMap<BlockPos, List<BlockPos>>();
        lost.forEach((pos, state) -> needs.put(pos, supports(pos, state, lost)));
        var sorted = new ArrayList<>(lost.keySet());
        sorted.sort(Comparator.comparingInt((BlockPos pos) -> stage(lost.get(pos), needs.get(pos))).thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX));
        var order = new LinkedHashMap<BlockPos, BlockState>();
        for (var pos : sorted) add(pos, lost, needs, order, 0);
        return order;
    }

    /** A sand column can be as high as the world, no chain of supports is longer. */
    private static void add(BlockPos pos, Map<BlockPos, BlockState> lost, Map<BlockPos, List<BlockPos>> needs,
                            LinkedHashMap<BlockPos, BlockState> order, int depth) {
        if (order.containsKey(pos)) return;
        if (depth < 400) for (var support : needs.get(pos)) add(support, lost, needs, order, depth + 1);
        order.putIfAbsent(pos, lost.get(pos));
    }

    private static int stage(BlockState state, List<BlockPos> needs) {
        if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof FenceGateBlock) return 3;
        if (solid(state)) return 0;
        return needs.isEmpty() && !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() ? 1 : 2;
    }

    private static boolean solid(BlockState state) {
        return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** The missing neighbours without which this block would fall or drop. */
    static List<BlockPos> supports(BlockPos pos, BlockState state, Map<BlockPos, BlockState> lost) {
        if (state.getBlock() instanceof FallingBlock) return lost.containsKey(pos.below()) ? List.of(pos.below()) : List.of();
        if (solid(state)) return List.of();
        var needs = new ArrayList<BlockPos>(2);
        for (var side : Direction.values()) {
            var next = pos.relative(side);
            if (lost.containsKey(next) && !survives(pos, state, lost, next)) needs.add(next);
        }
        // Light or soil can fail for reasons this view does not know. The floor is the best guess then.
        if (needs.size() == 6 || !needs.isEmpty() && !survives(pos, state, lost, null))
            return lost.containsKey(pos.below()) ? List.of(pos.below()) : List.of();
        return List.copyOf(needs);
    }

    private static boolean survives(BlockPos pos, BlockState state, Map<BlockPos, BlockState> lost, BlockPos without) {
        var view = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                (self, method, args) -> switch (method.getName()) {
                    case "getBlockState" -> at((BlockPos) args[0], lost, without);
                    case "getFluidState" -> at((BlockPos) args[0], lost, without).getFluidState();
                    case "isEmptyBlock" -> at((BlockPos) args[0], lost, without).isAir();
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        try {
            return state.canSurvive(view, pos);
        } catch (RuntimeException unknown) {
            return !pos.below().equals(without);
        }
    }

    private static BlockState at(BlockPos pos, Map<BlockPos, BlockState> lost, BlockPos without) {
        if (pos.equals(without)) return Blocks.AIR.defaultBlockState();
        return lost.getOrDefault(pos, Blocks.STONE.defaultBlockState());
    }
}
