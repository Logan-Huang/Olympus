package dev.olympus.server;

/**
 * The order of the late game for one worker, read from its own pack: a portal, blaze rods, pearls, eyes, the
 * stronghold, the End. Pure. Each step is an existing job, so an interrupted run picks up where the pack left off.
 */
final class EndgamePlan {
    /** Every frame may be empty, and an eye shatters on about one throw in five. */
    static final int EYES = 12, SPARE = 2;

    enum Step { PORTAL, RODS, PEARLS, EYES, STRONGHOLD, ENTER }

    private EndgamePlan() {}

    /** @param portal a lit portal is known in the Overworld; @param room the portal room has been seen; @param need frames without an eye, twelve until all are seen */
    record Pack(int eyes, int pearls, int rods, int powder, boolean portal, boolean room, int need) {
        Pack(int eyes, int pearls, int rods, int powder, boolean portal, boolean room) {
            this(eyes, pearls, rods, powder, portal, room, EYES);
        }
        int powders() { return powder + 2 * rods; }
        /** Eyes this pack could hold after grinding rods and using every pearl. */
        int possible() { return eyes + Math.min(pearls, powders()); }
    }

    static Step next(Pack pack) {
        if (pack.eyes() >= pack.need()) return pack.room() ? Step.ENTER : Step.STRONGHOLD;
        if (pack.possible() >= pack.need()) return Step.EYES;
        if (pack.eyes() + pack.powders() < pack.need()) return pack.portal() ? Step.RODS : Step.PORTAL;
        return Step.PEARLS;
    }

    static int rods(Pack pack) {
        return Math.clamp(Math.ceilDiv(pack.need() + SPARE - pack.eyes() - pack.powders(), 2), 1, NetherRules.MAX_RODS);
    }

    static int pearls(Pack pack) { return Math.clamp(pack.need() + SPARE - pack.eyes() - pack.pearls(), 1, 16); }

    static int craft(Pack pack) { return Math.min(16, Math.min(pack.pearls(), pack.powders())); }

    /** How ready a worker is to leave on its own. Orders from a player skip this. */
    record Fitness(float health, int food, int meals, int armor, boolean sword, boolean shield, boolean pick,
                   int free, boolean combat) {}

    /** The reason not to set out unasked, or null. */
    static String hold(Step step, Fitness fit, long clock) {
        if (step == Step.STRONGHOLD || step == Step.ENTER) return "waiting for a player to lead the End trip";
        if (fit.health() < 18 || fit.food() < 14) return "resting first";
        if (step == Step.EYES) return null;
        if (fit.meals() < 4) return "packing food first";
        if (fit.free() < 6) return "emptying the pack first";
        if (fit.armor() < 4) return "making iron armor first";
        if (!fit.sword()) return "making a sword first";
        if (step == Step.PORTAL && !fit.pick()) return "making a diamond pickaxe first";
        if (step != Step.PORTAL && !fit.combat()) return "combat is off";
        if (step == Step.RODS && !fit.shield()) return "making a shield first";
        // Leave in the morning, except to hunt endermen, which need the dark.
        long time = Math.floorMod(clock, 24000L);
        if (step == Step.PEARLS) return time > 10000 && time < 14000 ? null : "waiting for dusk";
        return time < 5000 ? null : "waiting for morning";
    }

    /**
     * Someone asked for this portal with the house, so the worker may still be poorly armored and without a pick.
     * It must be fed, healthy and off in the morning. Lava is usually hundreds of blocks away.
     */
    static String ready(Fitness fit, long clock) {
        if (fit.health() < 16 || fit.food() < 12) return "resting first";
        if (fit.meals() < 2) return "packing food first";
        if (fit.free() < 4) return "emptying the pack first";
        return Math.floorMod(clock, 24000L) < 5000 ? null : "waiting for morning";
    }

    static String title(Step step) {
        return switch (step) {
            case PORTAL -> "Build a Nether portal";
            case RODS -> "Fetch blaze rods from the Nether";
            case PEARLS -> "Hunt endermen for pearls";
            case EYES -> "Craft eyes of ender";
            case STRONGHOLD -> "Find the stronghold";
            case ENTER -> "Go to the End";
        };
    }
}
