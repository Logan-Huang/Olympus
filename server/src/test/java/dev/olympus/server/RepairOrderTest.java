package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class RepairOrderTest {
    @BeforeAll static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static List<BlockPos> order(Map<BlockPos, BlockState> lost) {
        var order = new ArrayList<>(RepairOrder.of(lost).keySet());
        assertEquals(lost.keySet(), java.util.Set.copyOf(order));
        return order;
    }

    @Test void supportsComeBeforeWhatHangsOnThem() {
        var lost = new HashMap<BlockPos, BlockState>();
        var wall = new BlockPos(5, 3, 0);
        for (int y = 0; y < 5; y++) lost.put(new BlockPos(5, y, 0), Blocks.STONE_BRICKS.defaultBlockState());
        // The ladder is on the south side of the wall, so it faces south.
        var ladder = wall.south();
        lost.put(ladder, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, net.minecraft.core.Direction.SOUTH));
        var carpet = new BlockPos(5, 5, 0);
        lost.put(carpet, Blocks.MOSS_CARPET.defaultBlockState());
        var lantern = new BlockPos(5, 1, 3);
        lost.put(lantern, Blocks.LANTERN.defaultBlockState());
        lost.put(lantern.below(), Blocks.SPRUCE_PLANKS.defaultBlockState());
        var order = order(lost);
        assertTrue(order.indexOf(wall) < order.indexOf(ladder));
        assertTrue(order.indexOf(carpet.below()) < order.indexOf(carpet));
        assertTrue(order.indexOf(lantern.below()) < order.indexOf(lantern));
        for (int y = 1; y < 5; y++) assertTrue(order.indexOf(new BlockPos(5, y - 1, 0)) < order.indexOf(new BlockPos(5, y, 0)));
    }

    @Test void sandWaitsForItsFloorAndDoorsForEverything() {
        var lost = new HashMap<BlockPos, BlockState>();
        for (int y = 1; y < 30; y++) lost.put(new BlockPos(0, y, 0), Blocks.SAND.defaultBlockState());
        lost.put(BlockPos.ZERO, Blocks.OAK_SLAB.defaultBlockState());
        var door = Blocks.OAK_DOOR.defaultBlockState();
        lost.put(new BlockPos(3, 1, 0), door);
        lost.put(new BlockPos(3, 2, 0), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        var order = order(lost);
        assertEquals(BlockPos.ZERO, order.getFirst());
        for (int y = 2; y < 30; y++) assertTrue(order.indexOf(new BlockPos(0, y - 1, 0)) < order.indexOf(new BlockPos(0, y, 0)));
        assertTrue(order.indexOf(new BlockPos(3, 1, 0)) < order.indexOf(new BlockPos(3, 2, 0)));
        assertEquals(new BlockPos(3, 2, 0), order.getLast());
    }
}
