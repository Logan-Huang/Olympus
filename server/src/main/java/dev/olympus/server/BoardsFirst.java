package dev.olympus.server;

/**
 * What the wood at the site is for while the floor is open. At a lodge of the 25th 130 places for boards were free from 1,200 to 3,400 ticks after the
 * order. In the middle of that time 55 logs lay in the packs of those who were back: wood for 187 boards was kept for the fire, with two furnaces standing,
 * and whoever had logs laid them in the few places for logs or walked to a dark furnace. One of them sawed 64 boards at last, and 52 lay 200 ticks later.
 * Pure, unit tested.
 */
final class BoardsFirst {
    /** With more free places for boards than this the wood goes there first. */
    static final int FREE = 10;
    /** Boards that somebody saws at once, and those in a pack that are worth laying before anything else is done with them. */
    static final int LEAST = 16, MOST = 32, PACK = 12;
    /** Boards that somebody saws at once out of logs that no post takes. Then the others can ask for a part of them. */
    static final int STACK = 64;

    private BoardsFirst() {}

    /**
     * How many boards somebody saws who has logs. The rest stays whole for the posts and for the next one who looks.
     * @param free places for them, @param boards that are in the packs at the site, @param own those of them in this pack, which are laid first
     * @param logs in this pack that nothing else waits for, @param spare logs at the site beyond those that the wall still takes whole
     */
    static int saws(int free, int boards, int own, int logs, int spare) {
        int lack = free - boards;
        return lack <= FREE || own >= PACK ? 0 : Math.min(4 * logs, Math.clamp(lack, LEAST, 4 * spare >= lack ? STACK : MOST));
    }

    /**
     * The same for the last places of a house. As long as there are many each builder saws what it lays. But at a lodge of the 26th nine were free for 500 ticks
     * without one board at the site, while ten logs lay in one pack: those stayed for the posts, and the posts took seven. The number of places does not matter, only
     * how many boards are missing: at another lodge 16 to 19 were free for 500 ticks with seven boards and 57 logs in the packs, and three posts were left.
     * @param own boards in this pack, which are laid first, @param spare logs at the site beyond those that the wall still takes whole, @param due boards that the house still takes
     */
    static int last(int free, int boards, int own, int logs, int spare, int due) {
        int few = Math.min(free, due) - boards;
        return few > FREE || few <= 0 || own >= PACK ? 0 : 4 * Math.max(0, Math.min(Math.min(logs, spare), Math.ceilDiv(few, 4)));
    }

    /**
     * The same for somebody with logs and no board while others have boards, but fewer of them than places are free. At a lodge of the 26th the 28 boards for the
     * last fourteen places lay in one pack. They counted as laid, so two with logs stood without work, and a third one waited 300 ticks for the owner in vain.
     * No more than a fair share, because the next one saws as well.
     * @param free places that nobody is at, @param hands packs at the site with such boards, @param logs in this pack that nothing else waits for
     * @param spare logs at the site beyond those that the wall still takes whole
     */
    static int joins(int free, int hands, int logs, int spare) {
        return free <= hands ? 0 : 4 * Math.max(0, Math.min(Math.min(logs, spare), Math.ceilDiv(Math.min(MOST, WallShare.part(free, hands)), 4)));
    }

    /** Whether a dark furnace waits until the boards of this pack lie. Whoever has none left, or comes next, lights it. */
    static boolean lays(int free, int held) { return free > FREE && held >= PACK; }

    /**
     * Pieces that keep their wood while so many places are free: one small filling for each furnace, which burns for 1,600 ticks.
     * @param kilns that stand, with those that the stones at the site still make
     */
    static int fires(int free, int pieces, int kilns) { return free <= FREE ? pieces : Math.min(pieces, kilns * SmeltPlan.LEAST); }
}
