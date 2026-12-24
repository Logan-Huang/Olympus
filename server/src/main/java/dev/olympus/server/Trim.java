package dev.olympus.server;

import java.util.Map;
import java.util.Set;

/**
 * What dresses a house and holds nothing up: tufts, flowers, leaves, carpets, pots, lamps and beds. A crew brings that last,
 * because nothing else waits for it, and nobody digs for iron only to cut some grass. Pure, unit tested.
 */
final class Trim {
    private Trim() {}

    private static final Set<String> SMALL = Set.of("flower_pot", "decorated_pot", "candle", "painting", "item_frame", "glow_item_frame",
            "lantern", "soul_lantern", "iron_chain", "bell", "lightning_rod", "lily_pad", "sea_pickle", "cactus", "bamboo", "sugar_cane", "snow");

    /** @param item the one that places the block */
    static boolean late(String item) {
        if (SMALL.contains(item) || item.endsWith("_carpet") || item.endsWith("_candle") || item.endsWith("_bed") || item.endsWith("_banner")
                || item.endsWith("_sapling")) return true;
        var wild = WildSource.of(item);
        return wild != null && wild.tool() != WildSource.Tool.SILK && wild.tool() != WildSource.Tool.PICK
                && (wild.shape() == WildSource.Shape.LOW || wild.shape() == WildSource.Shape.CROWN);
    }

    /** Blocks from the site that somebody goes for such things. */
    static final int FAR = 200;

    /** Made of iron itself. For anything else of this kind iron only means shears. */
    static boolean forged(String item) { return item.endsWith("lantern") || item.equals("iron_chain") || item.equals("bell"); }

    /** Whether anything is due that does hold the house up. Earth and turf are dug beside the site and wait for nobody. */
    static boolean structure(Map<String, Integer> due) {
        return due.entrySet().stream().anyMatch(e -> e.getValue() > 0 && !late(e.getKey()) && !e.getKey().equals("dirt") && !e.getKey().equals("grass_block"));
    }
}
