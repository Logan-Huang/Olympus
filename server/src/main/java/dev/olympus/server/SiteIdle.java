package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Why builders stand about while the wall still has open cells. The log said "waiting for the next course" for 26,633 ticks
 * of one lodge, and that says nothing about what was in the way. Counters only: nothing here decides anything. Pure.
 */
final class SiteIdle {
    /** What keeps an open cell from being laid now, the nearest to work first. */
    enum Bar {
        /** Nothing does. */ OPEN,
        /** A mate lays it from its place later. */ TAKEN,
        /** A mate is at it. */ BUSY,
        /** It has a temporary block of its own to be laid first. */ PROP,
        /** No neighbour gives a click yet. */ BARE,
        /** It was put off for a while. */ RESTS,
        /** The cell under it is open. */ BELOW,
        /** Nobody has seen it, and ground lies over it. */ UNSEEN,
        /** Something else that has to stand before it is open. */ NEEDS,
        /** Too many courses over the lowest open one. */ HIGH,
        /** A door that waits for the rooms, a way out that it would close, or a hole before it. */ LATER
    }

    /** How far a search for a place to stand came, the furthest last. */
    enum End {
        /** Nothing is open for what is in the pack. */ SHUT,
        /** No place reaches what is open. */ NO_PLACE,
        /** Each place was no good a moment ago, and nothing has changed there. */ POOR,
        /** Nobody gets there, or a mate stands there. */ BARRED,
        /** No click from there. */ NO_CLICK,
        FOUND
    }

    private final int[] cells = new int[Bar.values().length], hands = new int[Bar.values().length], ends = new int[End.values().length];
    private int looks, queued, empty;

    void searched(End end) { ends[end.ordinal()]++; }

    private int spared;

    /** Nothing in the pack goes in anywhere, so there was no search. */
    void spared() { spared++; }

    /** Searches in which the best places were all poor, and those of them that had another one. */
    private int poor, behind;

    void past(boolean another) {
        poor++;
        if (another) behind++;
    }

    /** The kinds of open cells of this look, and what bars them. */
    private final Map<String, EnumSet<Bar>> kinds = new HashMap<>();

    void look() {
        looks++;
        kinds.clear();
    }

    void cell(String item, Bar bar) {
        cells[bar.ordinal()]++;
        kinds.computeIfAbsent(item, key -> EnumSet.noneOf(Bar.class)).add(bar);
    }

    /**
     * One builder without work.
     * @param turn whether it only waits for its turn to look for a place
     * @param lays the kinds of open cells that it has blocks for
     */
    void hand(boolean turn, Collection<String> lays) {
        if (turn) {
            queued++;
            return;
        }
        var best = lays.stream().filter(kinds::containsKey).flatMap(item -> kinds.get(item).stream()).min(Bar::compareTo);
        if (best.isEmpty()) empty++;
        else hands[best.get().ordinal()]++;
    }

    /** For each look on average, and from nothing again. Empty without a look. */
    String line() {
        if (looks == 0) return "";
        var searches = Arrays.stream(End.values()).filter(end -> ends[end.ordinal()] > 0)
                .map(end -> end.name().toLowerCase(Locale.ROOT) + ":" + ends[end.ordinal()]).toList();
        var who = new ArrayList<String>();
        if (queued > 0) who.add("turn:" + share(queued));
        if (empty > 0) who.add("nothing:" + share(empty));
        who.addAll(shares(hands));
        String line = "looks=" + looks + " hands=" + who + " cells=" + shares(cells) + " searches=" + searches + (spared > 0 ? " spared=" + spared : "") + (poor > 0 ? " behind_poor=" + behind + "/" + poor : "");
        looks = queued = empty = poor = behind = spared = 0;
        Arrays.fill(cells, 0);
        Arrays.fill(hands, 0);
        Arrays.fill(ends, 0);
        return line;
    }

    private List<String> shares(int[] counts) {
        return Arrays.stream(Bar.values()).filter(bar -> counts[bar.ordinal()] > 0)
                .map(bar -> bar.name().toLowerCase(Locale.ROOT) + ":" + share(counts[bar.ordinal()])).collect(Collectors.toList());
    }

    private String share(int count) { return String.format(Locale.ROOT, "%.1f", (double) count / looks); }
}
