package dev.olympus.server;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The kinds of block that somebody could lay somewhere now. One builder of a crew looks for a place to stand in a tick, and in full lodges 200 to 280 of 260 to 330 such looks
 * in 400 ticks ended with nothing open for what was in the pack, while those who had a piece waited for their turn. So whoever has none of these kinds does not look. The kinds
 * are looked up once a tick at most, for the whole crew. Pure.
 */
final class OpenKinds {
    private final Set<String> kinds = new HashSet<>();
    private int at = -1;

    /**
     * @param look tells the kinds that are open now
     * @param has whether something in the pack is laid as this kind
     */
    boolean fit(int now, Consumer<Set<String>> look, Predicate<String> has) {
        if (at != now) {
            at = now;
            kinds.clear();
            look.accept(kinds);
        }
        return kinds.stream().anyMatch(has);
    }
}
