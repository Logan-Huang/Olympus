package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;

/** Food, a weapon and shields for the crew come before the next piece of work. One question for the scheduler. */
final class Readiness {
    private Readiness() {}

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Hunt.Supplies game, MineTrail trail,
                                      Direction side, boolean combat, int failures) {
        if (failures < 3 && Civilization.miner(agent) && trail.active() && !trail.returning()) {
            // The furnace that smelted the ore also turns raw meat into four times the food.
            var hearth = game.cook(agent, p, tasks);
            if (hearth != null) return hearth;
            int food = p.getFoodData().getFoodLevel();
            if (Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 11_000L
                    && MealPolicy.retire(food, p.getHealth(), Provisions.any(p))) {
                var up = trail.retrace(tasks, p, false, true);
                if (up != null) {
                    Olympus.LOG.info("event=mine_retire agent={} health={} food={}", agent.alias(), p.getHealth(), food);
                    return up;
                }
            }
        }
        var shields = ShieldRun.plan(agent, p, tasks, side, trail, combat, failures);
        if (shields != null) return shields;
        // Three seconds a log with bare hands, and nothing to meet the first skeleton with.
        return combat && failures == 0 && !trail.active() ? Armory.firstAxe(p, tasks) : null;
    }
}
