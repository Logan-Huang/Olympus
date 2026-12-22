package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NetherRules.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.piglin.AbstractPiglin;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Nether jobs' own fight. Raise the shield toward a blaze about to fire, a charging ghast or an incoming
 * fireball; strike with a charged sword in reach; draw the bow at range between volleys. Only what the agent
 * can see: poses, projectiles and positions, never a mob's AI target. Neutral piglins are never attacked.
 */
final class NetherFight {
    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    private static final EntityTypeTest<Entity, Projectile> SHOTS = EntityTypeTest.forClass(Projectile.class);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING = EntityTypeTest.forClass(LivingEntity.class);
    private static final List<Item> WEAPONS = List.of(Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE, Items.STONE_SWORD, Items.COPPER_SWORD,
            Items.STONE_AXE, Items.GOLDEN_SWORD, Items.WOODEN_SWORD);
    static final double SIGHT = 24;
    /** Within this many blocks a blaze's volley is blocked by its glow, not by watching the fireballs. */
    static final double CLOSE = 6.5;
    private static final double ARROW_SPEED = 3.0;

    private final Map<Integer, Integer> charging = new HashMap<>();
    private Mob target;
    private Vec3 seenAt;
    private Vec3 drift = Vec3.ZERO;
    private int now;
    private boolean shielding, drawing;
    private int shots, strikes, blocks;
    private String detail = "watching for hostiles";

    String detail() { return detail; }
    int shots() { return shots; }
    int strikes() { return strikes; }
    int blocks() { return blocks; }

