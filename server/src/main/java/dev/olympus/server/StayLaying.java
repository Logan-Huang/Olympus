package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * Whether somebody with blocks for the wall stays there while a mate far off asks for a few pieces. At a lodge the one with 54 boards went 267
 * ticks down for three stones and as long up again, while 28 cells were free for boards, and 40 blocks went in during 400 ticks. In four lodges
 * half of the time that builders spent on bringing pieces was that. Until then the mate asks somebody else, or gets it when the two meet. Pure
 * but for how long this one has refused a kind. Its clock runs whoever asks: six mates asked in turn for the last three panes of a lodge, each of
 * them began anew, and the one who had them stood on the eave for 5,000 ticks and laid none.
 */
final class StayLaying {
    /** Pieces that free cells take: with so many of other kinds nobody leaves the wall. */
    static final int MANY = 12;
    /** So few pieces are not worth a way of more blocks than this to somebody who has anything to lay. */
    static final int LITTLE = 4, WAY = 15;
    /**
     * Ticks without a block laid after which somebody is not laying any more. In eleven lodges of the 26th those who had laid none for up to 600 laid one
     * in the next 200 to 450 ticks more often than not, and those who had laid none for longer one time in five.
     */
    static final int PAUSE = 600;

    /** For each kind since when this one has refused it, and the last time. */
    private final Map<String, int[]> refused = new HashMap<>();

    /**
     * @param others pieces of other kinds in the pack that free cells take, @param same of the kind asked for
     * @param count pieces it would bring, @param way blocks to the one who asks, at least
     * @param laid ticks since it laid any of its blocks, @param waited ticks for which it has refused that kind
     */
    static boolean stays(int others, int same, int count, double way, int laid, int waited) {
        // Whoever does not get on with its own work brings it soon, and nobody waits for good for one who does.
        if (laid > PAUSE || waited > (laid <= CrewStock.HOLD ? CrewStock.SOON : CrewStock.HOLD)) return false;
        return others >= MANY && way > WallShare.NEAR || count <= LITTLE && others + same > 0 && way > WAY;
    }

    /** Ticks for which this one has refused that. When nobody has asked for a while it begins anew. */
    int waited(String item, int now) {
        var since = refused.get(item);
        return since == null || now - since[1] > CrewStock.HOLD ? 0 : now - since[0];
    }

    void refuse(String item, int now) { refused.put(item, new int[]{now - waited(item, now), now}); }

    /** It brings some now. The next one waits again. */
    void gave(String item) { refused.remove(item); }
}
