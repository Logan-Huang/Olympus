package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class OwnTreadsTest {
    private static BlockPos at(int step, int y) { return new BlockPos(step, y, 0); }

    private static OwnTreads stair() {
        var own = new OwnTreads();
        own.stands(at(0, 10));
        own.stands(at(1, 11));
        own.stands(at(2, 11));
        return own;
    }

    @Test void goesBackATreadAtATimeUntilNoneIsLower() {
        var own = stair();
        assertEquals(at(1, 11), own.back(at(2, 11), 11));
        own.stands(at(1, 11));
        assertEquals(at(0, 10), own.back(at(1, 11), 11));
        own.stands(at(0, 10));
        assertNull(own.back(at(0, 10), 10), "the first one");
    }

    @Test void nobodyGoesBackWhereNoneIsLower() {
        var own = stair();
        assertNull(own.back(at(2, 11), 10));
    }

    @Test void whoeverHasBeenPushedOffBeginsAnew() {
        var own = stair();
        own.stands(at(9, 4));
        assertNull(own.back(at(9, 4), 20), "a list with one entry");
        own.stands(at(10, 5));
        assertEquals(at(9, 4), own.back(at(10, 5), 5));
    }

    @Test void onlyFromTheTreadThatWasStoodOnLast() {
        assertNull(stair().back(at(3, 12), 12));
        assertNull(new OwnTreads().back(at(0, 10), 10));
    }

    @Test void keepsItsOwnCopyOfAMovingPlace() {
        var own = new OwnTreads();
        var moving = new BlockPos.MutableBlockPos(0, 10, 0);
        own.stands(moving);
        moving.set(1, 11, 0);
        own.stands(moving);
        assertEquals(at(0, 10), own.back(at(1, 11), 11));
    }
}
