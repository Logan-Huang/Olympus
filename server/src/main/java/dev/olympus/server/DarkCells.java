package dev.olympus.server;

/**
 * Planned cells that nobody has looked into yet. As long as nobody has, a block there counts as missing, although it may stand. Pure.
 */
final class DarkCells {
    private DarkCells() {}

    /**
     * Whether somebody goes to look before anybody makes or fetches more of a material: the packs have enough for every cell that stands
     * open in plain view, and only the dark ones ask for more. In a house that stood already two builders sawed all their logs into
     * boards for a floor they had not seen, and four logs were missing in the end. With an open cell that the packs do not pay for
     * more is due in any case.
     */
    static boolean first(int open, int dark, int held) { return open <= held && dark > held - open; }
}
