package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

/**
 * How an exact number of pieces gets from one slot to another with few plain clicks: all that fits, half of a stack or a single piece, and back again the same
 * way. Somebody who wants 40 of 64 takes half, puts half of that back, and takes half of what lies there then. Pure.
 */
final class StackMoves {
    private StackMoves() {}

    /** What a right click takes out of a slot. */
    static int half(int stack) { return (stack + 1) / 2; }

    /**
     * The shortest list of moves. Looks at no more than 65 states.
     *
     * @param source pieces in the first slot, {@code target} in the second
     * @param count how many have to be over in the end, no more than there are and fit
     * @param limit how many fit into a slot
     * @param most how many may be over in between
     * @param back whether pieces may go back, which nobody does out of a box of somebody else
     * @return how many pieces go over in each move, less than zero for those that go back
     */
    static List<Integer> plan(int source, int target, int count, int limit, int most, boolean back) {
        if (count < 1 || count > source || target + count > limit || most < count || limit > 99) throw new IllegalArgumentException("Expected pieces that are there and fit");
        int end = Math.min(Math.min(source, most), limit - target);
        int[] came = new int[end + 1];
        Arrays.fill(came, 0);
        var open = new ArrayDeque<Integer>();
        open.add(0);
        while (came[count] == 0) {
            int over = open.removeFirst(), here = source - over, there = target + over;
            for (int move : new int[]{Math.min(here, limit - there), half(here), 1, -Math.min(there, limit - here), -half(there), -1}) {
                int next = over + move;
                if (move == 0 || move < 0 && !back || next <= 0 || next > end || came[next] != 0) continue;
                came[next] = move;
                open.add(next);
            }
        }
        var moves = new LinkedList<Integer>();
        for (int at = count; at > 0; at -= came[at]) moves.addFirst(came[at]);
        return moves;
    }
}
