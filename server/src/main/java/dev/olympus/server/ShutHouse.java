package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.function.Predicate;

/**
 * Where a crew gets out of a house that no known way leads out of, because of a bank, snow or earth before every opening. A
 * person goes to the opening with the least before it and digs that away. Goes once over the places of the house, at most
 * six hundred. Pure: the house is read through {@link Ground}.
 */
final class ShutHouse {
    /** @param at where to stand and dig  @param digs blocks in the way  @param wall one of them is laid and goes back in later */
    record Mouth(Cell at, int digs, boolean wall) {}

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int NEVER = 100;

    private ShutHouse() {}

    /**
     * @param earth blocks that anybody may dig away
     * @param laid blocks of the crew's own wall that may be taken out for a moment. Only asked where no earth will do, and only
     * with footing in view behind the wall
     * @return the place with the least to dig, the nearest of several, or null
     */
    static Mouth mouth(Ground ground, SitePocket.Room house, Predicate<Cell> earth, Predicate<Cell> laid) {
        Mouth best = null;
        for (boolean wall : new boolean[]{false, true}) {
            for (var at : house.cells()) for (var side : SIDES) {
                var next = at.offset(side[0], 0, side[1]);
                if (house.cells().contains(next) || house.cells().contains(next.offset(0, 1, 0))) continue;
                if (wall && !footing(ground, next.offset(side[0], 0, side[1]))) continue;
                Predicate<Cell> may = wall ? c -> earth.test(c) || laid.test(c) : earth;
                int digs = count(ground, may, next, next.offset(0, 1, 0));
                // Up onto it, where there is headroom on both sides. In a doorway the lintel keeps that shut.
                if (!wall && !ground.clear(next)) digs = Math.min(digs, count(ground, may, next.offset(0, 1, 0), next.offset(0, 2, 0), at.offset(0, 2, 0)));
                if (digs > 0 && digs < (best == null ? NEVER : best.digs())) best = new Mouth(at, digs, wall);
            }
            if (best != null) return best;
        }
        return null;
    }

    /** Blocks to take out of these cells, or {@link #NEVER} if one of them has to stay or nobody has seen it. */
    private static int count(Ground ground, Predicate<Cell> may, Cell... cells) {
        int count = 0;
        for (var cell : cells) {
            if (!ground.known(cell)) return NEVER;
            if (ground.clear(cell)) continue;
            if (!may.test(cell)) return NEVER;
            count++;
        }
        return count;
    }

    /** Somebody who steps out there stands on something, a step up or a harmless fall included. */
    private static boolean footing(Ground ground, Cell column) {
        for (int dy = 1; dy >= -3; dy--) if (!Double.isNaN(ground.stand(column.offset(0, dy, 0)))) return true;
        return false;
    }
}
