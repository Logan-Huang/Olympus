package dev.olympus.server;

import java.util.HashMap;
import java.util.Map;

/**
 * For how long the crew leaves a piece at home that a cell waits for, because no visit is due: the packs seem to have enough, or it is only a handful. The one
 * who has the pieces may never come. So one of the crew goes for it all the same after {@link #LONG} ticks in which nobody has laid one, and then the time begins
 * anew. At the lodge r3-n102-full one went home for eight panes while eleven at the site were on their way into the last five cells. Pure, one entry for a kind.
 */
final class HomeWait {
    /** Ticks until one goes, and after so many without anybody who asked it is another wait. */
    static final int LONG = 600, GAP = 300;

    private record Wait(int since, int last, int left) {}

    private final Map<String, Wait> waits = new HashMap<>();

    /**
     * Somebody has a cell for this kind and nobody has to go for it. Whether this one goes.
     * @param left pieces of the kind that the house still takes. With fewer than before the packs at the site are good for it, and it is another wait
     * @param began since when the crew waits for a mate with the boards for it, or now. That comes first and is part of the same time
     */
    boolean goes(String item, int left, int began, int now) {
        var old = waits.get(item);
        int since = old == null || now - old.last() > GAP ? Math.min(began, now) : left < old.left() ? now : old.since();
        boolean goes = now - since >= LONG;
        waits.put(item, new Wait(goes ? now : since, now, left));
        return goes;
    }

    /** Somebody is on the way for it. */
    void over(String item) { waits.remove(item); }
}
