package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/**
 * Which neighbour to click for a state, and where on it. A look aims at the side as it is really shaped. The top of a slab, of petals or of snow lies well below the top of
 * the cell, and the end of a chain is a few pixels wide. A look at the full cube passes both of them by.
 */
final class ClickSpots {
    /** The middle first, then toward the edges. */
    static final double[] GRID = {0.5, 0.2, 0.8};
    /** On the side of a block the upper part gives the upper half of a slab, stair or trapdoor, and the lower part the lower one. */
    private static final double[] UPPER = {0.75, 0.6, 0.9}, LOWER = {0.25, 0.4, 0.1};
    private static final AABB CUBE = new AABB(0, 0, 0, 1, 1, 1);
    private static final List<Direction> HANGING = List.of(Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST),
            LYING = List.of(Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST),
            ALL = List.of(Direction.values());
    /** Just in front of the surface. */
    private static final double OFF = 0.0005;

    private ClickSpots() {}

    /** The outline of the block, or the whole cell when it has none. */
    static AABB outline(BlockGetter level, BlockPos at, BlockState state) {
        var shape = state.getShape(level, at);
        return shape.isEmpty() ? CUBE : shape.bounds();
    }

    /** The rows on this side of the outline that can give the state, as v of {@link #spot}. */
    static double[] rows(BlockState want, AABB box, Direction side) {
        if (side.getAxis() == Direction.Axis.Y) return GRID;
        boolean slab = want.hasProperty(BlockStateProperties.SLAB_TYPE), half = want.hasProperty(BlockStateProperties.HALF);
        if (!half && (!slab || want.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE)) return GRID;
        boolean top = half ? want.getValue(BlockStateProperties.HALF) == Half.TOP : want.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP;
        double tall = box.maxY - box.minY;
        return Arrays.stream(top ? UPPER : LOWER).map(y -> (y - box.minY) / tall).filter(v -> v > 0.05 && v < 0.95).toArray();
    }

    /** The game turns these blocks by the side that is clicked. A click on any other than one of {@link #sides} is lost. */
    static boolean turned(BlockState state) {
        var block = state.getBlock();
        return state.hasProperty(BlockStateProperties.AXIS) || state.hasProperty(BlockStateProperties.SLAB_TYPE) || state.hasProperty(BlockStateProperties.HALF)
                || block instanceof RodBlock || block instanceof ShulkerBoxBlock || block instanceof HopperBlock;
    }

    /** @param u,v 0 to 1 across that side of the outline. On an upright side v goes up. */
    static Vec3 spot(AABB box, BlockPos at, Direction side, double u, double v) {
        double x = at.getX() + box.minX + (box.maxX - box.minX) * u, y = at.getY() + box.minY + (box.maxY - box.minY) * v, z = at.getZ();
        return switch (side) {
            case WEST -> new Vec3(at.getX() + box.minX - OFF, y, z + box.minZ + (box.maxZ - box.minZ) * u);
            case EAST -> new Vec3(at.getX() + box.maxX + OFF, y, z + box.minZ + (box.maxZ - box.minZ) * u);
            case NORTH -> new Vec3(x, y, z + box.minZ - OFF);
            case SOUTH -> new Vec3(x, y, z + box.maxZ + OFF);
            case DOWN -> new Vec3(x, at.getY() + box.minY - OFF, z + box.minZ + (box.maxZ - box.minZ) * v);
            case UP -> new Vec3(x, at.getY() + box.maxY + OFF, z + box.minZ + (box.maxZ - box.minZ) * v);
        };
    }

    /** A double slab takes two clicks. The first half must leave the second one within sight: a lower half is finished from
     * above and an upper half from below. An upper half on the floor could never be finished. */
    static boolean follows(BlockState want, BlockState half, Vec3 eye, BlockPos at) {
        if (!want.hasProperty(BlockStateProperties.SLAB_TYPE) || want.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE
                || !half.hasProperty(BlockStateProperties.SLAB_TYPE)) return true;
        return switch (half.getValue(BlockStateProperties.SLAB_TYPE)) {
            case BOTTOM -> eye.y > at.getY() + 0.6;
            case TOP -> eye.y < at.getY() - 0.1;
            case DOUBLE -> true;
        };
    }

    /**
     * The sides on which a neighbour helps to place this state. A beam lies along the side that was clicked, a rod points away
     * from it, an upper slab or stair hangs on a side or from above, and a lower one stands on the ground or against a side.
     * Whoever has to look one way cannot click the block behind his back.
     */
    static List<Direction> sides(BlockState state) {
        var sides = reach(state);
        int look = look(state);
        if (look < 0 || sides.size() == 1) return sides;
        var behind = Direction.values()[look].getOpposite();
        return sides.contains(behind) ? sides.stream().filter(d -> d != behind).toList() : sides;
    }

