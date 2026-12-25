package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class LooseCoverTest {
    @BeforeAll static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void whateverLiesOnTheGroundGoesFirst() {
        for (Block block : List.of(Blocks.LEAF_LITTER, Blocks.SHORT_GRASS, Blocks.FERN, Blocks.DEAD_BUSH, Blocks.DANDELION, Blocks.PINK_PETALS,
                Blocks.WILDFLOWERS, Blocks.MOSS_CARPET, Blocks.PALE_MOSS_CARPET, Blocks.SNOW, Blocks.BROWN_MUSHROOM, Blocks.OAK_SAPLING))
            assertTrue(LooseCover.on(block.defaultBlockState()), block.toString());
    }

    @Test void blocksStayWhereTheyAre() {
        for (Block block : List.of(Blocks.AIR, Blocks.WATER, Blocks.GRASS_BLOCK, Blocks.OAK_PLANKS, Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.CHEST,
                Blocks.SLIME_BLOCK, Blocks.OAK_LEAVES, Blocks.SNOW_BLOCK, Blocks.OAK_SLAB))
            assertFalse(LooseCover.on(block.defaultBlockState()), block.toString());
    }

    @Test void aLayerIsAimedAtWhereItLies() {
        for (Block block : List.of(Blocks.LEAF_LITTER, Blocks.MOSS_CARPET, Blocks.SNOW, Blocks.PINK_PETALS))
            assertTrue(LooseCover.flat(block.defaultBlockState()), block.toString());
        for (Block block : List.of(Blocks.AIR, Blocks.SHORT_GRASS, Blocks.GRASS_BLOCK, Blocks.OAK_SLAB))
            assertFalse(LooseCover.flat(block.defaultBlockState()), block.toString());
    }
}
