package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The floor of the house has the height 0. */
class GroundFrontTest {
    private static final int W = 26, L = 14;
    /** The bank of the ordinary lodge of seed 1, from the back of the house to its open side. */
    private static final int[] BANK = {8, 6, 5, 4, 3, 2, 2, 1, 1, 1, 0, 0, 0, 0};

    private static BlockPos at(int x, int y, int z) { return new BlockPos(x, y, z); }

    private static List<BlockPos> hill(int... high) {
        var ground = new ArrayList<BlockPos>();
        for (int z = 0; z < high.length; z++) for (int x = 0; x < W; x++) for (int y = 0; y < high[z]; y++) ground.add(at(x, y, z));
        Collections.shuffle(ground, new Random(7));
        return ground;
    }

    /** Free above the ground, and the level under the floor holds everywhere. */
    private static Predicate<BlockPos> stands(Set<BlockPos> ground) {
        return pos -> pos.getZ() >= 0 && pos.getX() >= 0 && pos.getX() < W && !ground.contains(pos) && !ground.contains(pos.above()) && (pos.getY() == 0 || ground.contains(pos.below()));
    }

    private static GroundFront front(Collection<BlockPos> ground) { return new GroundFront(ground, 0, pos -> false, stands(new HashSet<>(ground))); }

    private static GroundCut cut(Collection<BlockPos> ground, int crew, GroundFront front, BlockPos... cuts) {
        return new GroundCut(ground, crew, 0, pos -> false, pos -> false, front, List.of(cuts), pos -> false);
    }

    /** Places for the floor that came free with so many cuts of a crew of thirteen. Nothing goes that has something on it. */
    private static int free(int cuts, boolean fromTheFront) {
        var ground = hill(BANK);
        var here = new BlockPos[13];
        java.util.Arrays.fill(here, at(W / 2, 0, L - 1));
        for (int i = 0; i < cuts; i++) {
            var left = new HashSet<>(ground);
            var front = fromTheFront ? new GroundFront(ground, 0, pos -> false, stands(left)) : GroundFront.NONE;
            var cut = cut(ground, 13, front).next(here[i % 13], pos -> left.contains(pos.above()));
            ground.remove(cut);
            here[i % 13] = cut.atY(0);
        }
        return (int) (7 * W + 3 * W - ground.stream().filter(pos -> pos.getY() == 0).count());
    }

    /** At a lodge of the 25th 303 places of the floor lay under ground at tick 400 and 295 at 2,800, with 500 cells cut between. */
    @Test void theFloorComesFreeFromTheFirstCutsOn() {
        assertTrue(free(200, false) <= 80, "layer by layer " + free(200, false));
        assertTrue(free(100, true) >= 70, "a hundred cuts " + free(100, true));
        assertTrue(free(200, true) >= 100, "two hundred cuts " + free(200, true));
        assertTrue(free(400, true) >= 160, "four hundred cuts " + free(400, true));
    }

    @Test void theShortestColumnComesFirstAndItsTopBeforeTheRest() {
        var ground = hill(5, 4, 3, 1);
        var cut = cut(ground, 1, front(ground));
        assertTrue(cut.rank(at(3, 0, 3)) < cut.rank(at(3, 2, 2)));
        assertTrue(cut.rank(at(3, 2, 2)) < cut.rank(at(3, 4, 0)), "behind the front");
        assertEquals(at(3, 0, 3), cut.next(at(3, 0, 4), pos -> false));
    }

    /** Whoever cut the foot of a wall that no hand reaches the top of would leave the rest hanging over it. */
    @Test void aColumnTallerThanTheReachWaitsForItsTop() {
        var ground = hill(8, 0);
        assertFalse(front(ground).there());
        assertFalse(cut(ground, 1, front(ground)).open(at(3, 0, 0)));
    }

    @Test void nobodyBeginsFromWaterOrOverAHole() {
        var ground = hill(4, 0);
        assertTrue(front(ground).open(at(3, 0, 0)));
        assertFalse(new GroundFront(ground, 0, pos -> false, pos -> false).there());
        // Water along the front as far as the tenth column, and nobody can stand in it.
        var stands = stands(new HashSet<>(ground));
        var shore = new GroundFront(ground, 0, pos -> false, pos -> pos.getX() >= 10 && stands.test(pos));
        assertFalse(shore.open(at(3, 0, 0)));
        assertTrue(shore.open(at(12, 0, 0)));
    }

    /** From the bank it is a fall of six blocks to the foot of the wall, and forty blocks on foot. */
    @Test void whoeverStandsOnTheBankDigsThere() {
        var ground = hill(6, 6, 5, 0);
        var cut = cut(ground, 1, front(ground));
        assertEquals(5, cut.next(at(3, 6, 0), pos -> pos.equals(at(3, 5, 0))).getY());
        assertEquals(2, cut.next(at(3, 0, 4), pos -> false).getZ());
    }

    @Test void aTreeOnTheHillMakesNoColumnTaller() {
        var ground = hill(3, 0);
        var stands = stands(new HashSet<>(ground));
        for (int y = 3; y < 9; y++) ground.add(at(3, y, 0));
        assertFalse(new GroundFront(ground, 0, pos -> false, stands).open(at(3, 0, 0)));
        var front = new GroundFront(ground, 0, pos -> pos.getY() >= 3, stands);
        assertTrue(front.open(at(3, 0, 0)));
        assertEquals(3, front.rank(at(3, 0, 0)));
    }

    /** Snow on grass, or one course of earth. Two layers are open at any time. */
    @Test void onALevelPlotNothingChanges() {
        for (var ground : List.of(hill(1, 1, 1, 1), hill(2, 1, 2, 1))) {
            var front = front(ground);
            assertFalse(front.there());
            var before = new GroundCut(ground, 5, 0, pos -> false, pos -> false);
            var after = cut(ground, 5, front, at(3, 0, 1));
            for (var here : List.of(at(0, 1, 0), at(9, 1, 3), at(30, 1, 7))) assertEquals(before.next(here, pos -> false), after.next(here, pos -> false));
            assertEquals(after.rank(at(3, 0, 0)), after.rank(at(3, 0, 1)));
        }
    }

    @Test void theSecondOneTakesAnotherPieceOfTheFront() {
        var ground = hill(3, 0);
        var here = at(8, 0, 1);
        assertEquals(8, cut(ground, 2, front(ground)).next(here, pos -> false).getX());
        var second = cut(ground, 2, front(ground), at(8, 2, 0)).next(here, pos -> false);
        assertEquals(2, Math.abs(second.getX() - 8));
    }

    @Test void nothingLeftIsNoWork() {
        assertFalse(front(List.of()).there());
        assertNull(cut(List.of(), 1, front(List.of())).next(at(0, 0, 0), pos -> false));
    }
}
