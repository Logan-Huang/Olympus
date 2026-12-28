package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Sand and gravel that come after when the cell under them is dug out. They fall straight down and never from the side, so
 * only the column over the cell counts, and not the dune next to it. Whoever digs stays until nothing more follows. A builder
 * who went on at once left the sand in the house, and on no list.
 */
final class SandSlide {
    /** Ticks until the next one lies in the cell: two before it lets go and seven for the fall. */
    static final int FALL = 12;
    /** Cells that one cut digs out in a row. After that the place goes back on the list, and somebody else may have it. */
    static final int MOST = 12;
    private int waiting, dug;

    enum Next { CLEAR, WAIT, DIG, LATER }

    static boolean loose(BlockState state) { return state.getBlock() instanceof FallingBlock; }

    /** Whoever stands there gets on the head what comes down when this cell goes. */
    static boolean onto(BlockPos cell, BlockPos feet) {
        return feet.getX() == cell.getX() && feet.getZ() == cell.getZ() && feet.getY() < cell.getY();
    }

    /** The cell has just been dug out. @param more whether something over it comes down now */
    Next dug(boolean more) {
        dug++;
        waiting = more ? FALL : 0;
        return !more ? Next.CLEAR : dug >= MOST ? Next.LATER : Next.WAIT;
    }

    /** One tick later. @param empty whether the cell is still empty */
    Next look(boolean empty) {
        if (waiting == 0) return Next.DIG;
        if (!empty) {
            waiting = 0;
            return Next.DIG;
        }
        return --waiting > 0 ? Next.WAIT : Next.CLEAR;
    }

    /**
     * What lies on a cell that nobody gets at and has to go first. Ends at the first cell that is not loose.
     * @param loose a cell that the crew has seen, with sand or gravel in it, on the plot and not a finished piece
     */
    static List<BlockPos> over(BlockPos cell, Predicate<BlockPos> loose) {
        var column = new ArrayList<BlockPos>();
        for (var at = cell.above(); column.size() < MOST && loose.test(at); at = at.above()) column.add(at);
        return column;
    }
}
