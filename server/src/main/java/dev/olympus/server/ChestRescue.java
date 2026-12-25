package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Picks up what a broken chest has thrown out, before it is gone for good. */
final class ChestRescue implements Skill {
    private static final int RADIUS = 10, VISITS = 40;

    private final Tasks tasks;
    private final BlockPos box;
    /** Shared with the repair, which keeps count: what of the contents still lies there. */
    private final Map<String, Integer> thrown;
    private final Set<UUID> tried = new HashSet<>();
    private Walk walk;
    private boolean chasing, arrived;
    private int ticks, visits;

    ChestRescue(Tasks tasks, BlockPos box, Map<String, Integer> thrown) {
        this.tasks = tasks;
        this.box = box.immutable();
        this.thrown = thrown;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        // Nothing left of it, or a player's goods lie among it now.
        if (++ticks > 1200 || thrown.isEmpty()) {
            stop(p);
            return end();
        }
        if (walk != null) {
            var result = walk.tick(p);
            // On the way to the chest the first thing in sight is as good a reason to stop.
            if (result == Outcome.RUNNING && (chasing || ticks % 10 != 0 || nearest(p) == null)) return result;
            walk.stop(p);
            walk = null;
            // Nobody gets into the house. What lies about outside can be picked up all the same.
            if (!chasing) arrived |= result != Outcome.RUNNING;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        var drop = visits < VISITS ? nearest(p) : null;
        if (drop != null) {
            visits++;
            tried.add(drop.getUUID());
            chasing = true;
            walk = new Walk(drop.blockPosition(), 0.6);
            return Outcome.RUNNING;
        }
        if (arrived || p.blockPosition().closerThan(box, 3)) return end();
        chasing = false;
        walk = new Walk(box, 2.5);
        return Outcome.RUNNING;
    }

    private ItemEntity nearest(EntityPlayerMPFake p) {
        ItemEntity best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var drop : p.level().getEntitiesOfClass(ItemEntity.class, new AABB(box).inflate(RADIUS, 6, RADIUS), ItemEntity::isAlive)) {
            // Only what can go back through an ordinary deposit. The rest stays for the general pickup.
            if (tried.contains(drop.getUUID()) || !thrown.containsKey(MenuActions.read(drop.getItem()).id()) || !Salvage.unclaimed(drop)
                    || tasks.claims().salvage.protectedDrop(drop) || drop.isInLava() || drop.isOnFire() || !Recovery.visible(p, drop)
                    || !MenuActions.hasRoom(p, drop.getItem().copyWithCount(1)) || !tasks.claims().salvage.safe(p, drop)) continue;
            double d = p.distanceToSqr(drop);
            if (d < distance) {
                distance = d;
                best = drop;
            }
        }
        return best;
    }

    private Outcome end() {
        Olympus.LOG.info("event=chest_rescue at={} visits={} left={}", box.toShortString(), visits, thrown);
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return "saving what was in the broken chest at " + box.toShortString(); }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
    }
}
