package dev.olympus.server;

import java.util.List;

/**
 * Places along the row of furnaces that the arm gets to from one spot in front of it, three columns to each side and two high. One in front of the
 * worker and those on both corners were all that anybody asked for. In a world with ten minutes of life somebody came home with 175 stones, set three
 * furnaces, walked 12 blocks down the slope with the fourth and brought it back, and 12 of 32 stood 600 ticks later. Pure, unit tested.
 */
final class RowReach {
    /** Columns to each side. */
    static final int SIDE = 3;

    /** @param along columns to the side, @param up blocks above the ground in front of that column */
    record Spot(int along, int up) {}

    /** On the ground the nearest first. On top of those the farthest first, since a near one hides what lies behind it. */
    static final List<Spot> SPOTS = List.of(new Spot(0, 0), new Spot(1, 0), new Spot(-1, 0), new Spot(2, 0), new Spot(-2, 0), new Spot(3, 0), new Spot(-3, 0),
            new Spot(3, 1), new Spot(-3, 1), new Spot(2, 1), new Spot(-2, 1), new Spot(1, 1), new Spot(-1, 1), new Spot(0, 1));

    private RowReach() {}

    /**
     * How far the ground in front goes on without a gap or a step of more than one block. Behind an arm of the water the arm gets to a place as well, and nobody
     * gets to that furnace afterwards.
     * @param floors the height of the ground 1, 2 and 3 columns on, or null where nobody can stand
     */
    static int open(int here, Integer[] floors) {
        int open = 0, last = here;
        while (open < floors.length && floors[open] != null && Math.abs(floors[open] - last) <= 1) last = floors[open++];
        return open;
    }
}
