package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.monster.skeleton.Bogged;
import net.minecraft.world.entity.monster.skeleton.Parched;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.skeleton.Stray;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** A short-lived observation of a visible bow or flying threat. No queries from an enemy's point of view. */
final class RangedCover {
    private static final int MEMORY = 50;
    private static final int OVERHEAD = 28;
    private static final int UNDER_ROOF = 240;
    private static final int PER_TICK = 6;
    private UUID target;
    private int seen;
    private boolean sky;
    private boolean skeleton;
    private Vec3 source;
    private BlockPos anchor;
    private int index;
    private Vec3 goal;
    private boolean sheltered;
    private int arrivedAt;
    private int fallbackUntil;
    private int retry;
    private int scanStarted;
    /** A shield stops arrows only until it breaks. An archer nobody can reach is left behind before that. */
    private static final int STANDOFF = 240, LEAVE = 160;
    private BlockPos stood;
    private int stoodSince, leavingUntil, balked;
    private record Watch(int started, int seen) {}
    private final java.util.LinkedHashMap<UUID, Watch> ledges = new java.util.LinkedHashMap<>();

    static boolean phantom(Mob mob) {
        return mob.getClass() == Phantom.class && mob.getType() == EntityTypes.PHANTOM;
    }

    static boolean threat(Mob mob) {
        if (pillager(mob)) return mob.getMainHandItem().is(Items.CROSSBOW) || mob.getOffhandItem().is(Items.CROSSBOW);
        return phantom(mob) || archer(mob);
    }

    static boolean pillager(Mob mob) {
        return mob.getClass() == Pillager.class && mob.getType() == EntityTypes.PILLAGER;
    }

    /** A visible charge or an arrow just received, never an illager's AI target. */
    static boolean attacking(EntityPlayerMPFake player, Mob mob, boolean freshHit) {
        if (!pillager(mob) || !threat(mob)) return false;
        if (((Pillager) mob).isChargingCrossbow()) return true;
        if (!freshHit) return false;
        var shot = player.getLastDamageSource(12);
        return shot != null && shot.is(net.minecraft.world.damagesource.DamageTypes.ARROW)
                && shot.getEntity() == mob && player.getLastHurtByMob() == mob;
    }

    private static boolean candidate(Mob mob) {
        return phantom(mob) || pillager(mob) || skeleton(mob);
    }

    static boolean archer(Mob mob) {
        return skeleton(mob) && (mob.getMainHandItem().is(Items.BOW) || mob.getOffhandItem().is(Items.BOW));
    }

    private static boolean skeleton(Mob mob) {
        return mob.getClass() == Skeleton.class && mob.getType() == EntityTypes.SKELETON
                || mob.getClass() == Stray.class && mob.getType() == EntityTypes.STRAY
                || mob.getClass() == Parched.class && mob.getType() == EntityTypes.PARCHED
                || mob.getClass() == Bogged.class && mob.getType() == EntityTypes.BOGGED;
    }

    /** Whether a bow holds this worker up. */
    boolean archer(int now) { return skeleton && active(now); }

