package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** The treads of one climb in their order, each beside the one before, so that whoever comes up under a lake finds the way back to a lower one. Pure, unit tested. */
final class OwnTreads {
    private final List<BlockPos> treads = new ArrayList<>();

    /** The body stands here. Back on an old tread the later ones are forgotten, and so are all of them for whoever has been pushed or has fallen off. */
    void stands(BlockPos here) {
        int before = treads.lastIndexOf(here);
        if (before >= 0) {
            treads.subList(before + 1, treads.size()).clear();
            return;
        }
        if (!treads.isEmpty() && treads.getLast().distManhattan(here) > 2) treads.clear();
        treads.add(here.immutable());
    }

    /** The tread before this one, if one of those before it lies lower than that. Null when there is none, or when the body does not stand on the last one. */
    BlockPos back(BlockPos here, int lower) {
        if (treads.size() < 2 || !treads.getLast().equals(here) || treads.stream().noneMatch(tread -> tread.getY() < lower)) return null;
        return treads.get(treads.size() - 2);
    }
}
