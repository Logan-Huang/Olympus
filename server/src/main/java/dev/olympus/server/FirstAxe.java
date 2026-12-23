package dev.olympus.server;

/**
 * The first tree pays for an axe. A bare hand needs three seconds for every log, and a worker with
 * nothing better than a fist meets its first skeleton that way. Pure arithmetic, unit tested.
 */
final class FirstAxe {
    private FirstAxe() {}

    /** Logs that cover a portable table, two handles and a wooden head. Any tree gives this many. */
    static final int LOGS = 3;
    /** A shorter trip is over before the axe has paid for itself. */
    static final int TRIP = 6;

    /** Logs to cut before stopping for the axe. The whole trip when an axe or sword is already carried. */
    static int leg(int requested, boolean armed) {
        return armed || requested < TRIP ? requested : LOGS;
    }

    /** What the pack makes at once. A stone head needs three stone, a wooden one three planks. */
    static CombatPlan.Arms order(int logs, int planks, int sticks, int stone, int tables) {
        boolean rock = stone >= 3;
        int need = (rock ? 0 : 3) + (sticks >= 2 ? 0 : 2) + (tables >= 1 ? 0 : 4);
        int batches = Math.max(0, Math.ceilDiv(need - planks, 4));
        if (batches > logs) return null;
        return new CombatPlan.Arms(rock ? "stone_axe" : "wooden_axe", batches, sticks < 2);
    }

    /** A pickaxe costs the same. Three logs leave just enough for one once the table and the axe are made. */
    static CombatPlan.Arms pick(int logs, int planks, int sticks, int stone, int tables) {
        var axe = order(logs, planks, sticks, stone, tables);
        return axe == null ? null : new CombatPlan.Arms(axe.recipe().replace("_axe", "_pickaxe"), axe.plankBatches(), axe.sticks());
    }
}
