package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EdgeLooksTest {
    private final EdgeLooks looks = new EdgeLooks();
    private final BlockPos top = new BlockPos(35, 2, 5), door = new BlockPos(4, 0, 0);

    /** A job is a record, and two of them for the same cell are equal. */
    private record Job(BlockPos cell) {}

    @Test
    void anEdgeThatShowedNothingIsNoReasonToGoAgainForTheSameJob() {
        var job = new Job(new BlockPos(10, 5, 1));
        assertFalse(looks.vain(job, top));
        looks.toward(job, top);
        assertTrue(looks.vain(job, top));
        assertFalse(looks.vain(job, door), "Another edge has not been looked over");
        looks.toward(job, door);
        assertTrue(looks.vain(job, top), "Nor does anybody go to and fro between two of them");
        assertTrue(looks.vain(job, door));
    }

    @Test
    void theNextJobMayLookAgain() {
        var cell = new BlockPos(10, 5, 1);
        var first = new Job(cell);
        looks.toward(first, top);
        var later = new Job(cell);
        assertEquals(first, later);
        assertFalse(looks.vain(later, top), "The ground may have changed since");
        looks.toward(later, door);
        assertFalse(looks.vain(later, top));
    }

    @Test
    void whoeverHasNoJobKeepsTheShortPauseOnly() {
        looks.toward(null, top);
        assertFalse(looks.vain(null, top));
        assertFalse(looks.vain(new Job(top), top));
    }

    @Test
    void outOfAHouseOneLooksAtTheDoorAndNotFromTheEndOfTheYard() {
        assertTrue(EdgeLooks.doorstep(0));
        assertTrue(EdgeLooks.doorstep(1), "The ground right before the sill");
        assertFalse(EdgeLooks.doorstep(2));
        assertFalse(EdgeLooks.doorstep(6), "The upper end of the yard on a slope");
    }
}
