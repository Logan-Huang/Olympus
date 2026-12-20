package dev.olympus.server;

import java.util.List;

/**
 * Pure combat arithmetic. No game types, so every rule here has a unit test.
 * The server still decides every hit, block and arrow; these only choose inputs.
 */
final class CombatPlan {
    private CombatPlan() {}

    /** What an observed mob is to an agent. */
    enum Kind {
        /** Always hostile and fought in melee. */
        MELEE,
        /** Always hostile, attacks from range. Melee is still possible up close. */
        RANGED,
        /** Always hostile and airborne. Melee only as it comes into reach. */
        FLYING,
        /** Creepers. {@link CreeperDefense} keeps exclusive control of them. */
        EXPLOSIVE,
        /** Only fought after it has actually damaged this agent. */
        NEUTRAL,
        /** Bosses and near-invulnerable mobs. Never engaged. */
        AVOID
    }

    /** One candidate main-hand item. Damage and speed come from the item's real attribute modifiers. */
    record Weapon(int slot, double damage, double speed, boolean sweeps) {
        /** Ticks from one full-strength swing to the next. Vanilla: 20 / attack speed. */
        double cooldown() { return 20.0 / Math.max(0.05, speed); }
        double dps() { return damage * speed; }
    }

    static final double CRIT = 1.5;
    /** A jump, apex and descent before a critical swing take about this long. */
    static final int CRIT_CYCLE = 12;
    /** A swap resets the attack-strength timer. Only switch for a clear gain. */
    static final int SWAP_MARGIN = 4;

    /** Ticks needed to finish a target from now, assuming the first swing lands immediately. */
    static int ticksToKill(double health, Weapon weapon, boolean crits) {
        double hit = weapon.damage() * (crits ? CRIT : 1);
        if (hit <= 0) return Integer.MAX_VALUE;
        int hits = (int) Math.ceil(Math.max(0.5, health) / hit);
        double period = crits ? Math.max(weapon.cooldown(), CRIT_CYCLE) : weapon.cooldown();
        return (int) Math.ceil((hits - 1) * period);
    }

    /**
     * The fastest kill among owned weapons. A sweeping weapon is skipped when a bystander
     * shares the sweep area. The held weapon wins unless another is clearly faster.
     * Returns the slot, or -1 when the list is empty.
     */
    static int bestWeapon(List<Weapon> weapons, double health, int current, boolean sweepVeto) {
        Weapon best = null;
        int bestTicks = Integer.MAX_VALUE;
        Weapon held = null;
        for (var weapon : weapons) {
            if (sweepVeto && weapon.sweeps()) continue;
            if (weapon.slot() == current) held = weapon;
            int ticks = ticksToKill(health, weapon, false);
            if (best == null || ticks < bestTicks || ticks == bestTicks && weapon.damage() > best.damage()) {
                best = weapon;
                bestTicks = ticks;
            }
        }
        if (best == null) return -1;
        if (held != null && held != best && ticksToKill(health, held, false) - bestTicks < SWAP_MARGIN) return held.slot();
        return best.slot();
    }

    /** Remaining ticks until a full-strength swing, from {@code getAttackStrengthScale(0)}. */
    static int ticksToCharge(double strength, double cooldown) {
        if (strength >= 1) return 0;
        return Math.max(1, (int) Math.ceil((1 - Math.max(0, strength)) * cooldown - 0.5));
    }

    /**
     * Fighting strength from observable vitals and gear. 1.0 is a healthy, unarmoured worker
     * with a stone-sword-class weapon.
     */
    static double capacity(double health, double maxHealth, int armor, double dps, boolean shield) {
        double vitality = Math.clamp(health / Math.max(1, maxHealth), 0, 1);
        double protection = 1 + Math.max(0, armor) / 12.0;
        double offence = Math.clamp(dps / 6.0, 0.4, 2.5);
        return vitality * protection * offence * (shield ? 1.35 : 1);
    }

    enum Stance { FIGHT, CALL, WITHDRAW }

    /**
     * Hostiles are fought on sight. Past one and a half times its own strength a worker keeps fighting
     * but asks the crew for help. Only a crowd near three times its strength makes it withdraw.
     */
    static Stance stance(double danger, double capacity, boolean engaged) {
        if (danger > capacity * (engaged ? 3.2 : 2.8)) return Stance.WITHDRAW;
        return danger > capacity * 1.4 ? Stance.CALL : Stance.FIGHT;
    }

