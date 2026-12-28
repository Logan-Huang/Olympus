package dev.olympus.server;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Whether a block that has no side to click yet is work for this builder. Its first side is a temporary block, and earth for that everybody has. The log
 * itself not everybody has: whoever had none was sent for one, heard that the others hold enough of them, left the cell and got the next log two
 * ticks later. Nine of 25 stood like that at a time, some of them with boards for an open wall in the pack.
 */
final class FaceWork {
    private FaceWork() {}

    /**
     * @param own    the piece is in the pack, or gets made from what is in it
     * @param left   how many the drawing still wants
     * @param others what the rest of the crew has or brings
     * @param part   one of them has all of it and can be asked for a part
     */
    static boolean fits(boolean own, int left, Supplier<CrewStock.Cover> others, BooleanSupplier part) {
        return own || others.get().missing(left, false) > 0 || part.getAsBoolean();
    }
}
