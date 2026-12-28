package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntBinaryOperator;

/**
 * Since when each cell of the plan could have been laid, with a piece for it at the site. Builders choose by the way and by the course, so cells
 * at the far eave were passed by again and again: at a lodge of the 26th fourteen of them were open for 1,500 to 2,700 ticks, and three were the last
 * blocks of the house. The oldest come before the newer ones for whoever has the piece in the pack. Pure.
 */
final class OldCells {
    /** Ticks after which a cell counts as passed by. */
    static final int OLD = 600;
    /** Less than for a cell that a row of others waits for, see {@link CellWeight#HEAVY}. */
    static final int WEIGHT = 2;
    /** One cell for so many hands. The others go on where they are. */
    static final int HANDS = 3;
    /** So many more cells in reach of the feet are laid first, whatever is old elsewhere. */
    static final int HERE = 2;
    /** Ticks without another try after nobody could get at it. Meanwhile the next one has its place. */
    static final int REST = 100;
    /**
     * With so few cells left what still hangs on an open one decides when the house is done, so they are called sooner. At five lodges of the 26th the
     * piece for the last blocks lay at the site for 300 to 2,800 ticks. That was for 25 builders at 1,240 cells. So many for each builder, and no more than a
     * quarter and a twelfth of the house: a cottage of 142 cells was nearly done for them before its first block.
     */
    private static final int LATE = 12, QUARTER = 4, LAST = 4, TWELFTH = 12;
    /** So long a call among the last cells is only for the nearest one who has the piece, and so long a cell waits for the one below it. Then nobody waits any more. */
    static final int CALL = 200;
    /** So long nobody without a piece goes for one of the last cells while a piece for it lies in a pack at the site. */
    static final int KEPT = 600;

    private final int[] since, rests, called, covered, kept;
    /** As many cells as are left while it is late, and while it is nearly over. */
    private int late, last;

    OldCells(int cells) {
        since = new int[cells];
        rests = new int[cells];
        called = new int[cells];
        covered = new int[cells];
        kept = new int[cells];
        crew(1);
    }

    /** @param builders at work on the house. Those who have left still count, or the end would come later the fewer there are for it. */
    void crew(int builders) {
        late = Math.max(late, Math.min(LATE * builders, since.length / QUARTER));
        last = Math.max(last, Math.min(LAST * builders, since.length / TWELFTH));
    }

    /** @param left cells of the house that are still to be laid */
    boolean late(int left) { return left <= late; }

    /** Ticks a cell stays open before it is called. @param left as for {@link #late} */
    private int limit(int left) { return !late(left) ? OLD : left > last ? 300 : 100; }

    /** Pieces for a row, as long as one eave of a small house has open cells at its end. */
    static final int ROW = 8;

    /**
     * Pieces that one builder makes or fetches among the last cells. The share of each comes to a single one there, and everybody would go out for that.
     * One brings them for the whole row, and the others see that they are on their way.
     * @param due the share, @param uncovered open cells for which nobody has a piece or brings one
     */
    int load(int due, int uncovered, int left) { return !late(left) ? due : Math.max(due, Math.min(ROW, uncovered)); }

    /** This cell could be laid now. The time stays when it is closed for a while. */
    void open(int cell, int now) { if (since[cell] == 0) since[cell] = Math.max(1, now); }

    /** Somebody with the piece found no way to lay it. */
    void missed(int cell, int now) {
        rests[cell] = now + REST;
        called[cell] = 0;
    }

    /**
     * This cell and the one above it are both open. True as long as the upper one waits. At a lodge of the 26th the boards of the eaves went over five logs of
     * the beam below, which had been open from the ground until then, and each of those took a pillar inside the house 1,000 ticks later.
     */
    boolean closing(int cell, int now) {
        if (covered[cell] == 0) covered[cell] = Math.max(1, now);
        return now - covered[cell] < CALL;
    }

    /**
     * There is a piece at the site for this cell that belongs to no claim. True as long as only those who have one go there. 90 of 165 who set out for the
     * oldest of the last cells at seven lodges of the 26th had nothing for them in the pack.
     */
    boolean kept(int cell, int now) {
        if (kept[cell] == 0) kept[cell] = Math.max(1, now);
        return now - kept[cell] < KEPT;
    }

    /** Whether a call among the last cells is still only for the nearest one who has the piece. */
    boolean reserved(int cell, int now) { return called[cell] > 0 && now - called[cell] < CALL; }

    /**
     * Whether somebody with the piece goes for it before anything newer.
     * @param way blocks on foot, NaN with no known way, @param side blocks along the short side of the house. A way round to its other side takes longer,
     *     and only the last cells are worth that.
     */
    boolean calls(int cell, double way, int side, int left, int now) { return since[cell] > 0 && rests[cell] <= now && way < (!late(left) ? side : Double.POSITIVE_INFINITY); }

    /**
     * The ones of these that have waited for too long, no more than one for three of the crew. The oldest first, and among the last cells of the house the one
     * with the longest row behind it. Cells beside each other are for the same builder there, so only the first of them counts.
     * @param closing those that are about to be covered. Their turn is now.
     */
    List<Integer> called(Collection<Integer> cells, Set<Integer> closing, int hands, int left, int[] rows, IntBinaryOperator apart, int now) {
        var order = Comparator.<Integer, Boolean>comparing(t -> !closing.contains(t)).thenComparingInt(t -> !late(left) ? 0 : -rows[t]).thenComparingInt(t -> since[t]);
        var found = new ArrayList<Integer>();
        for (int t : cells.stream().filter(t -> since[t] > 0 && rests[t] <= now && (closing.contains(t) || now - since[t] > limit(left))).sorted(order).toList()) {
            if (late(left) && found.stream().anyMatch(o -> apart.applyAsInt(o, t) <= 1)) continue;
            if (late(left) && called[t] == 0) called[t] = Math.max(1, now);
            found.add(t);
            if (found.size() >= Math.max(1, hands / HANDS)) break;
        }
        return found;
    }
}
