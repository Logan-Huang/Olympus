package dev.olympus.server;

/** Candidate column and shoreline limits, independent of world state. */
final class TreasureSite {
    static int column(int coordinate) { return Math.floorDiv(coordinate, 16) * 16 + 9; }

    static boolean coast(int rise, double squaredDistance) {
        return rise >= 0 && rise <= 4 && squaredDistance <= 14 * 14;
    }

    // About 1.6 blocks of normal reach are already spent between eyes and feet.
    // Count water above the bed. A cut step reduces that distance by one.
    static int maxDepth(boolean water, boolean step) {
        return water ? 1 : step ? 3 : 2;
    }
}
