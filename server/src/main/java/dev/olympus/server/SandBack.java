package dev.olympus.server;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Sand and gravel in cells that the crew has looked at before. Each cell is looked at once for ground. Rock dug out from the side lets the sand on it fall past the cut, into
 * cells that are off the list. At a full store lodge of the 26th two such blocks lay in the lowest course of a wall, on no list, and the house stood at 1,237 of 1,240 for good.
 * Keeps what somebody has just seen lying there, until it is asked for once a second.
 */
final class SandBack {
    /** On a beach every look ends at sand. More than this waits for the next second. */
    static final int MOST = 64;
    private final LongLinkedOpenHashSet seen = new LongLinkedOpenHashSet();

    /**
     * Fallen into a cell where it has no business. The sand of the drawing itself stays, and so does what no hill is made of, as an anvil.
     * @param wanted what the drawing has in that cell, or null where it stays empty
     */
    static boolean strays(BlockState there, BlockState wanted) {
        return SandSlide.loose(there) && SiteGround.natural(SchematicPlan.path(there.getBlock()))
                && (wanted == null || SchematicPlace.progress(wanted, there) == SchematicRules.Progress.NONE);
    }

    void saw(BlockPos pos) { if (seen.size() < MOST) seen.add(pos.asLong()); }

    boolean none() { return seen.isEmpty(); }

    /** Somebody has this one on a list already. */
    void listed(BlockPos pos) { seen.remove(pos.asLong()); }

    /** The rest, the highest first. */
    List<BlockPos> take() {
        var cells = new ArrayList<BlockPos>(seen.size());
        seen.forEach((long cell) -> cells.add(BlockPos.of(cell)));
        seen.clear();
        cells.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed());
        return cells;
    }
}
