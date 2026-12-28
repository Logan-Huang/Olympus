package dev.olympus.server;

/**
 * Who goes to the rock of a plot while there is still earth to dig. Everybody took the earth first, because it needs no tool. At a
 * lodge of the 25th not one cell of rock was out by tick 1,600. By 2,000 nothing else was open, 40 cells came out in the next 1,200
 * ticks, and the stone of the plot is the first that the wall could have had. Pure.
 */
final class RockShare {
    private RockShare() {}

    /** Cells of rock from which a pickaxe of one's own is made for them. It takes 15 to 190 ticks, and the hand 60 more for each cell. */
    static final int WORTH = 3;
    /** The first stones out of the plot come before all other ground. They pay for the furnaces and for the first rows of the wall. */
    static final int FIRST = 40;

    /** @param rock open cells of rock, @param stone those that the house wants, @param open all open cells, earth and rock */
    record Ground(int rock, int stone, int open) {}

    /** Others who dig. @param rock at rock, @param earth at earth and without a pickaxe */
    record Diggers(int all, int rock, int earth) {}

    enum Take { STONE, SOIL, ROCK, ANY }

    /**
     * Whoever has a pickaxe takes what the wall needs before anything else, and leaves the earth to those without. The others make
     * themselves one, a few at a time: as many as rock has a share of what is open.
     */
    static Take take(ToolTurn.Has has, Ground ground, Diggers others) {
        if (has == ToolTurn.Has.NOTHING || ground.rock == 0) return Take.ANY;
        if (has == ToolTurn.Has.TOOL) return ground.stone > 0 ? Take.STONE : others.earth > 0 ? Take.ROCK : Take.ANY;
        return ground.rock >= WORTH && (long) others.rock * ground.open < (long) ground.rock * (others.all + 1) ? Take.ROCK : Take.ANY;
    }

    /** Whoever has a pickaxe and finds no open stone uncovers the next. @param more whether stones lie under a little soil, seen or not */
    static Take take(ToolTurn.Has has, Ground ground, Diggers others, boolean more) {
        var take = take(has, ground, others);
        return has == ToolTurn.Has.TOOL && take != Take.STONE && more ? Take.SOIL : take;
    }

    /**
     * Nothing of its kind is left in reach of somebody who has just dug here. Then the other ground in reach goes as well, before the next walk. In
     * the scene of the bank two thirds of all who left their place walked past ground like that, and 27 to 34 of 100 ticks there were walks.
     * @param stood has just dug a cell from this very place. A new one begins with the kind that somebody has come for.
     * @param stones that the plot has given so far. {@link Take#ROCK} is asked for when it has none, and waits for no number.
     */
    static boolean clearsHere(boolean stood, Take take, int stones) { return stood && (take == Take.ROCK || take != Take.ANY && stones >= FIRST); }

    /**
     * Whoever has a pickaxe and is not due at a pit stays while there is stone on the plot for them now. The floor waits for the cell as well. What
     * still lies under earth keeps nobody. At a lodge of the 25th everybody after the second one stayed, for 1,500 ticks. They got 67 blocks of rock
     * out of the plot, two thirds of them sandstone, and set out for the pits after that.
     * @param due whether a pit should get one more
     */
    static boolean stays(ToolTurn.Has has, boolean stone, boolean due) { return has == ToolTurn.Has.TOOL && stone && !due; }

    /** Whether there is anything on the plot for this one. Bare hands do for earth, and for rock that the house does not take. */
    static boolean finds(ToolTurn.Has has, Ground ground) { return has != ToolTurn.Has.NOTHING || ground.stone < ground.open || ground.open == 0; }

    /** Nobody sets out for the wood of a pickaxe while somebody digs here who has one. */
    static boolean leaves(ToolTurn.Has has, boolean pickaxe) { return has == ToolTurn.Has.NOTHING && pickaxe; }
}
