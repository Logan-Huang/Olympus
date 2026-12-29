package dev.olympus.server;

import java.lang.ref.WeakReference;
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

    /** A worker without a weapon still takes on up to three weak mobs, with a hit in hand for each of them, while fed. */
    static boolean bareHanded(boolean weak, int crowd, double health, int food, boolean provoked) {
        return weak && crowd <= 3 && food > 6 && health >= 5 + crowd;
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

    /** Preparing ahead of night must leave a portable table and two handles. Miners also
     * keep eight boards for fuel and enough cobble for a furnace and a replacement pick. */
    static Arms spareArms(int logs, int planks, int sticks, int stone, int tables, boolean miner) {
        int spareRock = miner ? Math.max(0, stone - 11) : stone;
        var order = arms(logs, planks, sticks, spareRock, tables);
        if (order == null) return null;
        int used = (tables > 0 ? 0 : 4) + (order.sticks() ? 2 : 0) + (spareRock >= 2 ? 0 : 2);
        int leftSticks = order.sticks() ? 3 : sticks - 1;
        int reserve = (tables > 0 ? 0 : 4) + (leftSticks >= 2 ? 0 : 2) + (miner ? 8 : 0);
        return logs * 4 + planks - used >= reserve ? order : null;
    }

    static boolean sparePick(int stoneCuts, int wear, int oreCuts) {
        return oreCuts >= MiningReserve.ORE_RESERVE && stoneCuts - Math.max(1, wear) >= 64;
    }

    /** A mob's blow on easy, normal or hard, as vanilla scales it. */
    static double onDifficulty(double blow, int difficulty) {
        return switch (difficulty) {
            case 0 -> 0;
            case 1 -> Math.min(blow / 2 + 1, blow);
            case 3 -> blow * 1.5;
            default -> blow;
        };
    }

    /** What is left of a blow after armor points and toughness. */
    static double blow(double raw, double armor, double toughness) {
        double held = Math.clamp(armor - raw / (2 + toughness / 4), armor * 0.2, 20);
        return raw * (1 - held / 25);
    }

    /** Too hurt to step up to an attacker: it lets the other come, and strikes as it does. */
    static boolean frail(double health, double blow) {
        return health < 8 && health < 3 * blow;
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

    /**
     * The same floor where nobody shoots. A worker that keeps its distance between blows is rarely hit, and turning
     * away from a mob that is already on it costs more than finishing it. So it leaves when the next hit through its
     * armor could be the last. Never above six, or eight in a crowd: a mob that kills in one hit is not outrun either.
     */
    static double retreatHealth(int hostiles, double blow) {
        return hostiles > 1 ? Math.clamp(1.5 * blow, 3, 8) : Math.clamp(1.1 * blow, 2.5, 6);
    }

    /** A fresh fight there needs room for one more hit than continuing one. */
    static boolean healthyEnough(double health, int hostiles, boolean engaged, boolean provoked, double blow) {
        double floor = retreatHealth(hostiles, blow);
        if (!engaged && !provoked) floor = Math.max(floor, Math.clamp((hostiles > 1 ? 2 : 1.5) * blow + 0.5, 4, 9));
        return health > floor;
    }

    /** Avoid backing into hazards in a portal room for a pair of weak attackers. */
    static boolean standAgainstSilverfish(double health, int armor, int crowd, double danger, double distance) {
        return health > 8 && armor >= 12 && crowd <= 2 && danger <= 0.8 && distance <= 6;
    }

    static final int ARCHER_RANGE = 16;

    /** On a repeated retreat, break a tie between the two flanks toward the interrupted walk.
     * Never exchange arrow clearance or distance from the shooter for progress on the job. */
    static final class ArcherPass<T> {
        private WeakReference<T> job;
        private int shooter, started;
        private ArcherRules.Heading travel;

        void begin(T work, int id, int now, double dx, double dz) {
            double speed = Math.hypot(dx, dz);
            travel = work != null && job != null && job.get() == work && shooter == id
                    && now > started && now - started <= 300 && speed > .04
                    ? new ArcherRules.Heading(dx / speed, dz / speed) : null;
            job = work == null ? null : new WeakReference<>(work);
            shooter = id;
            started = now;
        }

        int side(int run, int id, ArcherRules.Heading out, ArcherRules.Heading last,
                 List<ArcherRules.Line> due, List<ArcherRules.Heading> ranked) {
            // Only choose a side when going almost straight out. Never reverse a committed dodge.
            if (travel == null || started != run || id != shooter || due.size() != 1 || last == null
                    || last.dot(out) < Math.cos(Math.PI / 16)) return 0;
            var first = ranked.getFirst();
            if (first.dot(travel) >= 0 || first.dot(out) <= 0) return 0;
            var line = due.getFirst();
            for (int i = 1; i < Math.min(7, ranked.size()); i++) {
                var other = ranked.get(i);
                if (other.dot(travel) > 0 && other.dot(last) > 0
                        && Math.abs(other.dot(out) - first.dot(out)) < 1e-9
                        && line.cleared(other) + 1e-9 >= line.cleared(first)) return i;
            }
            return 0;
        }
    }

    /** Resolve immediate danger before applying the usual distance and target-retention bonuses. */
    static int priority(double distance, boolean freshHit, boolean drawingBow) {
        if (distance <= 3.5) return freshHit ? 0 : 1;
        if (freshHit) return 2;
        return drawingBow && distance <= ARCHER_RANGE ? 3 : 4;
    }

    /** A lone bow skeleton shoots even while a worker retreats. Counter it inside its
     * firing range and finish the exchange, even when ordinary travel is too risky. */
    static boolean duelArcher(int crowd, boolean counted, double distance, boolean engaged, boolean provoked) {
        return crowd == (counted ? 1 : 0) && (distance <= ARCHER_RANGE || engaged || provoked);
    }

    /** Repeated punches push a strafing archer well past the original sighting.
     * Permit up to three more blocks per landed melee hit while still in close contact. */
    static boolean closeDuel(int hits, int quietTicks, double gap, double fromStart, double leash) {
        return hits > 0 && quietTicks <= 50 && gap <= 7 && fromStart <= Math.min(72, leash + 3 * hits);
    }

    enum Move { STRIKE, JUMP, WAIT, APPROACH, BACK_OFF, STRAFE, HOLD }

    /** Keep up with an archer's knockback instead of backing away as for a melee attacker. */
    static Move archerMove(double gap, boolean inReach, boolean ready, boolean shield, boolean dodge) {
        // A player can swing during a sidestep. Losing this swing lets the
        // skeleton back out of reach and take another shot.
        if (ready && inReach) return Move.STRIKE;
        if (!shield && dodge) return Move.STRAFE;
        if (!inReach) return Move.APPROACH;
        if (shield) return Move.HOLD;
        return gap < 1.9 ? Move.STRAFE : Move.APPROACH;
    }

    /** Count consecutive ticks of visible draw. Begin a sidestep or keep a shield up
     * ahead of a full draw, then allow a short flight time after release. */
    static final class BowDraw {
        private int last;
        private int ticks;
        private int until;

        boolean imminent(int now, boolean drawing, double distance) {
            ticks = !drawing ? 0 : last + 1 == now ? ticks + 1 : 1;
            last = now;
            if (ticks >= 14) until = now + Math.max(5, 3 + (int) Math.ceil(distance / 1.5));
            return now < until;
        }
    }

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

    /** A shield needs to be active before impact. Do not abandon a guard already in use. */
    static boolean lateToRaise(double flightTicks, boolean guarding) {
        return !guarding && flightTicks <= SHIELD_DELAY;
    }

    /** A critical worker can counter up close. Do not force an exposed charge from across a field. */
    static boolean exposedToArcher(double health, double distance, boolean shield, boolean launcher, boolean landedRecently) {
        return health <= 6 && distance > 5 && !shield && !launcher && !landedRecently;
    }

    /** One automatic bare-handed exchange. Compare two real wounds with the damage the
     * worker estimates it dealt between them. Keep an extra punch's margin for a close finish. */
    static final class BareDuel {
        private final int shooter;
        private double health, previousLeft, finish;
        private int last = -1, exitUntil;
        private boolean losing;

        private BareDuel(int shooter, double health) {
            this.shooter = shooter;
            this.health = health;
        }

        static BareDuel begin(int shooter, double health, boolean busy, String reason, boolean answering) {
            return busy && !answering && (reason.equals("hostile") || reason.equals("retaliate"))
                    ? new BareDuel(shooter, health) : null;
        }

        static boolean exposed(int armor, boolean shield, boolean armed) {
            return armor == 0 && !shield && !armed;
        }

        void observe(int now, double hp, int arrowOwner, double left) {
            if (hp == health) return;
            double damage = health - hp;
            health = hp;
            boolean wounded = damage > 0 && arrowOwner == shooter;
            losing = wounded && last >= 0 && now > last && now - last <= 100 && hp > 0 && hp <= 6 && hp <= damage;
            finish = Math.max(2, previousLeft - left + 1);
            previousLeft = left;
            last = wounded ? now : -1;
        }

        // Allow knockback to settle. Check the ground just once, while this wound is fresh.
        boolean tryExit(int now, double left) {
            if (!losing || now - last >= ArcherRules.FULL_DRAW || left <= finish) return false;
            losing = false;
            return true;
        }

        void departing(int now) { exitUntil = now + ArcherRules.FULL_DRAW; }

        boolean leaving(int now, int id) { return shooter == id && now < exitUntil; }
    }

    record Approach(double distance, double ticks) {}

    /**
     * Closest point of an observed projectile's path to a target point within {@code horizon} ticks.
     * Each tick is a straight segment, then gravity bends the next one, as in vanilla.
     */
    static Approach closest(double px, double py, double pz, double vx, double vy, double vz, double gravity,
                            double tx, double ty, double tz, int horizon) {
        return closest(px, py, pz, vx, vy, vz, gravity, 1, tx, ty, tz, horizon);
    }

    static Approach closest(double px, double py, double pz, double vx, double vy, double vz, double gravity,
                            double drag, double tx, double ty, double tz, int horizon) {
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
            vx *= drag;
            vz *= drag;
            vy = vy * drag - gravity;
        }
        return new Approach(best, when);
    }

    /** An airborne projectile that will pass within reach of the body soon enough to guard against. */
    static boolean incoming(Approach approach, double speed) {
        return speed > 0.25 && approach.distance() < 1.5 && approach.ticks() > 0 && approach.ticks() <= 14;
    }

    static boolean earlier(Approach candidate, Approach current) {
        return current == null || candidate.ticks() < current.ticks()
                || candidate.ticks() == current.ticks() && candidate.distance() < current.distance();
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
        // A ledge can be steeper than 45 degrees while still in bow range.
        // Allow three blocks above the sight line to bracket the low arc.
        // The flight simulation must still reach that height.
        double low = Math.min(-Math.PI / 3, Math.atan2(rise, distance));
        double high = Math.max(Math.PI / 4, Math.atan2(rise + 3, distance));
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
     * Should this worker take a mob that others also see? {@code engaged} armed and {@code bare} unarmed teammates
     * already fight it and {@code better} free teammates are better placed. An armed worker relieves one with bare
     * hands. An unarmed one never adds to a fight that already has its fighters, and nobody is a third.
     */
    static boolean assigned(double danger, int engaged, int bare, int better, boolean armed, boolean distress) {
        int fighters = fighters(danger, distress);
        int open = Math.min(fighters - engaged - (armed ? 0 : bare), fighters + 1 - engaged - bare);
        return open > 0 && better < open;
    }
}
