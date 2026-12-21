package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Procurement.Want;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What a worker's own pack still lacks for a Nether portal. Pure. The kit is made with ordinary crafting and mining
 * before anyone leaves; the errands need a place in the world, which has to be found by looking.
 */
final class PortalKit {
    /** Two scaffold blocks and two corners, plus the block raised beside the lava and one to lose. */
    static final int FILLER = 6;

    enum Errand { WATER, FLINT, OBSIDIAN }

    private PortalKit() {}

    private static int count(List<Stack> pack, String... ids) {
        int total = 0;
        for (var id : ids) total += Procurement.count(pack, id);
        return total;
    }

    private static boolean stone(List<Stack> pack) { return count(pack, "obsidian") >= PortalFrame.OBSIDIAN; }

    /** @param pick whether a usable diamond or netherite pickaxe is carried */
    static List<Want> missing(List<Stack> pack, boolean pick) {
        var wants = new ArrayList<Want>();
        if (!stone(pack)) {
            if (!pick) wants.add(new Want("diamond_pickaxe", 1));
            if (count(pack, "bucket", "water_bucket") == 0) wants.add(new Want("bucket", 1));
        }
        if (count(pack, "flint_and_steel", "iron_ingot") == 0) wants.add(new Want("iron_ingot", 1));
        if (count(pack, "cobblestone", "cobbled_deepslate", "dirt") < FILLER) wants.add(new Want("cobblestone", 8));
        return List.copyOf(wants);
    }

    static Set<Errand> errands(List<Stack> pack) {
        var left = EnumSet.noneOf(Errand.class);
        if (!stone(pack)) {
            left.add(Errand.OBSIDIAN);
            if (count(pack, "water_bucket") == 0) left.add(Errand.WATER);
        }
        if (count(pack, "flint_and_steel", "flint") == 0) left.add(Errand.FLINT);
        return left;
    }

    static String describe(List<Want> wants) {
        return SupplyKit.join(wants.stream().map(want -> ItemNames.label(want.item(), want.count())).toList());
    }

    static String describe(Set<Errand> left) {
        return SupplyKit.join(left.stream().map(errand -> switch (errand) {
            case WATER -> "water";
            case FLINT -> "gravel for flint";
            case OBSIDIAN -> "a lava pool";
        }).toList());
    }
}
