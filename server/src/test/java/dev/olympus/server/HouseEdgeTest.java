package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class HouseEdgeTest {
    private static final BlockPos FEET = new BlockPos(2, 8, 6);

    private static int[] left(Set<BlockPos> wrong, Direction side) {
        return IntStream.rangeClosed(HouseEdge.LEAST, HouseEdge.MOST).filter(d -> !wrong.contains(FEET.relative(side).below(d))).toArray();
    }

    @Test void onlyTheDepthThatTheCrewHasSeenIsLeft() {
        // Grass at y -1, eight blocks below the feet.
        var wrong = HouseEdge.wrong(FEET, c -> c.getY() < 0, c -> c.getY() >= 0);
        for (var side : Direction.Plane.HORIZONTAL) assertArrayEquals(new int[]{8}, left(wrong, side));
    }

    @Test void aSideWithSomethingBeforeTheHeadIsOut() {
        var stair = FEET.north().above();
        var wrong = HouseEdge.wrong(FEET, c -> c.getY() < 0 || c.equals(stair), c -> c.getY() >= 0 && !c.equals(stair));
        assertEquals(0, left(wrong, Direction.NORTH).length);
        assertArrayEquals(new int[]{8}, left(wrong, Direction.SOUTH));
    }

    @Test void whatNobodyHasSeenStaysOpen() {
        assertTrue(HouseEdge.wrong(FEET, c -> false, c -> false).isEmpty());
        // Seen empty for five blocks, unknown below: the floor may be anywhere from there.
        var wrong = HouseEdge.wrong(FEET, c -> false, c -> c.getY() >= 3);
        assertArrayEquals(new int[]{5, 6, 7, 8, 9}, left(wrong, Direction.WEST));
    }

    @Test void theGapForTheLastLogUnderTheEavesHasNoWayOut() {
        // The lodge around 3,7,12: logs on both sides, the plank of the eaves in front, and behind it only the next purlin before the head.
        var solid = Set.of(FEET.west(), FEET.east(), FEET.south(), FEET.north().above());
        assertTrue(HouseEdge.shut(FEET, at -> !solid.contains(at)));
        // Without the purlin one gets back in under the roof, and without the plank out over the eaves.
        assertFalse(HouseEdge.shut(FEET, at -> !solid.contains(at) || at.equals(FEET.north().above())));
        assertFalse(HouseEdge.shut(FEET, at -> !solid.contains(at) || at.equals(FEET.south())));
    }

    @Test void aWalkOutEndsOutsideFromEveryCellAndForEveryTry() {
        var origin = new BlockPos(100, -51, 40);
        int width = 26, length = 14;
        for (int x = 0; x < width; x++) for (int z = 0; z < length; z++) {
            var from = origin.offset(x, 1, z);
            var goals = new HashSet<BlockPos>();
            for (int attempt = 0; attempt < 4; attempt++) {
                var to = HouseEdge.outside(from, origin, width, length, attempt);
                goals.add(to);
                int dx = Math.max(origin.getX() - to.getX(), to.getX() - (origin.getX() + width - 1));
                int dz = Math.max(origin.getZ() - to.getZ(), to.getZ() - (origin.getZ() + length - 1));
                assertTrue(Math.max(dx, dz) > HouseEdge.NEAR + 1, () -> from + " to " + to);
            }
            assertEquals(4, goals.size());
        }
        // The nearest side first.
        assertEquals(origin.offset(23, 1, -HouseEdge.OUT), HouseEdge.outside(origin.offset(23, 1, 1), origin, width, length, 0));
    }
}
