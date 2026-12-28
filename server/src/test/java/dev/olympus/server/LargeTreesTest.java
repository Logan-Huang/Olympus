package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LargeTreesTest {
    @Test void anOakStaysLargeWhenTheNextLookShowsOnlyItsTrunk() {
        var trees = new LargeTrees();
        var oak = new BlockPos(195, 70, 164);
        assertFalse(trees.large(oak, false), "nobody has seen a limb yet");
        assertTrue(trees.large(oak, true));
        assertTrue(trees.large(oak, false), "the lodge r6-n51a: refused, and begun one look later");
        assertTrue(trees.large(oak.above(2), false), "the same trunk, seen over a bank");
        assertFalse(trees.large(oak.east(), false), "a tree beside it is another one");
    }
}
