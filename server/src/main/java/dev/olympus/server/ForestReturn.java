package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;

import java.util.HashSet;
import java.util.Set;

/** Get a timber load out of a low hollow before starting the long walk home. */
final class ForestReturn extends JobSteps {
    private final Tasks tasks;
    private final BlockPos home;
    private final double radius;
    private final Set<BlockPos> visited = new HashSet<>();
    private int highest, sideSteps, lifts, tries, actions;
    private BlockPos next;
    private boolean checked, walkingHome, arrived;

    private ForestReturn(Tasks tasks, BlockPos home, double radius, int startY) {
        this.tasks = tasks;
        this.home = home.immutable();
        this.radius = radius;
        highest = startY;
    }

    static Skill homeward(Tasks tasks, EntityPlayerMPFake player, BlockPos home, double radius) {
        if (player.level() == player.level().getServer().overworld() && CaveAscent.minePassage(player))
            return LoadedReturn.passage(tasks, home, false, radius);
        int logs = 0, planks = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
            if (stack.is(ItemTags.PLANKS)) planks += stack.getCount();
        }
        if (player.level() != player.level().getServer().overworld() || logs < 5 && planks < 16
                || home.getY() - player.getBlockY() < 6 || player.blockPosition().distSqr(home) > 128 * 128)
            return new Walk(home, radius).timberReturn(player.blockPosition(), tasks.claims());
        return new ForestReturn(tasks, home, radius, player.getBlockY());
    }

    @Override String name() { return "bringing timber home"; }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof NaturalExit exit) {
            next = exit.destination();
            checked = true;
        } else if (walkingHome) arrived = true;
        else checked = false;
    }

    @Override boolean reposition(EntityPlayerMPFake p, Walk walk) {
        if (!walk.obstructed() || !Farm.ready(p) || !p.onGround() || ++tries > 2) return false;
        walkingHome = checked = false;
        return true;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (arrived) return null;
        if (!Farm.ready(p) || !p.onGround() || ++actions > 128) return fail("lost the uphill route");
        var here = p.blockPosition();
        // An uphill search can step onto the crown between the hollow and
        // the yard. Holding the highest leaf as the minimum elevation traps
        // the carrier on it. Resume a surface trip with visible descents.
        if (here.distSqr(home) >= 32 * 32 && new NavigationTerrain(p).leaves(
                new NavigationRoute.Cell(here.getX(), here.getZ()))) {
            walkingHome = true;
            return new Walk(home, radius).timberReturn(here, tasks.claims());
        }
        // A wood run can end in a long mining staircase. Preserve the work
        // yard's exact arrival radius. A missing tread can cost one support.
        if (actions == 1 && home.getY() - here.getY() >= LoadedReturn.Evidence.MIN_RISE && CaveAscent.rockAbove(p)) {
            walkingHome = true;
            return LoadedReturn.stairs(tasks, home, radius);
        }
        if (here.getY() < highest - 1) return fail("left the uphill route");
        if (here.getY() > highest) sideSteps = 0;
        highest = Math.max(highest, here.getY());
        if (home.getY() > here.getY() + 1) {
            if (!checked) {
                var view = new NavigationTerrain(p, false, true);
                var floor = view.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
                if (!floor.level(here.getY())) {
                    // The last pickup can leave the player's heels on the edge of
                    // a higher block. A normal walk can recenter on observed support
                    // underfoot. Never plan an uphill cut or a lift from this stance.
                    walkingHome = true;
                    return new Walk(home, radius).timberReturn(here, tasks.claims());
                }
                visited.add(here.immutable());
                return new NaturalExit(here, visited, floor, home, sideSteps < 3);
            }
            var tread = next;
            next = null;
            if (tread != null && tread.getY() > here.getY()) return new Walk(tread, 0.28, true);
            // LedgeExit requires a visible natural dead end, a dry jump and
            // a carried support. It neither cuts a tunnel nor spends timber.
            if (lifts < 4) {
                var lift = LedgeExit.plan(p, tasks);
                if (lift != null) {
                    lifts++;
                    return lift;
                }
            }
            if (tread != null && sideSteps++ < 8) return new Walk(tread, 0.28, true);
        }
        walkingHome = true;
        var route = new Walk(home, radius).homeward();
        // Keep the no-descent rule under a roof. On an open hillside a
        // timber carrier may need to cross the valley they came through.
        return here.getY() + 1 < home.getY() && (here.distSqr(home) < 32 * 32 || CaveAscent.underBank(p))
                ? route.mineApproach(highest) : route.timberReturn(here, tasks.claims());
    }
}
