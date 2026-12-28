package dev.olympus.server;

/**
 * Whether somebody goes along the furnaces only to take out what is done, while there is other work. In seven orders of the 26th in a world with ten minutes of life
 * 9,153 builder ticks went by at the furnaces after the last load was in, for 346 stones, and two to six of ten diggers were at the ground meanwhile. The stones
 * burn just as well when nobody stands beside them. Pure, unit tested.
 */
final class FireLeave {
    /** Pieces that are worth a round, and those that make a brick. */
    static final int LOAD = 8, BRICK = 4;
    /** Pieces for each one who is on a round already: a stack. */
    static final int EACH = 64;
    /** Others at the fire with whom nobody goes for a furnace that has to be emptied first. */
    static final int MOST = 2;
    /** Ticks of one round. No furnace makes a second piece in that time. */
    static final int ROUND = SmeltPlan.COOK_TICKS;

    private FireLeave() {}

    /**
     * Whether somebody lays what is in the pack before the next round. While so many furnaces burn, eight more pieces are done every sixty ticks, so there is always a
     * round to go on. At a lodge of the 26th one went on six in a row, for 1,080 ticks. In the end all 76 bricks of the crew were in that pack while 56 cells were free
     * for one, and in 400 ticks the house grew by 69 blocks.
     * @param carried bricks and panes in the pack that have a free cell, @param waited ticks since it stayed for that. Whoever finds no way to one goes after a while
     */
    static boolean lays(int carried, int waited) { return carried >= LOAD && waited <= FirstLoad.LAYS; }

    /**
     * One at a time goes for what is done, and nobody for less than a load of it. At eight houses of the 26th 91 of 144 ways to the furnaces for that ended there with
     * nothing left to take, since somebody else had set out before: at one of them five people within seventy ticks.
     * @param done pieces that lie finished in the furnaces of the site, @param others who take some out at this moment or are on the way there for that
     * @param stands nothing is free but what waits for these pieces. Then a brick is worth it
     * @param burns whether anything still burns. When nothing does, no more will come and the rest is wanted now
     */
    static boolean takes(int done, int others, boolean stands, boolean burns) {
        if (others > 0) return done >= LOAD + EACH * others;
        return !burns || done >= (stands ? BRICK : LOAD);
    }
}
