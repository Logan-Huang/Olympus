package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

/**
 * What a crew has just read of its own yard. Every builder that looks for a place to stand goes over the same few thousand
 * cells, so each cell is read from the world once in {@link #AGE} ticks for all of them, and again as soon as the crew has
 * changed something there. For planning only: every step and every click is checked against the world itself.
 *
 * <p>Fourteen bytes a cell, three megabytes for a site of 64 by 64, and nothing for cells outside the yard.
 */
final class YardMemo {
    /** Something else than the crew may change the yard: a leaf falls, a visitor lays a block. */
    static final int AGE = 40;
    /** The questions with yes or no for an answer. */
    static final int KNOWN = 0, CLEAR = 1, SOLID = 2, ROOM = 3;
    private static final int STAND = 8, KINDS = 4, MOST = 1 << 20;

    interface Look { boolean at(int x, int y, int z); }

    private final int x0, y0, z0, w, h, l;
    private final int[] read;
    /** For each question one bit for asked and one for yes, and one bit for the footing. */
    private final short[] seen;
    private final double[] stand;
    private int now;

    YardMemo(Cell min, Cell max) {
        x0 = min.x();
        y0 = min.y();
        z0 = min.z();
        int wide = max.x() - x0 + 1, high = max.y() - y0 + 1, deep = max.z() - z0 + 1;
        // A site too large for that is read as before.
        boolean fits = (long) wide * high * deep <= MOST;
        w = fits ? wide : 0;
        h = fits ? high : 0;
        l = fits ? deep : 0;
        read = new int[w * h * l];
        seen = new short[read.length];
        stand = new double[read.length];
    }

    YardMemo at(int tick) { now = tick; return this; }

    /** Everything is read again, but only once until the next call of this. For one or more questions in the same moment, with a memo that never counts in ticks. */
    YardMemo anew() { return at(now + AGE); }

    private int index(int x, int y, int z) {
        return x < x0 || y < y0 || z < z0 || x >= x0 + w || y >= y0 + h || z >= z0 + l ? -1 : ((y - y0) * l + z - z0) * w + x - x0;
    }

    private int fresh(int i) {
        // An age below zero belongs to a server that counts from the start again.
        if (now - read[i] >= AGE || now < read[i]) {
            seen[i] = 0;
            read[i] = now;
        }
        return seen[i];
    }

    boolean ask(int kind, int x, int y, int z, Look look) {
        int i = index(x, y, z);
        if (i < 0) return look.at(x, y, z);
        int bits = fresh(i);
        if ((bits >> kind & 1) == 0) {
            bits |= 1 << kind | (look.at(x, y, z) ? 1 << kind + KINDS : 0);
            seen[i] = (short) bits;
        }
        return (bits >> kind + KINDS & 1) != 0;
    }

    /** A block here is another one now. That counts for the body and the feet of whoever stands near it, too. */
    void changed(int x, int y, int z) {
        for (int up = -2; up <= 2; up++) {
            int i = index(x, y + up, z);
            if (i >= 0) seen[i] = 0;
        }
    }

    /** The same ground, read no more than once. */
    Ground over(Ground ground) {
        return new Ground() {
            @Override public double stand(Cell feet) {
                int i = index(feet.x(), feet.y(), feet.z());
                if (i < 0) return ground.stand(feet);
                if ((fresh(i) >> STAND & 1) == 0) {
                    stand[i] = ground.stand(feet);
                    seen[i] |= 1 << STAND;
                }
                return stand[i];
            }
            @Override public boolean clear(Cell cell) { return ask(CLEAR, cell.x(), cell.y(), cell.z(), (x, y, z) -> ground.clear(cell)); }
            @Override public boolean known(Cell cell) { return ask(KNOWN, cell.x(), cell.y(), cell.z(), (x, y, z) -> ground.known(cell)); }
            @Override public SchematicRoute.Facing rung(Cell cell) { return ground.rung(cell); }
            @Override public boolean plannedRung(Cell cell) { return ground.plannedRung(cell); }
            @Override public boolean floor(Cell feet) { return ground.floor(feet); }
            // Asked only for a deep step down beside farmland.
            @Override public boolean planted(Cell soil) { return ground.planted(soil); }
        };
    }
}
