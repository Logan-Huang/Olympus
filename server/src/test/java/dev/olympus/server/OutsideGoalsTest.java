package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OutsideGoalsTest {
    /** Ten places in a row, and the shut yard is the near end of it. */
    private static final List<BlockPos> NEAR = IntStream.range(0, 10).mapToObj(x -> new BlockPos(x, 64, 0)).toList();

    private static List<Integer> pick(int yard, int hole, boolean inYard) {
        return OutsideGoals.pick(NEAR, at -> at.getX() >= yard, at -> at.getX() == hole, inYard).stream().map(BlockPos::getX).toList();
    }

    @Test void openGroundComesBeforeANearerYardThatIsShut() { assertEquals(List.of(4, 5, 6, 0, 1, 2), pick(4, -1, false)); }

    @Test void whoeverStandsInTheYardGetsNoOtherPlaceInIt() { assertEquals(List.of(4, 5, 6), pick(4, -1, true)); }

    @Test void withNothingElseTheYardWillDo() {
        assertEquals(List.of(0, 1, 2), pick(10, -1, false));
        assertEquals(List.of(), pick(10, -1, true));
    }

    @Test void noHoleIsAGoal() { assertEquals(List.of(4, 6, 7, 0, 1, 2), pick(4, 5, false)); }

    @Test void openGroundAllRoundIsAskedForThreeTimes() {
        var asked = new ArrayList<BlockPos>();
        OutsideGoals.pick(NEAR, asked::add, at -> false, false);
        assertEquals(NEAR.subList(0, 3), asked);
    }
}
