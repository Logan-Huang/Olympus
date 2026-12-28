package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

class StackMovesTest {
    @Test void takesHalvesLikeAPlayer() {
        assertEquals(List.of(64), StackMoves.plan(64, 0, 64, 64, 64, true));
        assertEquals(List.of(32), StackMoves.plan(64, 0, 32, 64, 64, true));
        assertEquals(3, StackMoves.plan(64, 0, 40, 64, 64, true).size());
        assertEquals(List.of(1), StackMoves.plan(64, 0, 1, 64, 64, true));
        assertEquals(List.of(1), StackMoves.plan(1, 63, 1, 64, 64, true));
    }

    /** Every move is one that a click makes, nothing gets lost, and nobody takes more than allowed or gives away what lay there before. */
    @Test void everyMoveIsAPlainClick() {
        int longest = 0, sum = 0, pieces = 0;
        for (int source = 1; source <= 64; source++) for (int target = 0; target < 64; target += 7) for (int count = 1; count <= Math.min(source, 64 - target); count++)
            for (int most : new int[]{count, source}) {
                int here = source, there = target;
                var moves = StackMoves.plan(source, target, count, 64, most, true);
                for (int move : moves) {
                    int from = move > 0 ? here : there, to = move > 0 ? there : here, size = Math.abs(move);
                    assertTrue(size == 1 || size == StackMoves.half(from) || size == Math.min(from, 64 - to), source + " " + target + " " + count + " " + moves);
                    here -= move;
                    there += move;
                    assertTrue(here >= 0 && there <= 64 && there >= target && there - target <= most, source + " " + target + " " + count + " " + moves);
                }
                assertEquals(target + count, there);
                assertTrue(moves.size() <= count);
                if (target == 0 && most == source) {
                    longest = Math.max(longest, moves.size());
                    sum += moves.size();
                    pieces += count;
                }
            }
        assertTrue(longest <= 8, "up to " + longest + " moves");
        assertTrue(sum * 4 < pieces, sum + " moves for " + pieces + " pieces");
    }

    /** The clicks themselves, as the menu answers them: every count out of every stack, the hand empty after each move and nothing lost. */
    @Test void everyCountComesOutWithAnEmptyHand() {
        for (int source = 1; source <= 64; source++) for (int count = 1; count <= source; count++) for (boolean back : new boolean[]{true, false}) {
            int[] slots = {source, 0};
            var moves = StackMoves.plan(source, 0, count, 64, back ? source : count, back);
            for (int move : moves) {
                int out = move > 0 ? 0 : 1, in = 1 - out, size = Math.abs(move), hand;
                assertTrue(back || move > 0);
                boolean all = size == Math.min(slots[out], 64 - slots[in]);
                if (!all && size > 1) {
                    hand = StackMoves.half(slots[out]);
                    slots[out] -= hand;
                } else {
                    hand = slots[out];
                    slots[out] = 0;
                }
                int laid = size == 1 ? 1 : Math.min(hand, 64 - slots[in]);
                slots[in] += laid;
                hand -= laid;
                if (hand > 0 && slots[out] == 0) {
                    slots[out] = hand;
                    hand = 0;
                }
                assertEquals(0, hand, source + " " + count + " " + moves);
                assertEquals(source, slots[0] + slots[1]);
            }
            assertEquals(count, slots[1], source + " " + moves);
            assertTrue(!back || moves.size() <= 5, source + " " + count + " " + moves);
        }
    }

    @Test void refusesWhatIsNotThere() {
        assertThrows(IllegalArgumentException.class, () -> StackMoves.plan(3, 0, 4, 64, 4, true));
        assertThrows(IllegalArgumentException.class, () -> StackMoves.plan(30, 50, 20, 64, 30, true));
        assertThrows(IllegalArgumentException.class, () -> StackMoves.plan(30, 0, 20, 64, 10, true));
    }
}
