package dev.olympus.server;

import dev.olympus.server.Card.Better;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Procurement.Kind;

import java.util.EnumMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fills one order from a carried pack. {@link Procurement}, {@link CraftPlan}, {@link SmeltPlan} and {@link TimberCut}
 * make every decision. This class only applies them to a 36-slot pack, in the same loop as {@code Procure.tick}:
 * act, let drops settle, read the pack, plan again.
 *
 * <p>Gathering always finds its target. Walking, searching, tunnelling, mobs and other players are left out.
 */
final class Supply {
    /**
     * {@code lose} drops every n-th gathered item, 0 for none. {@code logs} and {@code stone} are the least the same
     * recipes need by hand calculation: exact planks, charcoal for torches and nothing spent on furnace fuel.
     */
    record Order(String id, String item, int count, List<Stack> pack, int lose, boolean declined, int logs, int stone) {
        Order(String id, String item, int count, int logs, int stone) { this(id, item, count, List.of(), 0, false, logs, stone); }
        static Order impossible(String id, String item) { return new Order(id, item, 1, List.of(), 0, true, 0, 0); }
    }

    // Procure's private limits.
    private static final Map<Kind, Integer> RETRIES = Map.of(Kind.CHOP, 4, Kind.CRAFT, 2, Kind.QUARRY, 3, Kind.SMELT, 2, Kind.MINE, 8);
    private static final int SETTLE = 10, MAX_STEPS = 400;
    /** Trunk heights of the trees the worker meets, in order. Small oaks and birches. */
    private static final int[] TREES = {5, 4, 6, 5, 7, 4, 5, 6};

    static List<Order> orders() {
        return List.of(
                new Order("gather.logs_16", ItemNames.LOGS, 16, 16, 0),
                // A table is 4 planks, a wooden pick 3 and its two sticks half of a 2-plank craft: 9 planks, 3 logs.
                new Order("gather.cobblestone_32", "cobblestone", 32, 3, 32),
                // 59 uses of a wooden pick fall short of 64 blocks.
                new Order("gather.cobblestone_64", "cobblestone", 64, 3, 64),
                new Order("craft.planks_32", ItemNames.PLANKS, 32, 8, 0),
                new Order("craft.wooden_pickaxe", "wooden_pickaxe", 1, 3, 0),
                new Order("craft.stone_pickaxe", "stone_pickaxe", 1, 3, 3),
                new Order("craft.stone_pickaxe_lossy", "stone_pickaxe", 1, List.of(), 4, false, 3, 3),
                new Order("craft.stone_pickaxe_mixed_wood", "stone_pickaxe", 1, List.of(new Stack("birch_log", 1),
                        new Stack("spruce_log", 1), new Stack("oak_planks", 3)), 0, false, 0, 3),
                // Table 4, wooden pick 3 and 8 sticks from 4 planks.
                new Order("craft.stone_pickaxe_x3", "stone_pickaxe", 3, 3, 9),
                // 8 planks for the chest, 4 for the table.
                new Order("craft.chest", "chest", 1, 3, 0),
                new Order("craft.furnace", "furnace", 1, 3, 8),
                // 21 sticks from 6 crafts of 2 planks, plus the table.
                new Order("craft.ladder_9", "ladder", 9, 4, 0),
                // 4 logs become charcoal. Table 4, pick 3 and 6 sticks 4 planks: 3 more logs.
                new Order("craft.torches_16", "torch", 16, 7, 8),
                // 4 + 3 + 2 planks for the table and picks, 6 for the shield. 3 stone for a pick and 8 for a furnace.
                new Order("craft.shield", "shield", 1, 4, 11),
                new Order("craft.bucket", "bucket", 1, 3, 11),
                // 4 + 3 + 4 planks.
                new Order("craft.iron_pickaxe", "iron_pickaxe", 1, 3, 11),
                // Coal and planks both fit the furnace. Two planks burn 600 ticks for a 400-tick job, one coal 1600.
                new Order("craft.iron_ingots_fuel_choice", "iron_ingot", 2, List.of(new Stack("raw_iron", 2), new Stack("coal", 4),
                        new Stack("oak_planks", 16), new Stack("furnace", 1)), 0, false, 0, 0),
                Order.impossible("craft.saddle_declined", "saddle"),
                Order.impossible("craft.bread_declined", "bread"));
    }

    private static final class Slot {
        String id = "";
        int count, damage;
    }

    private final Order order;
    private final Slot[] pack = new Slot[36];
    private final Map<Kind, Integer> misses = new EnumMap<>(Kind.class);
    private boolean furnace;
    private int gathered, trees, asked, logs, stone, ore, steps, crafts, craftTicks, smeltTicks, heatSpent, heatNeeded, wear, refused, stations;
    private int work;

