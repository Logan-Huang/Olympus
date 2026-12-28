package dev.olympus.server;

/**
 * When a builder without work gets some of what a mate has in the pack. At the end of a lodge a third of all the waiting was a cell that
 * could be laid, somebody without work, and the piece for it with somebody busy: 41 cells were open for boards, and one builder
 * had all eighty of them. Pure.
 */
final class WallShare {
    private WallShare() {}

    /** Cells that one builder lays from one or two places, before it has to move on, in about 200 ticks. */
    static final int EACH = 8;
    /** So near, on one floor, the holder comes those few steps. Whoever is farther off is not asked. */
    static final int NEAR = 8;
    /** Ticks until the next look for a mate with some. */
    static final int AGAIN = 200;

    /** @param open cells of one kind that could be laid now, @param hands builders at the site who have some of it or are about to get some */
    static boolean goes(int open, int hands) { return hands > 0 && open > EACH * hands; }

    /**
     * Whether somebody with this many gives half of them to a mate beside it who has none: more than it lays from one or two places, and a cell for each of
     * those. Seven builders had boards for 28 free cells, and that counted as enough hands: four of them had one to four, and one had 54. Another one had
     * 17 panes for 14 cells, thirty ticks of way for each. With fewer cells than two for each hand one more would only be in the way.
     */
    static boolean halves(int held, int open, int hands) { return held > EACH && open >= EACH && open >= 2 * hands; }

    /**
     * Whether so many pieces are too many for the one who has them, when nobody else has any to speak of. Then the others count on half of them only and
     * ask for the rest at once, however far off they are. At a lodge of the 26th 22 stairs for fourteen free cells lay in one pack that was laying boards.
     * They counted as good as laid, and nobody asked for 480 ticks. At another one it was 21 logs for seven free cells, with five people without work.
     * Among the last blocks it does not take a load: at another lodge the last boards and the last panes lay in one pack, for corners all round the house. Its
     * owner laid them one after the other for 1,250 ticks, and seven who asked got nothing.
     *
     * <p>Small packs beside it change nothing as long as they do not cover the free cells. At a third one 84 of 99 boards lay in one pack with 25 cells free. The next
     * one had twelve, so the house counted as provided for, and nobody asked for a board for 1,100 ticks.
     * @param others the most that anybody else at the site has of it, @param rest what all of them have together
     * @param apart open cells for anything in that pack that its owner cannot reach from where it stands, or 0 with much of the house still to come
     */
    static boolean alone(int held, int others, int rest, int open, int apart) {
        return held > EACH && open >= RowHold.LEAST && (others < RowHold.LEAST || rest < open && held > 2 * others) || others == 0 && held >= 2 && open >= 2 && (apart > RowHold.LEAST || apart > 0 && held > EACH);
    }

    /**
     * What the first one who asks for such a load gets: half of it, however little it needs itself. Then two have some for the others. The only 56 logs of a
     * lodge went out in gifts of 5, 22 and 6, and their owner was on the way with them for 1,300 ticks.
     */
    static int gift(int need, int spare, boolean alone) { return Math.min(64, Math.min(spare, alone ? Math.max(need, spare) : need)); }

    /** What one more builder takes of it. The holder decides how much it can spare. */
    static int part(int open, int hands) { return Math.min(64, Math.ceilDiv(open, hands + 1)); }

    /** @param away blocks on the level, @param up blocks between the two feet */
    static boolean near(double away, int up) { return away <= NEAR && Math.abs(up) <= 1; }

    /**
     * Whether a donor on its way to lay pieces of this kind does that before it brings some. Among the last blocks one piece for its own cell waits for a mate with a
     * whole row. Earlier it goes first only when other cells hang on its own: at r6-n51a one with 56 logs turned round nine blocks before a log under fifteen others,
     * and again eleven blocks before one under ten. These were laid 586 and 748 ticks later.
     * @param own cells for its pieces where it goes, @param few these are the last blocks, @param waits cells that wait for the first of its own
     */
    static boolean first(int own, int asked, boolean few, int waits) { return own > 0 && (waits > 0 || few && (own > 1 || asked < RowHold.LEAST)); }

    /** Steps that lead over the house at the most. The way down into the yard and up again is no shorter. */
    static final int OVER = 40;

    /**
     * Whether a gift goes over the house to somebody who is up there as well. At the end of three lodges of the 26th the donors took 60 to 260 ticks to
     * climb down before they set out, six to thirteen times in each.
     * @param steps of the known way between the two, none where there is none, @param lowest the lowest of them, over the ground floor
     */
    static boolean over(int steps, int lowest) { return steps > 1 && steps <= OVER && lowest > 1; }

    /** Lowest feet over the ground floor that count as up on the house. */
    static final int UP = 4;

    /** Whether two stand up on the house on about the same level. Then the one asks from there, and nobody climbs down for it. */
    static boolean bothUp(int mine, int theirs) { return mine >= UP && theirs >= UP && Math.abs(mine - theirs) <= CrewStock.STEP; }

    /** So much wood, in boards, goes along for tools and a bench. */
    private static final int TOOLS = 12;

    /**
     * Whether pieces of the house in a pack are missed at the site while its owner is away for more. At a lodge of the 26th twelve stairs went along to the
     * trees 160 ticks before their row began. They were away for 3,778 ticks, and ten cells had to wait for them.
     * @param left still to be laid of them, @param others in the other packs at the site, @param worth boards that one of them is
     */
    static boolean along(int mine, int left, int others, int worth) {
        return Math.min(mine - (worth == 0 ? 0 : TOOLS / worth), left - others) > RowHold.LEAST;
    }

    /** Pieces of one pack for which cells are free now, and which the others at the site do not have. */
    static int missed(int mine, int free, int others) { return Math.max(0, Math.min(mine, free - others)); }

    /** Steps between two on the same floor of the house. So far one asks the other before it goes outside to make the piece. */
    static final int BESIDE = 10;

    static boolean beside(int steps) { return steps > 0 && steps <= BESIDE; }
}