    /** An upper slab or an upside-down stair: the block above gives it a face, the one below does not. */
    static boolean hangs(BlockState state) {
        var sides = sides(state);
        return sides.contains(Direction.UP) && !sides.contains(Direction.DOWN);
    }

    private static List<Direction> reach(BlockState state) {
        var block = state.getBlock();
        if (state.hasProperty(BlockStateProperties.AXIS)) return switch (state.getValue(BlockStateProperties.AXIS)) {
            case X -> List.of(Direction.WEST, Direction.EAST);
            case Y -> List.of(Direction.DOWN, Direction.UP);
            case Z -> List.of(Direction.NORTH, Direction.SOUTH);
        };
        if (block instanceof HopperBlock) {
            var spout = state.getValue(BlockStateProperties.FACING_HOPPER);
            return spout == Direction.DOWN ? List.of(Direction.DOWN, Direction.UP) : List.of(spout);
        }
        if (fixed(block)) return List.of(facing(state).getOpposite());
        if (state.hasProperty(BlockStateProperties.ATTACH_FACE)) return List.of(switch (state.getValue(BlockStateProperties.ATTACH_FACE)) {
            case FLOOR -> Direction.DOWN;
            case CEILING -> Direction.UP;
            case WALL -> facing(state).getOpposite();
        });
        if (block instanceof WallHangingSignBlock) return List.of(facing(state).getClockWise(), facing(state).getCounterClockWise());
        if (state.hasProperty(BlockStateProperties.HANGING)) return List.of(state.getValue(BlockStateProperties.HANGING) ? Direction.UP : Direction.DOWN);
        if (block instanceof CeilingHangingSignBlock || block instanceof SporeBlossomBlock || block instanceof HangingRootsBlock) return List.of(Direction.UP);
        if (state.hasProperty(BlockStateProperties.ROTATION_16) || block instanceof BaseTorchBlock || block instanceof CarpetBlock) return List.of(Direction.DOWN);
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)) return switch (state.getValue(BlockStateProperties.SLAB_TYPE)) {
            case TOP -> HANGING;
            case BOTTOM -> LYING;
            case DOUBLE -> ALL;
        };
        if (!state.hasProperty(BlockStateProperties.HALF)) return ALL;
        boolean top = state.getValue(BlockStateProperties.HALF) == Half.TOP;
        // A trapdoor has its hinge on the wall that was clicked. On a floor or ceiling the builder turns it by standing right.
        if (block instanceof TrapDoorBlock) return List.of(top ? Direction.UP : Direction.DOWN, facing(state).getOpposite());
        return top ? HANGING : LYING;
    }

    /** Blocks that point away from the one they are fixed to, or take their turn from it. */
    private static boolean fixed(Block block) {
        return block instanceof ShulkerBoxBlock || block instanceof RodBlock || block instanceof AmethystClusterBlock || block instanceof WallTorchBlock
                || block instanceof RedstoneWallTorchBlock || block instanceof LadderBlock || block instanceof WallSignBlock || block instanceof WallBannerBlock
                || block instanceof ShelfMushroomBlock;
    }

    private static Direction facing(BlockState state) {
        return state.getValue(state.hasProperty(BlockStateProperties.FACING) ? BlockStateProperties.FACING : BlockStateProperties.HORIZONTAL_FACING);
    }

    /** The horizontal way the builder has to look while he places this state, as the number of a direction, or -1 where that makes no difference. */
    static int look(BlockState state) {
        var block = state.getBlock();
        if (state.hasProperty(BlockStateProperties.ROTATION_16)) return Direction.fromYRot(180 + state.getValue(BlockStateProperties.ROTATION_16) * 22.5).ordinal();
        if (block instanceof WallHangingSignBlock || fixed(block)
                || !state.hasProperty(BlockStateProperties.FACING) && !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) return -1;
        var facing = facing(state);
        if (facing.getAxis() == Direction.Axis.Y) return -1;
        if (state.hasProperty(BlockStateProperties.ATTACH_FACE)) return state.getValue(BlockStateProperties.ATTACH_FACE) == AttachFace.WALL ? -1 : facing.ordinal();
        if (block instanceof AnvilBlock) return facing.getCounterClockWise().ordinal();
        boolean ahead = block instanceof StairBlock || block instanceof DoorBlock || block instanceof FenceGateBlock || block instanceof AbstractBedBlock
                || block instanceof CampfireBlock || block instanceof DecoratedPotBlock;
        return (ahead ? facing : facing.getOpposite()).ordinal();
    }

    /** A gate always opens away from whoever opens it. From its back side it would turn round and no longer be as drawn. */
    static boolean turnsGate(BlockState state, Direction look) {
        return state.getBlock() instanceof FenceGateBlock && !state.getValue(FenceGateBlock.OPEN) && state.getValue(FenceGateBlock.FACING) == look.getOpposite();
    }
}
