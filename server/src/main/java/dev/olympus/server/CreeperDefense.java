package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** Never close the distance to a creeper. Meet an approaching one at maximum
 * reach, then break contact until its visible swelling has subsided. A worker
 * too hurt, hungry or unarmed to meet it breaks contact for good: beyond the
 * 16 blocks at which a vanilla creeper keeps following its target, curving
 * toward an armed teammate, or back toward where the escape began once it is
 * far from there, so a follower is never led across the map. */
final class CreeperDefense {
    private static final int LIMIT = 6;
    /** A creeper follows its target to 16 blocks. Past this the chase is over. */
    static final double BREAK = 17.5;
    /** Inside this a meal or a fight gives way to the creeper. */
    static final double FUSE_MARGIN = 4.5;
    /** Beyond this distance from where an escape began, it curves back. */
    private static final double HOME = 24;
    private Creeper seen;
    private Vec3 previous;
    private int closingUntil;
    private int braced;
    private int blockedSince = -1;
    private Vec3 blockedAt;
    private boolean watching;
    private boolean separating;
    private boolean breaking;
    private boolean crowded;
    private final ArrayList<Vec3> nearby = new ArrayList<>(LIMIT);
    private Vec3 escape;
    private Vec3 origin;
    private int lastSeen;
    private String detail = "watching a creeper";

    String detail() { return detail; }

    /** The same visible mob still contributes to crowd risk. Do not also
     * start a new chase or retreat from it while the interrupted job resumes. */
    Creeper watching() { return watching ? seen : null; }

    Creeper observe(EntityPlayerMPFake p, int now) {
        // The start of an escape is remembered across short gaps, so repeated escapes cannot add up.
        if (origin != null && now - lastSeen > 600) origin = null;
        var threats = new ArrayList<Creeper>();
        // Check the fuse margin every tick. Stagger the longer search until a creeper appears.
        double reach = breaking ? BREAK + 1 : seen == null && (now + p.getId()) % 3 != 0 ? 5 : 12;
        p.level().getEntities(EntityTypes.CREEPER, p.getBoundingBox().inflate(reach),
                c -> c.getClass() == Creeper.class && c.isAlive() && !c.isInvisibleTo(p)
                        && !p.isAlliedTo(c) && c.distanceToSqr(p) <= reach * reach, threats, LIMIT);
        Creeper nearest = null;
        double best = Double.MAX_VALUE;
        nearby.clear();
        for (var c : threats) {
            if (!NavigationTerrain.loaded(p.level(), p.blockPosition(), c.blockPosition()) || !p.hasLineOfSight(c))
                continue;
            double distance = p.distanceToSqr(c);
            if (distance < 49) nearby.add(p.position().subtract(c.position()).horizontal().normalize());
            // A flashing creeper endangers everyone in reach, even if it isn't after this player.
            double score = distance - (primed(c) && distance < 64 ? 100 : 0);
            if (score < best) {
                nearest = c;
                best = score;
            }
        }
        crowded = nearby.size() > 1 || threats.size() == LIMIT;
        if (nearest != seen) {
            // Two pursuers can take turns being nearest every tick. Keep
            // the same escape while it still increases both distances.
            if (!breaking || nearest == null || nearby.size() < 2) {
                if (seen != null && breaking) clear(p, nearest == null ? "lost" : "other");
                escape = null;
                separating = false;
                breaking = false;
            }
            seen = nearest;
            watching = false;
            blockedSince = -1;
            previous = null;
            closingUntil = 0;
            braced = 0;
        }
        if (seen == null) return null;
        lastSeen = now;
        double distance = p.distanceTo(seen);
        // Compare the two observed mob positions relative to the SAME player
        // position. An agent walking past a stationary mob isn't being chased.
        if (previous != null && previous.distanceTo(p.position()) - distance > .035) {
            closingUntil = now + 16;
            braced = 0;
        }
        previous = seen.position();
        boolean unsafe = primed(seen) || seen.isIgnited() || seen.isPowered() || crowded;
        // A calm mob on a different ledge can stay visible without ever
        // getting close enough to light its fuse. A blocked sprint is no
        // reason to hold the shield forever. Keep checking every tick.
        if (unsafe || distance <= 3.5 || now < closingUntil || p.hurtTime > 0
                || !watching && blockedSince >= 0 && p.position().distanceToSqr(blockedAt) > .36) {
            blockedSince = -1;
            watching = false;
        } else if (blockedSince >= 0 && now - blockedSince >= 60) {
            if (!watching) {
                clear(p, "watch");
                watching = true;
                separating = breaking = false;
                escape = null;
                braced = 0;
            }
            return null;
        }
        if (separating && !unsafe && seen.getSwelling(1) <= 0 && distance >= (breaking ? BREAK : 7.5)) {
            if (breaking) clear(p, "outran");
            separating = false;
            breaking = false;
            escape = null;
        }
        if (distance <= 5 || unsafe && distance < (seen.isPowered() ? 12 : 8) || separating
                || now < closingUntil && distance <= 9.5 && Math.abs(p.getY() - seen.getY()) <= 2)
            return seen;
        return null;
    }

