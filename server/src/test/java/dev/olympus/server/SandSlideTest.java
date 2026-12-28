package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SandSlideTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Digs until the cell is clear or the cut ends. Every loose block over it lies in the cell nine ticks after a stroke. */
    private static SandSlide.Next dig(SandSlide slide, int[] above, int[] strokes) {
        while (true) {
            strokes[0]++;
            var next = slide.dug(above[0] > 0);
            if (next != SandSlide.Next.WAIT) return next;
            for (int tick = 1; next == SandSlide.Next.WAIT; tick++) next = slide.look(tick < 9);
            if (next == SandSlide.Next.CLEAR) return next;
            above[0]--;
        }
    }

    @Test void fourOfSandOverTheCellAreDugOutInOneGo() {
        int[] above = {4}, strokes = {0};
        assertEquals(SandSlide.Next.CLEAR, dig(new SandSlide(), above, strokes));
        assertEquals(5, strokes[0]);
        assertEquals(0, above[0]);
    }

    @Test void aTallColumnGoesBackOnTheList() {
        int[] above = {40}, strokes = {0};
        assertEquals(SandSlide.Next.LATER, dig(new SandSlide(), above, strokes));
        assertEquals(SandSlide.MOST, strokes[0]);
    }

    @Test void nothingFallsAndTheCellIsClear() {
        var slide = new SandSlide();
        assertEquals(SandSlide.Next.CLEAR, slide.dug(false));
        // Something loose was over it, but somebody else took it away.
        assertEquals(SandSlide.Next.WAIT, slide.dug(true));
        int ticks = 1;
        while (slide.look(true) == SandSlide.Next.WAIT) ticks++;
        assertEquals(SandSlide.FALL, ticks);
    }

    @Test void gravelOverACellThatNobodyReachesGoesFirst() {
        var cell = new BlockPos(3, 60, 4);
        Map<BlockPos, BlockState> world = new HashMap<>(Map.of(cell, Blocks.SANDSTONE.defaultBlockState(),
                cell.above(), Blocks.GRAVEL.defaultBlockState(), cell.above(2), Blocks.SAND.defaultBlockState(),
                cell.above(4), Blocks.SAND.defaultBlockState(), cell.east(), Blocks.SAND.defaultBlockState()));
        var air = Blocks.AIR.defaultBlockState();
        assertEquals(List.of(cell.above(), cell.above(2)), SandSlide.over(cell, at -> SandSlide.loose(world.getOrDefault(at, air))));
        assertEquals(List.of(), SandSlide.over(cell.east(), at -> SandSlide.loose(world.getOrDefault(at, air))));
        world.put(cell.above(), Blocks.DIRT.defaultBlockState());
        assertEquals(List.of(), SandSlide.over(cell, at -> SandSlide.loose(world.getOrDefault(at, air))));
    }

    @Test void onlyWhoeverStandsUnderTheCellGetsTheSand() {
        var cell = new BlockPos(4, 3, 4);
        assertTrue(SandSlide.onto(cell, new BlockPos(4, 0, 4)));
        assertFalse(SandSlide.onto(cell, new BlockPos(4, 0, 5)), "before the wall");
        assertFalse(SandSlide.onto(cell, new BlockPos(4, 4, 4)), "on top of it");
    }
}