    /** Visible hostiles within sight range, nearest first. Neutral piglins and calm endermen are not hostile. */
    static List<Mob> hostiles(EntityPlayerMPFake p, double range) {
        var found = new ArrayList<Mob>();
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(range), mob -> mob.isAlive() && mob instanceof Enemy
                && !mob.isInvisibleTo(p) && !neutral(p, mob) && mob.distanceToSqr(p) <= range * range, found, 12);
        found.sort(java.util.Comparator.comparingDouble(mob -> mob.distanceToSqr(p)));
        var seen = new ArrayList<Mob>();
        for (var mob : found) {
            if (seen.size() >= 8) break;
            if (p.hasLineOfSight(mob)) seen.add(mob);
        }
        return seen;
    }

    /** Piglins leave a gold-wearing player alone, and zombified piglins and endermen only answer provocation. */
    static boolean neutral(EntityPlayerMPFake p, Mob mob) {
        if (mob instanceof Enderman enderman) return !enderman.isCreepy();
        // An angry piglin or zombified piglin raises its arms. Read only that visible pose.
        if (mob instanceof ZombifiedPiglin || mob instanceof AbstractPiglin) return !mob.isAggressive();
        return false;
    }

    /** The position of a visible hostile shot about to pass through the body, or null. */
    static Vec3 incoming(EntityPlayerMPFake p) {
        var flying = new ArrayList<Projectile>(6);
        p.level().getEntities(SHOTS, p.getBoundingBox().inflate(20, 12, 20),
                shot -> shot.isAlive() && !(shot.getOwner() instanceof Player), flying, 8);
        var body = p.getBoundingBox().getCenter();
        for (var shot : flying) {
            if (shot instanceof SmallFireball && Potions.covered(p, Potions.Purpose.FIRE)) continue;
            var v = shot.getDeltaMovement();
            // Fireballs speed up toward about two blocks a tick: judge them at a block a tick so the shield is early.
            if (shot instanceof AbstractHurtingProjectile && v.lengthSqr() > 1e-4 && v.length() < 1)
                v = v.normalize();
            var path = CombatPlan.closest(shot.getX(), shot.getY(), shot.getZ(), v.x, v.y, v.z, shot.getGravity(),
                    body.x, body.y, body.z, 20);
            // A fireball that will pass a body width away is not blocked: the shield stays down for the bow.
            double near = shot instanceof AbstractHurtingProjectile ? 1.0 : 1.6;
            if (v.length() > 0.2 && path.distance() < near && path.ticks() > 0 && path.ticks() <= 18) return shot.position();
        }
        return null;
    }

    /** True while the fight holds the controls this tick. */
    boolean tick(EntityPlayerMPFake p) { return tick(p, false); }

    /** Leaving only raises the shield: no shots or strikes, and the walk goes on between blocks. */
    boolean tick(EntityPlayerMPFake p, boolean leaving) {
        now++;
        var hostiles = hostiles(p, SIGHT);
        var shot = incoming(p);
        charging.keySet().removeIf(id -> hostiles.stream().noneMatch(mob -> mob.getId() == id));
        Vec3 due = shot;
        int toVolley = 60;
        for (var mob : hostiles) {
            if (mob instanceof Blaze blaze) {
                // A charging blaze glows: vanilla reports the glow as burning.
                if (blaze.isOnFire()) charging.putIfAbsent(blaze.getId(), now);
                else charging.remove(blaze.getId());
                Integer since = charging.get(blaze.getId());
                int age = since == null ? -1 : now - since;
                // A near blaze's fireball arrives too soon to react to in flight: shield through its volley.
                // A far one is watched in flight instead, so a crowd of blazes cannot hold the shield up forever.
                if (blaze.distanceToSqr(p) > CLOSE * CLOSE || Potions.covered(p, Potions.Purpose.FIRE)) continue;
                toVolley = Math.min(toVolley, NetherRules.ticksToVolley(age));
                if (since != null && NetherRules.volley(age) && due == null) due = blaze.getEyePosition();
            } else if (mob instanceof Ghast ghast && ghast.isCharging() && due == null) {
                due = ghast.getEyePosition();
                toVolley = 0;
            }
        }
        if (hostiles.isEmpty() && shot == null) {
            stand(p);
            target = null;
            detail = "no hostiles in sight";
            return false;
        }
        choose(p, hostiles);
        boolean inReach = target != null && p.isWithinEntityInteractionRange(target, 0) && p.hasLineOfSight(target);
        boolean charged = p.getAttackStrengthScale(0.5f) >= 0.95f;
        boolean closeMelee = target != null && !(target instanceof Ghast) && p.distanceToSqr(target) < 3.6 * 3.6;
        int launcher = launcher(p);
        boolean clear = target != null && launcher >= 0 && clearShot(p, target);
        var action = NetherRules.choose(due != null, inReach, charged, closeMelee, launcher >= 0, clear, toVolley);
        if (drawing && action == Action.WAIT && target != null && clear) action = Action.SHOOT;
        if (leaving && action != Action.SHIELD) {
            stand(p);
            return false;
        }
        switch (action) {
            case SHIELD -> {
                var source = due != null ? due : target.getEyePosition();
                if (!shield(p, source)) {
                    // No shield to raise: a leaving agent keeps walking, a fighting one answers with its weapon.
                    if (leaving) {
                        stand(p);
                        return false;
                    }
                    if (target != null && inReach && charged) strike(p);
                    else if (target != null && clear) shoot(p, launcher);
                    else {
                        detail = "no shield to raise against " + name(target);
                        face(p, source);
                    }
                }
            }
            case STRIKE -> strike(p);
            case SHOOT -> shoot(p, launcher);
            case WAIT -> {
                lowerShield(p);
                lowerBow(p);
                if (target != null) face(p, target.getEyePosition());
                detail = target == null ? "watching" : "watching a " + name(target);
            }
        }
        return true;
    }

    private void choose(EntityPlayerMPFake p, List<Mob> hostiles) {
        Mob best = null;
        double score = Double.MAX_VALUE;
        for (var mob : hostiles) {
            if (mob instanceof Ghast && mob.distanceToSqr(p) > 40 * 40) continue;
            // Wither skeletons wither on every hit: kill them first while they are still at range.
            double s = mob.distanceToSqr(p) * (mob instanceof WitherSkeleton ? 0.5 : mob instanceof Blaze ? 0.8 : 1);
            if (mob == target) s *= 0.7;
            if (s < score) {
                score = s;
                best = mob;
            }
        }
        if (best != target) {
            seenAt = null;
            drift = Vec3.ZERO;
        }
        target = best == null && !hostiles.isEmpty() ? hostiles.getFirst() : best;
        if (target != null) {
            var position = target.position();
            if (seenAt != null) drift = drift.scale(0.5).add(position.subtract(seenAt).scale(0.5));
            seenAt = position;
        }
    }

    private boolean shield(EntityPlayerMPFake p, Vec3 source) {
        lowerBow(p);
        if (!Equipment.guardHand(p) || p.getCooldowns().isOnCooldown(p.getOffhandItem())) return false;
        Survival.inputs(p).stopMovement();
        face(p, source);
        if (!p.isUsingItem() || !p.getUseItem().is(Items.SHIELD)) {
            p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, p.getYRot(), p.getXRot()));
            if (p.isUsingItem() && p.getUseItem().is(Items.SHIELD)) blocks++;
        }
        shielding = p.isUsingItem() && p.getUseItem().is(Items.SHIELD);
        detail = "shielding against a " + (target == null ? "shot" : name(target));
        return shielding;
    }

    private void strike(EntityPlayerMPFake p) {
        lowerShield(p);
        lowerBow(p);
        int weapon = weapon(p);
        if (weapon >= 0 && weapon != p.getInventory().getSelectedSlot() && !Craft.select(p, weapon)) return;
        if (EntityReach.aim(p, target) == null) {
            face(p, target.getBoundingBox().getCenter());
            detail = "closing on a " + name(target);
            return;
        }
        if (MeleeDefense.strike(p, target)) strikes++;
        detail = "striking a " + name(target);
    }

    private void shoot(EntityPlayerMPFake p, int slot) {
        lowerShield(p);
        if (slot < 0) return;
        if (slot != p.getInventory().getSelectedSlot()) {
            drawing = false;
            Craft.select(p, slot);
            return;
        }
        Survival.inputs(p).stopMovement();
        var aim = aim(p);
        if (aim == null) {
            lowerBow(p);
            return;
        }
        Survival.inputs(p).look(Heading.turn(p.getYRot(), aim[0], 30), Heading.turn(p.getXRot(), aim[1], 30));
        p.setYHeadRot(p.getYRot());
        boolean aimed = Math.abs(Heading.difference(aim[0], p.getYRot())) < 1.2 && Math.abs(aim[1] - p.getXRot()) < 1.2;
        detail = "shooting at a " + name(target);
        if (!drawing || !p.isUsingItem() || !p.getUseItem().is(Items.BOW)) {
            p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
            drawing = p.isUsingItem() && p.getUseItem().is(Items.BOW);
            return;
        }
        if (p.getTicksUsingItem() >= 20 && aimed && clearShot(p, target)) {
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
            drawing = false;
            shots++;
        } else if (p.getTicksUsingItem() > 80) lowerBow(p);
    }

    private float[] aim(EntityPlayerMPFake p) {
        var origin = new Vec3(p.getX(), p.getEyeY() - 0.1, p.getZ());
        var center = target.getBoundingBox().getCenter();
        var point = center;
        double elevation = 0;
        for (int pass = 0; pass < 2; pass++) {
            var delta = point.subtract(origin);
            elevation = CombatPlan.elevation(delta.horizontalDistance(), delta.y, ARROW_SPEED, 0.05, 0.99);
            if (Double.isNaN(elevation)) return null;
            int flight = CombatPlan.flightTicks(delta.horizontalDistance(), elevation, ARROW_SPEED, 0.99);
            point = center.add(drift.scale(Math.min(flight, 20)));
        }
        var delta = point.subtract(origin);
        if (delta.horizontalDistance() > 32) return null;
        return new float[]{(float) Math.toDegrees(Math.atan2(-delta.x, delta.z)), (float) -Math.toDegrees(elevation)};
    }

    /** No block and no other creature but a hostile on the line, so a miss never angers a neutral mob. */
    static boolean clearShot(EntityPlayerMPFake p, Mob target) {
        var eye = p.getEyePosition();
        var point = target.getBoundingBox().getCenter();
        var hit = p.level().clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS) return false;
        var near = new ArrayList<LivingEntity>(1);
        p.level().getEntities(LIVING, new AABB(eye, point).inflate(1.5),
                other -> other != p && other != target && other.isAlive()
                        && !(other instanceof Enemy && other instanceof Mob mob && !neutral(p, mob))
                        && other.getBoundingBox().inflate(0.8).clip(eye, point).isPresent(), near, 1);
        return near.isEmpty();
    }

    private static int launcher(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.is(Items.BOW) && FieldTools.usable(stack) && !p.getProjectile(stack).isEmpty()) return i;
        }
        return -1;
    }

    static int weapon(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        for (var item : WEAPONS) {
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
                var stack = inventory.getItem(i);
                if (stack.is(item) && FieldTools.usable(stack)) return i;
            }
        }
        return -1;
    }

    private static void face(EntityPlayerMPFake p, Vec3 point) {
        Navigator.face(p, point, 45f);
    }

    private void lowerShield(EntityPlayerMPFake p) {
        if (shielding && p.isUsingItem() && p.getUseItem().is(Items.SHIELD) && !p.isRemoved()) {
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        }
        shielding = false;
    }

    /** Lower a bow without loosing the arrow by changing the held slot, as a player would. */
    private void lowerBow(EntityPlayerMPFake p) {
        if (drawing && p.isUsingItem() && p.getUseItem().is(Items.BOW) && !p.isRemoved()) {
            int slot = p.getInventory().getSelectedSlot();
            if (Inventory.isHotbarSlot(slot))
                p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket((slot + 1) % 9));
        }
        drawing = false;
    }

    /** Release every held use: the shield comes down and a half-drawn bow is put away. */
    void stand(EntityPlayerMPFake p) {
        lowerBow(p);
        lowerShield(p);
    }

    private static String name(Entity mob) {
        return mob == null ? "shot" : mob.getType().getDescription().getString().toLowerCase(java.util.Locale.ROOT);
    }
}
