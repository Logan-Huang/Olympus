package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.skeleton.Bogged;
import net.minecraft.world.entity.monster.skeleton.Parched;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.skeleton.Stray;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.spider.CaveSpider;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Hold ground against visible hostiles. A lone attacking pillager allows one short advance.
 * Every swing needs fresh reach and a full charge. */
final class MeleeDefense {
    enum Result { WAIT, HIT, BLOCKED }
    private static final List<Item> AXES = List.of(Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
            Items.STONE_AXE, Items.COPPER_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE);
    private static final List<Item> SWORDS = List.of(Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.COPPER_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING = EntityTypeTest.forClass(LivingEntity.class);
    private int answered;
    private UUID lastSeen;
    private Vec3 previous;
    private Mob guard;
    private Mob closeThreat;
    private int pursuitUntil = -1;
    private Mob diver;
    private int guardUntil;
    private Mob challenge;
    private int expires;
    private boolean jumped;
    private int recoverUntil;
    private boolean steppingBack;
    private boolean advancing;
    private UUID patrol;
    private Vec3 patrolStart;
    private Vec3 shotFrom;
    private int patrolUntil;
    private int steps;
    private boolean alone;

    MeleeDefense(EntityPlayerMPFake player) {
        // Do not answer a stale hit after stop/resume or a dimension change.
        answered = player.getLastHurtByMobTimestamp();
    }

    /** Prior observations, never a mob's hidden AI target, determine whether it is advancing. */
    void observe(EntityPlayerMPFake player, Mob mob, boolean alone) {
        this.alone = alone;
        var prior = closeThreat;
        closeThreat = null;
        diver = null;
        if (mob == null || !visibleHostile(player, mob)) {
            lastSeen = null;
            guard = null;
            return;
        }
        // Keep only the nearest visible melee pursuer for a defensive hit during an escape.
        // visibleHostile already requires a spider to be aggressive or to have struck this player.
        if (mob.getType() == EntityTypes.ZOMBIE || mob.getType() == EntityTypes.HUSK
                || mob.getType() == EntityTypes.DROWNED || spider(mob))
            closeThreat = mob;
        if (RangedCover.phantom(mob)) diver = mob;
        var here = player.position();
        var pos = mob.position();
        // Standing nearby when play resumes isn't a fresh hit. A wounded
        // player may also push a new hostile back on first contact.
        // Compare both observations to the same player position so our
        // own motion can't authorize a swing at a stationary mob.
        if (prior != closeThreat) pursuitUntil = -1;
        if (closeThreat != null && (newlyHurt(player) && player.getLastHurtByMob() == mob
                || prior != mob && player.getHealth() <= 8 && player.getLastHurtByMob() != mob
                || prior == mob && previous != null && pos.distanceTo(here) + 0.045 < previous.distanceTo(here)))
            pursuitUntil = player.tickCount + 12;
        boolean first = !mob.getUUID().equals(lastSeen);
        if (RangedCover.pillager(mob)) {
            guard = null;
            if (player.distanceToSqr(mob) <= 25 && RangedCover.attacking(player, mob, newlyHurt(player))) {
                if (player.tickCount >= patrolUntil || !mob.getUUID().equals(patrol)) {
                    patrol = mob.getUUID();
                    patrolStart = here;
                    patrolUntil = player.tickCount + 100;
                    steps = 0;
                }
                if (challenge == null) {
                    shotFrom = pos;
                    engage(player, mob);
                }
            }
            lastSeen = mob.getUUID();
            previous = pos;
            return;
        }
        // Brace briefly to observe its direction before fleeing. Do not chase a departing mob.
        if (RangedCover.threat(mob) && player.distanceToSqr(mob) > 9) {
            guard = null;
        } else if (first || pos.distanceTo(here) + 0.045 < previous.distanceTo(here)) {
            guard = mob;
            guardUntil = player.tickCount + 12;
        }
        if (challenge == null && !first && (ThreatMemory.closing(previous.x, previous.z, pos.x, pos.z, here.x, here.z)
                || RangedCover.phantom(mob) && CoverGeometry.diving(previous.y, pos.y, player.distanceToSqr(mob)))) {
            engage(player, mob);
        }
        lastSeen = mob.getUUID();
        previous = pos;
    }

    private void engage(EntityPlayerMPFake player, Mob mob) {
        challenge = mob;
        expires = player.tickCount + 32;
        jumped = false;
    }

    boolean newlyHurt(EntityPlayerMPFake player) { return answered != player.getLastHurtByMobTimestamp(); }

    /** The armed fight in {@link Combat} already answered this exchange. Never replay it afterwards. */
    void acknowledge(EntityPlayerMPFake player) {
        answered = player.getLastHurtByMobTimestamp();
        challenge = null;
        guard = null;
    }

    /** Swapping on contact misses a swoop. Ready a weapon while walking
     * to a roof. The ordinary counter still checks bystanders at impact. */
    static void prepareForDive(EntityPlayerMPFake p) {
        if (p.isUsingItem() || p.containerMenu != p.inventoryMenu) return;
        int slot = weapon(p, false);
        if (slot < 0 || p.getInventory().getItem(slot).isEmpty()) slot = weapon(p, false, SWORDS);
        if (slot < 0 || p.getInventory().getItem(slot).isEmpty()) slot = Armory.spareStonePick(p);
        if (slot < 0) slot = weapon(p, true);
        if (slot >= 0 && slot != p.getInventory().getSelectedSlot()) Craft.select(p, slot);
    }

    Mob attacker(EntityPlayerMPFake player, boolean enabled) {
        if (advancing) {
            Survival.inputs(player).stopMovement();
            advancing = false;
        }
        int stamp = player.getLastHurtByMobTimestamp();
        // Do not chase a flier or trade blows on the ground. A wounded
        // worker can still meet an incoming swoop within ordinary reach.
        if (enabled && diver != null && !player.isUsingItem() && player.onGround()
                && player.containerMenu == player.inventoryMenu && player.getAttackStrengthScale(0) >= 1
                && visibleHostile(player, diver) && diver.hurtTime == 0
                && player.isWithinAttackRange(player.getMainHandItem(), diver.getBoundingBox(), 0)) {
            engage(player, diver);
            return diver;
        }
        if (!enabled || player.getHealth() <= 8 || player.getFoodData().getFoodLevel() <= 0) {
            challenge = null;
            lastSeen = null;
            guard = null;
            answered = stamp;
            return null;
        }
        if (stamp != answered) {
            answered = stamp;
            var source = player.getLastDamageSource(12);
            if (source != null && source.getDirectEntity() instanceof Mob mob
                    && source.getEntity() == mob && player.getLastHurtByMob() == mob && !RangedCover.pillager(mob)
                    && eligible(player, mob)
                    && challenge != mob) engage(player, mob);
        }
        if (challenge != null && (player.tickCount > expires || !eligible(player, challenge)
                && !canAdvance(player, challenge))) challenge = null;
        if (challenge == null && guard != null && player.tickCount <= guardUntil && visibleHostile(player, guard))
            return guard;
        return challenge;
    }

    /** Absorb one block of projectile knockback while tracking an existing exchange.
     * The initial five-block sighting range is unchanged. */
    boolean bracing() { return challenge != null && RangedCover.pillager(challenge); }

    private boolean canAdvance(EntityPlayerMPFake p, Mob mob) {
        return RangedCover.pillager(mob) && alone && mob.getUUID().equals(patrol)
                && p.tickCount < patrolUntil && steps < 16 && p.getHealth() >= 12
                && p.getFoodData().getFoodLevel() > 6 && !p.isMobilityRestricted() && !p.onClimbable()
                && !p.isInLiquid() && !p.isOnFire() && patrolStart.distanceToSqr(p.position()) < 2.6 * 2.6
                && (!p.onGround() || Math.abs(mob.getY() - p.getY()) < 0.7) && visibleHostile(p, mob)
                // A projectile can disappear immediately after impact. Retain the
                // witnessed shot until this counter expires, never chase a retreat.
                && challenge == mob && p.tickCount <= expires && mob.position().distanceToSqr(shotFrom) < 0.8;
    }

    private static boolean eligible(EntityPlayerMPFake player, Mob mob) {
        // An enderman hunt fights from its own roofed stance and never meets the target's eyes.
        return (player.distanceToSqr(mob) <= 9 || RangedCover.phantom(mob)
                && player.isWithinAttackRange(player.getMainHandItem(), mob.getBoundingBox(), 0))
                && visibleHostile(player, mob) && !EnderHunt.owns(player, mob);
    }

    static boolean spider(Mob mob) {
        return mob.getClass() == Spider.class && mob.getType() == EntityTypes.SPIDER
                || mob.getClass() == CaveSpider.class && mob.getType() == EntityTypes.CAVE_SPIDER;
    }

    // Use the synced aggression flag or the player's own fresh injury, never the mob's AI target.
    static boolean threateningSpider(EntityPlayerMPFake player, Mob mob) {
        if (mob.isAggressive()) return true;
        var hit = player.getLastDamageSource(12);
        return hit != null && hit.getDirectEntity() == mob && hit.getEntity() == mob
                && player.getLastHurtByMob() == mob;
    }

    private static boolean visibleHostile(EntityPlayerMPFake player, Mob mob) {
        if (mob.level() != player.level() || !mob.isAlive() || mob.isInvisible() || mob.hasCustomName()
                || mob.isPassenger() || mob.isVehicle() || mob.isLeashed() || player.isAlliedTo(mob)
                || !player.canAttack(mob) || !mob.isPickable()
                || player.distanceToSqr(mob) > (RangedCover.pillager(mob) ? 36 : 25)
                || !EntityReach.permitted(player, mob)
                || !player.level().getWorldBorder().isWithinBounds(mob.getBoundingBox())
                || !NavigationTerrain.loaded(player.level(), player.blockPosition(), mob.blockPosition())
                || !player.hasLineOfSight(mob)) return false;
        // Both the class and the registered identity must match. Do not generalize to Enemy,
        // which includes neutral mobs, or to subclasses supplied by other mods.
        return (mob.getClass() == Zombie.class && mob.getType() == EntityTypes.ZOMBIE)
                || (mob.getClass() == Husk.class && mob.getType() == EntityTypes.HUSK)
                || (mob.getClass() == Drowned.class && mob.getType() == EntityTypes.DROWNED)
                || spider(mob) && threateningSpider(player, mob)
                || RangedCover.phantom(mob)
                || RangedCover.pillager(mob) && RangedCover.threat(mob)
                || (mob.getClass() == Parched.class && mob.getType() == EntityTypes.PARCHED)
                || (mob.getClass() == Bogged.class && mob.getType() == EntityTypes.BOGGED)
                || (mob.getClass() == Skeleton.class && mob.getType() == EntityTypes.SKELETON)
                || (mob.getClass() == Stray.class && mob.getType() == EntityTypes.STRAY)
                || (mob.getClass() == WitherSkeleton.class && mob.getType() == EntityTypes.WITHER_SKELETON);
    }

    /** Start charging before the visible pursuer reaches us. Never chase
     * when too hungry or wounded to start an ordinary fight. */
    Mob pinnedTarget(EntityPlayerMPFake p) {
        var mob = closeThreat;
        if (mob == null || p.tickCount > pursuitUntil || p.containerMenu != p.inventoryMenu
                || !p.onGround() || !visibleHostile(p, mob)) return null;
        int slot = counterWeapon(p, mob);
        if (slot < 0) return null;
        if (slot != p.getInventory().getSelectedSlot()) {
            Craft.select(p, slot);
            return null;
        }
        var held = p.getMainHandItem();
        return mob.hurtTime == 0 && p.getAttackStrengthScale(0) >= 1 && !p.cannotAttackWithItem(held, 0)
                && p.isWithinAttackRange(held, mob.getBoundingBox(), 0)
                && EntityReach.aim(p, mob) != null ? mob : null;
    }

    Result counter(EntityPlayerMPFake player, Mob mob) {
        if (steppingBack) {
            Survival.inputs(player).stopMovement();
            steppingBack = false;
        }
        if (player.isUsingItem() || player.containerMenu != player.inventoryMenu) return disengage();
        int slot = counterWeapon(player, mob);
        if (slot < 0) return disengage();
        if (slot != player.getInventory().getSelectedSlot()) {
            if (!Craft.select(player, slot)) return disengage();
            return Result.WAIT;
        }
        if (RangedCover.pillager(mob) && player.distanceToSqr(mob) > 9) {
            if (player.getMainHandItem().isEmpty() || !canAdvance(player, mob)) return disengage();
            if (!player.onGround() || !Navigator.face(player, mob.getBoundingBox().getCenter(), 48f)) return Result.WAIT;
            var toward = mob.position().subtract(player.position()).horizontal().normalize();
            if (!footing(player, toward)) return disengage();
            Survival.inputs(player).setForward(0.92f);
            advancing = true;
            if (++steps == 1) Olympus.LOG.info("event=patrol_step agent={} distance={}",
                    player.getScoreboardName(), player.distanceTo(mob));
            return Result.WAIT;
        }
        if (player.tickCount < recoverUntil && player.getAttackStrengthScale(0) < 0.91f
                && player.onGround() && !jumped && !RangedCover.threat(mob)
                && player.distanceToSqr(mob) < 3.6 * 3.6 && canBackUp(player, mob)) {
            // Keep the opponent in view while the weapon recharges. Recheck the exit on every step.
            var input = Survival.inputs(player);
            input.lookAt(mob.getBoundingBox().getCenter());
            input.setForward(-0.84f);
            player.setYHeadRot(player.getYRot());
            steppingBack = true;
            return Result.WAIT;
        }
        if (!Navigator.face(player, mob.getBoundingBox().getCenter(), RangedCover.phantom(mob) ? 120f : 48f)
                || challenge != mob)
            return Result.WAIT;
        var held = player.getMainHandItem();
        if (player.getAttackStrengthScale(0) < 1 || player.cannotAttackWithItem(held, 0) || mob.hurtTime > 0)
            return Result.WAIT;
        if (!eligible(player, mob)) return disengage();
        if (!player.isWithinAttackRange(held, mob.getBoundingBox(), 0) || EntityReach.aim(player, mob) == null)
            return jumped && !player.onGround() ? Result.WAIT : disengage();
        if (player.onGround() && !jumped && canJump(player, mob)) {
            jumped = true;
            Survival.inputs(player).stopMovement().start(ActionType.JUMP, Action.once());
            return Result.WAIT;
        }
        // A low attacker can leave reach before knockback peaks. Use the charged hit now
        // on that direct attacker. Voluntary jumps still wait for the falling window.
        boolean knockedBack = !jumped && spider(mob) && player.hurtTime > 0 && player.getLastHurtByMob() == mob;
        if (!knockedBack && !player.onGround() && (player.fallDistance <= 0 || player.getDeltaMovement().y >= 0))
            return Result.WAIT;
        challenge = null;
        guard = null;
        if (!strike(player, mob)) return Result.BLOCKED;
        recoverUntil = player.tickCount + 30;
        if (mob.isAlive() && !RangedCover.threat(mob)) {
            guard = mob;
            guardUntil = player.tickCount + 9;
        }
        jumped = false;
        return Result.HIT;
    }

    /** Both counters have already checked first contact, reach and cooldown this tick. */
    static boolean strike(EntityPlayerMPFake player, Mob mob) {
        int before = mob.hurtTime;
        player.connection.handleAttack(new ServerboundAttackPacket(mob.getId()));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        var damage = mob.getLastDamageSource(0);
        return damage != null && damage.getDirectEntity() == player && (mob.hurtTime > before || !mob.isAlive());
    }

    private static boolean canBackUp(EntityPlayerMPFake player, Mob mob) {
        return footing(player, player.position().subtract(mob.position()).horizontal().normalize());
    }

    static boolean footing(EntityPlayerMPFake player, Vec3 heading) {
        if (heading.lengthSqr() < 0.99) return false;
        var terrain = new NavigationTerrain(player).lavaMargin();
        // A diagonal dodge can clip a ledge between two point samples. Sweep the
        // full body through the next step and its braking room, just as for walking.
        var step = heading.scale(1.15);
        if (!player.level().getWorldBorder().isWithinBounds(player.getBoundingBox().expandTowards(step))) return false;
        for (var cell : Sweep.cells(player.getX(), player.getZ(), step.x, step.z, 0.32)) {
            var floor = terrain.at(cell);
            if (!floor.usable() || Math.abs(floor.y() - player.getY()) > 0.05
                    || !Protection.canWalk(player, new net.minecraft.core.BlockPos(cell.x(), player.getBlockY(), cell.z())))
                return false;
        }
        return true;
    }

    private Result disengage() {
        challenge = null;
        guard = null;
        return Result.BLOCKED;
    }

    static boolean canJump(EntityPlayerMPFake player, net.minecraft.world.entity.LivingEntity target) {
        // A leaping spider can pass underneath a jump before the descending hit.
        if ((target instanceof Mob mob && (RangedCover.phantom(mob) || spider(mob)))
                || player.isSprinting() || player.isMobilityRestricted() || player.onClimbable() || player.isInLiquid()
                || player.getDeltaMovement().horizontalDistance() > 0.05 || player.getHealth() <= 10
                || player.getFoodData().getFoodLevel() <= 6 || player.distanceToSqr(target) > 2.55 * 2.55)
            return false;
        var here = new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ());
        var terrain = new NavigationTerrain(player);
        var surface = terrain.at(here);
        return surface.usable() && surface.jumpClear() && Math.abs(surface.y() - player.getY()) < 0.05
                && terrain.clear(player.getX(), player.getY() + 3.1, player.getZ());
    }

