package dev.olympus.server;

import java.util.LinkedHashMap;
import java.util.Set;

/**
 * What the ground is like far around, by what the crew sees from where it stands: soil, sand or water, and how high. One entry for every four
 * by four columns, because from afar nobody sees each of them. The map of single columns has a few near ones for each worker, and at nine
 * lodges in a row nobody found a place for a stone pit on it. Pure, unit tested.
 */
final class LandMap {
    /** Columns to a side of a patch, and how many patches are kept. That many are a square of 256 blocks. */
    static final int SIZE = 4, MOST = 4_096;
    /** From the top of a crown to the ground: a tall birch or oak on a slope. */
    static final int TALL = 20;
    /** The height of a patch where nobody has seen soil or rock. */
    static final int NONE = Integer.MIN_VALUE;
    private static final Set<String> FIRM = Set.of("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "moss_block",
            "stone", "andesite", "diorite", "granite", "tuff");
    private static final Set<String> SAND = Set.of("sand", "red_sand", "gravel");
    private static final Set<String> WET = Set.of("water", "lava", "ice", "packed_ice", "blue_ice", "frosted_ice");

    /** Whether somebody has seen soil or rock, sand, and water here, and the highest soil or rock. */
    static final class Patch {
        private boolean firm, sand;
        /** One bit for each column with water. */
        private int wet;
        private int y = NONE;
        boolean firm() { return firm; }
        boolean sand() { return sand; }
        boolean wet() { return wet != 0; }
        int y() { return y; }
    }

    /** Numbers in a saved patch: where it is, whether there is sand, which columns have water, and how high the ground is. */
    static final int SAVED = 5;

    private final LinkedHashMap<Long, Patch> patches = new LinkedHashMap<>();
    /** Goes up with everything that somebody sees for the first time. */
    private long news;

    /** The upper face of this block shows. Leaves, plants and what somebody has built say nothing about the ground. */
    void seen(int x, int y, int z, String block) {
        boolean firm = FIRM.contains(block), sand = SAND.contains(block), wet = WET.contains(block);
        if (!firm && !sand && !wet) return;
        var patch = patches.computeIfAbsent(key(x, z), ignored -> new Patch());
        if (firm && patch.y < y || sand && !patch.sand || wet && (patch.wet & bit(x, z)) == 0) news++;
        patch.firm |= firm;
        patch.sand |= sand;
        if (wet) patch.wet |= bit(x, z);
        // Whoever stands in a hole sees its floor. The ground is what is highest.
        if (firm) patch.y = Math.max(patch.y, y);
        patches.putLast(key(x, z), patch);
        if (patches.size() > MOST) patches.pollFirstEntry();
    }

    /** What is known of the ground round this column, or null when nobody has seen any of it. The patches that nobody has looked at for longest go first. */
    Patch at(int x, int z) { return patches.get(key(x, z)); }

    /** Whether somebody has seen water in this very column. */
    boolean wet(int x, int z) {
        var patch = at(x, z);
        return patch != null && (patch.wet & bit(x, z)) != 0;
    }

    /**
     * Whether this lies more than two blocks under the ground around it, in the bank of a pond or down in a hole. Somebody has seen it from the far
     * side, and from the grass above nobody gets at it: at 26 lodges all 51 walks to such rock were in vain, for some 270 ticks each.
     * The face of a cliff is open to whoever stands no higher than its foot.
     * @param feet how high the one stands who would go there
     */
    boolean sunken(int x, int y, int z, int feet) {
        var patch = at(x, z);
        return y < feet - 1 && patch != null && patch.firm() && patch.y() - y > 2;
    }

    /**
     * Where feet stand on the ground under a crown whose top block lies at this height, or {@link DistrictLayout#UNKNOWN}. All columns of a patch count
     * as high as its highest: in a wood on hills six in seven were no more than a block off, and the height of each single column found no better
     * plots. What lies more than {@link #TALL} blocks under the leaves is no ground but a cave.
     */
    int under(int x, int z, int crown) {
        var patch = at(x, z);
        return patch == null || !patch.firm() || patch.y() >= crown || patch.y() < crown - TALL ? DistrictLayout.UNKNOWN : patch.y() + 1;
    }

    int size() { return patches.size(); }

    long news() { return news; }

    /** Everything in one row of numbers, the patch that nobody has looked at for longest first. */
    int[] save() {
        var all = new int[patches.size() * SAVED];
        int at = 0;
        for (var e : patches.entrySet()) {
            var patch = e.getValue();
            all[at++] = (int) (e.getKey() >> 32);
            all[at++] = (int) (long) e.getKey();
            all[at++] = patch.sand ? 1 : 0;
            all[at++] = patch.wet;
            all[at++] = patch.y;
        }
        return all;
    }

    /** What {@link #save} gave. */
    void restore(int[] all) {
        for (int at = 0; at < all.length; at += SAVED) {
            var patch = new Patch();
            patch.sand = all[at + 2] != 0;
            patch.wet = all[at + 3];
            patch.y = all[at + 4];
            patch.firm = patch.y != NONE;
            patches.put((long) all[at] << 32 | all[at + 1] & 0xffffffffL, patch);
        }
    }

    private static int bit(int x, int z) { return 1 << Math.floorMod(x, SIZE) * SIZE + Math.floorMod(z, SIZE); }

    private static long key(int x, int z) { return (long) Math.floorDiv(x, SIZE) << 32 | Math.floorDiv(z, SIZE) & 0xffffffffL; }
}