    private Supply(Order order) {
        this.order = order;
        for (int i = 0; i < pack.length; i++) pack[i] = new Slot();
        for (var stack : order.pack()) put(stack.id(), stack.count());
    }

    static Card run(Order order) { return new Supply(order).run(); }

    private Card run() {
        String reason = fill();
        boolean passed = order.declined() ? reason.startsWith("declined") && steps == 1 : reason.isEmpty();
        var card = new Card(order.id());
        card.planner("decisions", steps, Better.LOWER);
        if (!order.declined()) {
            card.planner("logs_asked", asked, Better.LOWER).planner("crafts", crafts, Better.LOWER).planner("craft_ticks", craftTicks, Better.LOWER);
            if (smeltTicks > 0) card.planner("smelt_ticks", smeltTicks, Better.LOWER)
                    .planner("fuel_wasted_ticks", heatSpent - heatNeeded, Better.LOWER);
            card.model("logs", logs, Better.LOWER).reference("logs_minimum", order.logs());
            if (order.stone() > 0) card.model("cobblestone", stone, Better.LOWER).reference("cobblestone_minimum", order.stone());
            if (ore > 0) card.model("ore", ore, Better.LOWER);
            if (wear > 0) card.model("tool_uses", wear, Better.LOWER);
            if (refused > 0) card.model("refused_jobs", refused, Better.LOWER);
            if (stations > 0) card.model("stations_left", stations, Better.LOWER);
            card.model("work_ticks", work + craftTicks + smeltTicks, Better.LOWER);
        }
        return card.end(passed, passed && !order.declined() ? "filled" : reason);
    }

    /** Empty when the order is carried, else why it stopped. */
    private String fill() {
        int stalls = 0, lastStock = -1;
        String last = "";
        while (true) {
            var view = view();
            int have = Procurement.count(view, order.item());
            if (have >= order.count()) return "";
            if (++steps > MAX_STEPS) return "ran out of steps";
            // The bench is packed again after each use, so only a placed furnace is ever in reach.
            var plan = Procurement.plan(order.item(), order.count(), view, new Procurement.Site(false, furnace, tier()));
            if (plan.isEmpty()) return "empty plan with the order unfilled";
            var next = Procurement.next(plan, view);
            if (next.kind() == Kind.FAIL) return "declined: " + next.reason();
            String fingerprint = plan.size() + ":" + next;
            stalls = next.kind() != Kind.MINE && fingerprint.equals(last) && have == lastStock ? stalls + 1 : 0;
            last = fingerprint;
            lastStock = have;
            if (stalls > 3) return "no progress at " + next;
            boolean ok = switch (next.kind()) {
                case CHOP -> chop(next.item(), Math.min(32, next.count()));
                case CRAFT -> craft(next.item(), next.item().equals(order.item()) && FieldTools.tier(order.item()) > 0
                        ? 1 : Math.min(64, next.count()));
                case QUARRY -> quarry(Math.min(64, next.count()));
                case SMELT -> smelt(next.item(), Math.min(64, next.count()));
                case MINE -> mine(next.item(), next.count());
                case FAIL -> false;
            };
            work += SETTLE;
            if (!ok && misses.merge(next.kind(), 1, Integer::sum) > RETRIES.get(next.kind())) return "failed at " + next;
        }
    }

    private boolean chop(String want, int count) {
        String log = want.equals(ItemNames.LOGS) ? "oak_log" : want;
        asked += count;
        var cut = new TimberCut(count, true);
        int got = 0;
        while (!cut.satisfied(got)) {
            int height = TREES[trees++ % TREES.length];
            for (int i = 0; i < height && (i == 0 || cut.continueUp(got, 0, false)); i++) {
                logs++;
                work += Rules.breakTicks(Rules.LOG, best("_axe"), true);
                if (collect(log)) got++;
            }
            work += Rules.PICKUP;
        }
        furnace = false;
        return true;
    }

    /** {@code Quarry.supplied} refuses a pick that can't finish the job. The staircase it falls back to uses what is left. */
    private boolean quarry(int count) {
        int left = 0;
        for (var slot : pack) if (slot.id.endsWith("_pickaxe")) left += Rules.uses(FieldTools.tier(slot.id)) - slot.damage;
        if (left < count && !misses.containsKey(Kind.QUARRY)) {
            refused++;
            return false;
        }
        for (int i = Math.min(left, count); i > 0; i--) {
            stone++;
            cut(Rules.STONE);
            collect("cobblestone");
        }
        furnace = false;
        return left > 0;
    }