    /** A worker without a weapon still takes on one weak mob, never a crowd, and only while healthy and fed. */
    static boolean bareHanded(boolean weak, int crowd, double health, int food, boolean provoked) {
        return weak && crowd <= 1 && food > 6 && health >= (provoked ? 10 : 14);
    }

    /** What an unarmed worker can make at once. Stone beats wood. A table costs four planks if none is carried. */
    record Arms(String recipe, int plankBatches, boolean sticks) {}

    static Arms arms(int logs, int planks, int sticks, int stone, int tables) {
        boolean stoneBlade = stone >= 2;
        int need = (stoneBlade ? 0 : 2) + (sticks >= 1 ? 0 : 2) + (tables >= 1 ? 0 : 4);
        int batches = Math.max(0, Math.ceilDiv(need - planks, 4));
        if (batches > logs) return null;
        return new Arms(stoneBlade ? "stone_sword" : "wooden_sword", batches, sticks < 1);
    }

    /** Health below which a worker stops trading blows and retreats. A crowd raises the floor. */
    static double retreatHealth(int hostiles) {
        return hostiles > 1 ? 10 : 8;
    }

    /** A fresh fight needs more health than continuing one. Retaliation uses the retreat floor. */
    static boolean healthyEnough(double health, int hostiles, boolean engaged, boolean provoked) {
        double floor = retreatHealth(hostiles);
        if (!engaged && !provoked) floor = Math.max(floor, 12);
        return health > floor;
    }

    enum Move { STRIKE, JUMP, WAIT, APPROACH, BACK_OFF, STRAFE, HOLD }

    /**
     * One melee decision. {@code closing} is the observed approach speed in blocks per tick,
     * positive toward the agent. {@code safeCrit} means a jump is clear, healthy and alone.
     */
    static Move melee(double distance, boolean inReach, int ticksToCharge, double closing,
                      boolean safeCrit, boolean jumped, boolean airborne, boolean falling, double threatReach) {
        if (jumped && airborne) return falling && inReach && ticksToCharge == 0 ? Move.STRIKE : Move.WAIT;
        // Start the jump before the charge completes so the swing lands on the way down.
        if (!airborne && safeCrit && inReach && closing < 0.06 && ticksToCharge <= 6) return Move.JUMP;
        if (ticksToCharge == 0) return inReach ? Move.STRIKE : Move.APPROACH;
        // Never linger inside the attacker's own reach while the weapon recharges.
        if (distance < threatReach + 0.2) return Move.BACK_OFF;
        // Let the body settle so the next jump starts from a standstill.
        if (safeCrit && inReach && closing < 0.06 && ticksToCharge <= 9) return Move.HOLD;
        // Stay just outside the attacker's reach while recharging, then arrive as the charge completes.
        if (distance < threatReach + 0.55) return Move.BACK_OFF;
        if (distance - 2.8 > ticksToCharge * 0.2) return Move.APPROACH;
        return Move.STRAFE;
    }

    /**
     * Raise a shield? Never while a charged swing is in reach, unless an arrow is about to land.
     */
    static boolean block(boolean shieldReady, boolean projectile, boolean drawing, boolean meleeClose,
                         boolean charged, boolean inReach) {
        if (!shieldReady) return false;
        if (projectile) return true;
        if (charged && inReach) return false;
        return drawing || meleeClose;
    }

    /** Ticks after a shield is raised before vanilla blocks with it. */
    static final int SHIELD_DELAY = 5;

    record Approach(double distance, double ticks) {}

    /**
     * Closest point of an observed projectile's path to a target point within {@code horizon} ticks.
     * Each tick is a straight segment, then gravity bends the next one, as in vanilla.
     */
    static Approach closest(double px, double py, double pz, double vx, double vy, double vz, double gravity,
                            double tx, double ty, double tz, int horizon) {
        double best = Double.MAX_VALUE, when = 0;
        for (int tick = 0; tick < horizon; tick++) {
            double length = vx * vx + vy * vy + vz * vz;
            double f = length < 1e-12 ? 0
                    : Math.clamp(((tx - px) * vx + (ty - py) * vy + (tz - pz) * vz) / length, 0, 1);
            double ox = px + vx * f - tx, oy = py + vy * f - ty, oz = pz + vz * f - tz;
            double distance = Math.sqrt(ox * ox + oy * oy + oz * oz);
            if (distance < best) {
                best = distance;
                when = tick + f;
            }
            if (length < 1e-12) break;
            px += vx;
            py += vy;
            pz += vz;
            vy -= gravity;
        }
        return new Approach(best, when);
    }

