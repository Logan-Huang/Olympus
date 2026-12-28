package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;

/**
 * Earth that the crew has seen round its site. Whoever needs some looked round from its own place first and then from one corner of the
 * site after another, while the others had been over that ground all day. This goes once over every second column of the ring and reads
 * only cells that somebody has seen. Pure, at most {@link #COLUMNS} columns a tick.
 */
final class SeenEarth {
    enum Kind { UNSEEN, FREE, LEAVES, SOIL, OTHER }

    static final int COLUMNS = 240;
    /** Blocks over and under the floor of the house within which the ground is looked for. */
    static final int UP = 10, DOWN = 6;

    private final int west, north, wide, deep, floor;
    private final List<BlockPos> found = new ArrayList<>();
    private int next;

    /** @param from and @param to the corners of the house, @param round blocks on each side of it */
    SeenEarth(BlockPos from, BlockPos to, int round) {
        west = from.getX() - round;
        north = from.getZ() - round;
        wide = to.getX() - from.getX() + 1 + 2 * round;
        deep = to.getZ() - from.getZ() + 1 + 2 * round;
        floor = from.getY();
    }

    /** Goes on with it. True once every column has had its turn. */
    boolean look(Function<BlockPos, Kind> seen) {
        for (int n = 0; n < COLUMNS && next < wide * deep; n++, next++) {
            int x = west + next % wide, z = north + next / wide;
            if ((x + z & 1) != 0) continue;
            var ground = ground(x, z, floor, seen);
            if (ground != null && seen.apply(ground) == Kind.SOIL) found.add(ground);
        }
        return next >= wide * deep;
    }

    /** The ground cells with earth. */
    List<BlockPos> found() { return found; }

    /** What somebody would stand on in this column, or null when nobody has seen it or something is on it. */
    static BlockPos ground(int x, int z, int floor, Function<BlockPos, Kind> seen) {
        for (int y = floor + UP; y >= floor - DOWN; y--) {
            var at = new BlockPos(x, y, z);
            var kind = seen.apply(at);
            if (kind == Kind.UNSEEN || kind == Kind.FREE || kind == Kind.LEAVES) continue;
            // The cell for the head may be out of everybody's sight.
            var head = seen.apply(at.above(2));
            return seen.apply(at.above()) == Kind.FREE && (head == Kind.FREE || head == Kind.UNSEEN) ? at : null;
        }
        return null;
    }
}
