package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** Never run up to a creeper. Meet an approaching one at maximum reach with a
 * charged blow, which throws it back out of its fuse radius, and give ground
 * while the weapon recharges so it is never within three blocks in between.
 * If it does light, break contact until the visible swelling has subsided.
 * Health is no reason to run: the blast kills a healthy worker just as well,
 * and only the blows keep it away. Two or three at once are met the same way,
 * each struck as it comes into reach. An unarmed worker breaks contact for good:
 * beyond the 16 blocks at which a vanilla creeper keeps following its target,
 * curving toward an armed teammate, or back toward where the escape began once
 * it is far from there, so a follower is never led across the map. Near a building
 * it runs away from the walls first, because the blast comes where the chase ends. With the
 * way out blocked it is punched back, shut out with a block or two, or met
 * behind a shield. */
final class CreeperDefense {
    private static final int LIMIT = 6;
    /** A worker meets this many creepers at once. One blow throws one of them back for longer than a weapon recharges. */
    private static final int PACK = 3;
    /** A creeper follows its target to 16 blocks. Past this the chase is over. */
    static final double BREAK = 17.5;
    /** Inside this a meal or a fight gives way to the creeper. */
    static final double FUSE_MARGIN = 4.5;
    /** Beyond this distance from where an escape began, it curves back. */
    private static final double HOME = 24;
    /** This high over a creeper nobody can light it. */
    private static final double ABOVE = 3;
    /** Ticks on one spot facing creepers that come no nearer. */
    private static final int STANDOFF = 200;
    private Vec3 stoodAt;
    private int stood, lastStood;
    private boolean ignored;
    private Creeper seen;
    private Vec3 previous;
    private int closingUntil;
    private int braced;
    private int blockedSince = -1;
    private Vec3 blockedAt;
    private boolean watching;
    private boolean separating;
    private boolean breaking;
    /** Getting out from between two of them. No blow until that is done, unless the way out is blocked. */
    private boolean slipping;
    private boolean crowded;
    private final ArrayList<Vec3> nearby = new ArrayList<>(LIMIT);
    private final ArrayList<Creeper> pack = new ArrayList<>(LIMIT);
    private Vec3 escape;
    private Vec3 origin;
    private final FightGround ground = new FightGround();
    private final Barricade barricade = new Barricade();
    private final PerchLeap leap = new PerchLeap();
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
        pack.clear();
        for (var c : threats) {
            if (!NavigationTerrain.loaded(p.level(), p.blockPosition(), c.blockPosition()) || !p.hasLineOfSight(c))
                continue;
            double distance = p.distanceToSqr(c);
            if (distance < 49) nearby.add(p.position().subtract(c.position()).horizontal().normalize());
            if (distance < 81) pack.add(c);
            // A flashing creeper endangers everyone in reach, even if it isn't after this player.
            double score = distance - (primed(c) && distance < 64 ? 100 : 0);
            if (score < best) {
                nearest = c;
                best = score;
            }
        }
        crowded = threats.size() == LIMIT || nearby.size() > (nearest != null && armed(p, nearest) ? PACK : 1);
        if (nearest != seen) {
            // Two pursuers can take turns being nearest every tick. Keep
            // the same escape while it still increases both distances.
            if (!breaking || nearest == null || nearby.size() < 2) {
                if (seen != null && breaking) clear(p, nearest == null ? "lost" : "other");
                escape = null;
                separating = slipping = false;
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
        // It lights within three blocks. Whoever stands higher than that over it, on a scaffold or a wall, is safe there and
        // works on. Climbing down would bring the two together, right at the foot of the wall.
        if (calm(seen) && p.onGround() && p.getY() - seen.getY() >= ABOVE && !separating) {
            watching = true;
            braced = 0;
            return null;
        }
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
                separating = breaking = slipping = false;
                escape = null;
                braced = 0;
            }
            return null;
        }
        // An armed worker turns to meet it again as soon as the fuse is out and there is room to do so.
        if (separating && !unsafe && seen.getSwelling(1) <= 0 && distance >= (breaking ? BREAK : 4.5)) {
            if (breaking) clear(p, "outran");
            separating = slipping = false;
            breaking = false;
            escape = null;
        }
        if (distance <= 5 || unsafe && distance < (seen.isPowered() ? 12 : 8) || separating
                || now < closingUntil && distance <= 9.5 && Math.abs(p.getY() - seen.getY()) <= 2)
            return standoff(p, now, distance) ? null : seen;
        return null;
    }

    /**
     * One that paces about on the far side of a gap looks like it is coming, every other second, and never comes. Whoever
     * has stood there with a raised shield for ten seconds goes back to work. With several of them, or one so near that it
     * would hiss if it could get here, that takes twice as long. As soon as one hisses or somebody gets hurt, they count again.
     */
    private boolean standoff(EntityPlayerMPFake p, int now, double distance) {
        boolean danger = primed(seen) || seen.isIgnited() || seen.isPowered() || p.hurtTime > 0;
        if (danger || stoodAt == null || now - lastStood > 100 || p.position().distanceToSqr(stoodAt) > 16) {
            stoodAt = p.position();
            stood = 0;
            ignored = false;
        }
        lastStood = now;
        if (danger || ++stood < (crowded || distance <= 3.5 ? 2 * STANDOFF : STANDOFF)) return false;
        if (!ignored) clear(p, "standoff");
        ignored = watching = true;
        separating = breaking = slipping = false;
        escape = null;
        braced = 0;
        return true;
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
        if (leap.tick(p)) return false;
        ground.keepOut(claims.precinct().nearest(p.level(), p.position(), EscapeLane.WALLS) == null || claims.building(p.blockPosition())
                ? null : claims::building);
        // Someone's named or kept creeper is only ever avoided.
        boolean fair = fair(p, c) && p.containerMenu == p.inventoryMenu && !p.isUsingItem();
        // While one is still red from the last blow, the next may already be in reach.
        if (fair && c.hurtTime > 0) for (var other : pack) {
            if (other == c || other.hurtTime > 0 || !fair(p, other) || p.distanceTo(other) > 3.6) continue;
            c = other;
            distance = p.distanceTo(c);
            break;
        }
        int slot = fair ? MeleeDefense.defenseWeapon(p, c) : -1;
        boolean armed = slot >= 0 && !p.getInventory().getItem(slot).isEmpty();
        boolean cornered = blockedSince >= 0;
        if (!slipping && !cornered && between(p)) {
            part(p);
            slipping = breaking = true;
            Olympus.LOG.info("event=creeper_break player={} distance={} health={} between=true", p.getScoreboardName(),
                    Math.round(distance * 10) / 10.0, p.getHealth());
        }
        // A fist keeps a creeper off a worker with nowhere to go, or off one whose run has not shaken it by the time the
        // fuse is a third burned. It is no reason to stay otherwise.
        boolean pressed = distance < 3.6 && (c.getSwelling(1) > .35f || !ground.open(p, lastSeen, c.position()));
        if (slot >= 0 && (cornered || !slipping && (armed || pressed))) {
            if (slot != p.getInventory().getSelectedSlot()) Craft.select(p, slot);
            if (slot == p.getInventory().getSelectedSlot() && hit(p, c, distance, armed || cornered || !ground.open(p, lastSeen, c.position()))) {
                navigator.stop(p);
                braced = 0;
                // The blow itself opened the gap. Unlit, it is met again as soon as the weapon is ready.
                if (primed(c)) part(p);
                return false;
            }
        }
        boolean exchange = armed && !separating && !crowded && !c.isPowered() && !c.isIgnited() && !p.isMobilityRestricted()
                && c.getSwelling(1) <= .12f && braced < BRACE && Math.abs(p.getY() - c.getY()) <= 1.1;
        if (exchange) {
            brace(p, c, claims, navigator);
            return false;
        }

        part(p);
        if (!armed && !breaking && !p.isUsingItem()) {
            // Nothing to meet it with: outrun its interest instead of stopping at the fuse margin.
            breaking = true;
            Olympus.LOG.info("event=creeper_break player={} distance={} health={} rally={}", p.getScoreboardName(),
                    Math.round(distance * 10) / 10.0, p.getHealth(), rally != null);
        }
        // Beside a building the first thing is to get it away from the walls. A teammate or home on the far side of them can wait.
        var outward = claims.precinct().outward(p.level(), p.position(), c.isPowered() ? 2 * EscapeLane.WALLS : EscapeLane.WALLS);
        if (rally != null && outward.dot(rally.subtract(p.position()).horizontal()) < 0) rally = null;
        // On a pillar or a low scaffold there is no lane to run along. Off it while the fuse is still cold.
        if (p.getY() - c.getY() >= 1.5 && !ground.open(p, lastSeen, c.position()) && leap.ready(p, foes(c), outward)) {
            navigator.stop(p);
            leap.tick(p);
            escape = null;
            detail = "jumping down to get clear of a creeper";
            return false;
        }
        var toward = nearby.size() > 1 ? null : outward != Vec3.ZERO && (rally == null || !breaking) ? outward : breaking && rally != null && rally.distanceTo(p.position()) > 3
                ? rally.subtract(p.position()).horizontal().normalize()
                : origin != null && p.position().subtract(origin).horizontalDistance() > HOME
                ? origin.subtract(p.position()).horizontal().normalize() : null;
        detail = breaking ? (toward != null && rally != null ? "leading a creeper to a teammate" : "breaking away from a creeper")
                : "moving clear of a creeper";
        var away = p.position().subtract(c.position()).horizontal().normalize();
        if (away.lengthSqr() < .5) away = new Vec3(1, 0, 0);
        boolean halted = ground.halted(p, lastSeen);
        if (halted) {
            if (escape != null) navigator.stop(p);
            escape = null;
            var pull = toward == null ? Vec3.ZERO : toward;
            var foes = new ArrayList<Footwork.Foe>(LIMIT);
            for (var other : pack) if (other.isAlive())
                foes.add(new Footwork.Foe(other.getX() - p.getX(), other.getZ() - p.getZ(), 3.1, Hostiles.pace(other), 12));
            if (!foes.isEmpty() && ground.run(p, lastSeen, foes, pull.x, pull.z)) return false;
        }
        if (escape == null || escape.subtract(p.position()).horizontalDistance() < 2.85 || p.horizontalCollision
                || EscapeLane.clearance(escape.subtract(p.position()).horizontal().normalize(), away, nearby) < (nearby.size() > 1 ? -.05 : 0))
            escape = EscapeLane.choose(p, claims, away, nearby, toward);
        if (!halted && navigator.flee(p, escape) == Navigator.Result.WALKING) return false;
        if (blockedSince < 0) {
            blockedSince = lastSeen;
            blockedAt = p.position();
        }
        escape = null;
        navigator.stop(p);
        detail = "cornered by a creeper";
        // Out of its sight the fuse goes out, and what is left of the blast hits the stone.
        if (!Equipment.guardHand(p) && barricade.tick(p, c.position(), claims, lastSeen, () -> { })) return false;
        Navigator.face(p, c.getBoundingBox().getCenter(), 60);
        if (Equipment.guardHand(p)) return true;
        // Use what room is left. Every block of distance takes several hearts off the blast.
        give(p, c, 28, 6.5, outward);
        return false;
    }

    /** Where the nearest one and the others close by stand. */
    private java.util.List<Vec3> foes(Creeper nearest) {
        var at = new ArrayList<Vec3>(LIMIT);
        at.add(nearest.position());
        for (var other : pack) if (other != nearest && other.isAlive()) at.add(other.position());
        return at;
    }

    private static boolean fair(EntityPlayerMPFake p, Creeper c) {
        return !c.hasCustomName() && !c.isPassenger() && !c.isVehicle() && !c.isLeashed() && !c.isPersistenceRequired()
                && p.canAttack(c) && c.isPickable() && EntityReach.permitted(p, c)
                && p.level().getWorldBorder().isWithinBounds(c.getBoundingBox());
    }

    /** Two within fuse range on either side. A blow throws back only one of them, and both go off together. */
    private boolean between(EntityPlayerMPFake p) {
        for (int i = 0; i < pack.size(); i++) for (int j = i + 1; j < pack.size(); j++) {
            var one = pack.get(i).position().subtract(p.position()).horizontal();
            var two = pack.get(j).position().subtract(p.position()).horizontal();
            if (Math.max(one.length(), two.length()) <= 3.3 && one.normalize().dot(two.normalize()) < -.25) return true;
        }
        return false;
    }

    private static boolean armed(EntityPlayerMPFake p, Creeper c) {
        int slot = MeleeDefense.defenseWeapon(p, c);
        return slot >= 0 && !p.getInventory().getItem(slot).isEmpty();
    }

    /** How far to back off from a creeper while the weapon recharges. */
    private static final double APART = 6.5;
    /** Ticks a worker waits for a creeper that comes no closer, such as one across a fence. */
    private static final int BRACE = 18;
    /** Out in front of a wall a worker walks up to a creeper this near and waits for it there. */
    private static final double MEET = 5;

    /** From now on, distance. */
    private void part(EntityPlayerMPFake p) {
        if (separating) return;
        braced = 0;
        escape = null;
        separating = true;
        if (origin == null) origin = p.position();
    }

    /** A charged blow at anything in reach, also at a lit creeper: it lands two blocks further off. */
    private boolean hit(EntityPlayerMPFake p, Creeper c, double distance, boolean turn) {
        var held = p.getMainHandItem();
        if (distance > 3.6 || c.hurtTime > 0 || p.getAttackStrengthScale(0) < 1 || p.cannotAttackWithItem(held, 0)
                || !p.isWithinAttackRange(held, c.getBoundingBox(), 0)) return false;
        var center = c.getBoundingBox().getCenter();
        // Turning back costs a runner more than the blow is worth.
        if (!turn && Math.abs(Heading.difference((float) Math.toDegrees(Math.atan2(p.getX() - c.getX(), c.getZ() - p.getZ())), p.getYRot())) > 60)
            return false;
        if (!Navigator.face(p, center, 60) || EntityReach.aim(p, c) == null || !MeleeDefense.strike(p, c)) return false;
        Olympus.LOG.info("event=creeper_hit player={} distance={} alive={} fuse={} health={}", p.getScoreboardName(), distance,
                c.isAlive(), Math.round(c.getSwelling(1) * 100) / 100.0, p.getHealth());
        return true;
    }

    /**
     * Wait for it with the weapon charged. While it recharges, step back so the creeper does not get within its fuse
     * radius. Without room for that the next blow is still the best way to keep it off, so the worker stays facing it.
     * In front of a wall the worker goes to meet it instead, and gives no more ground than it has to.
     */
    private void brace(EntityPlayerMPFake p, Creeper c, Claims claims, Navigator navigator) {
        navigator.stop(p);
        detail = "bracing for a creeper";
        Navigator.face(p, c.getBoundingBox().getCenter(), 55);
        double cooldown = 20 / Math.max(0.05, p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED));
        int charge = Math.max(c.hurtTime, CombatPlan.ticksToCharge(p.getAttackStrengthScale(0), cooldown));
        double distance = p.distanceTo(c);
        for (var other : pack) distance = Math.min(distance, p.distanceTo(other));
        var wall = claims.precinct().nearest(p.level(), p.position(), EscapeLane.WALLS);
        var outward = wall == null ? Vec3.ZERO : Precinct.outward(wall, p.position());
        boolean before = wall != null && wall.distanceToSqr(c.position()) > wall.distanceToSqr(p.position());
        if (charge == 0) {
            braced++;
            if (before && distance > MEET && pack.size() == 1 && ground.walk(p, heading(c.getX() - p.getX(), c.getZ() - p.getZ()), false)) return;
            if (distance > 3) {
                ground.stand(p);
                return;
            }
        }
        // The recharge is worth its full length in distance where there is room for it. A second creeper, a stumble or a
        // blow that something was in the way of then still leaves time to get clear.
        if (!before && charge > 2 && distance < APART && ground.open(p, lastSeen, c.position())) give(p, c, charge + 2, 4.2, outward);
        else if (distance - Hostiles.pace(c) * charge > 3.3) ground.stand(p);
        else give(p, c, charge + 2, 3.1, outward);
    }

    private static int heading(double x, double z) {
        return Math.floorMod(Math.round((float) (Math.atan2(x, z) * Footwork.HEADINGS / (2 * Math.PI))), Footwork.HEADINGS);
    }

    /** Back away while still facing it, as far as the ground allows, and rather along a wall than up against it. */
    private void give(EntityPlayerMPFake p, Creeper c, int ticks, double reach, Vec3 pull) {
        if (!p.onGround()) return;
        var foes = new ArrayList<Footwork.Foe>(LIMIT);
        foes.add(new Footwork.Foe(c.getX() - p.getX(), c.getZ() - p.getZ(), reach, Hostiles.pace(c), 12));
        for (var other : pack) if (other != c && other.isAlive() && Math.abs(other.getY() - p.getY()) < 3)
            foes.add(new Footwork.Foe(other.getX() - p.getX(), other.getZ() - p.getZ(), reach, Hostiles.pace(other), 12));
        var step = Footwork.choose(foes, ground.room(p, lastSeen), ground.brink(), Math.clamp(ticks, 6, 16), pull.x, pull.z, ground.heading(), false);
        if (step.stand() || !ground.walk(p, step.heading(), false)) ground.stand(p);
    }
}