    private static boolean primed(Creeper c) {
        return c.getSwellDir() > 0 || c.getSwelling(1) > 0;
    }

    /** Not swelling, lit or charged: a creeper that can still be walked away from or met with a hit. */
    static boolean calm(Creeper c) {
        return !primed(c) && !c.isIgnited() && !c.isPowered();
    }

    private void clear(EntityPlayerMPFake p, String how) {
        Olympus.LOG.info("event=creeper_clear player={} how={} distance={} fromStart={}", p.getScoreboardName(), how,
                seen == null ? -1 : Math.round(p.distanceTo(seen) * 10) / 10.0,
                origin == null ? -1 : Math.round(p.position().subtract(origin).horizontalDistance() * 10) / 10.0);
    }

    /**
     * True when boxed in and a shield should be raised. {@code rally} is where an armed teammate fit to
     * fight stands, or null.
     */
    boolean respond(EntityPlayerMPFake p, Creeper c, Claims claims, Navigator navigator, Vec3 rally) {
        double distance = p.distanceTo(c);
        boolean ready = !crowded && !c.isPowered() && !c.isIgnited() && !c.hasCustomName()
                && !c.isPassenger() && !c.isVehicle() && !c.isLeashed() && !c.isPersistenceRequired()
                && p.canAttack(c) && c.isPickable() && !p.isMobilityRestricted()
                && p.getHealth() > 8 && p.getFoodData().getFoodLevel() >= 8
                && p.containerMenu == p.inventoryMenu && !p.isUsingItem()
                && EntityReach.permitted(p, c)
                && p.level().getWorldBorder().isWithinBounds(c.getBoundingBox());
        int slot = ready ? MeleeDefense.defenseWeapon(p, c) : -1;
        boolean armed = slot >= 0 && !p.getInventory().getItem(slot).isEmpty();
        // A stationary mob across a fence must not freeze an armed worker indefinitely.
        boolean retreat = separating || !armed || c.getSwelling(1) > .12f || braced >= 18
                || Math.abs(p.getY() - c.getY()) > 1.1;
        if (!retreat) {
            if (slot != p.getInventory().getSelectedSlot() && !Craft.select(p, slot)) retreat = true;
            // Give the weapon time to charge outside the fuse radius. No jump, chase or
            // running attack that could carry the player into the next blast.
            if (!retreat) {
                navigator.stop(p);
                detail = "bracing for a creeper";
                braced++;
                boolean facing = Navigator.face(p, c.getBoundingBox().getCenter(), 55);
                if (distance > 3.25 && !primed(c)) return false;
                var held = p.getMainHandItem();
                if (facing && p.onGround() && p.getAttackStrengthScale(0) >= 1 && !held.isEmpty()
                        && !p.cannotAttackWithItem(held, 0) && c.hurtTime == 0
                        && p.isWithinAttackRange(held, c.getBoundingBox(), 0)
                        && EntityReach.aim(p, c) != null && MeleeDefense.strike(p, c)) {
                    Olympus.LOG.info("event=creeper_hit player={} distance={} alive={}",
                            p.getScoreboardName(), distance, c.isAlive());
                    if (!c.isAlive()) return false;
                } else if (distance > 3.03 && !primed(c)) return false;
            }
        }

        if (!separating) {
            braced = 0;
            escape = null;
            separating = true;
            if (origin == null) origin = p.position();
        }
        if (!armed && !breaking) {
            // Too weak to meet it: outrun its interest instead of stopping at the fuse margin.
            breaking = true;
            Olympus.LOG.info("event=creeper_break player={} distance={} health={} rally={}", p.getScoreboardName(),
                    Math.round(distance * 10) / 10.0, p.getHealth(), rally != null);
        }
        var toward = nearby.size() > 1 ? null : breaking && rally != null && rally.distanceTo(p.position()) > 3
                ? rally.subtract(p.position()).horizontal().normalize()
                : origin != null && p.position().subtract(origin).horizontalDistance() > HOME
                ? origin.subtract(p.position()).horizontal().normalize() : null;
        detail = breaking ? (toward != null && rally != null ? "leading a creeper to a teammate" : "breaking away from a creeper")
                : "moving clear of a creeper";
        var away = p.position().subtract(c.position()).horizontal().normalize();
        if (away.lengthSqr() < .5) away = new Vec3(1, 0, 0);
        if (escape == null || escape.subtract(p.position()).horizontalDistance() < 2.85 || p.horizontalCollision
                || clearance(escape.subtract(p.position()).horizontal().normalize(), away) < (nearby.size() > 1 ? -.05 : 0))
            escape = lane(p, claims, away, toward);
        var result = navigator.flee(p, escape);
        if (result == Navigator.Result.WALKING) return false;
        if (blockedSince < 0) {
            blockedSince = lastSeen;
            blockedAt = p.position();
        }
        escape = null;
        navigator.stop(p);
        detail = "cornered by a creeper";
        return true;
    }

