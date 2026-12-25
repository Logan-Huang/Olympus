package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import java.util.Map;

/**
 * When a trip is back at the site: as soon as it stands on the ground beside the house and gets to its walls from there. The block
 * where it set out can lie behind the house by then. At the lodge of the 25th somebody walked 473 blocks to and fro for the last
 * nineteen, and the whole crew waited. Pure, unit tested: the ground is only what the crew has seen.
 */
final class SiteBack {
    private SiteBack() {}

    /** A ledge or a hole has no more places than this. */
    static final int LEDGE = 8;

    /**
     * One look over no more than {@link SiteWays#GROUND} places.
     * @param from the lowest corner of the house at the height of its floor, @param to the opposite one
     * @param margin blocks around it that belong to the site
     */
    static boolean there(Ground ground, Cell feet, double standing, Cell from, Cell to, int margin) {
        int away = away(feet, from, to);
        // Up on a wall or on the roof it is still a way down.
        if (away > margin || away == 0 && feet.y() > from.y() + 1) return false;
        var min = from.offset(-margin, -3, -margin);
        var max = to.offset(margin, 1, margin);
        var places = SchematicRoute.reach(ground, Map.of(feet, 0.0), standing, min, max, SiteWays.GROUND, false).keySet();
        return places.size() > LEDGE && places.stream().anyMatch(at -> away(at, from, to) <= 1 && at.y() <= from.y() + 2);
    }

    private static int away(Cell at, Cell from, Cell to) {
        return Math.max(Math.max(0, Math.max(from.x() - at.x(), at.x() - to.x())), Math.max(from.z() - at.z(), at.z() - to.z()));
    }
}
