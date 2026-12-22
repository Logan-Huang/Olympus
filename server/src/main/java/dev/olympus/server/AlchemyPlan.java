package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure brewing arithmetic. Which ingredient goes in at each stand stage, what each stage must turn the
 * bottles into, and what a worker still has to craft or find. The stand's live menu stays the authority.
 */
final class AlchemyPlan {
    private AlchemyPlan() {}

    /** Most bottles a stand holds at once. */
    static final int BOTTLES = 3;
    /** Each crafted batch of three glass makes three bottles. */
    static final int GLASS_PER_CRAFT = 3;
    /** One blaze rod crafts two blaze powder. */
    static final int POWDER_PER_ROD = 2;

    enum Effect {
        FIRE_RESISTANCE("magma_cream"), HEALING("glistering_melon_slice"), STRENGTH("blaze_powder");
        final String ingredient;
        Effect(String ingredient) { this.ingredient = ingredient; }
        String id() { return name().toLowerCase(Locale.ROOT); }
    }

    enum Modifier {
        NONE(""), LONG("redstone"), STRONG("glowstone_dust");
        final String ingredient;
        Modifier(String ingredient) { this.ingredient = ingredient; }
    }

    /** One brewable vanilla potion. Only real vanilla combinations exist. */
    record Brew(Effect effect, Modifier modifier) {
        Brew {
            if (effect == null || modifier == null || effect == Effect.FIRE_RESISTANCE && modifier == Modifier.STRONG
                    || effect == Effect.HEALING && modifier == Modifier.LONG)
                throw new IllegalArgumentException("No such potion");
        }

        /** The vanilla potion id, for example long_fire_resistance. */
        String id() {
            return switch (modifier) {
                case NONE -> effect.id();
                case LONG -> "long_" + effect.id();
                case STRONG -> "strong_" + effect.id();
            };
        }

        /** Words for chat and reports. */
        String title() { return id().replace('_', ' '); }

        /** Ingredient for each stand stage, in order. */
        List<String> ingredients() {
            var stages = new ArrayList<String>(List.of("nether_wart", effect.ingredient));
            if (modifier != Modifier.NONE) stages.add(modifier.ingredient);
            return List.copyOf(stages);
        }

        /** The potion every bottle must hold after each stage. */
        List<String> results() {
            var stages = new ArrayList<String>(List.of("awkward", effect.id()));
            if (modifier != Modifier.NONE) stages.add(id());
            return List.copyOf(stages);
        }

        static Brew named(String id) {
            for (var effect : Effect.values()) for (var modifier : Modifier.values()) {
                try {
                    var brew = new Brew(effect, modifier);
                    if (brew.id().equals(id)) return brew;
                } catch (IllegalArgumentException impossible) {
                    // Not a vanilla potion.
                }
            }
            throw new IllegalArgumentException("Unknown potion");
        }
    }

    /**
     * What one brewing run takes from this stock.
     *
     * @param bottles      potions to brew, 1 to 3
     * @param fill         glass bottles to fill at water
     * @param glassCrafts  glass_bottle crafts (three glass each)
     * @param rods         blaze rods to turn into powder (two each)
     * @param magma        craft one magma cream from a slime ball and powder
     * @param melon        craft one glistering melon slice from a melon slice and eight nuggets
     * @param stand        craft a brewing stand from a blaze rod and three cobblestone
     * @param fuel         powder to put in the fuel slot of a stand this job sets up
     * @param missing      readable shortfalls, empty when the run can start
     */
    record Need(int bottles, int fill, int glassCrafts, int rods, boolean magma, boolean melon, boolean stand,
                int fuel, List<String> missing) {
        boolean ready() { return missing.isEmpty(); }
    }

    /**
     * Plan from plain carried counts by item id. {@code water} counts carried water bottles. A stand that is
     * already in sight is used as it is; its fuel bar is read through its menu later.
     */
    static Need need(Brew brew, Map<String, Integer> stock, int water, boolean standInSight) {
        var missing = new ArrayList<String>();
        int glassBottles = stock.getOrDefault("glass_bottle", 0);
        int glass = stock.getOrDefault("glass", 0);
        int bottles = Math.min(BOTTLES, water + glassBottles + glass / GLASS_PER_CRAFT * GLASS_PER_CRAFT);
        int fill = Math.max(0, bottles - water);
        int crafts = Math.ceilDiv(Math.max(0, fill - glassBottles), GLASS_PER_CRAFT);
        if (bottles == 0) missing.add("a glass bottle or three glass");

        if (stock.getOrDefault("nether_wart", 0) < 1) missing.add("nether wart");

        int powder = 0;
        boolean magma = false;
        boolean melon = false;
        switch (brew.effect()) {
            case FIRE_RESISTANCE -> {
                if (stock.getOrDefault("magma_cream", 0) < 1) {
                    if (stock.getOrDefault("slime_ball", 0) < 1) missing.add("magma cream, or a slime ball and blaze powder");
                    else {
                        magma = true;
                        powder++;
                    }
                }
            }
            case HEALING -> {
                if (stock.getOrDefault("glistering_melon_slice", 0) < 1) {
                    if (stock.getOrDefault("melon_slice", 0) < 1 || stock.getOrDefault("gold_nugget", 0) < 8)
                        missing.add("a glistering melon slice, or a melon slice and eight gold nuggets");
                    else melon = true;
                }
            }
            case STRENGTH -> powder++;
        }
        if (brew.modifier() != Modifier.NONE && stock.getOrDefault(brew.modifier().ingredient, 0) < 1)
            missing.add(brew.modifier() == Modifier.LONG ? "redstone" : "glowstone dust");

        boolean stand = false;
        if (!standInSight && stock.getOrDefault("brewing_stand", 0) < 1) {
            int stone = stock.getOrDefault("cobblestone", 0) + stock.getOrDefault("cobbled_deepslate", 0)
                    + stock.getOrDefault("blackstone", 0);
            if (stock.getOrDefault("blaze_rod", 0) < 1 || stone < 3)
                missing.add("a brewing stand, or a blaze rod and three cobblestone");
            else stand = true;
        }
        // A stand this job sets up starts empty. An existing one shows its fuel bar once opened.
        int fuel = standInSight ? 0 : 1;
        powder += fuel;
        int rodsLeft = stock.getOrDefault("blaze_rod", 0) - (stand ? 1 : 0);
        int shortfall = Math.max(0, powder - stock.getOrDefault("blaze_powder", 0));
        int rods = Math.ceilDiv(shortfall, POWDER_PER_ROD);
        if (rods > rodsLeft) {
            missing.add((shortfall - Math.max(0, rodsLeft) * POWDER_PER_ROD) + " more blaze powder, or a blaze rod for every two");
            rods = Math.max(0, rodsLeft);
        }
        return new Need(bottles, fill, crafts, rods, magma, melon, stand, fuel, List.copyOf(missing));
    }

    /** "need nether wart and redstone to brew long fire resistance". */
    static String reason(Brew brew, List<String> missing) {
        if (missing.isEmpty()) return "";
        return "need " + list(missing) + " to brew " + brew.title();
    }

    /** "a", "a and b", "a, b and c". Items that hold commas themselves are set apart with semicolons. */
    static String list(List<String> items) {
        if (items.size() == 1) return items.getFirst();
        boolean nested = items.stream().anyMatch(item -> item.contains(","));
        return String.join(nested ? "; " : ", ", items.subList(0, items.size() - 1))
                + (nested ? "; and " : " and ") + items.getLast();
    }
}
