package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Recent paid yard loads only. An estimate can keep the next carrier nearby, never credit output. */
final class YardFiring {
    private record Fire(SiteKiln.YardLoad load, int until) {}
    private final Map<String, Fire> fires = new LinkedHashMap<>();

    /** A single complete receipt on an otherwise empty named timber search. */
    static boolean paidStop(int asked, int taken, int verified, int gained, int logs, boolean pursuing) {
        return !pursuing && logs == 0 && asked > 0 && asked <= SmeltPlan.MOST
                && taken == asked && verified == taken && gained == taken;
    }

    /** Count this pickup once. Recall only when it covers the entire remaining short batch. */
    static boolean closesBatch(String raw, int count, Map<String, Integer> due, Map<String, Integer> held) {
        int stock = held.getOrDefault(raw, 0);
        if (count <= 0 || count > SmeltPlan.MOST || stock < count) return false;
        var before = new HashMap<>(held);
        before.put(raw, stock - count);
        if (raw.equals("clay_ball")) return CrewStock.inputs(due, before).clay() == count;
        if (!raw.equals("sand")) return false;
        int panes = due.getOrDefault("glass_pane", 0) - held.getOrDefault("glass_pane", 0);
        int glass = due.getOrDefault("glass", 0) + SmeltPlan.product("glass_pane").pieces(panes);
        return glass - held.getOrDefault("glass", 0) - before.get("sand") - held.getOrDefault("red_sand", 0) == count;
    }

    /** A paid stop belongs to that scout alone. Only its successful return starts the single yard turn. */
    record Delivery(Object carrier, Object scout, String raw, int count, int until) {
        Delivery arrived(Object player, Object trip, Skill.Outcome result, int primary, int now) {
            if (player != carrier || scout == null || scout != trip || result != Skill.Outcome.SUCCESS || primary != 0) return null;
            return new Delivery(carrier, null, raw, count, now + SmeltPlan.LEAST * SmeltPlan.COOK_TICKS);
        }

        boolean available(Object player, int now, Map<String, Integer> pack, Map<String, Integer> due) {
            return player == carrier && scout == null && now < until && count > 0 && count <= SmeltPlan.MOST
                    && pack.getOrDefault(raw, 0) - due.getOrDefault(raw, 0) >= count;
        }

        int coal(Map<String, Integer> fuels, Map<String, Integer> due) {
            var spare = new HashMap<>(fuels);
            spare.keySet().removeIf(id -> SiteKiln.keepFuel(id, item -> due.getOrDefault(item, 0) > 0));
            if (SmeltPlan.fuel(count, spare, id -> false).isPresent()) return 0;
            return Math.ceilDiv(count, SmeltPlan.LEAST) - spare.getOrDefault("coal", 0);
        }
    }

    /** A different product can free a nearby oven. Never extend the paid estimate by waiting or visiting. */
    KilnLoads.Kiln opening(KilnLoads loads, Cell site, Cell here, int now) {
        for (var fire : fires.values()) {
            var kiln = fire.load().kiln();
            var charge = fire.load().charge();
            var at = kiln.at;
            if (now >= fire.until() || loads.at(at) != kiln || !site.equals(loads.site(at))
                    || !charge.product().equals(kiln.product()) || kiln.total() != charge.count()
                    || kiln.total() - kiln.ready(now) > SmeltPlan.LEAST) continue;
            double x = here.x() - at.x(), y = here.y() - at.y(), z = here.z() - at.z();
            if (x * x + y * y + z * z <= 16) return kiln;
        }
        return null;
    }

    void paid(SiteKiln.YardLoad load, Skill.Outcome result, int now) {
        if (result != Skill.Outcome.SUCCESS) return;
        var charge = load.charge();
        // At most one receipt per furnace product. No visit or retry can extend this deadline.
        fires.put(charge.product(), new Fire(load, now + charge.count() * SmeltPlan.COOK_TICKS + 100));
    }

    private static int shortfall(KilnLoads loads, Cell site, String product, Map<String, Integer> due) {
        int pieces = -loads.holding(site, product);
        for (var entry : due.entrySet()) {
            var recipe = SmeltPlan.product(entry.getKey());
            if (recipe != null && product.equals(recipe.id())) pieces += recipe.pieces(entry.getValue());
        }
        return Math.clamp(pieces, 0, SmeltPlan.MOST);
    }

