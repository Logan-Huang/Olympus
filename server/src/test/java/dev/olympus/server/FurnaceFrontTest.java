package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** A row of fourteen furnaces, two high, and somebody in front of the middle one. */
class FurnaceFrontTest {
    private static final Vec3 FEET = new Vec3(0.5, 0, 0.5), EYE = FEET.add(0, 1.62, 0);

    @BeforeAll static void blocks() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private record Row(Set<BlockPos> furnaces, Set<BlockPos> stones) implements BlockGetter {
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) {
            return (furnaces.contains(pos) ? Blocks.FURNACE : stones.contains(pos) || pos.getY() < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }

        boolean front(BlockPos at, boolean other) {
            return clip(new ClipContext(EYE, UseBlock.furnaceFront(FEET, at, other), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty())).getBlockPos().equals(at);
        }
        boolean seen(BlockPos at) { return front(at, false) || front(at, true); }
    }

    private static Set<BlockPos> row() {
        var row = new HashSet<BlockPos>();
        for (int x = -3; x <= 3; x++) for (int y = 0; y < 2; y++) row.add(new BlockPos(x, y, -1));
        return row;
    }

    @Test void theHandGetsToEveryFrontFromOneSpot() {
        var row = new Row(row(), Set.of());
        for (var at : row.furnaces()) {
            assertTrue(row.seen(at), at + " is in plain sight");
            assertTrue(EYE.distanceTo(Vec3.atCenterOf(at)) < SchematicPlace.REACH, at + " is out of reach");
        }
        assertFalse(row.front(new BlockPos(3, 0, -1), false), "the side towards the worker stands against the next one");
    }

    @Test void whatStandsInTheLineHidesTheFront() {
        var row = new Row(row(), Set.of(new BlockPos(2, 0, 0), new BlockPos(2, 1, 0)));
        assertFalse(row.seen(new BlockPos(3, 0, -1)));
        assertFalse(row.seen(new BlockPos(3, 1, -1)));
        assertTrue(row.seen(new BlockPos(-3, 0, -1)));
    }
}
