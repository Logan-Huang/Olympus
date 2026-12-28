package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * Home by one's own steps or straight over the country. The own steps are sure to go through. But whoever has searched in the south and was then called to
 * a find in the east came home over the south again: 394 blocks for 234, and the wall waited 550 ticks longer. Pure, unit tested.
 */
final class WayHome {
    /** One stretch over ground that nobody may have seen. */
    static final int STRETCH = 48;
    /** Blocks that the straight way has to save. A lake or a hill makes a way longer as well, and then the own steps are right. */
    private static final int WORTH = 64;
    /** Everything this close to an earlier footfall is left out. */
    private static final int SHORTCUT = 30;

    private boolean straight, strayed;

    boolean straight() { return straight; }

    /** Which way the next leg takes. */
    boolean straight(List<BlockPos> steps, BlockPos feet) { return straight = !strayed && round(steps, feet); }

    /** A leg did not get through. @return whether it was one of the straight way. Then the own steps begin from here with all their tries, and nothing else is tried on this trip */
    boolean strays() {
        if (!straight) return false;
        strayed = true;
        straight = false;
        return true;
    }

    /** Takes off the steps that the way back does not need any more. @param corners whether the way on to an earlier step nearby is open as far as anybody knows */
    static void trim(List<BlockPos> steps, BlockPos feet, boolean corners) {
        int next = steps.size() - 1;
        for (int i = 0; corners && i < next; i++) if (steps.get(i).distSqr(feet) <= SHORTCUT * SHORTCUT) next = i;
        while (steps.size() > 1 && (steps.size() - 1 > next || steps.getLast().distSqr(feet) <= 16)) steps.removeLast();
    }

    /** @param steps own footfalls, home first */
    static boolean round(List<BlockPos> steps, BlockPos feet) {
        double own = flat(steps.getLast(), feet), straight = flat(steps.getFirst(), feet);
        for (int i = 1; i < steps.size(); i++) own += flat(steps.get(i - 1), steps.get(i));
        return own >= 1.5 * straight && own - straight >= WORTH;
    }

    /** The end of the next stretch, or home itself. */
    static BlockPos leg(BlockPos feet, BlockPos home) {
        double far = flat(feet, home);
        if (far <= STRETCH) return home;
        double part = STRETCH / far;
        return feet.offset((int) Math.round((home.getX() - feet.getX()) * part), 0, (int) Math.round((home.getZ() - feet.getZ()) * part));
    }

    private static double flat(BlockPos a, BlockPos b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }
}
