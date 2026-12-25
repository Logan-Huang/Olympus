package dev.olympus.server;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * What became of the clicks of the building crews: how many were looked for, made and paid for, and what stood in the way
 * of the rest. Counters only: nothing here decides anything. Server thread only.
 */
final class ClickStats {
    /** Why no block went in. The later ones came closer to it. */
    enum Miss {
        NONE("no footing"),
        /** Nobody of the crew has looked at the ground or the air a builder would need. */
        UNSEEN("nobody has seen a footing"),
        FAR("out of reach"),
        BARE("nothing beside it to click on"),
        AWAY("the faces point away"),
        COVERED("other blocks hide the faces"),
        STATE("it would turn out another way"),
        EDGE("too close to an edge"),
        RAYS("no rays left"),
        MATE("somebody stands in the way"),
        STALE("the way to it has changed"),
        TAKEN("something else is in the cell"),
        FORBIDDEN("protected"),
        KEPT("the server kept the block");

        final String words;
        Miss(String words) { this.words = words; }
    }

    private final int[] searched = new int[Miss.values().length], clicked = new int[Miss.values().length];
    private int searches, found, rays, clicks, placed;

    /** One search from one footing. */
    void search(Miss miss, int spent) {
        searches++;
        rays += spent;
        if (miss == Miss.NONE) found++;
        else searched[miss.ordinal()]++;
    }

    /** One click with the block in hand. NONE when it stands. */
    void click(Miss miss) {
        clicks++;
        if (miss == Miss.NONE) placed++;
        else clicked[miss.ordinal()]++;
    }

    /** A click planned for another footing that was gone before anybody walked there. */
    void stale() { searched[Miss.STALE.ordinal()]++; }

    int searches() { return searches; }
    int found() { return found; }
    int rays() { return rays; }
    int clicks() { return clicks; }
    int placed() { return placed; }
    int searched(Miss miss) { return searched[miss.ordinal()]; }
    int missed(Miss miss) { return clicked[miss.ordinal()]; }

    /** One line for the log. */
    String line() {
        return "searches=" + searches + " found=" + found + " rays=" + rays + " clicks=" + clicks + " placed=" + placed
                + " unfound=[" + list(searched) + "] missed=[" + list(clicked) + "]";
    }

    private static String list(int[] counts) {
        return Arrays.stream(Miss.values()).filter(m -> counts[m.ordinal()] > 0)
                .map(m -> m.name().toLowerCase(java.util.Locale.ROOT) + ":" + counts[m.ordinal()]).collect(Collectors.joining(","));
    }
}