    /** An airborne projectile that will pass within reach of the body soon enough to guard against. */
    static boolean incoming(Approach approach, double speed) {
        return speed > 0.25 && approach.distance() < 1.5 && approach.ticks() > 0 && approach.ticks() <= 14;
    }

    /** Arrow physics in vanilla order: move, apply drag, then gravity. */
    static double heightAt(double distance, double pitchRadians, double speed, double gravity, double drag) {
        double vx = speed * Math.cos(pitchRadians), vy = speed * Math.sin(pitchRadians);
        double x = 0, y = 0;
        for (int tick = 0; tick < 200 && vx > 1e-4; tick++) {
            double nx = x + vx;
            if (nx >= distance) return y + vy * (distance - x) / vx;
            x = nx;
            y += vy;
            vx *= drag;
            vy = vy * drag - gravity;
        }
        return Double.NEGATIVE_INFINITY;
    }

    /** Flight ticks of the same simulation, for leading a moving target. */
    static int flightTicks(double distance, double pitchRadians, double speed, double drag) {
        double vx = speed * Math.cos(pitchRadians), x = 0;
        for (int tick = 1; tick <= 200 && vx > 1e-4; tick++) {
            x += vx;
            if (x >= distance) return tick;
            vx *= drag;
        }
        return 200;
    }

    /**
     * Elevation in radians (positive is up) on the low arc that lands at {@code rise} above the
     * muzzle after {@code distance} horizontal blocks. NaN when the target is out of range.
     */
    static double elevation(double distance, double rise, double speed, double gravity, double drag) {
        if (distance < 0.5) return Math.atan2(rise, Math.max(0.01, distance));
        double low = -Math.PI / 3, high = Math.PI / 4;
        if (heightAt(distance, high, speed, gravity, drag) < rise) return Double.NaN;
        for (int i = 0; i < 40; i++) {
            double mid = (low + high) / 2;
            if (heightAt(distance, mid, speed, gravity, drag) < rise) low = mid;
            else high = mid;
        }
        return (low + high) / 2;
    }

    /** Join a teammate who asked for help only when healthy, armed and not too far from one's own work. */
    static boolean assist(double distance, double health, int food, boolean armed, boolean engaged) {
        return !engaged && armed && distance <= 28 && health >= 14 && food > 6;
    }

    /**
     * Never chase across the map. The leash is measured from where the worker first saw the mob:
     * that sighting distance plus eight blocks, or twelve once attacked, room for a fight that
     * knockback moves around. A mob that keeps fleeing or shooting while it still takes damage
     * earns ten more.
     */
    static double leash(double sighting, boolean provoked, boolean pursuing) {
        return Math.max(0, sighting) + (provoked ? 12 : 8) + (pursuing ? 10 : 0);
    }

    static boolean leashed(double agentFromAnchor, double targetFromAnchor, double sighting, boolean provoked,
                           boolean pursuing) {
        double limit = leash(sighting, provoked, pursuing);
        return agentFromAnchor <= limit && targetFromAnchor <= limit + 4;
    }

    /** Lower is better placed for a shared mob: distance, with armed and idle workers preferred. */
    static double allocationKey(double distance, boolean armed, boolean busy) {
        return distance + (armed ? 0 : 8) + (busy ? 4 : 0);
    }

    /** One fighter for an ordinary mob, two for a dangerous one, two more when a teammate on it asks for help. */
    static int fighters(double danger, boolean distress) {
        return (danger >= 2 ? 2 : 1) + (distress ? 2 : 0);
    }

    /**
     * Should this worker take a mob that others also see? {@code engaged} armed teammates already
     * fight it and {@code better} free teammates are better placed.
     */
    static boolean assigned(double danger, int engaged, int better, boolean distress) {
        int open = fighters(danger, distress) - engaged;
        return open > 0 && better < open;
    }
}
