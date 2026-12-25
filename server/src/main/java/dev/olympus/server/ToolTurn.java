package dev.olympus.server;

import java.util.Collection;

/**
 * Who of a crew takes down a block that only gives way to a tool. It used to be whoever asked first. Two blocks before the
 * end of a cottage a builder without a pickaxe took on a stone face, then another one did, and both went to fell a tree for
 * the wood of one. That took 3,100 ticks, with two pickaxes and twenty logs beside the wall. Pure.
 */
final class ToolTurn {
    private ToolTurn() {}

    /** What somebody has for the block, the worst first. */
    enum Has { NOTHING, WOOD, TOOL }

    /** Ticks that a block is left to somebody better equipped, who may be busy or see no way to it. */
    static final int PATIENCE = 200;

    static Has has(boolean tool, boolean wood) { return tool ? Has.TOOL : wood ? Has.WOOD : Has.NOTHING; }

    /**
     * Whether this builder takes the block.
     * @param mates  what the others at the site have who could do it
     * @param trip   somebody is on the way for a tool for this very block. Nobody else sets out for that as well
     * @param waited ticks since it was first left to somebody else
     */
    static boolean mine(Has own, Collection<Has> mates, boolean trip, int waited) {
        if (own == Has.TOOL) return true;
        if (own == Has.NOTHING && trip) return false;
        return waited >= PATIENCE || mates.stream().noneMatch(mate -> mate.compareTo(own) > 0);
    }
}
