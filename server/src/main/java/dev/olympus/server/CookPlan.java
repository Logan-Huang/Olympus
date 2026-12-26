package dev.olympus.server;

/**
 * Where a hunter cooks, and what it must craft first. Pure arithmetic over the pack and the
 * stations it already knows about. The menus and the campfire still confirm every step.
 *
 * <p>A campfire needs three sticks, one coal or charcoal and three logs at a crafting table, and
 * burns without fuel. A furnace needs eight cobblestone and fuel; the ordinary furnace menu
 * accepts coal, charcoal or planks. A field furnace is used only with a pickaxe, so it can be
 * packed again. Keep the furnace menu's preference for spare coal when timber is scarce.
 * A campfire breaks into charcoal, so nothing is left behind.
 */
final class CookPlan {
    private CookPlan() {}

    enum Station { KNOWN, FIELD_FURNACE, FIELD_CAMPFIRE, HOME, CARRY }

    /** Loose, unmodified stock in the pack. {@code coal} counts coal and charcoal together. */
    record Pack(int raw, int logs, int planks, int sticks, int coal, int cobble,
                boolean table, boolean furnace, boolean campfire, boolean pickaxe) {}

    /** {@code planks} and {@code sticks} are crafting batches; {@code craft} means making the station itself. */
    record Choice(Station station, int planks, int sticks, boolean craft) {
        static final Choice CARRY = new Choice(Station.CARRY, 0, 0, false);
    }

    static final int COOK_TICKS = SmeltPlan.COOK_TICKS;
    static final int COAL_TICKS = 1600;
    static final int PLANK_TICKS = 300;
    static final int CAMPFIRE_SLOTS = 4;
    static final int CAMPFIRE_TICKS = 600;
    /** A known furnace must save at least this much walking compared with going home. */
    static final int DETOUR = 8;
    static final int KNOWN_RANGE = 64;
    static final int NEAR_HOME = 32;

    /** Plank batches (one log each) so the furnace can cook every raw item, plus {@code reserved}
     * planks for something else such as a table. −1 when neither wood nor coal suffices. */
    static int fuel(Pack pack, int reserved) {
        int boards = Math.ceilDiv(pack.raw() * COOK_TICKS, PLANK_TICKS) + reserved;
        // SmeltPlan would use one spare coal for a short batch instead of the newly milled boards.
        if (pack.coal() >= SmeltPlan.SPARE_COAL && pack.raw() * COOK_TICKS <= COAL_TICKS)
            boards = reserved;
        int batches = Math.max(0, Math.ceilDiv(boards - pack.planks(), 4));
        if (batches <= pack.logs()) return batches;
        if (pack.coal() * COAL_TICKS < pack.raw() * COOK_TICKS) return -1;
        batches = Math.max(0, Math.ceilDiv(reserved - pack.planks(), 4));
        return batches <= pack.logs() ? batches : -1;
    }

    /** Batches for a campfire made at a table, or null when the pack can't make one. */
    static Choice campfire(Pack pack) {
        if (pack.campfire()) return new Choice(Station.FIELD_CAMPFIRE, 0, 0, false);
        if (pack.coal() < 1) return null;
        int sticks = pack.sticks() >= 3 ? 0 : 1;
        int boards = sticks * 2 + (pack.table() ? 0 : 4);
        int batches = Math.max(0, Math.ceilDiv(boards - pack.planks(), 4));
        if (pack.logs() < 3 + batches) return null;
        return new Choice(Station.FIELD_CAMPFIRE, batches, sticks, true);
    }

    /** Batches for a field furnace, or null. Without a pickaxe the furnace would be left behind. */
    static Choice furnace(Pack pack) {
        if (!pack.pickaxe()) return null;
        boolean craft = !pack.furnace();
        if (craft && pack.cobble() < 8) return null;
        int batches = fuel(pack, craft && !pack.table() ? 4 : 0);
        return batches < 0 ? null : new Choice(Station.FIELD_FURNACE, batches, 0, craft);
    }

    /**
     * {@code known} is the distance to the nearest furnace seen on the trip or by the crew, or a
     * negative number; {@code home} is the walk home; {@code homeFurnace} whether one is known there.
     */
    static Choice choose(Pack pack, double known, double home, boolean homeFurnace) {
        if (pack.raw() < 1) return Choice.CARRY;
        // Close to home, the household furnace beats building anything.
        if (homeFurnace && home <= NEAR_HOME && fuel(pack, 0) >= 0)
            return new Choice(Station.HOME, fuel(pack, 0), 0, false);
        if (known >= 0 && known <= KNOWN_RANGE && known + DETOUR < home) {
            int batches = fuel(pack, 0);
            if (batches >= 0) return new Choice(Station.KNOWN, batches, 0, false);
        }
        var oven = furnace(pack);
        if (oven != null) return oven;
        var fire = campfire(pack);
        if (fire != null) return fire;
        if (homeFurnace) {
            int batches = fuel(pack, 0);
            if (batches >= 0) return new Choice(Station.HOME, batches, 0, false);
        }
        return Choice.CARRY;
    }

    /** Campfire rounds for {@code raw} items. Four cook at once. */
    static int rounds(int raw) { return Math.ceilDiv(Math.max(0, raw), CAMPFIRE_SLOTS); }
}
