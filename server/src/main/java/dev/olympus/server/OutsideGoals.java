package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Where somebody goes who is to leave a house. A yard with a bank all round it lies beside the wall like any other, but it is not outside: the crew
 * walked into it through the last gap in the wall and back again, and the pieces for that gap waited for room for ever.
 */
final class OutsideGoals {
    /** Places of each kind that a way is looked for to. */
    static final int ROUTES = 3;

    private OutsideGoals() {}

    /**
     * Open ground first, then a shut yard, since a house on a ledge may have nothing else. Whoever stands in such a yard has no use for another
     * place in it. Asks once for each place, and ends at the third on open ground.
     *
     * @param near  places beside the house, nearest first
     * @param open  whether one can walk on from there with the house finished
     * @param hole  whether there is no way up again
     */
    static List<BlockPos> pick(List<BlockPos> near, Predicate<BlockPos> open, Predicate<BlockPos> hole, boolean inYard) {
        var goals = new ArrayList<BlockPos>();
        var shut = new ArrayList<BlockPos>();
        for (var place : near) {
            boolean free = open.test(place);
            if (!free && (inYard || shut.size() == ROUTES) || hole.test(place)) continue;
            (free ? goals : shut).add(place);
            if (goals.size() == ROUTES) break;
        }
        goals.addAll(shut);
        return goals;
    }
}
