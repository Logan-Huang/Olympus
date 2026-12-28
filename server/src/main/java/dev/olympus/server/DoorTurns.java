package dev.olympus.server;

/**
 * Who goes first through a doorway one block wide. Two who meet in one push each other back as hard as they walk, so one of them waits beside the way. Pure.
 */
final class DoorTurns {
    /** From here on, before the middle of the door or behind it, a body is in the doorway. */
    static final double IN = 0.9;
    /** From here on somebody is on the way to it. */
    static final double NEAR = 3.5;
    /** Whoever has waited so long goes before those who are still on their way, and nobody waits longer than {@code PATIENCE}. */
    static final int TURN = 30, PATIENCE = 100;

    private DoorTurns() {}

    /**
     * Somebody who goes through.
     *
     * @param along how far the body is behind the middle of the door, the way it goes. Less than zero before it
     * @param across how far beside the middle
     * @param waited ticks spent waiting at this door
     */
    record Pass(double along, double across, int waited, int id) {
        boolean inside() { return Math.abs(along) < IN && Math.abs(across) < 0.8; }
        private boolean comes() { return along < 0 && along > -NEAR; }
    }

    /** @param against all who go through the other way */
    static boolean waits(Pass own, Iterable<Pass> against) {
        if (own.along > -IN || !own.comes() || own.waited >= PATIENCE) return false;
        for (var other : against) if (other.inside() || other.comes() && before(other, own)) return true;
        return false;
    }

    private static boolean before(Pass a, Pass b) {
        if (a.waited >= TURN != b.waited >= TURN) return a.waited >= TURN;
        return a.along != b.along ? a.along > b.along : a.id < b.id;
    }
}