    /** The closest approach to any visible pursuer matters. Running
     * straight away from one can run straight into a second. */
    private double clearance(Vec3 heading, Vec3 away) {
        double value = heading.dot(away);
        if (nearby.size() > 1)
            for (var direction : nearby) value = Math.min(value, heading.dot(direction));
        return value;
    }

    /** Prefer a clear outward lane. If a wall or drop is directly behind,
     * turn along it. Do not lead the mob through a known building or yard.
     * {@code toward}, when set, curves the lane up to 80 degrees toward a
     * teammate or home. It never points back at the creeper.
     * Navigator independently checks the full stopping distance each tick. */
    private Vec3 lane(EntityPlayerMPFake p, Claims claims, Vec3 away, Vec3 toward) {
        var terrain = new NavigationTerrain(p);
        Vec3 best = away;
        double score = -100;
        // The pull toward a teammate or home never outweighs a blocked step, a yard or a building.
        double weight = toward == null ? 1 : 3;
        for (int degrees : new int[]{0, 45, -45, 80, -80, 90, -90}) {
            if (Math.abs(degrees) == 90 && nearby.size() < 2) break;
            var heading = away.yRot((float) Math.toRadians(degrees));
            double value = clearance(heading, away) + (toward == null ? 0 : 2 * heading.dot(toward));
            for (double ahead : new double[]{.75, 1.5, 2.4, 3.4}) {
                var feet = BlockPos.containing(p.position().add(heading.scale(ahead)));
                var ground = terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ()));
                if (!ground.usable() || Math.abs(ground.y() - p.getY()) > .1 || !Protection.canWalk(p, feet)) {
                    value -= 3 * weight;
                    break;
                }
                if (claims.inYard(feet) || claims.building(feet)) value -= weight;
            }
            if (value > score) {
                score = value;
                best = heading;
            }
            if (toward == null && value >= .999) break;
        }
        return p.position().add(best.scale(8));
    }
}
