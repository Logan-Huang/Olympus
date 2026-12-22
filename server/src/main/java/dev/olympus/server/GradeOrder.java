package dev.olympus.server;

import java.util.function.IntUnaryOperator;

/**
 * Which cut or fill of a plot comes next. A bank is peeled one layer at a time: soil left standing two blocks above a
 * floor that is already lowered shows its top to nobody, so nothing in it can be cut any more. Pure.
 */
final class GradeOrder {
    /** Farther than any plot is wide, squared. A change that already failed waits behind all the others of its layer. */
    private static final double WAITED = 1e6;

    private GradeOrder() {}

    /** The last place of the layer that the change at this index belongs to. A postponed change goes there, no farther. */
    static int layerEnd(int index, int size, IntUnaryOperator layer) {
        int end = index;
        while (end + 1 < size && layer.applyAsInt(end + 1) == layer.applyAsInt(index)) end++;
        return end;
    }

    /** Nearest first within a layer, but never the same awkward cell again while others are left. */
    static double cost(double distanceSquared, int postponed) { return distanceSquared + WAITED * postponed; }
}
