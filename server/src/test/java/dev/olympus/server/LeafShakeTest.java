package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class LeafShakeTest {
    @BeforeAll static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void aLeafStaysTheSameWhenTheTrunkBesideItFalls() {
        var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1);
        assertTrue(LeafShake.same(leaf, leaf));
        assertTrue(LeafShake.same(leaf, leaf.setValue(BlockStateProperties.DISTANCE, 4)));
    }

    @Test void anythingElseInItsPlaceEndsTheCut() {
        var leaf = Blocks.OAK_LEAVES.defaultBlockState();
        assertFalse(LeafShake.same(leaf, Blocks.AIR.defaultBlockState()));
        assertFalse(LeafShake.same(leaf, Blocks.BIRCH_LEAVES.defaultBlockState()));
        assertFalse(LeafShake.same(leaf, leaf.setValue(BlockStateProperties.PERSISTENT, true).setValue(BlockStateProperties.DISTANCE, 3)));
        assertFalse(LeafShake.same(Blocks.VINE.defaultBlockState(), Blocks.VINE.defaultBlockState().setValue(BlockStateProperties.NORTH, true)));
    }

    @Test void aLeafStaysAllowedWhenTheWorkerWasOnlyCalledAway() {
        var shake = new LeafShake(null);
        var leaf = new BlockPos(197, 68, 261);
        shake.over(leaf, LeafShake.AWAY);
        assertFalse(shake.refuses(leaf), "Nothing was wrong with the leaf");
        shake.over(leaf, "no clear sight");
        assertTrue(shake.refuses(leaf), "This one does not open");
        assertFalse(shake.refuses(leaf.above()));
    }

    @Test void anOpenedLeafIsNotRefused() {
        var shake = new LeafShake(null);
        shake.over(BlockPos.ZERO, null);
        assertFalse(shake.refuses(BlockPos.ZERO));
    }
}
