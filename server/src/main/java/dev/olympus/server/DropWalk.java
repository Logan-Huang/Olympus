package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Over the ground where one's own drops lie, after several cuts in a row. Nobody waits for each of them: whatever comes
 * within an arm's length is in the pack. Ends when enough is in the pack or nothing more lies within reach of a short walk.
 */
final class DropWalk implements Skill {
    /** Ticks on the way to one drop, and for all of them. */
    private static final int EACH = 30, LONGEST = 160;
    private final Salvage salvage;
    private final Item item;
    private final AABB ground;
    private final int enough;
    private final Set<UUID> left = new HashSet<>();
    private Navigator route;
    private ItemEntity goal;
    private int ticks, since;

    /** @param enough pieces in the pack at which the rest may lie */
    DropWalk(Claims claims, Item item, AABB ground, int enough) {
        this.salvage = claims.salvage;
        this.item = item;
        this.ground = ground;
        this.enough = enough;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LONGEST || !p.isAlive() || p.isInLiquid() || p.getInventory().countItem(item) >= enough
                || !MenuActions.hasRoom(p, new ItemStack(item))) return end(p);
        if (goal == null || !goal.isAlive() || ++since > EACH) {
            if (goal != null && goal.isAlive()) left.add(goal.getUUID());
            halt(p);
            goal = nearest(p);
            since = 0;
            if (goal == null) return end(p);
        }
        // Close enough. It is still too fresh to be picked up, and comes in by itself. One in a hole at the feet does not.
        double below = p.getY() - goal.getY();
        if (Math.hypot(goal.getX() - p.getX(), goal.getZ() - p.getZ()) < 0.9 && below < 0.45 && below > -2) {
            halt(p);
            return Outcome.RUNNING;
        }
        if (route == null) route = new Navigator();
        var result = route.tick(p, goal.position(), 0.6);
        if (result != Navigator.Result.WALKING && result != Navigator.Result.ARRIVED) {
            left.add(goal.getUUID());
            halt(p);
            goal = null;
        }
        return Outcome.RUNNING;
    }

    /** One look at the few drops on this patch of ground. */
    private ItemEntity nearest(EntityPlayerMPFake p) {
        ItemEntity best = null;
        List<ItemEntity> drops = p.level().getEntitiesOfClass(ItemEntity.class, ground, d -> d.isAlive() && d.getItem().is(item) && !left.contains(d.getUUID()));
        for (var drop : drops) {
            if (Math.abs(drop.getY() - p.getY()) > 2.2 || !Salvage.unclaimed(drop) || salvage.protectedDrop(drop) || !Recovery.visible(p, drop)) continue;
            if (best == null || p.distanceToSqr(drop) < p.distanceToSqr(best)) best = drop;
        }
        return best;
    }

    private Outcome end(EntityPlayerMPFake p) {
        halt(p);
        return Outcome.SUCCESS;
    }

    private void halt(EntityPlayerMPFake p) {
        if (route != null) route.stop(p);
        route = null;
    }

    @Override public String detail() { return "picking up what was dug"; }
    @Override public String skillName() { return "gleaning"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { halt(p); return true; }
    @Override public void stop(EntityPlayerMPFake p) { halt(p); }
}
