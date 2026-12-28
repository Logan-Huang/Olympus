package dev.olympus.server;

import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Whom a house that a player waits for calls up from the mines. After ten minutes of life seventeen of twenty-five residents were down for diamonds, and none
 * of them came: six built, and 4,000 ticks after the order 86 of 1,240 blocks stood. They also had most of the cobblestone in their packs.
 * Pure, unit tested.
 */
final class MinerCall {
    /** Ticks between two calls. */
    static final int EVERY = 20;
    /** So many are called in one tick, and the next ones in the tick after it. For each of them the ways of the crew are searched, at up to 8,192 places. */
    static final int AT_ONCE = 2;
    /** Blocks on the map from the site to where the way up ends. The same as for everybody up there. */
    static final int NEAR = 96;
    /** Ticks for one step of the way up, a stair as well as a tunnel, and working time for one block: 1,240 blocks took twenty-five people 8,100 ticks. */
    private static final int STEP = 5, BLOCK = 160;

    /** The same for somebody who was called before and has lost the way. Two went on digging for 9,800 ticks, 130 blocks off, as no call reached that far. */
    static final int FAR = 2 * NEAR;

    /** A way that ends so many blocks below the site ends in a cave. */
    static final int DEEP = 16;
    /** A cellar goes down so far, and whoever stands in one is at the house. */
    static final int CELLAR = 5;
    /** A step of a stair that somebody has to cut takes as long as so many on one that stands. */
    private static final int CUT = 5;
    /** Whoever has come up so many blocks since the last call makes headway. Ticks to the next call for everybody else, longer each time. */
    private static final int RISE = 8, PAUSE = 100, MOST = 1_600;
    /** Somebody goes to a place in the caves that is so much higher, and looks for the way out again from there. */
    static final int HIGHER = 8;

    /** Daylight from which somebody stands in the open: under the trees of a valley there is more, and ten blocks into a mine there is less. */
    private static final int DAY = 8;

    /**
     * Down a mine and not only in a valley. This one comes up by the way of the mine first and joins the crew up here, also when the last work down there has
     * just ended. At a house of the 26th somebody joined at Y -23 between two digs, and walked towards the site under the ground for 1,430 ticks.
     * <p>A way that ends in a high cave does not end in the open either. In each new house about one of them came up to a place 7 to 15 blocks below the grass,
     * counted as out, and looked for the rest of the way alone for 560 to 1,000 ticks.
     * @param y of the body, @param site level of the house, @param daylight that falls on the body, 0 to 15, @param rock whether the roof over it is rock or earth,
     *             asked only between a cellar and a mine
     */
    static boolean below(int y, int site, int daylight, BooleanSupplier rock) {
        return daylight < DAY && (y < site - DEEP || y < site - CELLAR && rock.getAsBoolean());
    }

    /** Whether a way that ends here leads out. @param roofed one of the crew has stood there under a roof */
    static boolean out(int y, int site, boolean roofed) { return y >= site - (roofed ? CELLAR : DEEP); }

    /** @param way steps up to the entrance and from there to the site */
    record Miner<T>(T who, int way) {}

    private MinerCall() {}

    /**
     * The nearest first, and only as many as the house has work for.
     * @param room more hands that the site can use now, @param coming those who are on their way up already, @param open blocks that are not laid yet
     */
    static <T> List<T> whom(int room, int coming, int hands, int open, List<Miner<T>> down) {
        return down.stream().filter(miner -> worth(miner.way(), hands + coming, open)).sorted(Comparator.comparingInt(Miner::way))
                .limit(Math.max(0, room - coming)).map(Miner::who).toList();
    }

    /** For whoever has ordered the house. The rest of the crew stands around it at that moment. */
    static String news(int miners) { return (miners == 1 ? "One more is" : miners + " more are") + " coming up from the mines to help."; }

    /** @param up steps up to the open, @param far blocks from there to the site, or -1 when that is farther than {@code reach} */
    static int way(int up, int far, int reach) { return far > reach ? -1 : up + far; }

    /** The same when the way ends in a cave right below the grass. The rest is a stair of their own. */
    static int cave(int up, int rise, int far, int reach) { return way(up + CUT * Math.max(0, rise), far, reach); }

    /** The same for somebody of whom no way out is known: up a stair of their own. */
    static int lost(int rise, int far, int reach) { return way(CUT * Math.max(0, rise), far, reach); }

    /** What somebody on the way up does before any plan of their own while a house waits. */
    enum First { CLIMB, JOIN, OWN }

    /** Two at the own stair and one beside it. */
    private static final int TRIES = 3;

    /**
     * The way up goes before every chore. In four houses of four somebody whose last tread was shut fetched four to seven old furnaces first, for 570 to 1,400 ticks,
     * and no house takes anybody whose trail is still open: that trail is the way out of a mine. Up at the house nobody needs it any more.
     * Down there three vain tries hand over to the searches for another way that everybody has.
     * @param climbing a way home still lies before them, @param fit fed and with a pickaxe, for both come first, @param down see {@link #below},
     *                 @param vain tries in a row that came to nothing
     */
    static First first(boolean climbing, boolean fit, boolean down, int vain) {
        if (!climbing) return First.OWN;
        if (vain >= TRIES) return down ? First.OWN : First.JOIN;
        return fit ? First.CLIMB : First.OWN;
    }

    /**
     * The calls of one miner. In two runs of the 26th December one was called 102 times and one 38 times from the same cave: the way home ended there after two
     * steps, and they went on digging. The second call comes at once, since it takes another way, see {@link Initiative#comeUp}.
     */
    static final class Calls {
        private int count, y, since = -1;
        private boolean ever;

        /** This one has been called for the house, and not only asked about. */
        boolean came() { return ever; }

        /** Blocks from the site within which this one is asked. */
        int reach() { return ever ? FAR : NEAR; }

        /** Asked while this one is not on the way up. */
        boolean ready(int y, int tick) {
            if (since < 0) since = tick;
            if (y >= this.y + RISE) count = 0;
            return tick - since >= pause(count);
        }
        /** @return how many calls without headway came before this one */
        int called(int y) {
            this.y = y;
            since = -1;
            ever = true;
            return count++;
        }
        static int pause(int count) { return count < 2 ? 0 : Math.min(MOST, PAUSE << Math.min(8, count - 2)); }
    }

    /** Whoever comes gets there before the house is half done. */
    static boolean worth(int way, int hands, int open) { return 2L * STEP * way * Math.max(1, hands) <= (long) BLOCK * open; }
}
