package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Whoever is hurt and too hungry to heal cooks a carried catch where it stands: beside a furnace in view, or at one put
 * down out of the pack and packed again like any field furnace. Nobody stops for it before it is needed.
 */
final class FieldMeal {
    /** Portions per stop. Two fill anybody up, and the third is for later. */
    static final int BATCH = 3;

    /** Craft, clear a niche, place, cook. Whoever needs more steps than that is in the wrong spot for now. */
    private static final int STEPS = 6, AGAIN = 2400;

    private record Stop(int start, int steps) {}

    private final Map<Agent, Stop> stops = new HashMap<>();

    /** At 18 food a wound closes by itself. Below that nothing does until there is a meal. */
    static boolean needed(int food, float health, int raw, int ready) {
        return raw > 0 && ready == 0 && (food < 18 && health <= 16 || food <= 12);
    }

    Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, MineTrail trail, Direction heading) {
        int raw = Hunt.rawMeat(p), tick = p.level().getServer().getTickCount();
        var stop = stops.get(agent);
        if (stop == null || tick - stop.start() >= AGAIN) stop = new Stop(tick, 0);
        if (!needed(p.getFoodData().getFoodLevel(), p.getHealth(), raw, Provisions.count(p)) || stop.steps() >= STEPS
                || !p.onGround() || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0
                || tasks.claims().building(p.blockPosition()) || tasks.claims().inYard(p.blockPosition())) return null;
        var job = MealRequests.cooking(tasks, p, Math.min(raw, BATCH));
        boolean cooking = job != null;
        if (!cooking) job = station(tasks, p, trail, heading);
        if (job == null) return null;
        stops.put(agent, new Stop(stop.start(), stop.steps() + 1));
        if (cooking) Olympus.LOG.info("event=field_meal agent={} at={} raw={} health={} food={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), raw, p.getHealth(), p.getFoodData().getFoodLevel());
        return new Civilization.Decision(new Civilization.Goal("Cook a meal on the way",
                List.of("Put down a furnace", "Cook the catch", "Eat and carry on"), cooking ? 1 : 0,
                raw + " raw portions, " + Math.round(p.getHealth()) + " health", ""), job);
    }

    private static Skill station(Tasks tasks, EntityPlayerMPFake p, MineTrail trail, Direction heading) {
        var bag = p.getInventory();
        if (!fuelled(p) || Workshop.withinReach(p, Blocks.FURNACE, at -> true) != null) return null;
        if (bag.countItem(Items.FURNACE) > 0) return Workshop.furnace(tasks, p, heading, trail);
        if (Workshop.visible(p, Blocks.CRAFTING_TABLE) == null && bag.countItem(Items.CRAFTING_TABLE) == 0 || FieldTools.level(p, "pickaxe") == 0
                || CraftPlan.prepare("furnace", 1, 3, MenuActions.inventory(p)).isEmpty()) return null;
        return Workshop.craft(tasks, p, heading, "furnace", 1, trail);
    }

    private static boolean fuelled(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        return bag.countItem(Items.COAL) + bag.countItem(Items.CHARCOAL) > 0 || SupplyWork.boards(p) > 0;
    }
}
