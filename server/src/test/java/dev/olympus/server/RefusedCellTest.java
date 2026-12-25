package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class RefusedCellTest {
    @BeforeAll static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void namesWhatLiesOnABoardNobodyLays() {
        var pos = new BlockPos(156, 63, 206);
        var seen = new HashMap<BlockPos, BlockState>();
        seen.put(pos, Blocks.GRASS_BLOCK.defaultBlockState());
        seen.put(pos.above(), Blocks.LEAF_LITTER.defaultBlockState());
        seen.put(pos.north(), Blocks.SPRUCE_PLANKS.defaultBlockState());
        seen.put(pos.south(), Blocks.AIR.defaultBlockState());
        assertEquals("holds=grass_block above=leaf_litter below=unseen open=[south]", RefusedCell.look(pos, seen::containsKey, seen::get));
    }

    @Test void saysItAFewTimesOnly() {
        assertFalse(RefusedCell.told(0));
        assertFalse(RefusedCell.told(9));
        assertTrue(RefusedCell.told(10));
        assertFalse(RefusedCell.told(11));
        assertTrue(RefusedCell.told(100));
        assertTrue(RefusedCell.told(1_000));
        assertFalse(RefusedCell.told(1_492));
    }
}
