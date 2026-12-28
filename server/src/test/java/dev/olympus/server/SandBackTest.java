package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SandBackTest {
    private static final BlockPos LOW = new BlockPos(23, 63, 10), HIGH = LOW.above();

    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static boolean strays(Block there, Block wanted) { return SandBack.strays(there.defaultBlockState(), wanted == null ? null : wanted.defaultBlockState()); }

    @Test void sandInTheCellOfABrickOrInARoomGoes() {
        for (var loose : List.of(Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL)) {
            assertTrue(strays(loose, Blocks.STONE_BRICKS));
            assertTrue(strays(loose, null));
        }
        assertFalse(strays(Blocks.SANDSTONE, Blocks.STONE_BRICKS), "it falls nowhere");
        assertFalse(strays(Blocks.AIR, Blocks.STONE_BRICKS));
        assertFalse(strays(Blocks.ANVIL, null), "no hill is made of it");
        assertFalse(strays(Blocks.DRAGON_EGG, Blocks.STONE_BRICKS));
    }

    @Test void theSandOfTheDrawingStays() {
        assertFalse(strays(Blocks.SAND, Blocks.SAND));
        assertFalse(strays(Blocks.RED_SAND, Blocks.RED_SAND));
        assertFalse(strays(Blocks.GRAVEL, Blocks.GRAVEL));
        assertTrue(strays(Blocks.GRAVEL, Blocks.SAND), "of the other kind");
        // A path of gravel on a brick, and sand has come down into the cell of the brick.
        Map<BlockPos, Block> drawn = Map.of(LOW, Blocks.STONE_BRICKS, HIGH, Blocks.GRAVEL, HIGH.above(), Blocks.SAND),
                there = Map.of(LOW, Blocks.SAND, HIGH, Blocks.GRAVEL, HIGH.above(), Blocks.SAND);
        assertEquals(List.of(LOW), SandSlide.over(LOW.below(), at -> there.containsKey(at) && strays(there.get(at), drawn.get(at))));
        assertEquals(List.of(), SandSlide.over(LOW, at -> there.containsKey(at) && strays(there.get(at), drawn.get(at))));
    }

    @Test void whatIsOnNoListComesOutOnceAndTheUpperBlockFirst() {
        var back = new SandBack();
        assertTrue(back.none());
        for (int look = 0; look < 5; look++) {
            back.saw(LOW);
            back.saw(HIGH);
        }
        assertFalse(back.none());
        assertEquals(List.of(HIGH, LOW), back.take());
        assertTrue(back.none());
        assertEquals(List.of(), back.take());
    }

    @Test void whatSomebodyHasOnAListAlreadyStaysThere() {
        var back = new SandBack();
        back.saw(LOW);
        back.saw(HIGH);
        back.listed(HIGH);
        back.listed(LOW.north());
        assertEquals(List.of(LOW), back.take());
    }

    @Test void aBeachFillsItOnlySoFar() {
        var back = new SandBack();
        for (int x = 0; x < 1_000; x++) back.saw(new BlockPos(x, 60, 0));
        assertEquals(SandBack.MOST, back.take().size());
        back.saw(LOW);
        assertEquals(List.of(LOW), back.take());
    }
}