    private static int counterWeapon(EntityPlayerMPFake p, Mob mob) {
        int slot = defenseWeapon(p, mob);
        if (RangedCover.pillager(mob) || slot >= 0 && !p.getInventory().getItem(slot).isEmpty()) return slot;
        int pick = Armory.spareStonePick(p);
        return pick >= 0 ? pick : slot;
    }

    /** Reassess before every counter or emergency hunt, including the attack tick.
     * A bystander is a veto, never another target. */
    static int defenseWeapon(EntityPlayerMPFake player, Mob mob) {
        int fallback = weapon(player, false);
        if (fallback >= 0 && !player.getInventory().getItem(fallback).isEmpty()) return fallback;
        int sword = weapon(player, false, SWORDS);
        if (sword < 0 || player.getInventory().getItem(sword).isEmpty()) return fallback;
        // Vanilla 26.4 checks the victim's box inflated by (1, 0.25, 1) within three blocks of the
        // attacker. Do not assume a critical swing will suppress sweeping or that an intervening wall
        // protects pets. Only another hostile may share the sweep, as in Combat.
        var bystander = new java.util.ArrayList<LivingEntity>(1);
        player.level().getEntities(LIVING, mob.getBoundingBox().inflate(1, 0.25, 1),
                other -> other != player && other != mob && other.isAlive() && !other.isSpectator()
                        && !Hostiles.expendable(other), bystander, 1);
        return bystander.isEmpty() ? sword : fallback;
    }

    /** Routine supply hunts and sparring keep their non-sweeping equipment restrictions. */
    static int weapon(EntityPlayerMPFake player, boolean emptyOnly) {
        return weapon(player, emptyOnly, AXES);
    }

    private static int weapon(EntityPlayerMPFake player, boolean emptyOnly, List<Item> preferred) {
        var inventory = player.getInventory();
        int best = -1;
        int rank = preferred.size() + 1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (emptyOnly && !stack.isEmpty()) continue;
            int candidate = stack.isEmpty() ? preferred.size() : preferred.indexOf(stack.getItem());
            if (candidate < 0 || candidate > rank || candidate == rank && i != inventory.getSelectedSlot()
                    || !stack.isEmpty() && !FieldTools.usable(stack)) continue;
            best = i;
            rank = candidate;
        }
        return best;
    }
}