    /** @param truce archers out of arm's reach are left alone */
    void observe(EntityPlayerMPFake player, int now, boolean truce) {
        if (truce && target != null && skeleton) clear();
        if (target != null && !active(now)) clear();
        var mobs = new ArrayList<Mob>();
        // Observe circling phantoms before they dive. Keep the same lateral
        // search and candidate limit, and do not extend the bow alert range.
        player.level().getEntities(EntityTypeTest.forClass(Mob.class),
                player.getBoundingBox().inflate(16).expandTowards(0, OVERHEAD - 16, 0),
                mob -> candidate(mob) && (phantom(mob) || player.distanceToSqr(mob) <= 16 * 16), mobs, 6);
        Mob nearest = null;
        double best = OVERHEAD * OVERHEAD;
        for (var mob : mobs) {
            double distance = player.distanceToSqr(mob);
            if (distance > best || !mob.isAlive() || mob.isInvisibleTo(player) || player.isAlliedTo(mob)
                    || !NavigationTerrain.loaded(player.level(), player.blockPosition(), mob.blockPosition())
                    || !player.hasLineOfSight(mob) || !threat(mob)) continue;
            if (archer(mob) && (truce && distance > ArcherTruce.NEAR * ArcherTruce.NEAR || quietLedge(player, mob, now))) continue;
            best = distance;
            nearest = mob;
        }
        // A shove or a removed roof invalidates a previously safe cell.
        if (sheltered && (goal.distanceToSqr(player.position()) > 0.8
                || sky && !player.blockPosition().equals(stance(player, new NavigationTerrain(player), player.blockPosition())))) {
            blocked();
            anchor = null;
        }
        if (nearest == null) return;
        if (!nearest.getUUID().equals(target)) {
            // A second passing phantom should not make a worker abandon a
            // validated roof or restart the local search on every fly-by.
            if (!sky || !phantom(nearest)) clear();
            target = nearest.getUUID();
            sky = phantom(nearest);
            skeleton = archer(nearest);
        }
        source = nearest.getEyePosition();
        seen = now;
        // A bow user may have rounded the wall. Do not keep using an exposed stance.
        if (sheltered && !sky && now - arrivedAt >= 6) blocked();
    }

    // A bow drawn behind a ledge is not proof of a clear shot. Give the
    // fighter time to engage, then let it leave cover and resume its route.
    // Actual damage or an archer closing on our floor resets the watch.
    private boolean quietLedge(EntityPlayerMPFake p, Mob mob, int now) {
        if (Math.abs(mob.getY() - p.getY()) <= 3
                || p.getLastHurtByMob() == mob && p.tickCount - p.getLastHurtByMobTimestamp() <= MEMORY) {
            ledges.remove(mob.getUUID());
            return false;
        }
        var previous = ledges.get(mob.getUUID());
        int start = previous == null || now - previous.seen() > MEMORY ? now : previous.started();
        ledges.putLast(mob.getUUID(), new Watch(start, now));
        while (ledges.size() > 8) ledges.pollFirstEntry();
        return now - start >= (mob.isUsingItem() ? 200 : MEMORY);
    }

    boolean active(int now) {
        // Do not step straight back outside when the roof hides the attacker.
        return target != null && now - seen <= (sky && sheltered ? UNDER_ROOF : MEMORY);
    }
    boolean seekingRoof() { return sky && fallbackUntil == 0; }
    boolean sheltered() { return sheltered; }

    String description() {
        if (sheltered) return sky ? "under cover from a phantom" : "behind cover from an archer";
        if (fallbackUntil > 0) return "evading a ranged threat";
        return sky ? "seeking overhead cover" : "breaking an archer's line of sight";
    }

    Vec3 source() { return source; }

    /** The observed archer or phantom was killed. Drop the sighting instead of hiding from it. */
    void forget(UUID killed) {
        if (killed.equals(target)) clear();
    }

    private void clear() {
        target = null;
        sky = false;
        anchor = null;
        goal = null;
        sheltered = false;
        fallbackUntil = 0;
        index = 0;
        retry = 0;
        leavingUntil = 0;
        stood = null;
    }

    void blocked() {
        goal = null;
        sheltered = false;
        // No way to walk off from here either. Back behind the shield.
        if (leavingUntil > 0 && ++balked > 3) leavingUntil = 0;
    }

    void arrived(int now) {
        if (leaving(now)) {
            goal = null;
            return;
        }
        if (fallbackUntil > 0) {
            if (sky) {
                // Dodging a dive is not evidence of shelter. Rescan from here.
                fallbackUntil = 0;
                goal = null;
                anchor = null;
            } else clear();
            return;
        }
        arrivedAt = now;
        sheltered = true;
    }