    private boolean mine(String item, int count) {
        if (tier() < 2) return false;
        for (int i = 0; i < count && tier() >= 2; i++) {
            ore++;
            cut(Rules.ORE);
            collect(item);
        }
        furnace = false;
        return true;
    }

    private boolean craft(String recipe, int times) {
        int size = CraftPlan.fits(recipe, 2) ? 2 : 3;
        if (size == 3) {
            if (Procurement.count(view(), "crafting_table") == 0) return false;
            work += Rules.PLACE + Rules.breakTicks(Rules.TABLE, best("_axe"), true) + Rules.PICKUP;
        }
        var batch = CraftPlan.prepare(recipe, times, size, view());
        if (batch.isEmpty()) return false;
        for (var plan : batch.get()) {
            // Craft moves one ingredient per tick and takes the result on the next.
            for (var move : plan.transfers()) take(move.inventorySlot());
            craftTicks += plan.transfers().size() + 1;
            crafts++;
            if (!put(plan.output(), plan.amount())) return false;
        }
        return true;
    }

    private boolean smelt(String recipe, int times) {
        if (!furnace) {
            int slot = find("furnace");
            if (slot < 0) return false;
            take(slot);
            stations++;
            work += Rules.PLACE;
            return furnace = true;
        }
        var stock = new ArrayList<SmeltPlan.Stock>();
        for (var slot : pack) stock.add(new SmeltPlan.Stock(material(slot), slot.count));
        var load = SmeltPlan.prepare(recipe, times, stock);
        if (load.isEmpty() || !load.get().fits(recipe, stock)) return false;
        for (int slot : load.get().fuels()) {
            heatSpent += pack[slot].id.endsWith("coal") ? CookPlan.COAL_TICKS : CookPlan.PLANK_TICKS;
            take(slot);
        }
        for (int slot : load.get().inputs()) take(slot);
        heatNeeded += SmeltPlan.COOK_TICKS * times;
        smeltTicks += SmeltPlan.COOK_TICKS * times;
        return put(recipe, times);
    }

    private static SmeltPlan.Material material(Slot slot) {
        if (slot.count == 0 || slot.damage > 0) return SmeltPlan.Material.OTHER;
        if (Procurement.member("#logs", slot.id)) return SmeltPlan.Material.LOG;
        if (Procurement.member("#planks", slot.id)) return SmeltPlan.Material.PLANK;
        try {
            return SmeltPlan.Material.valueOf(slot.id.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return SmeltPlan.Material.OTHER;
        }
    }

    // ---- The pack ----

    /** What the planners may see. A used tool is a modified item, as in {@code MenuActions.read}. */
    private List<Stack> view() {
        var view = new ArrayList<Stack>();
        for (var slot : pack) view.add(slot.count == 0 ? Stack.EMPTY
                : new Stack(slot.damage > 0 ? "reserved:minecraft:" + slot.id : slot.id, slot.count));
        return view;
    }

    private boolean collect(String id) {
        if (order.lose() > 0 && ++gathered % order.lose() == 0) return false;
        return put(id, 1);
    }

    private boolean put(String id, int count) {
        int limit = FieldTools.tier(id) > 0 ? 1 : 64;
        for (boolean fresh : new boolean[]{false, true}) for (var slot : pack) {
            if (count == 0) return true;
            if (fresh ? slot.count > 0 : !slot.id.equals(id) || slot.damage > 0) continue;
            int moved = Math.min(count, limit - slot.count);
            slot.id = id;
            slot.count += moved;
            count -= moved;
        }
        return count == 0;
    }

    private void take(int index) {
        var slot = pack[index];
        if (slot.count < 1) throw new IllegalStateException(order.id() + " spent an empty slot");
        if (--slot.count == 0) {
            slot.id = "";
            slot.damage = 0;
        }
    }

    private int find(String id) {
        for (int i = 0; i < pack.length; i++) if (pack[i].count > 0 && pack[i].id.equals(id)) return i;
        return -1;
    }

    private int best(String suffix) {
        int best = 0;
        for (var slot : pack) if (slot.count > 0 && slot.id.endsWith(suffix)) best = Math.max(best, FieldTools.tier(slot.id));
        return best;
    }

    private int tier() { return best("_pickaxe"); }

    private void cut(double hardness) {
        int tier = tier();
        work += Rules.breakTicks(hardness, tier, true);
        wear++;
        for (int i = 0; i < pack.length; i++) if (pack[i].id.endsWith("_pickaxe") && FieldTools.tier(pack[i].id) == tier) {
            if (++pack[i].damage >= Rules.uses(tier)) take(i);
            return;
        }
        throw new IllegalStateException(order.id() + " cut stone by hand");
    }
}
