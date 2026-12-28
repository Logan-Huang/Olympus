package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Footing inside a house, read only in cells a resident has seen. A closed wooden door or gate counts as a way
 * through, because a resident opens it like a player. Ladders are left out. */
record HouseGround(ServerLevel level, SchematicSight sight) implements SchematicRoute.Ground {
    static BlockPos at(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }
    static Cell cell(BlockPos p) { return new Cell(p.getX(), p.getY(), p.getZ()); }

    static boolean gate(BlockState state) { return state.is(BlockTags.WOODEN_DOORS) || state.is(BlockTags.FENCE_GATES); }

    boolean door(Cell c) { return known(c) && gate(level.getBlockState(at(c))); }

    @Override public boolean known(Cell c) {
        var pos = at(c);
        return sight.known(pos) && level.isLoaded(pos) && level.getWorldBorder().isWithinBounds(pos) && !Protection.blocked(level, pos);
    }

    @Override public boolean clear(Cell c) {
        if (!known(c)) return false;
        var pos = at(c);
        var state = level.getBlockState(pos);
        return gate(state) || !hazard(state) && state.getCollisionShape(level, pos).isEmpty();
    }

    @Override public boolean floor(Cell feet) {
        var below = feet.offset(0, -1, 0);
        return known(below) && !hazard(level.getBlockState(at(below)))
                && level.getBlockState(at(below)).isFaceSturdy(level, at(below), Direction.UP);
    }

    @Override public double stand(Cell c) {
        if (!known(c)) return Double.NaN;
        var feet = at(c);
        var state = level.getBlockState(feet);
        if (hazard(state)) return Double.NaN;
        // A shut door hides the floor below it, but it only ever stands on a solid block.
        if (state.is(BlockTags.WOODEN_DOORS) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER)
            return clear(c.offset(0, 1, 0)) ? c.y() : Double.NaN;
        var shape = gate(state) ? net.minecraft.world.phys.shapes.Shapes.empty() : state.getCollisionShape(level, feet);
        double y;
        if (shape.isEmpty()) {
            var below = c.offset(0, -1, 0);
            if (!known(below)) return Double.NaN;
            var under = level.getBlockState(at(below));
            // The upper half of a door is no place to stand, whatever holds it.
            if (hazard(under) || gate(under)) return Double.NaN;
            if (!floor(c) && !(top(under.getCollisionShape(level, at(below))) > 0.99)) return Double.NaN;
            y = c.y();
        } else {
            double top = top(shape);
            if (!(top <= 0.55 || top >= 0.8 && top <= 0.99) || shape.min(Direction.Axis.Y) > 0.01) return Double.NaN;
            y = c.y() + top;
        }
        if (!clear(c.offset(0, 1, 0)) || y - c.y() > 0.2 && !clear(c.offset(0, 2, 0))) return Double.NaN;
        return y;
    }

    /** The panel of a door: across the way while it is shut, along it while it is open. An open gate leaves the whole way free. */
    @Override public NavigationRoute.Leaf panel(Cell c) {
        if (!door(c)) return null;
        var shape = level.getBlockState(at(c)).getCollisionShape(level, at(c));
        return shape.isEmpty() ? null : new NavigationRoute.Leaf(c.x() + shape.min(Direction.Axis.X), c.z() + shape.min(Direction.Axis.Z),
                c.x() + shape.max(Direction.Axis.X), c.z() + shape.max(Direction.Axis.Z));
    }

    /** Whether a resident at that height would see the box, as far as the cells between are known. */
    boolean shows(Vec3 eye, BlockPos box) {
        var way = Vec3.atCenterOf(box).subtract(eye);
        int steps = (int) Math.ceil(way.length() / 0.2);
        for (int i = 0; i <= steps; i++) {
            var pos = BlockPos.containing(eye.add(way.scale(i / (double) steps)));
            if (pos.equals(box)) return true;
            if (!sight.known(pos) || !level.getBlockState(pos).getShape(level, pos).isEmpty()) return false;
        }
        return true;
    }

    /** Height of a broad top surface, or NaN if too little of the cell is covered to stand on. */
    private static double top(VoxelShape shape) {
        if (shape.isEmpty()) return Double.NaN;
        double top = shape.max(Direction.Axis.Y), area = 0;
        for (var box : shape.toAabbs()) if (box.maxY >= top - 0.01) area += box.getXsize() * box.getZsize();
        return area >= 0.45 ? top : Double.NaN;
    }

    private static boolean hazard(BlockState s) {
        return !s.getFluidState().isEmpty() || s.getBlock().getFriction() > 0.65F || s.is(Blocks.MAGMA_BLOCK)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.SLIME_BLOCK) || s.is(BlockTags.CAMPFIRES)
                || net.minecraft.world.level.pathfinder.PathType.DAMAGING.isForState(s)
                || net.minecraft.world.level.pathfinder.PathType.FIRE.isForState(s);
    }
}
