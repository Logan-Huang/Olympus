package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/**
 * Explicit End order. Shoot from current footing, dodging breath only on observed End stone.
 * A new shot requires a fresh sight line, an unobstructed ballistic arc,
 * permission at both ends and a clear blast radius. Never mine a cage or force a blast.
 */
final class DragonCrystals implements Skill {
    private record Aim(float yaw, float pitch, int flight) {}
    private static final int MAX_ATTEMPTS = 4, MAX_SHOTS = 24;
    private final Set<Integer> skipped = new HashSet<>();
    private final DragonRules.Footing footing = new DragonRules.Footing();
    private final DragonDodge dodge = new DragonDodge();
    private final Claims claims;
    private EndCrystal target;
    private AbstractArrow arrow;
    private int attempts, shots, broken, ticks, wait;
    private boolean drawing;
    private String detail = "looking for exposed End crystals";

    DragonCrystals(Claims claims) { this.claims = claims; }

    static int bow(EntityPlayerMPFake p) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(Items.BOW) && FieldTools.usable(stack) && !p.getProjectile(stack).isEmpty()) return i;
        }
        return -1;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 1200) return finish("time limit");
        if (p.level().dimension() != Level.END) return finish("I need to be in the End");
        var stance = footing.check(p.onGround(), p.getHealth());
        if (stance == DragonRules.Footing.State.LOST || p.isInLiquid()
                || p.containerMenu != p.inventoryMenu || !Protection.permits(p, p.blockPosition()))
            return finish("I lost safe footing or need to recover");
        Survival.inputs(p).stopMovement();
        var escape = stance == DragonRules.Footing.State.READY ? dodge.tick(p) : DragonDodge.Result.CLEAR;
        if (escape == DragonDodge.Result.UNSAFE) return finish("I can't see a safe way out of dragon breath");
        if (escape == DragonDodge.Result.MOVING) {
            cancel(p);
            detail = "getting clear of dragon breath";
            if (wait <= 0) return Outcome.RUNNING;
        }
        if (wait > 0) {
            wait--;
            // Count only a killed entity after an observed shot reached its location.
            // Unloading a chunk, cancelling a draw and losing sight never earn credit.
            if (!target.isAlive()) {
                if (target.getRemovalReason() == Entity.RemovalReason.KILLED && arrow != null
                        && arrow.position().distanceToSqr(target.getBoundingBox().getCenter()) < 25) {
                    broken++;
                    Olympus.LOG.info("event=end_crystal stage=destroyed agent={} count={} shots={}",
                            p.getScoreboardName(), broken, shots);
                }
                reset();
            } else if (wait == 0 && attempts >= MAX_ATTEMPTS) skip();
            return Outcome.RUNNING;
        }
        if (stance == DragonRules.Footing.State.WAIT) {
            cancel(p);
            detail = "recovering my footing before drawing again";
            return Outcome.RUNNING;
        }
        if (shots >= MAX_SHOTS) return finish("shot limit reached");
        if (target == null) {
            if (skipped.size() >= 16) return finish("no more safe targets here");
            // Limit the number of line-of-sight tests even on a player-built crystal farm.
            var found = new ArrayList<EndCrystal>(12);
            p.level().getEntities(EntityTypeTest.forClass(EndCrystal.class), p.getBoundingBox().inflate(64),
                    c -> c.isAlive() && !skipped.contains(c.getId()) && DragonRules.safeRange(c.distanceTo(p)), found, 12);
            found.removeIf(c -> visiblePoint(p, c) == null);
            if (found.isEmpty()) return finish("no more clear shots from here");
            target = found.stream().min(Comparator.comparingDouble(c -> c.distanceToSqr(p))).orElseThrow();
        }
        var facing = visiblePoint(p, target);
        if (facing == null) {
            cancel(p);
            skip();
            return Outcome.RUNNING;
        }
        Navigator.face(p, facing, 45f);
        if (drawing) {
            if (!p.isUsingItem() || !p.getUseItem().is(Items.BOW)) return finish("bow draw interrupted");
            if (p.getTicksUsingItem() < 20) return Outcome.RUNNING;
        } else {
            if (p.isUsingItem()) return finish("hands busy");
            int slot = bow(p);
            if (slot < 0) return finish("I need a bow and arrows");
            if (slot != p.getInventory().getSelectedSlot() && !Craft.select(p, slot)) return finish("could not ready the bow");
        }
        var aim = aim(p, target, facing);
        if (aim == null) {
            cancel(p);
            skip();
            return Outcome.RUNNING;
        }
        if (!drawing) {
            p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
            drawing = p.isUsingItem() && p.getUseItem().is(Items.BOW);
            if (!drawing) return finish("could not draw the bow");
            detail = "drawing on an exposed End crystal";
            return Outcome.RUNNING;
        }
        Survival.inputs(p).look(aim.yaw(), aim.pitch());
        p.setYHeadRot(p.getYRot());
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        drawing = false;
        var launched = new ArrayList<AbstractArrow>(1);
        p.level().getEntities(EntityTypeTest.forClass(AbstractArrow.class), p.getBoundingBox().inflate(2),
                a -> a.getOwner() == p && a.tickCount == 0 && a.getDeltaMovement().length() > 2, launched, 1);
        if (launched.isEmpty()) return finish("could not verify the shot");
        arrow = launched.getFirst();
        shots++;
        attempts++;
        wait = aim.flight() + 8;
        detail = "watching the arrow, " + broken + " crystals down";
        return Outcome.RUNNING;
    }

    private static Vec3 visiblePoint(EntityPlayerMPFake p, EndCrystal crystal) {
        if (!crystal.isAlive() || crystal.getBeamTarget() != null) return null;
        var center = crystal.getBoundingBox().getCenter();
        if (clear(p, p.getEyePosition(), center)) return center;
        // A tall pillar can hide the center while the upper half is exposed.
        var upper = center.add(0, crystal.getBbHeight() * 0.28, 0);
        return clear(p, p.getEyePosition(), upper) ? upper : null;
    }

    private static boolean clear(EntityPlayerMPFake p, Vec3 from, Vec3 to) {
        return p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p))
                .getType() == HitResult.Type.MISS;
    }

    private boolean safeBlast(EntityPlayerMPFake p, EndCrystal c) {
        var pos = c.blockPosition();
        if (!DragonRules.safeRange(c.distanceTo(p)) || !Protection.permits(p, pos) || claims.building(pos)
                || claims.inYard(pos)) return false;
        var zone = c.getBoundingBox().inflate(DragonRules.STANDOFF_MIN);
        String dimension = p.level().dimension().identifier().toString();
        for (var area : Protection.areas()) {
            if (area.dimension().equals(dimension) && zone.intersects(area.minX(), area.minY(), area.minZ(),
                    area.maxX() + 1.0, area.maxY() + 1.0, area.maxZ() + 1.0)) return false;
        }
        var atRisk = new ArrayList<Entity>(1);
        p.level().getEntities(EntityTypeTest.forClass(Entity.class), zone, e -> e != p && e != c
                && (e instanceof Player || e instanceof EndCrystal || e instanceof TamableAnimal), atRisk, 1);
        return atRisk.isEmpty();
    }

    /** Check every tick-length segment of the arrow's flight before both drawing and releasing. */
    private Aim aim(EntityPlayerMPFake p, EndCrystal c, Vec3 end) {
        if (!safeBlast(p, c)) return null;
        var muzzle = p.getEyePosition().add(0, -DragonRules.MUZZLE_DROP, 0);
        var delta = end.subtract(muzzle);
        double range = delta.horizontalDistance();
        if (range < 1) return null;
        double elevation = DragonRules.elevation(range, delta.y);
        if (!Double.isFinite(elevation)) return null;
        int flight = DragonRules.flightTicks(range, elevation);
        if (flight < 1 || flight > 40) return null;
        var lane = new ArrayList<LivingEntity>();
        var envelope = new AABB(muzzle, end).inflate(2, 16, 2);
        p.level().getEntities(EntityTypeTest.forClass(LivingEntity.class), envelope,
                mob -> mob != p && mob.isAlive(), lane, 33);
        if (lane.size() > 32) return null;
        var avoid = new ArrayList<AABB>();
        for (var mob : lane) avoid.add(mob.getBoundingBox().inflate(1.1));
        for (var area : Protection.areas()) {
            if (!area.dimension().equals(p.level().dimension().identifier().toString())) continue;
            var areaBox = new AABB(area.minX(), area.minY(), area.minZ(),
                    area.maxX() + 1.0, area.maxY() + 1.0, area.maxZ() + 1.0).inflate(1.1);
            if (envelope.intersects(areaBox)) avoid.add(areaBox);
        }
        var from = muzzle;
        for (int i = 1; i <= flight; i++) {
            double ratio = (double) i / flight;
            var to = muzzle.add(delta.x * ratio, DragonRules.heightAt(range * ratio, elevation), delta.z * ratio);
            if (!clear(p, from, to)) return null;
            var segment = new AABB(from, to);
            for (var box : avoid) if (box.intersects(segment)) return null;
            from = to;
        }
        return new Aim((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)), (float) -Math.toDegrees(elevation), flight);
    }

    private void skip() {
        skipped.add(target.getId());
        reset();
    }

    private void reset() {
        target = null;
        arrow = null;
        attempts = wait = 0;
    }

    private Outcome finish(String why) {
        detail = broken + " End crystals destroyed in " + shots + " shots, " + why;
        return broken > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    private void cancel(EntityPlayerMPFake p) {
        if (drawing && p.isUsingItem() && p.getUseItem().is(Items.BOW) && !p.isRemoved()) {
            int slot = p.getInventory().getSelectedSlot();
            if (Inventory.isHotbarSlot(slot))
                p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket((slot + 1) % 9));
        }
        drawing = false;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        cancel(p);
        Survival.inputs(p).stopMovement();
    }
    @Override public String detail() { return detail; }
    @Override public int step() { return wait > 0 ? 2 : drawing ? 1 : 0; }
}
