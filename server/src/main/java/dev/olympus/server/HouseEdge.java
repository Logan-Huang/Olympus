package dev.olympus.server;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Ways out of a house that is being built: which drops beside a ledge are worth a try, and where a walk out ends. */
final class HouseEdge {
    /** The drops {@link ShelfDescent#offHouse} tries. */
    static final int LEAST = 4, MOST = 9;
    /** A walk ends this close to its goal, and the goal lies far enough out for that to be outside. */
    static final int NEAR = 3, OUT = NEAR + 2;

    private HouseEdge() {}

    /**
     * Landings that cannot be one. {@link ShelfDescent} goes to the edge for one depth at a time, the smallest first, and turns
     * back when there is no floor. Eight blocks up that takes a dozen walks to the edge, although the crew has seen how deep
     * it is. Four columns of eleven cells.
     *
     * @param solid the crew has seen something in this cell that a body does not fit through
     * @param empty the crew has seen that nothing in this cell would hold anybody
     */
    static Set<BlockPos> wrong(BlockPos feet, Predicate<BlockPos> solid, Predicate<BlockPos> empty) {
        var wrong = new HashSet<BlockPos>();
        for (var side : Direction.Plane.HORIZONTAL) {
            boolean shut = false;
            for (int y = 1; y >= -MOST; y--) {
                var cell = feet.relative(side).above(y);
                shut |= solid.test(cell);
                if (y <= -LEAST && (shut || empty.test(cell.below()))) wrong.add(cell);
            }
        }
        return wrong;
    }

    /** Whether a body in this place gets out on no side: something stands before its feet or before its head on all four. */
    static boolean shut(BlockPos feet, Predicate<BlockPos> clear) {
        return Direction.Plane.HORIZONTAL.stream().noneMatch(side -> clear.test(feet.relative(side)) && clear.test(feet.relative(side).above()));
    }

    /** Where somebody inside goes to be out of the plan: past the nearest side, after a failed walk past the next one. */
    static BlockPos outside(BlockPos from, BlockPos origin, int width, int length, int attempt) {
        int y = origin.getY() + 1;
        return Stream.of(new BlockPos(origin.getX() - OUT, y, from.getZ()), new BlockPos(origin.getX() + width - 1 + OUT, y, from.getZ()),
                        new BlockPos(from.getX(), y, origin.getZ() - OUT), new BlockPos(from.getX(), y, origin.getZ() + length - 1 + OUT))
                .sorted(Comparator.comparingInt(to -> Math.abs(to.getX() - from.getX()) + Math.abs(to.getZ() - from.getZ())))
                .skip(Math.floorMod(attempt, 4)).findFirst().orElseThrow();
    }
}
