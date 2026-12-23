package dev.olympus.server;

import dev.olympus.server.ArmorPlan.Order;
import dev.olympus.server.ArmorPlan.Part;

import java.util.Set;

/**
 * What the next diamonds become. Tools first: a pickaxe, a sword and an axe cost eight together, as much as one
 * chestplate, and every one of them speeds up or saves the next trip. Pure arithmetic, unit tested.
 */
final class GemPlan {
    private GemPlan() {}

    static final int PICK = 3, SWORD = 2, AXE = 3, SHOVEL = 1;

    /** What somebody already has in diamond or better, and the armor slots still without it. */
    record Kit(boolean pick, boolean sword, boolean axe, boolean shovel, Set<Part> open) {}

    /**
     * The piece these gems pay for now, or null to go on saving. Nothing cheaper is made while the next tool is still
     * short of a gem.
     *
     * @param handles whether there is wood for a handle. Without any, armor goes ahead of all but the pickaxe.
     */
    static Order next(Kit kit, boolean combat, boolean handles, int gems) { return next(kit, combat, handles, gems, 0); }

    /** @param owed gems others still need for a first pickaxe. Until they have them there is no armor for anybody. */
    static Order next(Kit kit, boolean combat, boolean handles, int gems, int owed) {
        if (!kit.pick()) return gems >= PICK ? new Order("diamond_pickaxe", "", 0, 2) : null;
        if (handles && combat && !kit.sword()) return gems >= SWORD ? new Order("diamond_sword", "", 0, 1) : null;
        if (handles && !kit.axe()) return gems >= AXE ? new Order("diamond_axe", "", 0, 2) : null;
        if (owed > 0) return null;
        var armor = ArmorPlan.armor(kit.open(), "diamond", gems, 0, 0);
        if (armor != null || !kit.open().isEmpty()) return armor;
        return handles && !kit.shovel() && gems >= SHOVEL ? new Order("diamond_shovel", "", 0, 2) : null;
    }

    static int price(Order order) {
        return switch (order.recipe()) {
            case "diamond_pickaxe" -> PICK;
            case "diamond_sword" -> SWORD;
            case "diamond_axe" -> AXE;
            case "diamond_shovel" -> SHOVEL;
            default -> {
                for (var part : Part.values()) if (order.recipe().equals("diamond_" + part.suffix)) yield part.cost;
                throw new IllegalArgumentException("Not a diamond piece: " + order.recipe());
            }
        };
    }

    /** Gems to take from {@code spare} so that one whole piece can be made, or none at all. */
    static int topUp(Kit kit, boolean combat, int held, int spare) {
        if (spare <= 0 || next(kit, combat, true, held) != null) return 0;
        var piece = next(kit, combat, true, held + spare);
        return piece == null ? 0 : price(piece) - held;
    }

    /** Gems somebody keeps for the tools it has not got yet, on top of the pickaxe. */
    static int toolFund(Kit kit) { return (kit.sword() ? 0 : SWORD) + (kit.axe() ? 0 : AXE); }
}
