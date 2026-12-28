package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/**
 * Where a block shows under a wall. Whoever stands right before it looks down at it, and the block above hides its middle and its top. From two
 * blocks away the middle shows, but between a wall and a bank there is room for one. Earth under the first course of a lodge stayed there for good:
 * seventeen builders stood beside it and went away again. Pure.
 */
final class LowSide {
    private LowSide() {}

    /** The points near the four sides that {@link SchematicBreak} aims at when the middle is hidden. */
    static List<Vec3> points(BlockPos pos) {
        return Arrays.stream(Direction.values()).filter(d -> d.getAxis().isHorizontal()).map(d -> Vec3.atCenterOf(pos).add(d.getUnitVec3().scale(0.45))).toList();
    }
}
