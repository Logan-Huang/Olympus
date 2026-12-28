package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;

/**
 * Where one worker has gone to look over the edge of the ground it knows, for the job in hand. An edge that is still one after that has shown nothing, and
 * will not on the next way there. On a steep slope the edge was the upper end of the yard, twenty blocks from the house. Three of eight builders went
 * there and back up to five times for one cell, 200 ticks each time. Pure.
 */
final class EdgeLooks {
    /** How far outside the plan the ground before a door begins. Farther off nobody looks for a way out of the house. */
    private static final int DOORSTEP = 1;
    /** Edges remembered for a job. It is given up long before that. */
    private static final int MOST = 16;

    private final Set<BlockPos> seen = new HashSet<>();
    private Object job;

    static boolean doorstep(int away) { return away <= DOORSTEP; }

    /** This worker sets out for that edge. Without a job there is nothing to remember it for. */
    void toward(Object job, BlockPos edge) {
        if (job != this.job) seen.clear();
        this.job = job;
        if (job != null && seen.size() < MOST) seen.add(edge.immutable());
    }

    /** It has been there for this very job. */
    boolean vain(Object job, BlockPos edge) { return job != null && job == this.job && seen.contains(edge); }
}
