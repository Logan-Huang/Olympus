package dev.olympus.server;

/** Finish a started column, but never embark on a new tree after meeting the order. */
record TimberCut(int minimum, boolean finishColumn) {
    // One full tree may include several forks beyond a single trunk.
    static final int TREE_LIMIT = 96;

    TimberCut {
        if (minimum < 1 || minimum > 64) throw new IllegalArgumentException("Expected 1 to 64 logs");
    }

    boolean continueUp(int collected, int outstanding, boolean retainedStump) {
        int ceiling = minimum + (finishColumn ? TREE_LIMIT - 1 : 0);
        return collected + outstanding + (retainedStump ? 1 : 0) < ceiling;
    }

    boolean keepStump(int playerY, int rootY, boolean tall) {
        return finishColumn && tall && rootY == playerY;
    }

    boolean satisfied(int collected) { return collected >= minimum; }
}
