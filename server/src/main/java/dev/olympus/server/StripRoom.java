package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.BitSet;

/**
 * Whether somebody still gets at a floor block that is laid with its bark and stripped with a second click, once the walls beside it stand. The whole first
 * course used to wait for such a floor. In the default house of the 26th 64 cobblestones waited for 58 pieces of spruce that nobody had found, with 600
 * cobblestones in the packs. Pure.
 */
final class StripRoom {
    /** The finished house over its floor. */
    interface View {
        /** A body stands here with its feet in the first course, or walks through. A door counts as open, furniture does not. */
        boolean stands(int x, int z);
        /** Furniture stands here and no wall. All of that round such a floor block waits for it, so until then a body stands there. */
        boolean waits(int x, int z);
    }

    private final View view;
    private final int width, length;
    /** Cells of the first course that one walks to from the edge of the drawing. */
    private final BitSet reached;

    /** Visits each cell of the first course once. */
    StripRoom(int width, int length, View view) {
        this.view = view;
        this.width = width;
        this.length = length;
        reached = new BitSet(width * length);
        var queue = new ArrayDeque<Integer>();
        for (int z = 0; z < length; z++) for (int x = 0; x < width; x++)
            if ((x == 0 || z == 0 || x == width - 1 || z == length - 1) && view.stands(x, z)) { reached.set(z * width + x); queue.add(z * width + x); }
        while (!queue.isEmpty()) {
            int at = queue.remove(), x = at % width, z = at / width;
            for (int side = 0; side < 4; side++) {
                int nx = x + (side == 0 ? 1 : side == 1 ? -1 : 0), nz = z + (side == 2 ? 1 : side == 3 ? -1 : 0);
                if (nx < 0 || nz < 0 || nx >= width || nz >= length || reached.get(nz * width + nx) || !view.stands(nx, nz)) continue;
                reached.set(nz * width + nx);
                queue.add(nz * width + nx);
            }
        }
    }

    /** Whether one of the eight cells round this one is a place to stand that one walks to, as long as the furniture there waits. */
    boolean open(int x, int z) {
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            int nx = x + dx, nz = z + dz;
            if (walked(nx, nz) || nx >= 0 && nz >= 0 && nx < width && nz < length && view.waits(nx, nz)
                    && (walked(nx - 1, nz) || walked(nx + 1, nz) || walked(nx, nz - 1) || walked(nx, nz + 1))) return true;
        }
        return false;
    }

    private boolean walked(int x, int z) { return x >= 0 && z >= 0 && x < width && z < length && reached.get(z * width + x); }
}
