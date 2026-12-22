package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A short stop by a finished house between automatic mining shifts.
 * Keep the worker available to the ordinary meal and defense schedulers. */
final class MineRest {
    private final Map<Agent, MealPolicy.Break> stops = new HashMap<>();

    void clear(Agent a) { stops.remove(a); }

    boolean active(Agent a, int tick) {
        var stop = stops.get(a);
        return stop != null && stop.active(tick);
    }

    Civilization.Decision plan(Agent a, EntityPlayerMPFake p, Tasks tasks, Settlement town) {
        if (!MealPolicy.wounded(p.getHealth())) {
            clear(a);
            return null;
        }
        int now = p.level().getServer().getTickCount();
        int food = p.getFoodData().getFoodLevel();
        var stop = stops.get(a);
        if (stop != null && !stop.active(now) && !stop.renew(now, food)) return null;
        if (!Farm.ready(p) || !p.onGround() || Prospect.packHeavy(p)
                || !Protection.permits(p, p.blockPosition()) || CaveAscent.underBank(p)
                || CaveAscent.minePassage(p)) return null;
        var here = p.blockPosition();
        BlockPos porch = null;
        for (var home : town.buildings()) {
            if (home.doorX() == null || Math.abs(here.getY() - home.y()) > 6) continue;
            var door = new BlockPos(home.doorX(), home.y(), home.doorZ());
            if (door.distSqr(here) <= 32 * 32 && Protection.canWalk(p, door)
                    && (porch == null || door.distSqr(here) < porch.distSqr(here))) porch = door;
        }
        // Without a house the crew still brings food, and an idle patient may go and look for some.
        if (porch == null && !town.completed().isEmpty()) return null;
        Skill walk = null;
        if (stop == null || stop.renew(now, food)) {
            stops.put(a, new MealPolicy.Break(now, food >= 18));
            Olympus.LOG.info("event=mine_rest agent={} at={} health={} food={}", a.slot(), here.toShortString(),
                    p.getHealth(), food);
            // Approach the neighbors once. Avoid the threshold itself.
            if (food < 18 && porch != null && porch.distSqr(here) > 6 * 6
                    && tasks.claims().salvage.safePath(p, Vec3.atBottomCenterOf(porch)))
                walk = Walk.toSafety(p, porch, 3.5);
        }
        return new Civilization.Decision(new Civilization.Goal("Recover before mining",
                List.of("Find a meal near home", "Rest after eating"), food < 18 ? 0 : 1,
                food + " food, " + Math.round(p.getHealth()) + " health", ""), walk);
    }
}