    Vec3 destination(EntityPlayerMPFake player, int now, boolean combat) {
        // A fighter unable to reach a skeleton may use a real wall. Do not keep running
        // across open ground when no cover exists, particularly with a shield already up.
        // A shield alone cannot resolve a vertical stalemate. Inspect the
        // nearby wall positions while guarding, without a blind retreat.
        boolean shielded = Combat.ownsShield(player);
        if (combat && skeleton && standoff(player, now, shielded)) {
            fallbackUntil = 0;
            if (goal == null) {
                var away = CoverGeometry.evade(player.getX(), player.getZ(), source.x, source.z, retry++ % 2 == 0);
                goal = new Vec3(away.x(), player.getY(), away.z());
            }
            return goal;
        }
        if (combat && skeleton && (player.isBlocking() && Math.abs(source.y - player.getEyeY()) <= 3
                || fallbackUntil > 0 && shielded)) return null;
        if (fallbackUntil > 0 && now >= fallbackUntil) {
            fallbackUntil = 0;
            goal = null;
            anchor = null;
        }
        if (goal != null || fallbackUntil > 0) return goal;
        if (anchor == null) {
            anchor = player.blockPosition().immutable();
            index = 0;
            scanStarted = now;
        }
        var terrain = new NavigationTerrain(player);
        for (int attempt = 0; attempt < PER_TICK && index < CoverGeometry.OFFSETS.size(); attempt++) {
            var offset = CoverGeometry.OFFSETS.get(index++);
            var pos = stance(player, terrain, anchor.offset(offset.x(), 0, offset.z()));
            if (pos != null) return goal = Vec3.atBottomCenterOf(pos);
        }
        // Without a shield, standing still in the open is the one thing that is sure to go wrong.
        if (index < CoverGeometry.OFFSETS.size() || combat && skeleton && shielded) return null;
        // Give an equipped shield time to block a shot before stepping across the firing line.
        if (!sky && player.isBlocking() && now - scanStarted < 35) return null;
        var step = CoverGeometry.evade(player.getX(), player.getZ(), source.x, source.z, retry++ % 2 == 0);
        fallbackUntil = now + 24;
        return goal = new Vec3(step.x(), player.getY(), step.z());
    }

    /** The same archer has kept this worker in one place for long enough. Walk away from it, out of its range. */
    private boolean standoff(EntityPlayerMPFake p, int now, boolean shielded) {
        if (leaving(now)) return true;
        if (stood == null || stood.distSqr(p.blockPosition()) > 9 || now < stoodSince) {
            stood = p.blockPosition().immutable();
            stoodSince = now;
            return false;
        }
        if (!shielded || now - stoodSince < STANDOFF) return false;
        leave(p, now);
        return true;
    }

    /** Give up this place, for good reason: walk away from the archer until it is out of range. */
    void leave(EntityPlayerMPFake p, int now) {
        leavingUntil = now + LEAVE;
        balked = 0;
        stood = null;
        goal = null;
        anchor = null;
        sheltered = false;
        Olympus.LOG.info("event=archer_left agent={} at={}", p.getScoreboardName(), p.blockPosition().toShortString());
    }

    boolean leaving(int now) { return now < leavingUntil; }

    private BlockPos stance(EntityPlayerMPFake p, NavigationTerrain terrain, BlockPos pos) {
        if (!Protection.permits(p, pos)) return null;
        if (sky) {
            var floor = terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            if (!floor.usable() || floor.y() != Math.rint(floor.y()) || Math.abs(floor.y() - p.getY()) > 1) return null;
            var feet = pos.atY((int) floor.y());
            if (!Protection.permits(p, feet) || !Protection.permits(p, feet.below())) return null;
            for (int y = 2; y <= 4; y++) if (solid(p, feet.above(y))) return feet;
            return null;
        }
        var front = CoverGeometry.wall(source.x - pos.getX() - 0.5, source.z - pos.getZ() - 0.5);
        if (front == null) return null;
        var wall = pos.offset(front.x(), 0, front.z());
        if (!solid(p, wall.above()) || !solid(p, wall)) return null;
        var ground = terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
        return ground.usable() && Math.abs(ground.y() - pos.getY()) < 0.05 ? pos : null;
    }

    private static boolean solid(EntityPlayerMPFake p, BlockPos pos) {
        if (!Protection.permits(p, pos) || !Sight.sees(p, pos)) return false;
        var state = p.level().getBlockState(pos);
        return state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(p.level(), pos);
    }
}
