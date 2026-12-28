package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What burnt beside a house for the next one, see {@link Hearth}, for the crew that builds it: past all of those furnaces on one way, and everything out of them,
 * also what is still raw. That would take ten seconds a piece there, forty in one furnace, and a walk of its own for whoever fetches it. At the site it burns in more
 * furnaces at a time. The furnaces stay for the next round.
 */
final class HearthRun extends JobSteps implements StoreTrip {
    /** Ticks after the order for which the site counts on them. When nobody has come past until then the crew burns its own, and these wait for the next house. */
    static final int PATIENCE = 1200;
    /** Free slots that one needs for it: two of each product, two of each raw one. */
    static final int SLOTS = 8;
    /** Blocks from a furnace to where somebody goes on without a way of their own, and how close to it that way ends. */
    private static final int BESIDE = 6, WALKS = 3;
    private static final double NEAR = 2.5;
    private static final List<String> GOODS = List.of("stone", "glass", "cobblestone", "sand");

    private final Tasks tasks;
    private final Cell site;
    private final HomeStores.Building house;
    private final Map<String, Integer> before, moved = new HashMap<>();
    private final Set<Cell> seen = new HashSet<>();
    private boolean left;
    private int walks;

    private HearthRun(Tasks tasks, Cell site, HomeStores.Building house, Map<String, Integer> held) {
        this.tasks = tasks;
        this.site = site;
        this.house = house;
        before = held;
    }

    /**
     * The run that is due for somebody here, or null. One look at the furnaces of the crew.
     * @param passing this one is on the way to the site and goes only when the row is not far off that way. Anybody else has nothing to lay
     */
    static HearthRun due(EntityPlayerMPFake p, Tasks tasks, Cell site, boolean passing) {
        var here = SiteKiln.cell(p.blockPosition());
        var row = tasks.claims().loads.lent(site, here, p.level().getServer().getTickCount());
        if (row.stream().mapToInt(KilnLoads.Kiln::total).sum() < HouseStock.FEW && row.stream().noneMatch(KilnLoads.Kiln::unseen)) return null;
        var first = row.getFirst();
        var house = tasks.homes.hearth(tasks.claims().loads.site(first.at));
        if (house == null || passing && !passes(here, first.at, site)) return null;
        return p.getInventory().getNonEquipmentItems().stream().filter(stack -> stack.isEmpty()).count() < SLOTS ? null : new HearthRun(tasks, site, house, SchematicSupply.held(p));
    }

    /** The detour is shorter than the way out there from the site, so it takes less than half of what it takes somebody who is there already. */
    static boolean passes(Cell from, Cell row, Cell site) { return way(from, row) + way(row, site) - way(from, site) <= way(row, site); }

    private static double way(Cell a, Cell b) { return Math.hypot(a.x() - b.x(), a.z() - b.z()); }

    @Override String name() { return "Fetching bricks and panes from " + house.name() + " ·"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!p.onGround()) return new BuildRow.Settle();
        // The plain walk opens no door.
        var out = left ? null : tasks.homes.leave(p);
        left = true;
        if (out != null) return out;
        var loads = tasks.claims().loads;
        var here = SiteKiln.cell(p.blockPosition());
        var kiln = loads.lent(site, here, p.level().getServer().getTickCount()).stream().filter(next -> !seen.contains(next.at)).findFirst().orElse(null);
        if (kiln == null) return null;
        var stance = kiln.stance() == null ? kiln.at : kiln.stance();
        if (way(here, stance) > BESIDE && walks++ < WALKS) return HouseTrip.over(tasks, p, house, SiteKiln.pos(stance), NEAR);
        seen.add(kiln.at);
        return new KilnVisit(tasks, kiln, KilnMenu.clear(loads, kiln));
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof KilnVisit) moved(SchematicSupply.held(p));
    }

    private void moved(Map<String, Integer> held) {
        moved.clear();
        for (var item : GOODS) if (held.getOrDefault(item, 0) > before.getOrDefault(item, 0)) moved.put(item, held.get(item) - before.getOrDefault(item, 0));
    }

    /** One that is behind something or that somebody else uses. The others may be fine. Where nobody gets to the row the site waits before it sends the next one. */
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (failed instanceof KilnVisit) return Farm.ready(p);
        var loads = tasks.claims().loads;
        int now = p.level().getServer().getTickCount();
        if (Farm.ready(p)) loads.lent(site, SiteKiln.cell(p.blockPosition()), now).forEach(kiln -> loads.missed(kiln, now));
        return false;
    }

    /** The site counts all of it as its own fire already, so it is not on its way out of a store. */
    @Override public Map<String, Integer> due() { return Map.of(); }
    @Override public Map<String, Integer> moved() { return moved; }
    @Override public Set<String> lacking() { return Set.of(); }
}
