package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A building site's side of its Nether trips: what the rest of the bill still needs from there, and who brings which part. */
final class NetherErrand {
    private NetherErrand() {}

    /**
     * Raw materials of the Nether for everything still to be placed, less what the packs hold in any form. Pure.
     * @param remaining blocks still to be placed, by item
     * @param packs what the crew at the site carries, by item
     */
    static Map<String, Integer> need(Map<String, Integer> remaining, Map<String, Integer> packs, List<SchematicMaterials.Recipe> recipes,
                                     Set<String> sources, Set<SchematicMaterials.Kind> skills) {
        var bill = new HashMap<String, Integer>();
        for (var e : remaining.entrySet()) if (e.getValue() > 0) bill.put(e.getKey(), e.getValue());
        if (bill.isEmpty()) return Map.of();
        var plan = SchematicMaterials.plan(bill, packs, recipes, sources, skills);
        var need = new LinkedHashMap<String, Integer>();
        for (var e : plan.gather().entrySet()) if (HaulPlan.known(e.getKey()) && e.getValue() > 0) need.put(e.getKey(), e.getValue());
        return need;
    }

    /**
     * @param first the material this traveller's own job lacks, with how much of it
     * @param out what each traveller already away was sent for
     * @return the trip, or null when enough of the crew is on the way already or nothing is worth another look yet
     */
    static QuartzTrip trip(Tasks tasks, Agent agent, EntityPlayerMPFake p, Map<String, Integer> first, Map<String, Integer> remaining,
                           Collection<EntityPlayerMPFake> home, Collection<Map<String, Integer>> out, int crew, List<SchematicMaterials.Recipe> recipes) {
        var packs = new HashMap<String, Integer>();
        for (var mate : home) SchematicSupply.held(mate).forEach((item, n) -> packs.merge(item, n, Integer::sum));
        var need = new LinkedHashMap<>(need(remaining, packs, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS));
        // An open craft may ask for a little more than the bill, as for the four quartz of one block.
        for (var e : first.entrySet()) need.merge(e.getKey(), e.getValue(), Math::max);
        // Not again for something that was not to be found a moment ago.
        long now = p.level().getServer().overworld().getGameTime();
        need.keySet().removeIf(item -> !HaulPlan.fetched(item) || tasks.portals.notes().resting(item, now));
        // Nobody knows of a portal yet: one of them sees to it. More would each cast a frame of their own.
        if (!out.isEmpty() && Portals.nearest(tasks.portals, p, PortalBook.Kind.PORTAL, QuartzTrip.REMEMBERED, spot -> true) == null) return null;
        int free = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
        var load = HaulPlan.next(need, out, crew, free);
        return load.isEmpty() ? null : new QuartzTrip(tasks, agent, p, load);
    }
}
