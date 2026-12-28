package dev.olympus.server;

import java.util.function.BooleanSupplier;

/**
 * The end of a house. Thirteen lodges and cottages of the 25th stood complete for 140 to 2,900 ticks before anybody said so, nearly
 * always because one of the crew was still on its way home. Only what can go wrong at the house itself holds it up.
 */
final class SignOff {
    /** What somebody of the crew is at, apart from its work at a block. */
    enum Way { NONE, DOOR, CLIMB, ERRAND, KILN, OTHER }

    /** Ticks that a way goes on when nothing is left to do and nobody has gone over the house yet. */
    static final int REST = 200;
    /** Ticks for a last step, and for the way down from the house, once it is signed off. */
    static final int STEP = 100, DOWN = 1_200;

    private SignOff() {}

    /**
     * Whether the house waits for this one: at a block or on a pillar, shut in, or in the middle of a door that has to be closed again.
     * Whoever walks home, fetches something or stands on the grass ends without it.
     */
    static boolean holds(boolean work, boolean inside, Way way) { return work || inside || way == Way.DOOR || way == Way.CLIMB; }

    /**
     * Whether a way ends now that all blocks stand. Nobody needs what an errand to the bench or the furnace brings.
     * @param shut no way out of the house is open, and a plain walk opens no door
     * @param free nothing at all is left to do, @param seen somebody has gone over the whole house, @param rest ticks since it is free
     */
    static boolean ends(Way way, boolean shut, boolean free, boolean seen, int rest) {
        return switch (way) {
            case NONE, DOOR, CLIMB -> false;
            case ERRAND -> true;
            // The house does not wait for it any more, and the furnace is taken along all the same.
            case KILN -> shut;
            case OTHER -> free && (seen || shut || rest > REST);
        };
    }

    /** Whether somebody is up on the house. The step off it begins past the edge, and whoever is let go there stands on the roof for good.
     * @param away blocks from the house, @param height above the ground, @param off on the step down from it */
    static boolean up(int away, int height, boolean off) { return height > 2 && (away == 0 || off); }

    /** Whether somebody goes on for a while after the house is signed off: up on the house until it is down, or to the end of a jump. */
    static boolean goesOn(int since, boolean up, BooleanSupplier midStep) {
        return up ? since <= DOWN : since <= STEP && midStep.getAsBoolean();
    }
}
