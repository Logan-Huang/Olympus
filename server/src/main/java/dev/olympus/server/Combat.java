package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CombatPlan.Kind;
import dev.olympus.server.CombatPlan.Move;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.monster.illager.SpellcasterIllager;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Armed engagement with hostile mobs through a player's own inputs: look, walk, sprint, jump,
 * change the held item, raise a shield, draw a bow and attack. The server decides every hit,
 * block, arrow and point of wear. Targets come only from what the agent can see: the mob,
 * its pose, its projectiles and the injuries it causes. Never a mob's hidden AI target.
 *
 * <p>Hostiles are attacked on sight within {@link #SIGHT} blocks, busy or idle. The crew shares what
 * each worker saw through a small board so one or two well-placed fighters take a mob and the rest
 * keep working unless asked for help.
 *
 * <p>Work is bounded: two capped entity queries per scan, one scan every four ticks (eight while
 * fighting), at most six sight rays per scan, a short memory of failed rays and one projectile
 * query per tick while an archer is in view.
 */
final class Combat {
    /**
     * What a fighter last told its crew: where it stands, whether it can fight and is busy, its
     * opponent (-1 for none), whether it was attacked or wants help, and the hostiles it saw with
     * their distances. Only observations, never a mob's AI state.
     */
    record Post(UUID agent, String alias, Level level, Vec3 where, long until, boolean armed, boolean ready,
                boolean busy, int target, boolean attacked, boolean help, int[] seen, float[] range) {
        float sees(int id) {
            for (int i = 0; i < seen.length; i++) if (seen[i] == id) return range[i];
            return -1;
        }
    }

    private enum Mode { MELEE, BOW, CROSSBOW }
    /** How this worker takes its target: armed, bare-handed, leading it to an armed teammate, arming first, or walking up to a creeper. */
    private enum Plan { FIGHT, BARE, KITE, ARM, STALK, NONE }
    /** {@code answering} marks a mob taken only because a teammate called for help. */
    private record Pick(Mob mob, boolean provoked, boolean urgent, String reason, boolean answering) {}

    /** Where the worker stood when it first saw a mob, for the leash. */
    private static final class Sighting {
        final Vec3 from;
        final double range;
        /** The tick this mob first came into view. */
        final int since;
        int last;
        int approaches;

        Sighting(Vec3 from, double range, int last) {
            this.from = from;
            this.range = range;
            this.since = last;
            this.last = last;
        }
    }

    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
    private static final EntityTypeTest<Entity, Projectile> PROJECTILES = EntityTypeTest.forClass(Projectile.class);
    private static final EntityTypeTest<Entity, LivingEntity> LIVING = EntityTypeTest.forClass(LivingEntity.class);
    private static final int CANDIDATES = 16;
    private static final int NEAR_CANDIDATES = 12;
    private static final int RAYS = 6;
    /** Ticks before a failed sight ray to the same mob is tried again, so rays rotate through a crowd. */
    private static final int HIDDEN = 24;
    /** A busy worker notices a mob that is not yet a threat after this many ticks in view. */
    private static final int NOTICE = 20;
    private static final int SEEN = 8;
    private static final int RETALIATE = 100;
    private static final int WITNESS = 60;
    private static final int STALL = 200;
    private static final int UNSEEN = 40;
    private static final int RECOVERY = 200;
    /**
     * Attack-on-sight range. Past a skeleton's 16-block firing range so archers are met first, inside
     * the 35-block zombie follow range, and short enough that a busy worker's job is within an easy walk.
     */
    static final double SIGHT = 24;
    private static final double NEAR = 10;
    private static final double CROWD = 8;
    /** Strike when the gap to the target's box is within this, short of vanilla's 3-block reach. */
    private static final double STRIKE_EDGE = 2.55;
    /** A narrow mob's melee box reaches about this far, centre to centre, in the same units as {@link CombatPlan#melee}. */
    private static final double MOB_REACH = 1.43;
    private static final double ARROW_SPEED = 3.0;
    private static final double BOLT_SPEED = 3.15;

    private final String alias;
    private final int baseline;
    private int lastStamp;
    private final Map<UUID, Post> board;
    private final Navigator navigator = new Navigator();
    private final Map<Integer, Integer> ignored = new HashMap<>();
    private final Map<Integer, Integer> hidden = new HashMap<>();
    private final Map<Integer, Sighting> sightings = new HashMap<>();
    private final int[] seenIds = new int[SEEN];
    private final float[] seenRange = new float[SEEN];
    private int seenCount;
    private double anchorRange;
    private Plan plan = Plan.NONE;
    private boolean urgent;
    /** The last {@link #assigned} answer needed a teammate's call for help. */
    private boolean onCall;
    private boolean helpWanted;
    private boolean handoff;
    private boolean busy;
    private int heldSince;
    private int nextHelp;
    private int clock;
    private Armory arming;
    private int armRetry;
    private Post mate;
    private int loadSince = -1;
    private int loadScans;
    private int loadRays;
    private int loadCandidates;
    private int loadPeak;
    private long loadNanos;
    private Mob target;
    private Hostiles.Profile profile;
    private boolean provoked;
    private String reason = "";
    private Vec3 anchor;
    private int engagedAt;
    private int progressAt;
    private int visibleAt;
    private int nextScan;
    private int strafeUntil;
    private int recoverUntil;
    private int jumpedAt;
    private int rangedBlockedUntil;
    private int hits;
    private int crits;
    private int shots;
    private int blockedAims;
    private double dealt;
    private float targetHealth;
    private Vec3 seenAt;
    private Vec3 drift = Vec3.ZERO;
    private double closing = 1;
    private boolean jumped;
    private boolean using;
    private boolean routed;
    private boolean guarding;
    private boolean unreachable;
    private boolean disabledNoted;
    private int strafe = 1;
    private Mode mode = Mode.MELEE;
    private double danger;
    private int crowd;
    /** Observed middle of the nearby attackers, or null with one or none. */
    private Vec3 crowdCenter;
    /** Up to four close melee attackers from the last scan. Their positions are read again every tick. */
    private final List<Mob> brawlers = new ArrayList<>(4);
    private boolean avoid;
    private boolean archers;
    private Equipment dressing;
    private UUID killed;
    private Post assist;
    private String detail = "";

    Combat(EntityPlayerMPFake player, String alias, Map<UUID, Post> board) {
        this.alias = alias;
        this.board = board;
        // A hit taken before a stop, resume or dimension change is not a fresh provocation.
        baseline = lastStamp = player.getLastHurtByMobTimestamp();
        // Spread a crew's scans over the interval so fifteen workers never all query on one tick.
        nextScan = Math.floorMod(player.getId(), 4);
    }

    /**
     * Must this fight start now even if the job is mid-interaction? An attacker, an attack on a
     * teammate or a mob already at arm's length cannot wait. A mob seen across a field can.
     */
    boolean pressing(EntityPlayerMPFake p) {
        return target != null && (urgent || provoked || plan == Plan.KITE || p.distanceTo(target) <= 6);
    }

    /**
     * Does a fight under way keep the controls while a calm creeper is still outside its fuse reach?
     * Handing over to the creeper response at the first sign of approach would leave the current
     * opponent free to hit a worker who is only bracing. Beyond six blocks the fight goes on. Closer,
     * it goes on while the opponent is nearer than the creeper, until the creeper comes within
     * reach of a charged hit at 3.5 blocks. A swelling, charged or lit creeper always takes over.
     */
    boolean holds(EntityPlayerMPFake p, Creeper creeper) {
        if (target == null || target == creeper || !target.isAlive() || plan == Plan.STALK || plan == Plan.ARM) return false;
        if (!CreeperDefense.calm(creeper)) return false;
        double gap = p.distanceTo(creeper);
        return gap > 6 || gap > 3.5 && p.distanceTo(target) < gap;
    }

    /**
     * Where the nearest armed teammate fit to fight stands, by the crew board, within forty blocks.
     * A worker too hurt to meet a creeper leads it there instead of across the map. Null for none.
     */
    Vec3 rally(EntityPlayerMPFake p) {
        long time = p.level().getGameTime();
        Vec3 nearest = null;
        double best = 40 * 40;
        for (var post : board.values()) {
            if (post.until() < time || post.agent().equals(p.getUUID()) || post.level() != p.level()
                    || !post.armed() || !post.ready()) continue;
            double distance = post.where().distanceToSqr(p.position());
            if (distance < best) {
                best = distance;
                nearest = post.where();
            }
        }
        return nearest;
    }

    /** The job could not pause at a safe checkpoint yet. Keep the target, but give up after ten seconds. */
    void waiting(EntityPlayerMPFake p, int now) {
        if (heldSince == 0) heldSince = now;
        detail = "finishing a step before fighting";
        if (now - heldSince > 200) {
            heldSince = 0;
            end(p, now, "busy", 200);
        }
    }

    String detail() { return detail; }

    /** A short window after a fight in which a worker with a paused task may eat. */
    boolean recovering(int now) { return now < recoverUntil; }

    /** The last confirmed kill, once, so other reflexes can drop their memory of it. */
    UUID takeKilled() {
        var id = killed;
        killed = null;
        return id;
    }

    /**
     * Choose, keep or drop a fight. No inputs. True when the agent should take control this tick.
     */
    boolean plan(EntityPlayerMPFake p, int now, boolean busy) {
        clock = now;
        this.busy = busy;
        if (target != null) {
            if (target.isDeadOrDying()) finish(p, now);
            else if (!target.isAlive() || !valid(p, target, now)) {
                if (target.isRemoved()) killed = target.getUUID();
                end(p, now, "lost", 0);
            }
        }
        int stamp = p.getLastHurtByMobTimestamp();
        boolean hurt = stamp != baseline && stamp != lastStamp;
        lastStamp = stamp;
        if (now >= nextScan || hurt) {
            nextScan = now + (target == null ? 4 : 8);
            long started = System.nanoTime();
            var pick = scan(p, now, busy);
            decide(p, now, busy, pick);
            publish(p);
            account(now, System.nanoTime() - started);
        } else if (target != null) {
            check(p, now);
        }
        return target != null || assist != null || dressing != null;
    }

    /** Carry out the current fight. False once it is over for this tick. */
    boolean act(EntityPlayerMPFake p, int now, Tasks tasks) {
        heldSince = 0;
        if (dressing != null && target != null && p.distanceTo(target) < 6) {
            dressing.stop(p);
            dressing = null;
        }
        if (dressing != null) {
            var outcome = dressing.tick(p);
            if (outcome == Skill.Outcome.RUNNING) {
                detail = "putting on armor";
                return true;
            }
            dressing.stop(p);
            Olympus.LOG.info("event=combat_dress agent={} outcome={} detail={}", alias, outcome, dressing.detail());
            dressing = null;
            return target != null;
        }
        if (target == null) return assist != null && help(p, now);
        observe(p, now);
        noteShield(p);
        boolean ok = switch (plan) {
            case ARM -> arm(p, now, tasks);
            case STALK -> stalk(p, now);
            case KITE -> kite(p, now);
            case BARE -> melee(p, now);
            default -> fight(p, now);
        };
        if (!ok && target != null) {
            if (unreachable) end(p, now, "unreachable", 600);
            else replan(p, now);
        }
        if (target == null) {
            standDown(p);
            return false;
        }
        return true;
    }

    private boolean fight(EntityPlayerMPFake p, int now) {
        var chosen = choose(p, now);
        if (chosen != mode) {
            Olympus.LOG.info("event=combat_mode agent={} target={} mode={} distance={}", alias, name(target), chosen,
                    round(p.distanceTo(target)));
            if (mode != Mode.MELEE) standDown(p);
            mode = chosen;
        }
        return mode == Mode.MELEE ? melee(p, now) : shoot(p, now);
    }

    void release(EntityPlayerMPFake p) {
        if (target != null) {
            Olympus.LOG.info("event=combat_end agent={} target={} reason=interrupted hits={}", alias, name(target), hits);
            // A creeper is handed to CreeperDefense. Let it finish the exchange before walking up again.
            if (plan == Plan.STALK) ignored.put(target.getId(), clock + 40);
            target = null;
        }
        stopArming(p);
        standDown(p);
        if (dressing != null) {
            dressing.stop(p);
            dressing = null;
        }
        assist = null;
        plan = Plan.NONE;
        board.remove(p.getUUID());
        detail = "";
    }

    // ---- Selection ----

    private Pick scan(EntityPlayerMPFake p, int now, boolean busy) {
        ignored.values().removeIf(until -> until <= now);
        hidden.values().removeIf(until -> until <= now);
        if (sightings.size() > 24) sightings.values().removeIf(seen -> now - seen.last > 600);
        // Two capped queries: close mobs always fill first, so a crowd across the field cannot hide an
        // attacker at arm's length. A mob behind a wall a moment ago is skipped and costs no ray.
        var mobs = new ArrayList<Mob>(NEAR_CANDIDATES + CANDIDATES + 2);
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(NEAR, 6, NEAR),
                mob -> Hostiles.profile(mob) != null && !hidden.containsKey(mob.getId()), mobs, NEAR_CANDIDATES);
        var close = p.getBoundingBox().inflate(NEAR, 6, NEAR);
        var far = new ArrayList<Mob>(CANDIDATES);
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(SIGHT, 10, SIGHT), mob -> Hostiles.profile(mob) != null
                && !hidden.containsKey(mob.getId()) && !mob.getBoundingBox().intersects(close), far, CANDIDATES);
        mobs.addAll(far);
        if (target != null && !mobs.contains(target)) mobs.add(target);
        if (p.getLastHurtByMob() instanceof Mob attacker && Hostiles.profile(attacker) != null && !mobs.contains(attacker))
            mobs.add(attacker);
        mobs.sort(Comparator.comparingDouble(p::distanceToSqr));
        loadCandidates += mobs.size();
        loadPeak = Math.max(loadPeak, mobs.size());
        // Injuries other players can see: a teammate or the owner was just hurt by this mob.
        var attackers = new HashSet<Integer>();
        var owners = new HashSet<Integer>();
        for (var other : p.level().players()) {
            if (other == p || !other.isAlive() || other.isSpectator() || other.distanceToSqr(p) > SIGHT * SIGHT) continue;
            if (other.getLastHurtByMob() instanceof Mob mob && other.tickCount - other.getLastHurtByMobTimestamp() <= WITNESS) {
                attackers.add(mob.getId());
                // A human, such as the owner, gets a full response. Teammates share the allocation.
                if (!(other instanceof EntityPlayerMPFake)) owners.add(mob.getId());
            }
        }
        long time = p.level().getGameTime();
        for (var post : board.values()) {
            if (post.until() >= time && post.attacked() && post.target() >= 0 && !post.agent().equals(p.getUUID())
                    && post.level() == p.level() && post.where().distanceToSqr(p.position()) <= SIGHT * SIGHT)
                attackers.add(post.target());
        }
        boolean launcher = launcherSlot(p) >= 0;
        boolean armedNow = bestMelee(p, null) instanceof CombatPlan.Weapon weapon && weapon.damage() >= 4 || launcher;
        danger = 0;
        crowd = 0;
        brawlers.clear();
        double sumX = 0, sumZ = 0;
        avoid = false;
        archers = false;
        handoff = false;
        seenCount = 0;
        int rays = 0;
        Pick best = null;
        double bestScore = Double.MAX_VALUE;
        for (var mob : mobs) {
            var kind = Hostiles.profile(mob);
            if (!observable(p, mob)) continue;
            double distance = p.distanceTo(mob);
            if (distance > SIGHT && mob != target) continue;
            boolean hitMe = p.getLastHurtByMob() == mob && p.getLastHurtByMobTimestamp() != baseline
                    && p.tickCount - p.getLastHurtByMobTimestamp() <= RETALIATE;
            boolean ally = attackers.contains(mob.getId());
            // An enderman hunt fights endermen itself from a roofed stance. Combat's guard looks at eyes.
            if (EnderHunt.owns(p, mob)) continue;
            boolean creepy = mob instanceof Enderman enderman && enderman.isCreepy() && distance <= 6;
            // Neutral mobs, and spiders in daylight, are left alone unless they attack. No ray is spent on them.
            boolean calm = kind.kind() == Kind.NEUTRAL || kind.shy() && !mob.isAggressive();
            if (calm && !hitMe && !ally && !creepy) continue;
            if (mob != target && !hitMe) {
                if (rays >= RAYS) continue;
                rays++;
                if (!p.hasLineOfSight(mob)) {
                    hidden.put(mob.getId(), now + HIDDEN + Math.floorMod(mob.getId(), 8));
                    continue;
                }
            } else if (!p.hasLineOfSight(mob) && !(mob == target && now - visibleAt <= UNSEEN)) continue;
            if (kind.kind() == Kind.AVOID) {
                avoid |= distance <= 16;
                continue;
            }
            var sighting = sightings.get(mob.getId());
            if (sighting == null) {
                sighting = new Sighting(p.position(), distance, now);
                if (sightings.size() < 48) sightings.put(mob.getId(), sighting);
            }
            sighting.last = now;
            if (distance <= CROWD && Math.abs(mob.getY() - p.getY()) <= 4) {
                danger += kind.danger() * Math.max(0.35, mob.getHealth() / Math.max(1, mob.getMaxHealth()));
                crowd++;
                sumX += mob.getX();
                sumZ += mob.getZ();
                if (kind.kind() != Kind.RANGED && brawlers.size() < 4) brawlers.add(mob);
            }
            boolean ranged = kind.kind() == Kind.RANGED || kind.kind() == Kind.FLYING;
            if (ranged && distance <= 18) archers = true;
            boolean explosive = kind.kind() == Kind.EXPLOSIVE;
            if (ignored.containsKey(mob.getId()) && !hitMe) continue;
            // A burning mob in daylight or a mob in lava is left to the sun and the fire.
            if (mob.isInLava() || mob.isOnFire() && !mob.fireImmune() && !hitMe && !ally && distance > 6) continue;
            if (explosive && sighting.approaches > 4) continue;
            if (!reachable(p, mob, kind, launcher, distance)) continue;
            if (seenCount < SEEN) {
                seenIds[seenCount] = mob.getId();
                seenRange[seenCount++] = (float) distance;
            }
            boolean provoked = hitMe || ally;
            // Self-defence and the owner's defence skip the crew's allocation.
            boolean urgent = hitMe || owners.contains(mob.getId());
            // A hunting task may name one hostile it has seen. That quarry is this worker's own, so it
            // skips the crew's allocation, but every refusal still applies.
            boolean hunted = HuntIntent.wants(p, mob);
            // A busy worker looks up from its job after a second for a mob that is not yet a threat.
            boolean noticed = now - sighting.since >= NOTICE || sightings.get(mob.getId()) != sighting;
            if (busy && mob != target && !urgent && !hunted && distance > 6 && !noticed) continue;
            boolean answering = false;
            if (mob == target) {
                handoff = !provoked && hits == 0 && !this.provoked && distance > 5 && yields(p, mob, kind, armedNow, busy, distance);
                if (handoff) continue;
            } else if (!urgent && !hunted) {
                if (!assigned(p, mob, kind, armedNow, busy, distance, owners.contains(mob.getId()))) continue;
                answering = onCall;
            }
            // Finish the current opponent unless another attacker is clearly closer. Prefer the weakest.
            // A creeper waits behind anything that is already swinging.
            double score = distance - (mob == target ? 6 : 0) - (hitMe ? 3 : 0) - (ally ? 3 : 0) - (hunted ? 2 : 0)
                    - 2 * (1 - mob.getHealth() / Math.max(1, mob.getMaxHealth())) + (explosive ? 4 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = new Pick(mob, provoked, urgent, hitMe ? "retaliate" : ally ? "defend" : hunted ? "hunt" : "hostile",
                        answering);
            }
        }
        loadRays += rays;
        crowdCenter = crowd > 1 ? new Vec3(sumX / crowd, p.getY(), sumZ / crowd) : null;
        return best;
    }

    /** Is this worker among the one or two best placed for a mob several teammates can see? */
    private boolean assigned(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean armedNow, boolean busy,
                             double distance, boolean owner) {
        long time = p.level().getGameTime();
        double mine = CombatPlan.allocationKey(distance, armedNow, busy);
        boolean weak = Hostiles.weak(mob);
        int engaged = 0, better = 0;
        boolean distress = owner;
        for (var post : board.values()) {
            if (post.until() < time || post.agent().equals(p.getUUID()) || post.level() != p.level()) continue;
            float seen = post.sees(mob.getId());
            if (post.target() == mob.getId()) {
                if (post.armed()) engaged++;
                distress |= post.help();
            } else if (seen >= 0 && post.target() < 0 && post.ready() && (post.armed() || weak)) {
                double theirs = CombatPlan.allocationKey(seen, post.armed(), post.busy());
                if (theirs < mine || theirs == mine && post.agent().compareTo(p.getUUID()) < 0) better++;
            }
            // A call for help covers the caller's own opponent and anything about to reach it.
            if (post.help() && (post.target() == mob.getId() || seen >= 0 && seen <= 6)
                    && post.where().distanceToSqr(p.position()) <= SIGHT * SIGHT) distress = true;
        }
        double danger = kind.kind() == Kind.EXPLOSIVE ? 1 : kind.danger();
        boolean assigned = CombatPlan.assigned(danger, engaged, better, distress);
        onCall = assigned && !CombatPlan.assigned(danger, engaged, better, false);
        return assigned;
    }

    /** Two workers reached the same mob at once. The one better placed keeps it. */
    private boolean yields(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean armedNow, boolean busy, double distance) {
        long time = p.level().getGameTime();
        double mine = CombatPlan.allocationKey(distance, armedNow, busy);
        int engaged = 0;
        boolean ahead = false, distress = false;
        for (var post : board.values()) {
            if (post.until() < time || post.agent().equals(p.getUUID()) || post.level() != p.level()
                    || post.target() != mob.getId() || !post.armed()) continue;
            engaged++;
            distress |= post.help();
            double theirs = CombatPlan.allocationKey(Math.max(0, post.sees(mob.getId())), true, post.busy());
            ahead |= theirs < mine || theirs == mine && post.agent().compareTo(p.getUUID()) < 0;
        }
        double danger = kind.kind() == Kind.EXPLOSIVE ? 1 : kind.danger();
        return ahead && engaged >= CombatPlan.fighters(danger, distress);
    }

    private void decide(EntityPlayerMPFake p, int now, boolean busy, Pick pick) {
        if (pick == null) {
            if (target != null && handoff) end(p, now, "handoff", 100);
            else if (target != null && now - visibleAt > UNSEEN) end(p, now, "lost", 0);
            if (target == null) offerHelp(p, busy);
            return;
        }
        var mob = pick.mob();
        boolean engaged = target != null;
        boolean provokedNow = pick.provoked() || engaged && mob == target && provoked;
        var how = method(p, mob, provokedNow, now);
        String refusal = refusal(p, mob, engaged, provokedNow, how);
        if (refusal != null && engaged && mob != target && how == Plan.NONE) {
            // A mob this worker cannot take, such as a creeper beside a crowd, does not end the current fight.
            ignored.put(mob.getId(), now + 60);
            return;
        }
        if (refusal != null) {
            if (engaged) end(p, now, refusal, refusal.equals("outnumbered") ? 0 : 100);
            if (!ignored.containsKey(mob.getId())) {
                Olympus.LOG.info("event=combat_decline agent={} target={} reason={} danger={} capacity={} health={}",
                        alias, name(mob), refusal, round(danger), round(capacity(p)), p.getHealth());
                ignored.put(mob.getId(), now + 60);
            }
            return;
        }
        boolean wanted = how == Plan.KITE || CombatPlan.stance(danger, capacity(p), engaged) == CombatPlan.Stance.CALL
                || engaged && p.getHealth() < 12;
        if (mob == target) {
            provoked |= pick.provoked();
            urgent |= pick.urgent();
            if (how != plan) switchPlan(p, how);
            call(p, wanted, how);
            return;
        }
        if (engaged) {
            Olympus.LOG.info("event=combat_switch agent={} from={} to={} reason={}", alias, name(target), name(mob),
                    pick.reason());
            if (plan == Plan.KITE || plan == Plan.STALK) standDown(p);
        } else {
            engagedAt = now;
            hits = crits = shots = 0;
            dealt = 0;
        }
        var sighting = sightings.get(mob.getId());
        // The leash starts where the mob was first seen. A worker that has since moved on, for another
        // fight or its job, sees it afresh from here.
        if (sighting == null || sighting.from.distanceTo(p.position()) > 8) {
            var fresh = new Sighting(p.position(), p.distanceTo(mob), now);
            if (sighting != null) fresh.approaches = sighting.approaches;
            sighting = fresh;
            sightings.put(mob.getId(), sighting);
        }
        if (how == Plan.STALK) sighting.approaches++;
        if (pick.reason().equals("hunt")) {
            // A hunt begins where its quarry stands. The hunting task keeps the outing near home.
            anchor = mob.position();
            anchorRange = p.distanceTo(mob);
        } else {
            anchor = sighting.from;
            anchorRange = sighting.range;
        }
        assist = null;
        target = mob;
        profile = Hostiles.profile(target);
        provoked = pick.provoked();
        urgent = pick.urgent();
        reason = pick.reason();
        progressAt = visibleAt = now;
        targetHealth = target.getHealth();
        seenAt = null;
        drift = Vec3.ZERO;
        closing = 1;
        jumped = false;
        unreachable = false;
        blockedAims = 0;
        plan = how;
        helpWanted = false;
        Olympus.LOG.info("event=combat_engage agent={} target={} id={} reason={} distance={} sighted={} plan={} answering={} busy={} health={} danger={} capacity={} armor={} shield={}",
                alias, name(target), target.getId(), reason, round(p.distanceTo(target)), round(anchorRange), plan,
                pick.answering(), busy, p.getHealth(), round(danger), round(capacity(p)), p.getArmorValue(), ownsShield(p));
        call(p, wanted, how);
        // Dress first when there is time. One vanilla equipment click per tick.
        if (!engaged && dressing == null && (plan == Plan.FIGHT || plan == Plan.STALK) && p.distanceTo(target) >= 7
                && p.onGround() && Equipment.ready(p))
            dressing = new Equipment();
    }

    /** Ask the crew for help once per fight: leading a mob to them, outnumbered, or hurt. */
    private void call(EntityPlayerMPFake p, boolean wanted, Plan how) {
        if (!wanted || helpWanted) return;
        Olympus.LOG.info("event=combat_call agent={} target={} id={} reason={} danger={} capacity={} health={}", alias,
                name(target), target.getId(), how == Plan.KITE ? "kite" : how == Plan.BARE ? "unarmed"
                        : p.getHealth() < 12 ? "hurt" : "outnumbered", round(danger), round(capacity(p)), p.getHealth());
        // Once asked, the call stands until this fight ends.
        helpWanted = true;
    }

    private void switchPlan(EntityPlayerMPFake p, Plan how) {
        Olympus.LOG.info("event=combat_plan agent={} target={} from={} to={}", alias, name(target), plan, how);
        if (plan == Plan.KITE || plan == Plan.STALK || plan == Plan.BARE) standDown(p);
        plan = how;
        progressAt = clock;
    }

    /**
     * How this worker takes a hostile. Armed: fight it. A creeper: walk up and let CreeperDefense
     * trade the blow. Unarmed: make a sword when there is time, punch a weak mob, or lead a strong
     * one to an armed teammate. NONE leaves it to retreat and cover.
     */
    private Plan method(EntityPlayerMPFake p, Mob mob, boolean provokedNow, int now) {
        if (mob instanceof Creeper creeper) return stalkable(p, creeper) ? Plan.STALK : Plan.NONE;
        if (arming != null) return Plan.ARM;
        if (armed(p, mob)) return Plan.FIGHT;
        double distance = p.distanceTo(mob);
        if (now >= armRetry && distance > 8 && Armory.arms(p) != null) return Plan.ARM;
        if (CombatPlan.bareHanded(Hostiles.weak(mob), crowd, p.getHealth(), p.getFoodData().getFoodLevel(), provokedNow)
                && fistSlot(p) >= 0) return Plan.BARE;
        if (provokedNow || distance <= 12) {
            mate = armedMate(p);
            if (mate != null) return Plan.KITE;
        }
        return Plan.NONE;
    }

    /** Re-check the standing limits between scans. */
    private void check(EntityPlayerMPFake p, int now) {
        String refusal = refusal(p, target, true, provoked, plan);
        if (refusal != null) {
            end(p, now, refusal, refusal.equals("outnumbered") ? 0 : 100);
            return;
        }
        boolean ranged = profile.kind() == Kind.RANGED || profile.kind() == Kind.FLYING || mode != Mode.MELEE;
        // A mob that keeps backing off or shooting while it still takes damage earns a longer chase.
        boolean pursuing = (closing < -0.02 || ranged) && now - progressAt <= 100;
        if (anchor != null && plan != Plan.KITE && !CombatPlan.leashed(anchor.distanceTo(p.position()),
                anchor.distanceTo(target.position()), anchorRange, provoked, pursuing)) {
            end(p, now, "leash", 300);
            return;
        }
        int limit = plan == Plan.KITE ? 600 : plan == Plan.ARM ? 900 : STALL;
        if (now - progressAt > limit || plan == Plan.KITE && now - engagedAt > 900) end(p, now, "stalled", 600);
    }

    private String refusal(EntityPlayerMPFake p, Mob mob, boolean engaged, boolean provokedNow, Plan how) {
        if (avoid) return "avoid";
        // A creeper is never fought with a plain weapon plan. Too hurt, hungry or crowded to walk up is "unready".
        if (how == Plan.NONE) return mob instanceof Creeper ? "unready" : "unarmed";
        double health = p.getHealth();
        // Leading a mob to help is itself the retreat, until a worker is too hurt to run.
        if (how == Plan.KITE) return health <= 6 ? "health" : null;
        int food = p.getFoodData().getFoodLevel();
        if (food <= 0 || !provokedNow && !engaged && food <= 6) return "hunger";
        if (!CombatPlan.healthyEnough(health, Math.max(1, crowd), engaged, provokedNow)) return "health";
        if (how != Plan.ARM && CombatPlan.stance(danger, capacity(p), engaged) == CombatPlan.Stance.WITHDRAW)
            return "outnumbered";
        return null;
    }

    /** Tell the crew what this worker sees and does. Read by teammates on their own next scan. */
    private void publish(EntityPlayerMPFake p) {
        boolean armedNow = bestMelee(p, null) instanceof CombatPlan.Weapon weapon && weapon.damage() >= 4
                || launcherSlot(p) >= 0;
        boolean ready = p.getHealth() > 12 && p.getFoodData().getFoodLevel() > 6 && !avoid;
        board.put(p.getUUID(), new Post(p.getUUID(), alias, p.level(), p.position(), p.level().getGameTime() + 20,
                armedNow, ready, busy, target == null ? -1 : target.getId(), target != null && provoked,
                target != null && helpWanted, java.util.Arrays.copyOf(seenIds, seenCount),
                java.util.Arrays.copyOf(seenRange, seenCount)));
    }

    private void account(int now, long nanos) {
        loadScans++;
        loadNanos += nanos;
        if (loadSince < 0) loadSince = now;
        if (now - loadSince < 1200) return;
        Olympus.LOG.info("event=combat_load agent={} ticks={} scans={} rays={} candidates={} peak={} micros={} sightings={} hidden={}",
                alias, now - loadSince, loadScans, loadRays, loadCandidates, loadPeak,
                loadScans == 0 ? 0 : loadNanos / 1000 / loadScans, sightings.size(), hidden.size());
        loadSince = now;
        loadScans = loadRays = loadCandidates = loadPeak = 0;
        loadNanos = 0;
    }

    /** The nearest armed teammate within forty blocks that the crew board reports. */
    private Post armedMate(EntityPlayerMPFake p) {
        long time = p.level().getGameTime();
        Post nearest = null;
        double best = 40 * 40;
        for (var post : board.values()) {
            if (post.until() < time || post.agent().equals(p.getUUID()) || post.level() != p.level() || !post.armed()) continue;
            double distance = post.where().distanceToSqr(p.position());
            if (distance < best) {
                best = distance;
                nearest = post;
            }
        }
        return nearest;
    }

    private void offerHelp(EntityPlayerMPFake p, boolean busy) {
        if (assist != null || p.getHealth() < 14 || clock < nextHelp) return;
        long time = p.level().getGameTime();
        Post nearest = null;
        double best = Double.MAX_VALUE;
        for (var post : board.values()) {
            if (post.until() < time || !post.help() || post.agent().equals(p.getUUID()) || post.level() != p.level()) continue;
            double distance = post.where().distanceTo(p.position());
            if (distance < best && distance > 5) {
                best = distance;
                nearest = post;
            }
        }
        // A busy worker only answers a call close to its own work.
        if (nearest == null || busy && best > 16 || !CombatPlan.assist(best, p.getHealth(), p.getFoodData().getFoodLevel(),
                bestMelee(p, null) != null || launcherSlot(p) >= 0, false)) return;
        assist = nearest;
        Olympus.LOG.info("event=combat_assist agent={} caller={} distance={} busy={}", alias, nearest.alias(), round(best), busy);
    }

    private boolean help(EntityPlayerMPFake p, int now) {
        var post = board.get(assist.agent());
        if (post == null || post.until() < p.level().getGameTime() || !post.help()) {
            assist = null;
            navigator.stop(p);
            nextHelp = now + 40;
            return false;
        }
        assist = post;
        detail = "helping " + post.alias();
        var result = navigator.tick(p, post.where(), 3);
        if (result == Navigator.Result.WALKING) return true;
        navigator.stop(p);
        assist = null;
        // Arrived or blocked. Look around before answering another call.
        nextHelp = now + 40;
        return false;
    }

    private boolean observable(EntityPlayerMPFake p, Mob mob) {
        if (mob.level() != p.level() || !mob.isAlive() || mob.isRemoved() || mob.isInvisibleTo(p) || !mob.isPickable()
                || p.isAlliedTo(mob) || !p.canAttack(mob) || Hostiles.protectedEntity(mob)
                || mob instanceof ZombieVillager zombie && zombie.isConverting()
                || !Protection.permits(p, mob.blockPosition())
                || !p.level().getWorldBorder().isWithinBounds(mob.getBoundingBox())
                || !NavigationTerrain.loaded(p.level(), p.blockPosition(), mob.blockPosition())) return false;
        // Mounts: only a stack made entirely of hostiles. Never a chicken, a horse or a minecart.
        if (mob.isPassenger() && !(mob.getVehicle() instanceof LivingEntity ride && Hostiles.expendable(ride))) return false;
        for (var rider : mob.getPassengers()) if (!(rider instanceof LivingEntity living && Hostiles.expendable(living))) return false;
        return true;
    }

    private boolean valid(EntityPlayerMPFake p, Mob mob, int now) {
        if (!observable(p, mob) || p.distanceToSqr(mob) > (SIGHT + 8) * (SIGHT + 8)) return false;
        if (p.hasLineOfSight(mob)) visibleAt = now;
        return now - visibleAt <= UNSEEN;
    }

    private static boolean reachable(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean launcher, double distance) {
        double dy = mob.getY() - p.getY();
        if (kind.kind() == Kind.FLYING) return launcher || Math.abs(dy) <= 2.5 && distance <= 5;
        // A drowned or guardian out in deep water would lure a worker in after it, and water stops arrows.
        if (mob.isUnderWater() && distance > 3) return false;
        if (mob.isInWater() && !mob.onGround() && !launcher && distance > 3) return false;
        // A shulker sits in a wall. Only an archer answers it from below or across.
        if (mob.getType() == EntityTypes.SHULKER && !launcher) return false;
        return launcher || Math.abs(dy) <= 3;
    }

    /** Owns a real weapon. A bystander beside the target only delays the swing, it does not disarm. */
    private boolean armed(EntityPlayerMPFake p, Mob mob) {
        var weapon = bestMelee(p, null);
        return weapon != null && weapon.damage() >= 4 || launcherSlot(p) >= 0;
    }

    private double capacity(EntityPlayerMPFake p) {
        var weapon = bestMelee(p, null);
        double dps = Math.max(weapon == null ? 1 : weapon.dps(), launcherSlot(p) >= 0 ? 6 : 0);
        return CombatPlan.capacity(p.getHealth(), p.getMaxHealth(), p.getArmorValue(), dps, ownsShield(p));
    }

    // ---- Unarmed ----

    private boolean arm(EntityPlayerMPFake p, int now, Tasks tasks) {
        if (arming == null) {
            arming = Armory.start(tasks, p);
            if (arming == null) {
                armRetry = now + 1200;
                return replan(p, now);
            }
            Olympus.LOG.info("event=combat_arm agent={} target={} recipe={} distance={}", alias, name(target),
                    arming.recipe(), round(p.distanceTo(target)));
        }
        // No time left: the mob is here. Fight with what there is and finish the sword later.
        boolean hit = p.getLastHurtByMob() == target && p.tickCount - p.getLastHurtByMobTimestamp() <= 10;
        if (p.distanceTo(target) < 3.5 || hit) {
            Olympus.LOG.info("event=combat_arm agent={} outcome=INTERRUPTED distance={}", alias, round(p.distanceTo(target)));
            stopArming(p);
            armRetry = now + 200;
            return replan(p, now);
        }
        var outcome = arming.tick(p);
        if (outcome == Skill.Outcome.RUNNING) {
            detail = "making a weapon to fight a " + name(target);
            progressAt = now;
            return true;
        }
        String made = arming.recipe();
        arming.stop(p);
        arming = null;
        Olympus.LOG.info("event=combat_arm agent={} outcome={} recipe={} weapon={} distance={}", alias, outcome, made,
                Armory.weapon(p), round(p.distanceTo(target)));
        if (outcome != Skill.Outcome.SUCCESS) armRetry = now + 1200;
        Survival.inputs(p).stopMovement();
        return replan(p, now);
    }

    private boolean replan(EntityPlayerMPFake p, int now) {
        var how = method(p, target, provoked, now);
        if (how == Plan.NONE || how == Plan.ARM || how == plan) {
            end(p, now, "unarmed", 100);
            return true;
        }
        switchPlan(p, how);
        return true;
    }

    private void stopArming(EntityPlayerMPFake p) {
        if (arming == null) return;
        arming.stop(p);
        arming = null;
    }

    /** A hotbar slot to punch with: an empty hand or a plain item, never a tool that would wear. */
    private static int fistSlot(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        int selected = inventory.getSelectedSlot();
        if (!inventory.getItem(selected).isDamageableItem()) return selected;
        int plain = -1;
        for (int i = 0; i < 9; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty()) return i;
            if (plain < 0 && !stack.isDamageableItem()) plain = i;
        }
        return plain;
    }

    /**
     * Lead a strong mob to an armed teammate: move toward the teammate's reported position and only
     * turn to push the mob back with a punch when it closes. Teammates read the call for help.
     */
    private boolean kite(EntityPlayerMPFake p, int now) {
        var post = mate == null ? null : board.get(mate.agent());
        if (post == null || post.until() < p.level().getGameTime() || !post.armed()) {
            mate = armedMate(p);
            post = mate;
        }
        if (post == null) {
            end(p, now, "unarmed", 100);
            return true;
        }
        mate = post;
        // An armed teammate has reached it. Step out of the way.
        for (var other : board.values()) {
            if (other.until() >= p.level().getGameTime() && other.armed() && other.target() == target.getId()
                    && !other.agent().equals(p.getUUID()) && other.where().distanceToSqr(target.position()) <= 25) {
                end(p, now, "handoff", 100);
                return true;
            }
        }
        detail = "leading a " + name(target) + " to " + post.alias();
        double gap = horizontal(p, target) - target.getBbWidth() / 2 + 0.3;
        double toMate = post.where().distanceTo(p.position());
        if (toMate > 4) {
            var result = navigator.flee(p, post.where());
            if (result == Navigator.Result.WALKING) {
                progressAt = now;
                return true;
            }
            navigator.stop(p);
        }
        // Beside the teammate, or the way is blocked: face the mob and punch it back when it closes.
        Survival.inputs(p).stopMovement();
        var center = target.getBoundingBox().getCenter();
        Navigator.face(p, center, 60f);
        int slot = fistSlot(p);
        if (slot >= 0 && slot != p.getInventory().getSelectedSlot()) Craft.select(p, slot);
        if (gap < 2.6 && p.getAttackStrengthScale(0) >= 1 && target.hurtTime == 0 && EntityReach.aim(p, target) != null
                && MeleeDefense.strike(p, target)) {
            hits++;
            progressAt = now;
            Olympus.LOG.info("event=combat_hit agent={} target={} damage=1 crit=false sprint=false health={} remaining={} plan=KITE",
                    alias, name(target), p.getHealth(), target.isAlive() ? round(target.getHealth()) : 0);
        }
        return true;
    }

    /**
     * A creeper is attacked on sight by walking up to it. Inside five blocks CreeperDefense takes the
     * controls, meets the creeper with one charged hit at full reach and backs away from any fuse.
     */
    private boolean stalk(EntityPlayerMPFake p, int now) {
        if (!(target instanceof Creeper creeper) || !stalkable(p, creeper) || crowd > 1) {
            end(p, now, "creeper", 100);
            return true;
        }
        detail = "closing on a creeper";
        int slot = MeleeDefense.defenseWeapon(p, creeper);
        if (slot >= 0 && slot != p.getInventory().getSelectedSlot()) Craft.select(p, slot);
        if (p.distanceTo(creeper) <= 4.7) {
            navigator.stop(p);
            Survival.inputs(p).stopMovement();
            Navigator.face(p, creeper.getBoundingBox().getCenter(), 45f);
            return true;
        }
        var result = navigator.tick(p, creeper.position(), 4.4);
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) {
            progressAt = now;
            return true;
        }
        navigator.stop(p);
        end(p, now, "unreachable", 300);
        return true;
    }

    private static boolean stalkable(EntityPlayerMPFake p, Creeper c) {
        int slot = MeleeDefense.defenseWeapon(p, c);
        return slot >= 0 && !p.getInventory().getItem(slot).isEmpty() && p.getHealth() > 12
                && p.getFoodData().getFoodLevel() >= 8 && !c.isPowered() && !c.isIgnited() && c.getSwelling(1) <= 0
                && !c.isPersistenceRequired() && !c.isPassenger() && !c.isVehicle() && c.onGround()
                && Math.abs(c.getY() - p.getY()) <= 1.1 && !c.isInWater();
    }

    // ---- Ending ----

    private void finish(EntityPlayerMPFake p, int now) {
        boolean ours = target.getLastHurtByMob() == p || now - progressAt <= 40 && hits > 0;
        if (ours) {
            killed = target.getUUID();
            Olympus.LOG.info("event=combat_kill agent={} target={} ticks={} hits={} crits={} shots={} damage={} health={}",
                    alias, name(target), now - engagedAt, hits, crits, shots, round(dealt), p.getHealth());
        }
        end(p, now, ours ? "kill" : "dead", 0);
    }

    private void end(EntityPlayerMPFake p, int now, String why, int ignore) {
        if (target == null) return;
        if (!why.equals("kill")) {
            Olympus.LOG.info("event=combat_end agent={} target={} reason={} ticks={} hits={} health={}",
                    alias, name(target), why, now - engagedAt, hits, p.getHealth());
        }
        if (ignore > 0) ignored.put(target.getId(), now + ignore);
        // The post stays until the scan on the next tick replaces it, so teammates never see a gap.
        stopArming(p);
        target = null;
        profile = null;
        plan = Plan.NONE;
        mate = null;
        helpWanted = false;
        nextScan = now;
        recoverUntil = now + RECOVERY;
        detail = "";
        // Put on armour picked up or carried, once nothing is close.
        if (why.equals("kill") || why.equals("dead") || why.equals("lost")) {
            if (dressing == null && crowd <= 1 && p.onGround() && Equipment.ready(p)) dressing = new Equipment();
        }
    }

    // ---- Melee ----

    private boolean melee(EntityPlayerMPFake p, int now) {
        int slot = plan == Plan.BARE ? fistSlot(p) : meleeSlot(p, target);
        if (slot < 0 && plan == Plan.FIGHT && meleeSlot(p, null) >= 0) {
            // Every owned weapon would sweep a teammate or bystander. Circle for a clear angle.
            detail = "waiting for a clear swing at a " + name(target);
            step(p, now, false, target.getBoundingBox().getCenter());
            return true;
        }
        if (slot < 0) return false;
        var inventory = p.getInventory();
        if (slot != inventory.getSelectedSlot()) {
            if (using && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND) using = false;
            if (!Craft.select(p, slot)) return false;
            Survival.inputs(p).stopMovement();
            return true;
        }
        var held = p.getMainHandItem();
        double cooldown = 20 / Math.max(0.05, p.getAttributeValue(Attributes.ATTACK_SPEED));
        int charge = CombatPlan.ticksToCharge(p.getAttackStrengthScale(0), cooldown);
        if (charge == 0 && p.cannotAttackWithItem(held, 0)) charge = 1;
        var center = target.getBoundingBox().getCenter();
        double distance = horizontal(p, target);
        double edge = distance - target.getBbWidth() / 2;
        // CombatPlan works in narrow-mob units: centre distance for a 0.6-wide body.
        double gap = edge + 0.3;
        double dy = target.getY() - p.getY();
        boolean inStrike = edge <= STRIKE_EDGE && p.isWithinAttackRange(held, target.getBoundingBox(), 0);
        boolean airborne = !p.onGround();
        if (jumped && !airborne && now - jumpedAt > 2) jumped = false;
        boolean falling = airborne && p.getDeltaMovement().y < 0 && p.fallDistance > 0;
        boolean flying = profile.kind() == Kind.FLYING;
        boolean safeCrit = !flying && crowd <= 1 && !archers && MeleeDefense.canJump(p, target);
        var move = CombatPlan.melee(gap, inStrike, charge, closing, safeCrit, jumped, airborne, falling, MOB_REACH);
        // A flier above reach is not chased on foot. Wait under it with a guard up.
        if (flying && move == Move.APPROACH && Math.abs(dy) > 1.5) move = Move.HOLD;

        var arrow = projectiles(p);
        boolean shield = shieldReady(p);
        boolean drawing = drawing(target) && gap > 3;
        boolean close = gap < MOB_REACH + 0.6 && profile.kind() != Kind.RANGED;
        // Against several, the next blow may come from beside the target. Raise early: a shield needs five ticks.
        Mob flank = null;
        double flankGap = Double.MAX_VALUE;
        if (crowdCenter != null) {
            for (var mob : brawlers) {
                if (mob == target || !mob.isAlive() || mob.isRemoved() || Math.abs(mob.getY() - p.getY()) > 2) continue;
                double other = horizontal(p, mob) - mob.getBbWidth() / 2 + 0.3;
                if (other < flankGap) {
                    flankGap = other;
                    flank = mob;
                }
            }
            close |= flankGap < MOB_REACH + 1.0;
        }
        boolean block = CombatPlan.block(shield, arrow != null, drawing, close, charge == 0, inStrike);
        Vec3 source = null;
        if (block) {
            if (move == Move.STRIKE || move == Move.JUMP) move = Move.HOLD;
            if (move == Move.APPROACH && arrow != null) move = Move.HOLD;
            source = arrow != null ? arrow
                    : flank != null && flankGap < gap ? flank.getEyePosition() : target.getEyePosition();
            if (guard(p, source)) {
                detail = arrow != null ? "blocking an arrow from a " + name(target) : "guarding against a " + name(target);
            }
        } else if (guarding) {
            stopUse(p);
            guarding = false;
        }
        if (!block) detail = "fighting a " + name(target) + (hits > 0 ? " (" + hits + " hits)" : "");

        switch (move) {
            case STRIKE -> strike(p, now, center, falling);
            case JUMP -> {
                Navigator.face(p, center, 60f);
                Survival.inputs(p).stopMovement().start(ActionType.JUMP, Action.once());
                jumped = true;
                jumpedAt = now;
            }
            case WAIT, HOLD -> {
                if (routed) {
                    navigator.stop(p);
                    routed = false;
                }
                Survival.inputs(p).stopMovement();
                Navigator.face(p, source != null ? source : center, 60f);
            }
            case APPROACH -> {
                if (!approach(p, gap, dy, charge == 0, block)) return false;
            }
            case BACK_OFF -> step(p, now, true, center);
            // Against several, give ground instead of circling so they stay in front of the shield.
            case STRAFE -> step(p, now, crowdCenter != null, center);
        }
        return true;
    }

    private void strike(EntityPlayerMPFake p, int now, Vec3 center, boolean falling) {
        if (routed) {
            navigator.stop(p);
            routed = false;
        }
        if (!Navigator.face(p, center, 60f) || target.hurtTime > 0) {
            if (p.onGround()) Survival.inputs(p).setForward(0).setStrafing(0);
            return;
        }
        if (EntityReach.aim(p, target) == null) {
            // Something else is in the way. Step aside rather than swing at it.
            if (++blockedAims > 6) step(p, now, false, center);
            return;
        }
        blockedAims = 0;
        boolean sprint = p.isSprinting();
        boolean crit = falling && !sprint;
        float before = target.getHealth();
        var name = name(target);
        if (!MeleeDefense.strike(p, target)) return;
        float damage = before - (target.isAlive() ? target.getHealth() : 0);
        hits++;
        if (crit) crits++;
        dealt += damage;
        progressAt = now;
        jumped = false;
        Olympus.LOG.info("event=defense agent={} outcome=HIT engine=combat target={}", alias, name);
        Olympus.LOG.info("event=combat_hit agent={} target={} damage={} crit={} sprint={} health={} remaining={}",
                alias, name, round(damage), crit, sprint, p.getHealth(), target.isAlive() ? round(target.getHealth()) : 0);
    }

    private boolean approach(EntityPlayerMPFake p, double gap, double dy, boolean charged, boolean blocking) {
        var toward = target.position().subtract(p.position()).horizontal();
        if (!p.onGround() && !p.isInWater() && !routed) {
            // Knockback. Keep facing and plan again on landing. A routed climb stays with the navigator.
            Navigator.face(p, target.getBoundingBox().getCenter(), 45f);
            Survival.inputs(p).setStrafing(0).setSprinting(false);
            return true;
        }
        if (toward.lengthSqr() > 1e-6 && gap < 5.5 && Math.abs(dy) < 0.6 && MeleeDefense.footing(p, toward.normalize())) {
            if (routed) {
                navigator.stop(p);
                routed = false;
            }
            Navigator.face(p, target.getBoundingBox().getCenter(), 45f);
            var input = Survival.inputs(p).setStrafing(0).setForward(1);
            // A charged sprint hit knocks a melee mob back out of its reach. An archer only gains room to shoot.
            input.setSprinting(charged && !blocking && profile.kind() != Kind.RANGED
                    && p.getFoodData().getFoodLevel() > 6 && gap > 2.2);
            return true;
        }
        routed = true;
        var result = navigator.tick(p, target.position(), 1.6);
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return true;
        navigator.stop(p);
        routed = false;
        unreachable = true;
        return launcherSlot(p) >= 0;
    }

    private void step(EntityPlayerMPFake p, int now, boolean back, Vec3 center) {
        if (routed) {
            navigator.stop(p);
            routed = false;
        }
        var toward = target.position().subtract(p.position()).horizontal();
        if (toward.lengthSqr() < 1e-6) toward = p.getLookAngle().horizontal();
        toward = toward.normalize();
        Navigator.face(p, center, 45f);
        var input = Survival.inputs(p).setSprinting(false);
        if (back) {
            // Several attackers: back away from their middle, still facing the target, so they line up.
            var away = toward.scale(-1);
            if (crowdCenter != null) {
                var spread = p.position().subtract(crowdCenter).horizontal();
                if (spread.lengthSqr() > 0.04) away = spread.normalize();
            }
            if (!p.onGround() || !MeleeDefense.footing(p, away)) away = toward.scale(-1);
            // Giving ground must not walk the fight off its leash. Hold behind the shield instead.
            boolean room = anchor == null || CombatPlan.leashed(anchor.distanceTo(p.position().add(away.scale(3))), 0,
                    anchorRange, provoked, false);
            // Cornered: hold ground facing the attacker rather than slide along it.
            if (room && p.onGround() && MeleeDefense.footing(p, away)) {
                // Forward and strafe are relative to the facing, which stays on the target.
                var left = new Vec3(toward.z, 0, -toward.x);
                input.setForward((float) (0.84 * away.dot(toward))).setStrafing((float) (0.84 * away.dot(left)));
            } else input.stopMovement();
            p.setYHeadRot(p.getYRot());
            return;
        }
        // Positive strafe is to the player's left.
        var left = new Vec3(toward.z, 0, -toward.x);
        if (now >= strafeUntil || !MeleeDefense.footing(p, left.scale(strafe))) {
            if (!MeleeDefense.footing(p, left.scale(strafe))) strafe = -strafe;
            strafeUntil = now + 18 + (p.getId() + now) % 13;
        }
        if (p.onGround() && MeleeDefense.footing(p, left.scale(strafe))) input.setForward(0).setStrafing(0.8f * strafe);
        else input.stopMovement();
        p.setYHeadRot(p.getYRot());
    }

    // ---- Shield ----

    private boolean guard(EntityPlayerMPFake p, Vec3 source) {
        Navigator.face(p, source, 60f);
        if (guarding && p.isUsingItem() && p.getUseItem().is(Items.SHIELD)) return true;
        if (p.isUsingItem()) return false;
        use(p, InteractionHand.OFF_HAND);
        guarding = using && p.getUseItem().is(Items.SHIELD);
        if (guarding) Olympus.LOG.info("event=combat_block agent={} target={}", alias, name(target));
        return guarding;
    }

    private boolean shieldReady(EntityPlayerMPFake p) {
        if (p.getOffhandItem().isEmpty() && !Equipment.guardHand(p)) return false;
        var hand = p.getOffhandItem();
        return hand.is(Items.SHIELD) && FieldTools.usable(hand) && !p.getCooldowns().isOnCooldown(hand);
    }

    private static boolean ownsShield(EntityPlayerMPFake p) {
        var hand = p.getOffhandItem();
        if (hand.is(Items.SHIELD)) return FieldTools.usable(hand) && !p.getCooldowns().isOnCooldown(hand);
        if (!hand.isEmpty()) return false;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(Items.SHIELD) && FieldTools.usable(stack)) return true;
        }
        return false;
    }

    private void noteShield(EntityPlayerMPFake p) {
        var hand = p.getOffhandItem();
        boolean disabled = hand.is(Items.SHIELD) && p.getCooldowns().isOnCooldown(hand);
        if (disabled && !disabledNoted) {
            Olympus.LOG.info("event=shield_disabled agent={} target={}", alias, name(target));
            guarding = false;
        }
        disabledNoted = disabled;
    }

    /** The observed position of a hostile projectile about to pass through the body, or null. */
    private Vec3 projectiles(EntityPlayerMPFake p) {
        if (!archers && profile.kind() != Kind.RANGED && profile.kind() != Kind.FLYING) return null;
        var flying = new ArrayList<Projectile>(6);
        p.level().getEntities(PROJECTILES, p.getBoundingBox().inflate(16, 10, 16),
                shot -> shot.isAlive() && !(shot.getOwner() instanceof Player), flying, 6);
        var body = p.getBoundingBox().getCenter();
        for (var shot : flying) {
            var v = shot.getDeltaMovement();
            var path = CombatPlan.closest(shot.getX(), shot.getY(), shot.getZ(), v.x, v.y, v.z, shot.getGravity(),
                    body.x, body.y, body.z, 16);
            if (CombatPlan.incoming(path, v.length())) {
                // A visible shot from the opponent counts as an attack even when the shield stops it.
                if (shot.getOwner() == target) provoked = true;
                return shot.position();
            }
        }
        return null;
    }

    /** A visible draw, charge or cast. Never the mob's AI target. */
    private static boolean drawing(Mob mob) {
        if (mob instanceof Pillager pillager)
            return pillager.isChargingCrossbow() || CrossbowItem.isCharged(mob.getMainHandItem());
        if (mob instanceof Ghast ghast) return ghast.isCharging();
        if (mob instanceof SpellcasterIllager caster) return caster.isCastingSpell();
        if (mob.getType() == EntityTypes.BLAZE) return mob.isOnFire();
        return mob.isUsingItem() && (mob.getUseItem().is(Items.BOW) || mob.getUseItem().is(Items.CROSSBOW));
    }

    // ---- Bow and crossbow ----

    private Mode choose(EntityPlayerMPFake p, int now) {
        int slot = launcherSlot(p);
        if (slot < 0 || now < rangedBlockedUntil) return Mode.MELEE;
        var launcher = p.getInventory().getItem(slot).is(Items.CROSSBOW) ? Mode.CROSSBOW : Mode.BOW;
        double gap = horizontal(p, target) - target.getBbWidth() / 2 + 0.3;
        double dy = target.getY() - p.getY();
        if (gap > 28) return Mode.MELEE;
        boolean flying = profile.kind() == Kind.FLYING;
        double keep = mode == Mode.MELEE ? 6.5 : 4.5;
        if (flying && (Math.abs(dy) > 2.5 || gap > 4)) return launcher;
        if (gap < keep) return Mode.MELEE;
        if (unreachable || profile.kind() == Kind.RANGED && !ownsShield(p) || gap > 9) return launcher;
        return Mode.MELEE;
    }

    private boolean shoot(EntityPlayerMPFake p, int now) {
        int slot = launcherSlot(p);
        if (slot < 0) return false;
        if (guarding) {
            stopUse(p);
            guarding = false;
        }
        if (slot != p.getInventory().getSelectedSlot()) {
            if (!Craft.select(p, slot)) return false;
            using = false;
            return true;
        }
        if (routed) {
            navigator.stop(p);
            routed = false;
        }
        Survival.inputs(p).stopMovement();
        var held = p.getMainHandItem();
        boolean crossbow = held.is(Items.CROSSBOW);
        var aim = aim(p, crossbow ? BOLT_SPEED : ARROW_SPEED);
        if (aim == null) {
            cancelDraw(p);
            unreachable = false;
            rangedBlockedUntil = now + 60;
            return true;
        }
        var input = Survival.inputs(p);
        input.look(Heading.turn(p.getYRot(), aim[0], 30), Heading.turn(p.getXRot(), aim[1], 30));
        p.setYHeadRot(p.getYRot());
        boolean aimed = Math.abs(Heading.difference(aim[0], p.getYRot())) < 1.2 && Math.abs(aim[1] - p.getXRot()) < 1.2;
        boolean clear = aimed && clearShot(p);
        detail = "shooting at a " + name(target);
        if (crossbow) {
            if (CrossbowItem.isCharged(held)) {
                if (clear) {
                    use(p, InteractionHand.MAIN_HAND);
                    using = false;
                    fired(p, now, "crossbow");
                }
            } else if (!using || !p.isUsingItem()) {
                use(p, InteractionHand.MAIN_HAND);
            } else if (p.getTicksUsingItem() >= CrossbowItem.getChargeDuration(held, p)) {
                stopUse(p);
            }
            return true;
        }
        if (!using || !p.isUsingItem()) {
            use(p, InteractionHand.MAIN_HAND);
            if (!using) return false;
        } else if (p.getTicksUsingItem() >= 20 && clear) {
            stopUse(p);
            fired(p, now, "bow");
        } else if (p.getTicksUsingItem() > 80) {
            // Never hold a draw indefinitely behind a bystander or a wall.
            cancelDraw(p);
            unreachable = false;
            rangedBlockedUntil = now + 60;
        }
        return true;
    }

    private void fired(EntityPlayerMPFake p, int now, String weapon) {
        shots++;
        progressAt = Math.max(progressAt, now - STALL / 2);
        Olympus.LOG.info("event=combat_shot agent={} target={} weapon={} distance={} pitch={}", alias, name(target),
                weapon, round(p.distanceTo(target)), round(p.getXRot()));
    }

    /** Yaw and pitch for a full-power shot at the target's observed lead, or null when out of range. */
    private float[] aim(EntityPlayerMPFake p, double speed) {
        var origin = new Vec3(p.getX(), p.getEyeY() - 0.1, p.getZ());
        var center = target.getBoundingBox().getCenter();
        var lead = profile.kind() == Kind.FLYING ? drift : new Vec3(drift.x, 0, drift.z);
        var point = center;
        double elevation = 0;
        for (int pass = 0; pass < 2; pass++) {
            var delta = point.subtract(origin);
            elevation = CombatPlan.elevation(delta.horizontalDistance(), delta.y, speed, 0.05, 0.99);
            if (Double.isNaN(elevation)) return null;
            int flight = CombatPlan.flightTicks(delta.horizontalDistance(), elevation, speed, 0.99);
            point = center.add(lead.scale(Math.min(flight, 30)));
        }
        var delta = point.subtract(origin);
        if (delta.horizontalDistance() > 40) return null;
        return new float[]{(float) Math.toDegrees(Math.atan2(-delta.x, delta.z)), (float) -Math.toDegrees(elevation)};
    }

    private boolean clearShot(EntityPlayerMPFake p) {
        var eye = p.getEyePosition();
        var point = target.getBoundingBox().getCenter();
        var hit = p.level().clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS) return false;
        var near = new ArrayList<LivingEntity>(1);
        p.level().getEntities(LIVING, new AABB(eye, point).inflate(1),
                other -> other != p && other != target && other.isAlive() && !Hostiles.expendable(other)
                        && other.getBoundingBox().inflate(0.5).clip(eye, point).isPresent(), near, 1);
        return near.isEmpty();
    }

    private static int launcherSlot(EntityPlayerMPFake p) {
        var inventory = p.getInventory();
        int best = -1;
        int rank = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            int candidate;
            if (stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack)) candidate = 3;
            else if (stack.is(Items.BOW) && FieldTools.usable(stack) && !p.getProjectile(stack).isEmpty()) candidate = 2;
            else if (stack.is(Items.CROSSBOW) && FieldTools.usable(stack) && !p.getProjectile(stack).isEmpty()) candidate = 1;
            else continue;
            if (candidate > rank || candidate == rank && i == inventory.getSelectedSlot()) {
                best = i;
                rank = candidate;
            }
        }
        return best;
    }

    // ---- Weapons ----

    private static List<CombatPlan.Weapon> weapons(EntityPlayerMPFake p) {
        var list = new ArrayList<CombatPlan.Weapon>(4);
        var inventory = p.getInventory();
        double baseDamage = p.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        double baseSpeed = p.getAttributeBaseValue(Attributes.ATTACK_SPEED);
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = inventory.getItem(i);
            if (stack.isEmpty() || !(stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES) || stack.is(Items.TRIDENT))
                    || !FieldTools.usable(stack)) continue;
            var attributes = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            list.add(new CombatPlan.Weapon(i, attributes.compute(Attributes.ATTACK_DAMAGE, baseDamage, EquipmentSlot.MAINHAND),
                    attributes.compute(Attributes.ATTACK_SPEED, baseSpeed, EquipmentSlot.MAINHAND), stack.is(ItemTags.SWORDS)));
        }
        return list;
    }

    /** The strongest usable weapon. With a target, sweeping weapons are skipped beside a bystander. */
    private static CombatPlan.Weapon bestMelee(EntityPlayerMPFake p, Mob mob) {
        var kit = weapons(p);
        if (kit.isEmpty()) return null;
        int slot = CombatPlan.bestWeapon(kit, mob == null ? 20 : mob.getHealth(), p.getInventory().getSelectedSlot(),
                mob != null && sweepVeto(p, mob));
        for (var weapon : kit) if (weapon.slot() == slot) return weapon;
        return null;
    }

    private static int meleeSlot(EntityPlayerMPFake p, Mob mob) {
        var weapon = bestMelee(p, mob);
        return weapon == null || weapon.damage() < 4 ? -1 : weapon.slot();
    }

    /** Vanilla sweeps the target's box inflated by (1, 0.25, 1). Anyone there but another hostile is a veto. */
    private static boolean sweepVeto(EntityPlayerMPFake p, Mob mob) {
        var near = new ArrayList<LivingEntity>(1);
        p.level().getEntities(LIVING, mob.getBoundingBox().inflate(1, 0.25, 1),
                other -> other != p && other != mob && other.isAlive() && !other.isSpectator() && !Hostiles.expendable(other)
                        && other.distanceToSqr(p) < 9, near, 1);
        return !near.isEmpty();
    }

    // ---- Inputs ----

    /** Track the target's own observed motion. Closing is its speed toward this agent, unknown at first sight. */
    private void observe(EntityPlayerMPFake p, int now) {
        var position = target.position();
        if (seenAt != null) {
            var step = position.subtract(seenAt);
            drift = drift.scale(0.5).add(step.scale(0.5));
            var toward = p.position().subtract(position).horizontal();
            closing = toward.lengthSqr() < 1e-6 ? 0 : drift.horizontal().dot(toward.normalize());
        }
        seenAt = position;
        if (target.getHealth() < targetHealth) progressAt = now;
        targetHealth = target.getHealth();
    }

    private void use(EntityPlayerMPFake p, InteractionHand hand) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(hand, 0, p.getYRot(), p.getXRot()));
        using = p.isUsingItem();
    }

    private void stopUse(EntityPlayerMPFake p) {
        if (using && p.isUsingItem() && !p.isRemoved()) {
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        }
        using = false;
    }

    /** Lower a bow without loosing the arrow: change the held slot, as a player would. */
    private void cancelDraw(EntityPlayerMPFake p) {
        if (using && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && !p.isRemoved()) {
            int slot = p.getInventory().getSelectedSlot();
            if (Inventory.isHotbarSlot(slot)) p.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket((slot + 1) % 9));
        }
        using = false;
    }

    private void standDown(EntityPlayerMPFake p) {
        if (using && p.isUsingItem()) {
            var item = p.getUseItem();
            if (item.is(Items.BOW) || item.is(Items.CROSSBOW)) cancelDraw(p);
            else stopUse(p);
        }
        using = false;
        guarding = false;
        mode = Mode.MELEE;
        navigator.stop(p);
        routed = false;
        Survival.inputs(p).stopMovement().setSprinting(false);
    }

    // ---- Helpers ----

    private static double horizontal(Entity a, Entity b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    static String name(Entity entity) {
        return entity == null ? "nothing" : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath().replace('_', ' ');
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
