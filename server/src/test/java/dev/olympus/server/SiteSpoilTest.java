package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SiteSpoilTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void aDriftAndDoubleGrassAreSweptBeforeTheFloor() {
        assertTrue(SiteSpoil.sweeps(Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2)));
        assertTrue(SiteSpoil.sweeps(Blocks.TALL_GRASS.defaultBlockState()));
        assertTrue(SiteSpoil.sweeps(Blocks.LARGE_FERN.defaultBlockState()));
    }

    @Test void aFloorBlockGoesIntoOneLayerOrShortGrass() {
        assertFalse(SiteSpoil.sweeps(Blocks.SNOW.defaultBlockState()));
        assertFalse(SiteSpoil.sweeps(Blocks.SHORT_GRASS.defaultBlockState()));
        assertFalse(SiteSpoil.sweeps(Blocks.AIR.defaultBlockState()));
        assertFalse(SiteSpoil.sweeps(Blocks.OAK_DOOR.defaultBlockState()));
    }

    @Test void nobodyStopsForWhatIsWorthNothing() {
        assertTrue(SiteSpoil.light(Blocks.GRASS_BLOCK.defaultBlockState()));
        assertTrue(SiteSpoil.light(Blocks.OAK_LEAVES.defaultBlockState()));
        assertFalse(SiteSpoil.light(Blocks.OAK_LOG.defaultBlockState()));
        assertFalse(SiteSpoil.light(Blocks.COBBLESTONE.defaultBlockState()));
    }

    @Test void nobodyWalksForEarthNobodyNeeds() {
        assertEquals(16, SiteSpoil.enough(0));
        assertEquals(46, SiteSpoil.enough(30));
        assertEquals(64, SiteSpoil.enough(200));
        var spoil = new SiteSpoil();
        spoil.cut(Blocks.SHORT_GRASS.defaultBlockState(), BlockPos.ZERO);
        assertFalse(spoil.lies());
        spoil.cut(Blocks.GRASS_BLOCK.defaultBlockState(), BlockPos.ZERO);
        assertTrue(spoil.lies());
        assertNull(spoil.walk(null, 16, 0));
        assertFalse(spoil.lies());
    }
}