    /** A second paid fire can leave the crew with no empty oven and all the spare coal
     * walking away. Give the next carrier one chance to request it through CrewGift. */
    static final class Fuel {
        private final SiteKiln.YardLoad load;
        private final int since;
        private final Map<String, Integer> dispatchBy = new HashMap<>();

        Fuel(SiteKiln.YardLoad load, int since) {
            this.load = load;
            this.since = since;
        }

        boolean open(int now) { return now - since < SmeltPlan.LEAST * SmeltPlan.COOK_TICKS; }

        static boolean otherUses(Map<String, Integer> due, List<SchematicMaterials.Recipe> recipes) {
            var other = new HashMap<>(due);
            other.keySet().removeAll(List.of("coal", "torch", "lantern"));
            return CrewStock.uses("coal", other, recipes);
        }

        static int spare(Map<String, Integer> donor, Map<String, Integer> due) {
            // Even without counting held torches or charcoal, one coal covers four torches.
            int lights = due.getOrDefault("torch", 0) + due.getOrDefault("lantern", 0);
            return SiteKiln.spare(donor, "coal") - due.getOrDefault("coal", 0) - Math.ceilDiv(lights, 4);
        }

        int pieces(KilnLoads loads, Cell site, int now, Map<String, Integer> due, Map<String, Integer> donor) {
            var kiln = load.kiln();
            var charge = load.charge();
            if (!open(now) || loads.at(kiln.at) != kiln || !site.equals(loads.site(kiln.at))
                    || !loads.cooking(kiln.at, now) || loads.visited(kiln.at)
                    || !charge.product().equals(kiln.product()) || kiln.total() != charge.count()
                    || spare(donor, due) <= 0) return 0;
            return shortfall(loads, site, charge.product(), due);
        }

        /** The approach ends before the crew assembles. Only a witnessed arrival gets
         * that interval and a turn on either side of it. Idle turns never extend it. */
        boolean assembling(String member, int now, boolean approaching, boolean idleHere, int muster) {
            if (!open(now)) return false;
            if (approaching && now - since < CrewStock.HOLD) {
                dispatchBy.put(member, now + muster + 30);
                return true;
            }
            return idleHere && now < dispatchBy.getOrDefault(member, 0);
        }

        boolean expecting(int now, SupplyPlan.Load order, boolean carrying) {
            return open(now) && (carrying
                    || order != null && order.work() == SupplyPlan.Work.GATHER && order.item().equals(load.charge().raw()));
        }

        /** An expired or unrelated hold has no say in an ordinary fuel request. */
        int available(int ordinary, int pieces, Map<String, Integer> due, Map<String, Integer> donor, Map<String, Integer> carrier) {
            String raw = load.charge().raw();
            if (pieces <= 0 || carrier.getOrDefault(raw, 0) <= due.getOrDefault(raw, 0)) return ordinary;
            return Math.min(ordinary, offer(pieces, due, donor, carrier));
        }

        int offer(int pieces, Map<String, Integer> due, Map<String, Integer> donor, Map<String, Integer> carrier) {
            String raw = load.charge().raw();
            int count = Math.min(pieces, carrier.getOrDefault(raw, 0) - due.getOrDefault(raw, 0));
            return Math.max(0, Math.min(spare(donor, due), Math.ceilDiv(count, SmeltPlan.LEAST)));
        }
    }

    /** One coal's worth left, plus a short chance to collect before setting out. */
    SiteKiln.YardLoad next(KilnLoads loads, Cell site, int now, Map<String, Integer> due, Map<String, Integer> pack) {
        fires.values().removeIf(f -> now >= f.until());
        for (var fire : fires.values()) {
            var load = fire.load();
            var charge = load.charge();
            if (pack.getOrDefault(charge.raw(), 0) <= due.getOrDefault(charge.raw(), 0)) continue;
            var kiln = load.kiln();
            String product = charge.product();
            if (loads.at(kiln.at) != kiln || !site.equals(loads.site(kiln.at)) || loads.visited(kiln.at)
                    || !product.equals(kiln.product()) || kiln.total() != charge.count()
                    || kiln.total() - kiln.ready(now) > SmeltPlan.LEAST
                    || !loads.cooking(kiln.at, now) && loads.ripe(site, product, kiln.at, now) != kiln) continue;
            if (shortfall(loads, site, product, due) > 0) return load;
        }
        return null;
    }
}
