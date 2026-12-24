package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** Walk there and look at the dark columns, two of them a tick with seven rays each. Ends early with nothing dark left. */
final class ClickLook implements Skill {
    private static final int COLUMNS = 2, LIMIT = 400;
    private final Skill walk;
    private final SchematicSight sight;
    private final List<BlockPos> dark;
    private final String detail;
    private int next, ticks;
    private boolean there;

    ClickLook(Skill walk, BlockPos cell, SchematicSight sight, List<BlockPos> dark) {
        this.walk = walk;
        this.sight = sight;
        this.dark = new ArrayList<>(dark);
        detail = "going round to look at " + cell.toShortString();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT) return Outcome.SUCCESS;
        for (int k = 0; k < COLUMNS && !dark.isEmpty(); k++) {
            if (next >= dark.size()) {
                // From the place itself one full turn has to do. What is dark after that lies behind something.
                if (there) return Outcome.SUCCESS;
                next = 0;
            }
            var at = dark.get(next);
            if (sight.known(at) && sight.known(at.below(2))) dark.remove(next);
            else {
                sight.glance(p, at.below());
                next++;
            }
        }
        if (dark.isEmpty()) return Outcome.SUCCESS;
        if (!there && walk.tick(p) != Outcome.RUNNING) {
            walk.stop(p);
            there = true;
            next = 0;
        }
        return Outcome.RUNNING;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return walk.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { walk.stop(p); }
}
