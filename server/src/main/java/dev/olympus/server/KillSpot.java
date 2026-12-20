package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

/**
 * Finishes mobs in a farm's kill cell from its stand, as a player would at an XP farm window. Each
 * swing is a vanilla attack after the agent turns to a point on the mob it can see through the gap.
 * It never targets a mob outside the kill cell and gives up rather than leave the stand while hurt.
 */
final class KillSpot implements Skill {
    /** Five minutes per session. The owner starts another one. */
    static final int SESSION = 20 * 60 * 5;
    private static final double[] HEIGHTS = {0.05, 0.12, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9};
    private static final double[] ACROSS = {0.5, 0.25, 0.75};

    private final BlockPos stand;
    private final AABB cell;
    private final int limit;
    private final Navigator route = new Navigator();
    private Mob target;
    private int ticks;
    private int walking;
    private int kills;
    private int swings;
    private int startXp = -1;
    private Outcome outcome = Outcome.RUNNING;
    private String detail = "Heading to the kill window";

    KillSpot(BlockPos stand, BlockPos kill, int limit) {
        this.stand = stand.immutable();
        // Mobs stand on a slab in the cell below the marked kill cell.
        this.cell = new AABB(kill.getX(), kill.getY() - 0.5, kill.getZ(), kill.getX() + 1, kill.getY() + 2, kill.getZ() + 1);
        this.limit = Math.max(20, Math.min(SESSION, limit));
    }

    @Override
    public Outcome tick(EntityPlayerMPFake p) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (startXp < 0) startXp = p.totalExperience;
        if (!p.isAlive() || p.getHealth() <= 8) return end(p, Outcome.FAILED, "Too hurt to keep farming");
        if (p.getFoodData().getFoodLevel() <= 6) return end(p, Outcome.FAILED, "Too hungry to keep farming");
        if (p.isInLiquid() || p.isOnFire() || !Protection.permits(p, stand)) return end(p, Outcome.FAILED, "Unsafe at the kill window");
        var goal = Vec3.atBottomCenterOf(stand);
        if (!p.blockPosition().equals(stand) || p.position().horizontal().distanceTo(goal.horizontal()) > 0.4) {
            if (++walking > 600 || p.position().distanceTo(goal) > 24) return end(p, Outcome.FAILED, "Cannot reach the kill window");
            var step = route.tick(p, goal, 0.3);
            if (step == Navigator.Result.WALKING) return Outcome.RUNNING;
            route.stop(p);
            if (!p.blockPosition().equals(stand)) return end(p, Outcome.FAILED, "Cannot reach the kill window");
        }
        if (++ticks > limit) return end(p, Outcome.SUCCESS, null);
        if (target == null || !target.isAlive() || !cell.intersects(target.getBoundingBox())) target = pick(p);
        if (target == null) {
            detail = status("Waiting for mobs");
            return Outcome.RUNNING;
        }
        int slot = MeleeDefense.defenseWeapon(p, target);
        if (slot >= 0 && slot != p.getInventory().getSelectedSlot() && !p.getInventory().getItem(slot).isEmpty()) {
            Craft.select(p, slot);
            return Outcome.RUNNING;
        }
        if (p.getAttackStrengthScale(0.5F) < 0.95F) return Outcome.RUNNING;
        var contact = aim(p, target);
        if (contact == null) {
            detail = status("No clear swing through the window");
            return Outcome.RUNNING;
        }
        swings++;
        if (MeleeDefense.strike(p, target) && target.isDeadOrDying()) {
            kills++;
            target = null;
        }
        detail = status("Finishing mobs");
        return Outcome.RUNNING;
    }

    private Mob pick(EntityPlayerMPFake p) {
        return p.level().getEntitiesOfClass(Mob.class, cell, m -> m.isAlive() && m instanceof Enemy && !m.isInvisible())
                .stream().min(Comparator.comparingDouble(Mob::getHealth)).orElse(null);
    }

    /**
     * A point on the mob's box that the agent's own eye reaches without a block in between, within
     * reach. The agent turns to it. Null when the window hides the whole mob.
     */
    static Vec3 aim(EntityPlayerMPFake p, Mob target) {
        if (!target.isAlive() || !target.isPickable() || target.isInvisibleTo(p) || !p.isWithinEntityInteractionRange(target, 0))
            return null;
        var eye = p.getEyePosition();
        var box = target.getBoundingBox();
        double reach = Math.min(3, p.entityInteractionRange());
        for (double height : HEIGHTS) for (double across : ACROSS) {
            var point = new Vec3(Mth.lerp(across, box.minX, box.maxX), Mth.lerp(height, box.minY, box.maxY),
                    Mth.lerp(across, box.minZ, box.maxZ));
            var direction = point.subtract(eye).normalize();
            var contact = box.clip(eye, eye.add(direction.scale(reach))).orElse(null);
            if (contact == null) continue;
            var ray = Sight.ray(p, contact, 4);
            if (ray == null || ray.getType() != HitResult.Type.MISS) continue;
            Survival.inputs(p).lookAt(contact);
            p.setYHeadRot(p.getYRot());
            return contact;
        }
        return null;
    }

    private String status(String doing) {
        return doing + " · " + kills + (kills == 1 ? " kill" : " kills") + " · " + swings + " swings";
    }

    private Outcome end(EntityPlayerMPFake p, Outcome result, String reason) {
        route.stop(p);
        Survival.inputs(p).stopAll();
        int gained = startXp < 0 ? 0 : p.totalExperience - startXp;
        detail = (reason == null ? "Kill window session over" : reason) + " · " + kills + (kills == 1 ? " kill" : " kills")
                + " · " + gained + " experience";
        Olympus.LOG.info("event=kill_window agent={} outcome={} kills={} swings={} xp={}", p.getScoreboardName(),
                "Stopped".equals(reason) ? "STOPPED" : result, kills, swings, gained);
        return outcome = result;
    }

    int kills() { return kills; }

    @Override public String detail() { return detail; }

    @Override
    public void stop(EntityPlayerMPFake p) {
        if (outcome == Outcome.RUNNING) end(p, Outcome.FAILED, "Stopped");
    }
}
