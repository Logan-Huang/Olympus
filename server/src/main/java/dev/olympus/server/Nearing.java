package dev.olympus.server;

/**
 * Whether a walk still gets anywhere. A body that goes to and fro on a roof moves all the time and never comes closer, so
 * steps alone say nothing. The way round a house leads away from the goal first, and the patience has to cover that.
 */
final class Nearing {
    private final int patience;
    private double best = Double.MAX_VALUE;
    private int since;

    Nearing(int patience) { this.patience = patience; }

    /** Not a block nearer than ever before for longer than the patience. */
    boolean lost(double distance, int tick) {
        if (distance <= best - 1) {
            best = distance;
            since = tick;
        }
        return tick - since > patience;
    }
}
