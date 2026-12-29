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
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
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
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.SwingAnimation;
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
 * <p>Hostiles are assessed on sight within {@link #SIGHT} blocks, busy or idle. The crew shares what
 * each worker saw through a small board so one or two well-placed fighters take a mob and the rest
 * keep working unless asked for help.
 *
 * <p>Work is bounded: two capped entity queries per scan, one scan every four ticks (eight while
 * fighting), up to six new sight rays plus current opponent and attacker checks. A fresh hit or
 * nearby threat can advance a scan. IncomingShot has its own six-projectile limit.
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
    /**
     * How this worker takes its target: armed, bare-handed, leading it to an armed teammate, arming first, walking up
     * to a creeper, or leaving a fight it should not have.
     */
    private enum Plan { FIGHT, BARE, KITE, ARM, STALK, LEAVE, NONE }
    /** {@code answering} marks a mob taken only because a teammate called for help. */
    private record Pick(Mob mob, boolean provoked, boolean urgent, String reason, boolean answering, boolean withdrawing) {}
    private record Ignore(int until, boolean hurt) {}

    enum CrowdResponse { NORMAL, LEAVE, PASS }

    /** Shared only by the melee pursuers seen together. One still close makes
     * the others a poor choice to chase. Distant sightings never prolong it. */
    static final class CrowdRetreat {
        private int lastNear;

        CrowdRetreat(int now) { lastNear = now; }

        boolean active(int now) { return now - lastNear < PRESS; }

        void observe(int now, double distance) {
            if (distance <= LEFT && active(now)) lastNear = now;
        }
    }

    /** Where the worker stood when it first saw a mob, for the leash. */
    static final class Sighting {
        final Vec3 from;
        final double range;
        /** The tick this mob first came into view. */
        final int since;
        int last;
        int approaches;
        CrowdRetreat retreat;

        Sighting(Vec3 from, double range, int last) {
            this.from = from;
            this.range = range;
            this.since = last;
            this.last = last;
        }

        // Losing one pursuer around a bend doesn't make the others safe to chase.
        // Once work resumes, only a close threat may interrupt it again.
        CrowdResponse response(int now, boolean busy, boolean armed, boolean requested, boolean leaving, double distance) {
            if (retreat == null || !retreat.active(now) || !busy || armed || requested) return CrowdResponse.NORMAL;
            return distance <= (leaving ? LEFT : 6) ? CrowdResponse.LEAVE : CrowdResponse.PASS;
        }
    }

    private static final EntityTypeTest<Entity, Mob> MOBS = EntityTypeTest.forClass(Mob.class);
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
    private static final int RECOVERY = 200;
    private static final int PRESS = 100;
    /** How long to look for a way to an archer across a gap before leaving it. */
    private static final int BARRED = 70;
    /** A blaze this near can be reached between two volleys. */
    private static final double BLAZE_RUN = 14;
    /**
     * Attack-on-sight range. Past a skeleton's 16-block firing range so archers are met first, inside
     * the 35-block zombie follow range, and short enough that a busy worker's job is within an easy walk.
     */
    static final double SIGHT = 24;
    private static final double NEAR = 10;
    private static final double CROWD = 8;
    private static final int BRAWLERS = 6;
    /** How many times its own strength a worker can hold off when nobody shoots at it and it keeps moving. */
    private static final double FOOTWORK = 2.5;
    /** A worker that leaves a fight stops running here and looks after itself. */
    private static final double LEFT = 13;
    /** Strike when the gap to the target's box is within this, short of vanilla's 3-block reach. */
    private static final double STRIKE_EDGE = 2.55;
    /** A narrow mob's melee box reaches about this far, centre to centre, in the same units as {@link CombatPlan#melee}. */
    private static final double MOB_REACH = 1.43;
    private static final double KITE_COUNTER = 2.6;
    private static final double ARROW_SPEED = 3.0;
    private static final double BOLT_SPEED = 3.15;

    private final String alias;
    private final int baseline;
    private int lastStamp;
    private final Map<UUID, Post> board;
    private final CreeperAlarm alarm;
    private final Navigator navigator = new Navigator().lavaMargin();
    private final Navigator stair = new Navigator(true).lavaMargin();
    private BlockPos rimCheck;
    private int rimCheckedAt;
    private boolean besideLava;
    private Vec3 tread;
    private ArcherCrossing crossing;
    private int blockedDamage;
    private int spans;
    private final Map<Integer, Ignore> ignored = new HashMap<>();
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
    private int nextScan;
    private int lastNear = -1;
    private IncomingShot incoming;
    private int strafeUntil;
    private int archerRetry;
    private boolean edging;
    private int archerHits;
    private CombatPlan.BareDuel bareDuel;
    private BarePursuit pursuit;
    private CombatPlan.BowDraw draw;
    /** Every archer in view, and the next arrow to expect from any of them. */
    private final ArcherWatch watch = new ArcherWatch();
    private ArcherWatch.Shot shot;
    private ArcherRules.Heading course;
    private int crossedAt;
    /** Running out of range of archers not worth fighting, until this tick. */
    private int awayUntil, awaySince, awayRetry;
    private Vec3 awayFrom;
    private final CombatPlan.ArcherPass<Skill> pass = new CombatPlan.ArcherPass<>();
    /** The smallest gap to the archer being fought since the last hit, and when it was reached. */
    private double nearest;
    private int nearestAt;
    private int recoverUntil;
    private int jumpedAt;
    private int rangedBlockedUntil;
    private int hits;
    private int crits;
    private int shots;
    private int blockedAims;
    /** Shots since the last one that hurt the target. */
    private int wide;
    private double dealt;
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
    private int loneMob;
    /** Observed middle of the nearby attackers, or null with one or none. */
    private Vec3 crowdCenter;
    /** The closest melee attackers from the last scan. Their positions are read again every tick. */
    private final List<Mob> brawlers = new ArrayList<>(BRAWLERS);
    private final FightGround ground = new FightGround();
    private final Barricade barricade = new Barricade();
    /** What this worker's own blows took off each mob, as far as it can tell. Never the mob's health. */
    private final Map<Integer, Float> wounds = new HashMap<>();
    /** Until when the rest of a crowd counts as the same fight after a kill. */
    private int pressUntil;
    private int corneredUntil;
    private int pairedAt = -100;
    private Tasks work;
    private int leavingUntil;
    private int partingAt = -100;
    private String leaving = "";
    private Vec3 lane;
    private int laneAt;
    private boolean avoid;
    private boolean archers;
    /** One that shoots or flies, but not with a bow: nothing shows in time where its shot will go. */
    private boolean casters;
    private Equipment dressing;
    private UUID killed;
    private Post assist;
    private String detail = "";

    Combat(EntityPlayerMPFake player, String alias, Map<UUID, Post> board, CreeperAlarm alarm) {
        this.alias = alias;
        this.board = board;
        this.alarm = alarm;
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
        return incoming != null || away(clock) || target != null && (urgent || provoked || plan == Plan.KITE || plan == Plan.LEAVE
                || p.distanceTo(target) <= 6);
    }

    /** A close enemy just seen by the retreat reflex can have rounded a previously occluding corner. */
    void nearby(Mob mob, int now) {
        int id = mob == null ? -1 : mob.getId();
        if (id != lastNear && mob != null && mob != target) {
            hidden.remove(id);
            nextScan = now;
        }
        lastNear = id;
    }

    /**
     * Does a fight under way keep the controls while a calm creeper is still outside its fuse reach?
     * Handing over to the creeper response at the first sign of approach would leave the current
     * opponent free to hit a worker who is only bracing. Beyond six blocks the fight goes on. Closer,
     * it goes on while the opponent is nearer than the creeper, until the creeper comes within
     * reach of a charged hit at 3.5 blocks. A swelling, charged or lit creeper takes over.
     *
     * <p>A mob that is already on the worker does not wait while it deals with a creeper. A fight that is kept at
     * arm's length includes the creeper: it is struck like the others and given more room, most of all once it swells.
     */
    boolean holds(EntityPlayerMPFake p, Creeper creeper, int now, boolean busy) {
        boolean plain = !creeper.isPowered() && !creeper.isIgnited();
        if (target == null && plain && now >= pairedAt + 10 && flanked(p, creeper)) {
            pairedAt = now;
            nextScan = now;
            plan(p, now, busy, null, null, Duty.NONE);
        }
        if (target == null || target == creeper || !target.isAlive() || plan == Plan.STALK || plan == Plan.ARM) return false;
        if (plain && mode == Mode.MELEE && p.distanceToSqr(target) <= CROWD * CROWD && p.distanceToSqr(creeper) <= CROWD * CROWD) {
            if (!brawlers.contains(creeper)) {
                brawlers.addFirst(creeper);
                if (brawlers.size() > BRAWLERS) brawlers.removeLast();
            }
            if (brawl(p)) return true;
        }
        if (!CreeperDefense.calm(creeper)) return false;
        double gap = p.distanceTo(creeper);
        return gap > 6 || gap > 3.5 && p.distanceTo(target) < gap;
    }

    /** Is a mob with a blow of its own as close as the creeper? The creeper response looks at nothing else. */
    private static boolean flanked(EntityPlayerMPFake p, Creeper creeper) {
        double near = Math.clamp(p.distanceTo(creeper) + 2, 4, 6);
        var close = new ArrayList<Mob>(4);
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(near, 2, near), mob -> brawler(mob) && mob.isAlive()
                && p.distanceToSqr(mob) <= near * near && (Hostiles.profile(mob).kind() != Kind.NEUTRAL || p.getLastHurtByMob() == mob), close, 4);
        for (var mob : close) if (p.hasLineOfSight(mob)) return true;
        return false;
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

    /** An archer that two whole fights could not get near. Its arrows wear the shield out, so it is left behind. */
    private int unreached = -1, futile, leaveUntil, helpless;
    private int escapedArcher = -1;
    private boolean leave;
    private boolean truce;

    boolean duels() { return target != null && RangedCover.archer(target); }
    boolean landed() { return target != null && hits > 0; }

    /** Archers out of arm's reach are left alone while it lasts. */
    void truce(EntityPlayerMPFake p, int now, boolean holds) {
        if (holds && !truce && duels() && p.distanceTo(target) > ArcherTruce.NEAR) end(p, now, "standoff", 0);
        truce = holds;
    }

    /** Once, when a fight with an archer out of reach has been given up. */
    boolean takeLeave() {
        boolean now = leave;
        leave = false;
        return now;
    }

    /** A short window after a fight in which a worker with a paused task may eat. */
    boolean recovering(int now) { return now < recoverUntil; }

    /** The last confirmed kill, once, so other reflexes can drop their memory of it. */
    UUID takeKilled() {
        var id = killed;
        killed = null;
        return id;
    }

    /** A newly sighted bow can start a run on the last tick of ordinary work.
     * Keep the walk for footwork only. Cover never permits passing an optional target. */
    record Duty(Skill selection, Skill motion) {
        static final Duty NONE = new Duty(null, null);

        static Duty forTick(Skill job, boolean uninterrupted, boolean cover, boolean archer) {
            if (!uninterrupted || job == null || cover && !archer) return NONE;
            return new Duty(cover ? null : job, job);
        }

        void exposed(CombatPlan.ArcherPass<Skill> pass, int shooter, int now, Vec3 velocity) {
            if (motion == null) return;
            switch (motion.skillName()) {
                case "walk", "worker", "forage" -> pass.begin(motion, shooter, now, velocity.x, velocity.z);
            }
        }
    }

    /**
     * Choose, keep or drop a fight. No inputs. True when the agent should take control this tick.
     */
    boolean plan(EntityPlayerMPFake p, int now, boolean busy, Creeper watched, IncomingShot shot, Duty job) {
        clock = now;
        this.busy = busy;
        if (!busy) escapedArcher = -1;
        incoming = shot;
        boolean withdrawing = plan == Plan.LEAVE;
        if (target != null) {
            if (target.isDeadOrDying()) finish(p, now);
            else if (!target.isAlive() || !valid(p, target)) {
                if (target.isRemoved()) killed = target.getUUID();
                end(p, now, "lost", 0);
            }
        }
        int stamp = p.getLastHurtByMobTimestamp();
        boolean hurt = stamp != baseline && stamp != lastStamp;
        lastStamp = stamp;
        if (bareDuel != null && target != null && plan == Plan.BARE) {
            var hit = hurt && p.getLastHurtByMob() == target ? p.getLastDamageSource(3) : null;
            boolean arrow = hit != null && hit.is(DamageTypes.ARROW) && hit.getEntity() == target;
            bareDuel.observe(now, p.getHealth(), arrow ? target.getId() : -1, left(target));
        }
        if (now >= nextScan || hurt) {
            nextScan = now + (target == null ? 4 : 8);
            long started = System.nanoTime();
            boolean working = busy && target == null && assist == null && !away(now) && shot == null && p.hurtTime == 0;
            var duty = working ? job : Duty.NONE;
            var pick = scan(p, now, busy, watched, withdrawing, duty.selection());
            decide(p, now, busy, pick, duty);
            publish(p);
            account(now, System.nanoTime() - started);
        } else if (target != null) {
            check(p, now);
        }
        if (target != null) awayUntil = 0;
        return incoming != null && now >= helpless || target != null || away(now) || assist != null || dressing != null;
    }

    /** Carry out the current fight. False once it is over for this tick. */
    boolean act(EntityPlayerMPFake p, int now, Tasks tasks) {
        releaseEdge(p);
        heldSince = 0;
        shot = target == null && !away(now) ? null : watch.look(p, now);
        if (dressing != null && (incoming != null || away(now) || target != null && p.distanceTo(target) < 6)) {
            dressing.stop(p);
            dressing = null;
        }
        boolean leavingDuel = target == null && away(now) && bareDuel != null;
        if (!leavingDuel && target == null && away(now) && runAway(p, now)) return true;
        // An arrow costs three hearts at most. A creeper about to go off costs the life.
        if (incoming != null && !fused(p) && intercept(p)) return true;
        if (leavingDuel && runAway(p, now)) return true;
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
        if (target == null && assist == null) {
            // Nothing to block it with and no room to step aside. Leave the controls to whoever looks for cover.
            helpless = now + 10;
            return false;
        }
        if (target == null) return help(p, now);
        work = tasks;
        observe(p, now);
        noteShield(p);
        noteBump(p, now);
        if (crossCut(p, tasks.claims())) return true;
        if (bareDuel != null && plan == Plan.BARE && breakDuel(p, now)) return true;
        boolean ok = switch (plan) {
            case ARM -> arm(p, now, tasks);
            case STALK -> stalk(p, now);
            case LEAVE -> leave(p, now, tasks);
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
            // A barred approach can request a run during melee, after the check above.
            // Try it before handing off to cover, which releases the fighter and cancels the run.
            return away(now) && runAway(p, now);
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
            if (plan == Plan.STALK) ignored.put(target.getId(), new Ignore(clock + 40, false));
            target = null;
        }
        stopArming(p);
        standDown(p);
        if (dressing != null) {
            dressing.stop(p);
            dressing = null;
        }
        assist = null;
        awayUntil = 0;
        plan = Plan.NONE;
        board.remove(p.getUUID());
        detail = "";
    }

    // ---- Selection ----

    private Pick scan(EntityPlayerMPFake p, int now, boolean busy, Creeper watched, boolean withdrawing, Skill job) {
        ignored.values().removeIf(skip -> skip.until() <= now);
        hidden.values().removeIf(until -> until <= now);
        if (sightings.size() > 24) sightings.values().removeIf(seen -> now - seen.last > 600);
        if (wounds.size() > 24) wounds.keySet().removeIf(id -> !sightings.containsKey(id));
        // Two capped queries: close mobs always fill first, so a crowd across the field cannot hide an
        // attacker at arm's length. A mob behind a wall a moment ago is skipped and costs no ray.
        var mobs = new ArrayList<Mob>(NEAR_CANDIDATES + CANDIDATES + 2);
        p.level().getEntities(MOBS, p.getBoundingBox().inflate(NEAR, 6, NEAR),
                mob -> Hostiles.profile(mob) != null && !hidden.containsKey(mob.getId()), mobs, NEAR_CANDIDATES);
        var close = p.getBoundingBox().inflate(NEAR, 6, NEAR);
        var far = new ArrayList<Mob>(CANDIDATES);
        // A skeleton can fire from a ledge above the usual walking search.
        // With ammunition, check that part of its firing range too. Keep the
        // same cap on candidates and sight rays.
        boolean launcher = launcherSlot(p) >= 0;
        var usual = p.getBoundingBox().inflate(SIGHT, 10, SIGHT);
        var bounds = launcher ? p.getBoundingBox().inflate(SIGHT, CombatPlan.ARCHER_RANGE, SIGHT) : usual;
        p.level().getEntities(MOBS, bounds, mob -> Hostiles.profile(mob) != null
                && (usual.intersects(mob.getBoundingBox()) || RangedCover.archer(mob))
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
        boolean armedNow = bestMelee(p, null) instanceof CombatPlan.Weapon weapon && weapon.damage() >= 4 || launcher;
        var bows = new ArrayList<Mob>(ArcherWatch.LIMIT);
        danger = 0;
        crowd = 0;
        loneMob = -1;
        brawlers.clear();
        double sumX = 0, sumZ = 0;
        avoid = false;
        archers = casters = false;
        handoff = false;
        seenCount = 0;
        int rays = 0;
        Pick best = null;
        int bestPriority = Integer.MAX_VALUE;
        double bestScore = Double.MAX_VALUE;
        for (var mob : mobs) {
            var kind = Hostiles.profile(mob);
            if (!observable(p, mob)) continue;
            double distance = p.distanceTo(mob);
            if (distance > SIGHT && mob != target) continue;
            boolean hitMe = struck(p, mob);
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
            } else if (!p.hasLineOfSight(mob)) continue;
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
                danger += kind.danger() * Math.max(0.35, left(mob) / Hostiles.health(mob));
                crowd++;
                loneMob = crowd == 1 ? mob.getId() : -1;
                sumX += mob.getX();
                sumZ += mob.getZ();
                if (kind.kind() != Kind.RANGED) brawlers.add(mob);
            }
            boolean ranged = kind.kind() == Kind.RANGED || kind.kind() == Kind.FLYING;
            if (ranged && distance <= 18) {
                archers = true;
                casters |= !shooter(mob);
            }
            if (shooter(mob) && bows.size() < ArcherWatch.LIMIT) bows.add(mob);
            boolean explosive = kind.kind() == Kind.EXPLOSIVE;
            // A retreat may have reached the lava since declining this fight.
            // Keep the normal timeout for stalled or unreachable opponents.
            var skip = ignored.get(mob.getId());
            if (mob == watched || skip != null && !hitMe && !(skip.hurt() && pinnedByLava(p, mob))) continue;
            if (now < leaveUntil && mob.getId() == unreached && distance > 5) continue;
            if (truce && mob != target && distance > ArcherTruce.NEAR && RangedCover.archer(mob)) continue;
            // Once running from archers, keep running. Turning back at the edge of their range gives them the whole field.
            if (away(now) && mob != target && distance > 5 && shooter(mob)) continue;
            // Its last arrow still counts as retaliation. Keep watching the bow during the
            // first strides instead of immediately walking back to punch the same shooter.
            if (away(now) && bareDuel != null && bareDuel.leaving(now, mob.getId()) && busy && !ally
                    && CombatPlan.BareDuel.exposed(p.getArmorValue(), ownsShield(p), armedNow)
                    && RangedCover.archer(mob) && !HuntIntent.wants(p, mob)) continue;
            // A burning mob in daylight or a mob in lava is left to the sun and the fire.
            if (mob.isInLava() || mob.isOnFire() && !mob.fireImmune() && !hitMe && !ally && distance > 6) continue;
            if (explosive && sighting.approaches > 4) continue;
            if (!reachable(p, mob, kind, launcher, distance)) continue;
            if (busy && !armedNow && sighting.retreat != null) sighting.retreat.observe(now, distance);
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
            boolean inBowRange = RangedCover.archer(mob) && distance <= CombatPlan.ARCHER_RANGE;
            if (busy && mob != target && !urgent && !hunted && !inBowRange && distance > 6 && !noticed) continue;
            boolean answering = false;
            if (mob == target) {
                handoff = !provoked && hits == 0 && !this.provoked && distance > 5 && yields(p, mob, kind, armedNow, busy, distance)
                        || plan == Plan.BARE && !hitMe && relieved(p, mob);
                if (handoff) continue;
            } else if (!urgent && !hunted) {
                if (!assigned(p, mob, kind, armedNow, busy, distance, owners.contains(mob.getId()), provoked ? null : job))
                    continue;
                answering = onCall;
            }
            var response = sighting.response(now, busy, armedNow, provoked || hunted || answering, withdrawing, distance);
            if (response == CrowdResponse.PASS) continue;
            // An old target's six-block bonus must not bury a fresh hit, leap or drawn bow.
            // CreeperDefense controls the near fuse. Never prioritise walking up to a creeper.
            // Nor does an arrow from a second archer save the one within reach. Shots are dodged by watching all of them.
            boolean volley = mob != target && target != null && target.isAlive() && shooter(mob) && shooter(target)
                    && ArcherRules.keep(p.distanceTo(target), distance, archerHits);
            int priority = explosive ? 4 : CombatPlan.priority(distance,
                    hitMe && !volley && p.tickCount - p.getLastHurtByMobTimestamp() <= 10, !volley && inBowRange && drawing(mob));
            double score = distance - (mob == target ? 6 : 0) - (hitMe && !volley ? 3 : 0) - (ally ? 3 : 0) - (hunted ? 2 : 0)
                    - 2 * (1 - left(mob) / Hostiles.health(mob)) + (explosive ? 4 : 0);
            if (priority < bestPriority || priority == bestPriority && score < bestScore) {
                bestPriority = priority;
                bestScore = score;
                best = new Pick(mob, provoked, urgent || inBowRange, hitMe ? "retaliate" : ally ? "defend" : hunted ? "hunt" : "hostile",
                        answering, response == CrowdResponse.LEAVE);
            }
        }
        loadRays += rays;
        // Those that can hurt it first. In a big crowd a creeper a little further off counts among them.
        if (brawlers.size() > BRAWLERS) {
            brawlers.sort(java.util.Comparator.comparingDouble(mob -> p.distanceTo(mob) - (mob instanceof Creeper ? 3 : 0)));
            brawlers.subList(BRAWLERS, brawlers.size()).clear();
        }
        watch.scan(bows);
        // Use the same capped, line-of-sight scan. A threat still takes precedence over ordinary travel.
        ArcherDetour.observed(p, job, bows, best == null && crowd == 0 && !avoid && watched == null);
        crowdCenter = crowd > 1 ? new Vec3(sumX / crowd, p.getY(), sumZ / crowd) : null;
        return best;
    }

    /** Is this worker among the one or two best placed for a mob several teammates can see? */
    private boolean assigned(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean armedNow, boolean busy,
                             double distance, boolean owner, Skill job) {
        long time = p.level().getGameTime();
        // One that comes near the houses has somebody going to meet it already.
        if (mob instanceof Creeper && alarm.on(mob.getId(), p.getUUID())) return true;
        if (mob instanceof Creeper && alarm.taken(mob.getId(), p.getUUID())) return false;
        double mine = CombatPlan.allocationKey(distance, armedNow, busy);
        boolean weak = Hostiles.weak(mob) || RangedCover.archer(mob);
        int engaged = 0, bare = 0, better = 0;
        boolean distress = owner;
        for (var post : board.values()) {
            if (post.until() < time || post.agent().equals(p.getUUID()) || post.level() != p.level()) continue;
            float seen = post.sees(mob.getId());
            if (post.target() == mob.getId()) {
                if (post.armed()) engaged++;
                else bare++;
                distress |= post.help();
            } else if (seen >= 0 && post.target() < 0 && post.ready() && (post.armed() || weak)) {
                double theirs = CombatPlan.allocationKey(seen, post.armed(), post.busy());
                if (theirs < mine || theirs == mine && post.agent().compareTo(p.getUUID()) < 0) better++;
            }
            // A call for help covers the caller's own opponent and anything about to reach it.
            if (post.help() && (post.target() == mob.getId() || seen >= 0 && seen <= 6)
                    && post.where().distanceToSqr(p.position()) <= SIGHT * SIGHT) distress = true;
        }
        // Keep the sighting and bow watch, but don't abandon work to enter range with bare hands.
        // Check the actual call here, even when help didn't change the number of open slots.
        if (job != null && RangedCover.archer(mob)
                && ArcherRules.passDistantBow(job.skillName(), distance, armedNow, distress,
                        mob.isAggressive() || drawing(mob) || landedRecently(p, mob))
                && p.getArmorValue() == 0 && !ownsShield(p)) return false;
        double danger = kind.kind() == Kind.EXPLOSIVE ? 1 : kind.danger();
        boolean assigned = CombatPlan.assigned(danger, engaged, bare, better, armedNow, distress);
        onCall = assigned && !CombatPlan.assigned(danger, engaged, bare, better, armedNow, false);
        // A witch throws from range. An extra unarmed volunteer would kite toward a
        // teammate and broadcast the same call. Personal threats skip this allocation.
        if (onCall && !armedNow && mob.getType() == EntityTypes.WITCH) {
            double gap = horizontal(p, mob) - mob.getBbWidth() / 2 + 0.3;
            onCall = canAnswerWitch(gap, arming != null || canArm(p, clock, distance, false));
            return onCall;
        }
        return assigned;
    }

    static boolean canAnswerWitch(double gap, boolean canArm) {
        return gap < KITE_COUNTER || canArm;
    }

    private boolean canArm(EntityPlayerMPFake p, int now, double distance, boolean archer) {
        return now >= armRetry && distance > (archer ? CombatPlan.ARCHER_RANGE : 8) && Armory.arms(p) != null;
    }

    /** An armed teammate has reached the mob this worker was punching. */
    private boolean relieved(EntityPlayerMPFake p, Mob mob) {
        long time = p.level().getGameTime();
        for (var post : board.values()) {
            if (post.until() >= time && !post.agent().equals(p.getUUID()) && post.level() == p.level() && post.armed()
                    && post.target() == mob.getId() && post.where().distanceToSqr(mob.position()) <= 16) return true;
        }
        return false;
    }

    /** Two workers reached the same mob at once. The one better placed keeps it. */
    private boolean yields(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean armedNow, boolean busy, double distance) {
        if (mob instanceof Creeper && alarm.on(mob.getId(), p.getUUID())) return false;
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

    private void decide(EntityPlayerMPFake p, int now, boolean busy, Pick pick, Duty duty) {
        if (pick == null) {
            if (target != null && handoff) end(p, now, "handoff", 100);
            if (target == null) offerHelp(p, busy);
            return;
        }
        var mob = pick.mob();
        boolean engaged = target != null;
        boolean provokedNow = pick.provoked() || engaged && mob == target && provoked;
        var how = method(p, mob, provokedNow, now);
        // Already clear of this shooter. Don't pause the return and put its cargo in a
        // crafting grid just to start a new fight. Keep the escape marker for a closer sighting.
        if (!engaged && how == Plan.ARM && work != null && crowd == 0 && watch.count() == 1
                && RangedCover.archer(mob) && Armory.optionalRematch(escapedArcher, mob.getId(), p.distanceTo(mob),
                pick.reason(), pick.answering(), pick.urgent() || incoming != null)
                && Armory.milling(work, p, Armory.arms(p)).needsFreight()) return;
        // Once leaving, it takes a clearly better state to turn round again.
        String refusal = refusal(p, mob, engaged && plan != Plan.LEAVE, provokedNow, how);
        // Those left a few steps behind no longer count as close. That is no reason to turn round into them.
        if (refusal == null && plan == Plan.LEAVE && now < leavingUntil && leaves(p, mob, leaving)) refusal = leaving;
        else if (refusal != null && leaves(p, mob, refusal)) {
            leaving = refusal;
            leavingUntil = now + PRESS;
            if (busy && crowd > 3 && refusal.equals("unarmed")) {
                var retreat = new CrowdRetreat(now);
                for (var other : brawlers) {
                    var seen = sightings.get(other.getId());
                    if (seen != null && brawler(other) && Hostiles.weak(other)) seen.retreat = retreat;
                }
            }
        }
        if (refusal != null && leaves(p, mob, refusal)) {
            if (plan != Plan.LEAVE) Olympus.LOG.info("event=combat_leave agent={} target={} reason={} danger={} capacity={} health={} distance={}",
                    alias, name(mob), refusal, round(danger), round(capacity(p)), p.getHealth(), round(p.distanceTo(mob)));
            how = Plan.LEAVE;
            refusal = null;
        }
        if (refusal != null && engaged && mob != target && how == Plan.NONE) {
            // A mob this worker cannot take, such as a creeper beside a crowd, does not end the current fight.
            ignored.put(mob.getId(), new Ignore(now + 60, false));
            return;
        }
        if (refusal != null) {
            if (engaged) end(p, now, refusal, refusal.equals("outnumbered") ? 0 : 100);
            if (shooter(mob)) leaveArchers(p, now, refusal);
            if (!ignored.containsKey(mob.getId())) {
                Olympus.LOG.info("event=combat_decline agent={} target={} reason={} danger={} capacity={} health={}",
                        alias, name(mob), refusal, round(danger), round(capacity(p)), p.getHealth());
                // Further off the answer can change within a second. Look again before it is at arm's length.
                ignored.put(mob.getId(), new Ignore(now + (brawler(mob) ? 20 : 60), refusal.equals("health")));
            }
            return;
        }
        // Keep parting blows and a cornered defence without extending the general refusal.
        if (pick.withdrawing() && how == Plan.BARE && !archers && mode == Mode.MELEE) how = Plan.LEAVE;
        // The unreachable timeout can expire while the worker is still on the job.
        // Leave the shooter eligible for a close counter, even during the run.
        if (!engaged && how == Plan.BARE && pick.reason().equals("hostile") && !pick.answering()
                && crowd == 0 && watch.count() == 1 && RangedCover.archer(mob) && !landedRecently(p, mob)) {
            double gap = p.distanceTo(mob);
            boolean shield = ownsShield(p);
            if (ArcherRules.withdrawOnSight(busy, p.getHealth(), p.getArmorValue(), shield, gap)
                    || ArcherRules.withdrawAfterBreak(escapedArcher, mob.getId(), busy, p.getArmorValue(), shield, gap)) {
                leaveArchers(p, now, "exposed");
                // A bow in range always sets urgent, even before a hostile has fired.
                if (awaySince == now && away(now) && !pick.provoked()) {
                    if (p.onGround()) duty.exposed(pass, mob.getId(), now, p.getDeltaMovement());
                    // Whoever runs is in the air for most of the way, and lets go of the walk on landing.
                    ArcherDetour.breakFrom(p, duty.motion(), mob);
                }
                return;
            }
        }
        boolean wanted = how == Plan.KITE || how == Plan.LEAVE || how == Plan.BARE && RangedCover.archer(mob)
                || CombatPlan.stance(danger, capacity(p), engaged) == CombatPlan.Stance.CALL
                || engaged && p.getHealth() < 12;
        if (mob == target) {
            provoked |= pick.provoked();
            urgent |= pick.urgent();
            if (pick.reason().equals("defend") || pick.reason().equals("hunt")) pursuit = null;
            if (how != plan) switchPlan(p, how);
            call(p, wanted, how);
            return;
        }
        // A new opponent must never inherit a jump or a placement.
        if (tread != null || crossing != null) stopApproach(p);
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
            if (sighting != null) {
                fresh.approaches = sighting.approaches;
                fresh.retreat = sighting.retreat;
            }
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
        if (mob.getId() == escapedArcher) escapedArcher = -1;
        profile = Hostiles.profile(target);
        provoked = pick.provoked();
        urgent = pick.urgent();
        reason = pick.reason();
        bareDuel = how == Plan.BARE && RangedCover.archer(mob) && p.getArmorValue() == 0 && !ownsShield(p)
                ? CombatPlan.BareDuel.begin(mob.getId(), p.getHealth(), busy, reason, pick.answering()) : null;
        pursuit = how == Plan.FIGHT && RangedCover.archer(mob)
                ? BarePursuit.begin(busy, reason, pick.answering()) : null;
        progressAt = now;
        draw = new CombatPlan.BowDraw();
        blockedDamage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        spans = 0;
        archerRetry = 0;
        archerHits = 0;
        nearest = Double.MAX_VALUE;
        nearestAt = now;
        seenAt = null;
        drift = Vec3.ZERO;
        closing = 1;
        jumped = false;
        unreachable = false;
        blockedAims = 0;
        wide = 0;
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
        bareDuel = null;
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
        if (armed(p)) return Plan.FIGHT;
        double distance = p.distanceTo(mob);
        boolean archer = RangedCover.archer(mob);
        if (canArm(p, now, distance, archer))
            return Plan.ARM;
        // A skeleton will shoot from where it stands. Leading it to a teammate just
        // exposes our back. Close with an empty hand and call the teammate here.
        if (archer) return fistSlot(p) >= 0 ? Plan.BARE : Plan.NONE;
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
        if (plan == Plan.LEAVE) return;
        String refusal = refusal(p, target, true, provoked, plan);
        if (refusal != null) {
            if (leaves(p, target, refusal)) {
                nextScan = now;
                return;
            }
            boolean shooter = shooter(target);
            end(p, now, refusal, refusal.equals("outnumbered") ? 0 : 100);
            if (shooter) leaveArchers(p, now, refusal);
            return;
        }
        boolean ranged = profile.kind() == Kind.RANGED || profile.kind() == Kind.FLYING || mode != Mode.MELEE;
        // A mob that keeps backing off or shooting while it still takes damage earns a longer chase.
        boolean pursuing = (closing < -0.02 || ranged) && now - progressAt <= 100;
        if (anchor != null && plan != Plan.KITE && !CombatPlan.leashed(anchor.distanceTo(p.position()),
                anchor.distanceTo(target.position()), anchorRange, provoked, pursuing)) {
            boolean duel = archerHits > 0 && CombatPlan.duelArcher(crowd, loneMob == target.getId(),
                    p.distanceTo(target), true, provoked) && CombatPlan.closeDuel(archerHits, now - progressAt,
                    p.distanceTo(target), Math.max(anchor.distanceTo(p.position()), anchor.distanceTo(target.position())),
                    CombatPlan.leash(anchorRange, provoked, pursuing));
            if (!duel) {
                end(p, now, "leash", 300);
                return;
            }
        }
        int limit = plan == Plan.KITE ? 600 : plan == Plan.ARM ? 900 : STALL;
        if (now - progressAt > limit || plan == Plan.KITE && now - engagedAt > 900) end(p, now, "stalled", 600);
    }

    /** Ordinary retreat from a close pursuer can put a hurt player in
     * knockback range of the lava. Block and counter on this dry cell. */
    private boolean pinnedByLava(EntityPlayerMPFake p, Mob mob) {
        // A charged counter knocks the pursuer back. Avoid a one-tick switch
        // to retreat on the bank while it steps back into reach.
        double range = mob == target && hits > 0 ? 5.5 : 4;
        if (p.getHealth() > 10 || p.getFoodData().getFoodLevel() <= 0 || !p.onGround() || p.isInLiquid()
                || p.isOnFire() || crowd > 3 || mob.getType() != EntityTypes.ZOMBIE && mob.getType() != EntityTypes.HUSK
                || p.distanceToSqr(mob) > range * range || !ownsShield(p)) return false;
        if (!p.blockPosition().equals(rimCheck) || clock - rimCheckedAt >= 8) {
            rimCheck = p.blockPosition().immutable();
            rimCheckedAt = clock;
            besideLava = LavaWatch.visible(p, rimCheck, 1) != null;
        }
        return besideLava && p.hasLineOfSight(mob);
    }

    private static boolean landedRecently(EntityPlayerMPFake p, Mob mob) {
        return mob.getLastHurtByMob() == p && mob.tickCount - mob.getLastHurtByMobTimestamp() <= 50;
    }

    private String refusal(EntityPlayerMPFake p, Mob mob, boolean engaged, boolean provokedNow, Plan how) {
        if (avoid) return "avoid";
        // A creeper is never fought with a plain weapon plan. Too hurt, hungry or crowded to walk up is "unready".
        if (how == Plan.NONE) return mob instanceof Creeper ? "unready" : "unarmed";
        if (how == Plan.FIGHT && pinnedByLava(p, mob)) return null;
        if ((how == Plan.FIGHT || how == Plan.BARE) && shooter(mob) && brawlers.isEmpty() && watch.count() > 1) {
            // Only archers in view. What counts is how many arrows each exchange brings, not how near they stand.
            return ArcherRules.stand(watch.count(), p.getHealth(), p.getArmorValue(), ownsShield(p), how == Plan.FIGHT,
                    mob == target) ? null : "health";
        }
        if ((how == Plan.FIGHT || how == Plan.BARE) && RangedCover.archer(mob)
                && CombatPlan.duelArcher(crowd, loneMob == mob.getId(), p.distanceTo(mob),
                mob == target, provokedNow)) {
            // A landed hit can send a strafing skeleton beyond five blocks. Finish a close duel
            // through that knockback, even if the leash just caused a target reacquisition.
            if (CombatPlan.exposedToArcher(p.getHealth(), p.distanceTo(mob), ownsShield(p), launcherSlot(p) >= 0, landedRecently(p, mob)))
                return "health";
            return null;
        }
        double health = p.getHealth();
        // Leading a mob to help is itself the retreat, until a worker is too hurt to run.
        if (how == Plan.KITE) return health <= 6 ? "health" : null;
        int food = p.getFoodData().getFoodLevel();
        if (food <= 0 || !provokedNow && !engaged && food <= 6) return "hunger";
        // The next of the same crowd is not a fresh fight. Turning away from it half won only gives the rest a free run.
        boolean pressed = engaged || clock < pressUntil && mob.distanceToSqr(p) <= CROWD * CROWD;
        boolean healthy = casters || !brawler(mob) ? CombatPlan.healthyEnough(health, Math.max(1, crowd), engaged, provokedNow)
                : CombatPlan.healthyEnough(health, Math.max(1, crowd), pressed, provokedNow, hardest(p, mob));
        if (!healthy
                && !(how == Plan.FIGHT && mob.getType() == EntityTypes.SILVERFISH
                && CombatPlan.standAgainstSilverfish(health, p.getArmorValue(), crowd, danger, p.distanceTo(mob)))) return "health";
        // Bare hands are slow, not weak: a few zombies kept at arm's length are a matter of time. Count them instead.
        if (how == Plan.BARE && !archers && brawlers.stream().allMatch(Hostiles::weak))
            return crowd > 3 ? "outnumbered" : null;
        if (how != Plan.ARM && CombatPlan.stance(casters || !brawler(mob) ? danger : danger / FOOTWORK, capacity(p), engaged) == CombatPlan.Stance.WITHDRAW)
            return "outnumbered";
        return null;
    }

    /** How fit somebody is to go out and meet a creeper, see {@link CreeperAlarm#fit}. */
    private static double fitness(EntityPlayerMPFake p, CombatPlan.Weapon weapon, boolean launcher) {
        return CreeperAlarm.fit(weapon == null ? 1 : weapon.damage(), launcher, ownsShield(p), p.getArmorValue(), p.getHealth(), p.getFoodData().getFoodLevel());
    }

    /** Somebody to put on the night watch. */
    static boolean sentry(EntityPlayerMPFake p) { return fitness(p, bestMelee(p, null), launcherSlot(p) >= 0) > 0; }

    /** Tell the crew what this worker sees and does. Read by teammates on their own next scan. */
    private void publish(EntityPlayerMPFake p) {
        var weapon = bestMelee(p, null);
        boolean launcher = launcherSlot(p) >= 0;
        boolean armedNow = weapon != null && weapon.damage() >= 4 || launcher;
        alarm.report(p.getUUID(), !CreeperAlarm.home(p.level()) ? null : new CreeperAlarm.Hand(p.getUUID(), alias, p.position(), avoid || target != null && !(target instanceof Creeper) ? 0
                : fitness(p, weapon, launcher), launcher, busy, p.level().getGameTime() + 40));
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
                || !EntityReach.permitted(p, mob)
                || !p.level().getWorldBorder().isWithinBounds(mob.getBoundingBox())
                || !NavigationTerrain.loaded(p.level(), p.blockPosition(), mob.blockPosition())) return false;
        // A hostile in the saddle counts for itself. What it rides only decides how it is hit, see strike. Whatever sits in
        // a boat or a cart has been put there, and beside a player in the same saddle there is no clean blow.
        if (mob.isPassenger() && (Riders.mount(mob) == null || Riders.shared(mob))) return false;
        for (var rider : mob.getPassengers()) if (!(rider instanceof LivingEntity living && Hostiles.expendable(living))) return false;
        return true;
    }

    private boolean valid(EntityPlayerMPFake p, Mob mob) {
        if (!observable(p, mob) || p.distanceToSqr(mob) > (SIGHT + 8) * (SIGHT + 8)) return false;
        // Losing sight also ends live position and velocity sampling.
        return p.hasLineOfSight(mob);
    }

    private static boolean reachable(EntityPlayerMPFake p, Mob mob, Hostiles.Profile kind, boolean launcher, double distance) {
        double dy = mob.getY() - p.getY();
        // A blaze sinks to the height of whoever it shoots at. Once it hovers low, running up to it ends the volleys.
        if (kind.kind() == Kind.FLYING) return launcher || Math.abs(dy) <= 2.5
                && distance <= (mob.getType() == EntityTypes.BLAZE && armed(p) ? BLAZE_RUN : 5);
        // A drowned or guardian out in deep water would lure a worker in after it, and water stops arrows.
        if (mob.isUnderWater() && distance > 3) return false;
        if (mob.isInWater() && !mob.onGround() && !launcher && distance > 3) return false;
        // A shulker sits in a wall. Only an archer answers it from below or across.
        if (mob.getType() == EntityTypes.SHULKER && !launcher) return false;
        // On a hillside the route still needs visible, walkable treads at every step.
        return launcher || Math.abs(dy) <= (RangedCover.archer(mob) ? 8 : 3);
    }

    /** Owns a real weapon. A bystander beside the target only delays the swing, it does not disarm. */
    private static boolean armed(EntityPlayerMPFake p) {
        var weapon = bestMelee(p, null);
        return weapon != null && weapon.damage() >= 4 || launcherSlot(p) >= 0;
    }

    /** An empty-handed respawn can still counter at close range, but
     * should not volunteer for another exposed recovery run. */
    static boolean readyForArrows(EntityPlayerMPFake p) {
        return ownsShield(p) || armed(p);
    }

    /** What is probably left of a mob: the usual health of its kind less what this worker has already dealt. */
    private double left(Mob mob) { return Math.max(1, Hostiles.health(mob) - wounds.getOrDefault(mob.getId(), 0f)); }

    /** What a hit by this mob costs this worker through its armor. */
    private static double blow(EntityPlayerMPFake p, Mob mob) {
        return CombatPlan.blow(Hostiles.blow(mob), p.getArmorValue(), p.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
    }

    /** The hardest hit to expect: this mob's, or that of another attacker close by. */
    private double hardest(EntityPlayerMPFake p, Mob mob) {
        double hardest = blow(p, mob);
        for (var other : brawlers) if (other.isAlive() && !(other instanceof Creeper) && p.distanceToSqr(other) <= 25)
            hardest = Math.max(hardest, blow(p, other));
        if (archers) hardest = Math.max(hardest, arrow(p));
        return hardest;
    }

    /** What an arrow from a mob costs this worker through its armor. */
    private static double arrow(EntityPlayerMPFake p) {
        return CombatPlan.blow(4, p.getArmorValue(), p.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
    }

    private static boolean brawler(Mob mob) {
        var kind = Hostiles.profile(mob);
        return kind != null && (kind.kind() == Kind.MELEE || kind.kind() == Kind.NEUTRAL) && !RangedCover.archer(mob);
    }

    /** A fight it should not have, with the attacker already near: keep the controls and leave in good order. */
    private boolean leaves(EntityPlayerMPFake p, Mob mob, String refusal) {
        if (!brawler(mob) || casters || avoid || mode != Mode.MELEE) return false;
        double near = plan == Plan.LEAVE ? LEFT : 8;
        return p.distanceToSqr(mob) <= near * near && (refusal.equals("health") || refusal.equals("outnumbered")
                || refusal.equals("hunger") || refusal.equals("unarmed"));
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
        String detail = arming.detail();
        arming.stop(p);
        arming = null;
        Olympus.LOG.info("event=combat_arm agent={} outcome={} recipe={} weapon={} distance={} detail={}", alias, outcome, made,
                Armory.weapon(p), round(p.distanceTo(target)), detail);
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

    /** A miner already in a close fight can use a spare stone pick until it reaches its reserve. */
    private int lastResort(EntityPlayerMPFake p) {
        if (p.distanceToSqr(target) <= CROWD * CROWD) {
            int pick = Armory.spareStonePick(p);
            if (pick >= 0) return pick;
        }
        return fistSlot(p);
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
        int slot = lastResort(p);
        if (slot < 0) return true;
        if (slot != p.getInventory().getSelectedSlot()) {
            Craft.select(p, slot);
            return true;
        }
        float before = target.getHealth();
        if (gap < KITE_COUNTER && p.getAttackStrengthScale(0) >= 1 && target.hurtTime == 0
                && !p.cannotAttackWithItem(p.getMainHandItem(), 0)
                && p.isWithinAttackRange(p.getMainHandItem(), target.getBoundingBox(), 0) && EntityReach.aim(p, target) != null
                && MeleeDefense.strike(p, target)) {
            hits++;
            progressAt = now;
            Olympus.LOG.info("event=combat_hit agent={} target={} damage={} crit=false sprint=false health={} remaining={} plan=KITE",
                    alias, name(target), round(before - target.getHealth()), p.getHealth(), target.isAlive() ? round(target.getHealth()) : 0);
        }
        return true;
    }

    /** Use ammunition from standoff range before walking up. CreeperDefense owns close approaches. */
    private boolean stalk(EntityPlayerMPFake p, int now) {
        // Sent out to meet one of two or three. A teammate takes each of the others.
        boolean sent = target instanceof Creeper && alarm.on(target.getId(), p.getUUID()) && crowd == brawlers.size()
                && brawlers.stream().allMatch(Creeper.class::isInstance);
        if (!(target instanceof Creeper creeper) || !stalkable(p, creeper) || crowd > (sent ? 3 : 1)) {
            end(p, now, "creeper", 100);
            return true;
        }
        if (canShootCreeper(p, creeper) && now >= rangedBlockedUntil) return shoot(p, now);
        if (using) standDown(p);
        if (creeper.isPowered()) {
            end(p, now, "charged", 100);
            return true;
        }
        detail = "closing on a creeper";
        int slot = MeleeDefense.defenseWeapon(p, creeper);
        if (slot < 0 || p.getInventory().getItem(slot).isEmpty()) return false;
        if (slot != p.getInventory().getSelectedSlot() && !Craft.select(p, slot)) return false;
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
        return (slot >= 0 && !p.getInventory().getItem(slot).isEmpty() || canShootCreeper(p, c)) && p.getHealth() > 12
                && p.getFoodData().getFoodLevel() >= 8 && (CreeperDefense.calm(c) || charged(p, c) || !c.isPowered() && canShootCreeper(p, c))
                && !c.isPersistenceRequired() && !c.isPassenger() && !c.isVehicle() && footing(p, c) && !c.isInWater();
    }

    /** On the same level. An arrow or a step up throws one into the air for a moment, and that is no reason to let it go. */
    private static boolean footing(EntityPlayerMPFake p, Creeper c) {
        double height = Math.abs(c.getY() - p.getY());
        return c.onGround() ? height <= 1.1 : c.fallDistance < 1.5 && height <= 2.4;
    }

    /** A charged one tears twice as large a hole. It is shot from well outside its blast or left alone. */
    private static boolean charged(EntityPlayerMPFake p, Creeper c) {
        return c.isPowered() && !c.isIgnited() && c.getSwelling(1) <= 0 && p.distanceToSqr(c) >= 14 * 14 && canShootCreeper(p, c);
    }

    private static boolean canShootCreeper(EntityPlayerMPFake p, Creeper c) {
        return p.onGround() && p.distanceToSqr(c) >= 100 && launcherSlot(p) >= 0;
    }

    // ---- Leaving ----

    private boolean away(int now) { return now < awayUntil; }

    private boolean breakDuel(EntityPlayerMPFake p, int now) {
        if (!busy || p.getHealth() > 6 || incoming != null || now < awayRetry || !p.onGround()
                || p.isInLiquid() || p.isOnFire() || p.isPassenger() || p.isUsingItem()
                || archerHits == 0 || !landedRecently(p, target) || p.distanceTo(target) > ArcherTruce.NEAR
                || watch.count() != 1 || !brawlers.isEmpty() || avoid || casters || !RangedCover.archer(target)
                || HuntIntent.wants(p, target) || !bareDuel.tryExit(now, left(target))
                || !CombatPlan.BareDuel.exposed(p.getArmorValue(), ownsShield(p), armed(p))) return false;
        // Keep defending if boxed in. Only give up the duel after a checked first stride.
        var source = target.position();
        if (!escapeStep(p, now, source)) return false;
        bareDuel.departing(now);
        end(p, now, "outdrawn", 0);
        startRun(p, now, "outdrawn", source);
        return true;
    }

    /** Without a shield there is no standing still in front of archers. Fight them or run out of their range. */
    private void leaveArchers(EntityPlayerMPFake p, int now, String why) {
        if (away(now) || now < awayRetry || ownsShield(p) || !alone(p) || !watch.inRange(p)) return;
        // A blocked approach or an exposed opening already decided the run, independent of duel strength.
        if (!why.equals("unreachable") && !why.equals("exposed") && watch.count() == 1
                && ArcherRules.stand(1, p.getHealth(), p.getArmorValue(), false, armed(p), false)) return;
        bareDuel = null;
        startRun(p, now, why, null);
    }

    private void startRun(EntityPlayerMPFake p, int now, String why, Vec3 source) {
        awaySince = now;
        awayUntil = now + 40;
        awayFrom = source;
        course = null;
        Olympus.LOG.info("event=archer_run agent={} reason={} archers={} health={}", alias, why, watch.count(), p.getHealth());
    }

    /** One tick of the run: away from every archer in view and across the line of the next arrow. */
    private boolean runAway(EntityPlayerMPFake p, int now) {
        if (now - awaySince > 400 || !alone(p) || p.isInLiquid() || p.isOnFire()) {
            awayUntil = 0;
            return false;
        }
        detail = "running from an archer";
        var middle = watch.middle(p);
        if (middle != null) {
            awayFrom = middle;
            awayUntil = now + 40;
        }
        if (awayFrom == null) return false;
        if (guarding) {
            stopUse(p);
            guarding = false;
        }
        if (!p.onGround()) return true;
        if (escapeStep(p, now, awayFrom)) return true;
        // Boxed in. Leave it to the search for cover.
        Survival.inputs(p).stopMovement().setSprinting(false);
        awayUntil = 0;
        awayRetry = now + 60;
        leave = true;
        return false;
    }

    private boolean escapeStep(EntityPlayerMPFake p, int now, Vec3 source) {
        var line = p.position().subtract(source).horizontal();
        if (line.lengthSqr() < 1e-6) line = p.getLookAngle().horizontal();
        line = line.normalize();
        var out = new ArcherRules.Heading(line.x, line.z);
        var due = new ArrayList<ArcherRules.Line>(ArcherWatch.LIMIT);
        for (var mob : watch.due()) {
            var toward = toward(p, mob);
            if (toward != null) due.add(new ArcherRules.Line(toward, horizontal(p, mob)));
        }
        if (now - crossedAt > 3) course = null;
        var ranked = ArcherRules.headings(due, out, 2, course);
        int mirror = busy && away(now) && target == null && incoming == null && p.hurtTime == 0
                && watch.count() == 1 && watch.due().size() == 1
                ? pass.side(awaySince, watch.due().getFirst().getId(), out, course, due, ranked) : 0;
        for (int i = 0; i < Math.min(7, ranked.size()); i++) {
            // Try the mirror first, leaving the original order intact if that footing is blocked.
            var heading = ranked.get(i == 0 ? mirror : i <= mirror ? i - 1 : i);
            var run = new Vec3(heading.x(), 0, heading.z());
            boolean level = MeleeDefense.footing(p, run);
            if (!level && !RoughGround.passable(p, run)) continue;
            course = heading;
            crossedAt = now;
            stride(p, run, p.getEyePosition().add(run.scale(4)), 8);
            if (!level && RoughGround.stepUp(p, run)) Survival.inputs(p).start(ActionType.JUMP, Action.once());
            return true;
        }
        // A walkway one block wide has only its own two directions. Head for the middle of the next block of it.
        for (var side : new Direction[]{Direction.getApproximateNearest(line.x, 0, 0), Direction.getApproximateNearest(0, 0, line.z)}) {
            if (side.getStepX() * line.x + side.getStepZ() * line.z < 0.3) continue;
            var run = Vec3.atBottomCenterOf(p.blockPosition().relative(side)).subtract(p.position()).horizontal();
            if (run.lengthSqr() < 1e-6 || !MeleeDefense.footing(p, run = run.normalize())) continue;
            course = null;
            stride(p, run, p.getEyePosition().add(run.scale(4)), 8);
            return true;
        }
        return false;
    }

    // ---- Ending ----

    private void finish(EntityPlayerMPFake p, int now) {
        boolean ours = target.getLastHurtByMob() == p || now - progressAt <= 40 && hits > 0;
        if (ours) {
            killed = target.getUUID();
            Olympus.LOG.info("event=combat_kill agent={} target={} ticks={} hits={} crits={} shots={} damage={} health={}",
                    alias, name(target), now - engagedAt, hits, crits, shots, round(dealt), p.getHealth());
        }
        if (crowd > 1) pressUntil = now + PRESS;
        wounds.remove(target.getId());
        end(p, now, ours ? "kill" : "dead", 0);
    }

    private void end(EntityPlayerMPFake p, int now, String why, int ignore) {
        if (target == null) return;
        if (!why.equals("kill")) {
            Olympus.LOG.info("event=combat_end agent={} target={} reason={} ticks={} hits={} health={}",
                    alias, name(target), why, now - engagedAt, hits, p.getHealth());
        }
        // Whoever has been sent to meet this one looks again at once.
        if (why.equals("creeper") && alarm.on(target.getId(), p.getUUID())) ignore = 10;
        if (ignore > 0) ignored.put(target.getId(), new Ignore(now + ignore, why.equals("health")));
        if (why.equals("stalled") && hits == 0 && RangedCover.archer(target)) {
            futile = unreached == target.getId() ? futile + 1 : 1;
            unreached = target.getId();
            if (futile >= 2) {
                futile = 0;
                leaveUntil = now + 300;
                leave = true;
            }
        }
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
        int slot = plan == Plan.BARE ? lastResort(p) : meleeSlot(p, target);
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
        if (brawl(p)) return skirmish(p, now, held, cooldown);
        // A fist recharges before the red hurt flash ends. Give ground during those
        // extra ticks instead of standing still waiting for the next punch to count.
        int charge = Math.max(target.hurtTime, CombatPlan.ticksToCharge(p.getAttackStrengthScale(0), cooldown));
        if (charge == 0 && p.cannotAttackWithItem(held, 0)) charge = 1;
        var center = target.getBoundingBox().getCenter();
        double distance = horizontal(p, target);
        double edge = distance - target.getBbWidth() / 2;
        // CombatPlan works in narrow-mob units: centre distance for a 0.6-wide body.
        double gap = edge + 0.3;
        double dy = Riders.ground(target).y - p.getY();
        boolean archer = RangedCover.archer(target);
        // A stopped approach may be just outside the ordinary swing margin.
        // Use the full interaction distance, still requiring first contact
        // through EntityReach and the server's own attack-range check.
        boolean inStrike = (edge <= STRIKE_EDGE || archer && archerRetry > 0 && p.isWithinEntityInteractionRange(target, 0))
                && p.isWithinAttackRange(held, target.getBoundingBox(), 0);
        if (Riders.spear(target) != null && tilt(p, now, charge == 0, inStrike)) return true;
        boolean airborne = !p.onGround();
        if (jumped && !airborne && now - jumpedAt > 2) jumped = false;
        boolean falling = airborne && p.getDeltaMovement().y < 0 && p.fallDistance > 0;
        boolean flying = profile.kind() == Kind.FLYING;
        boolean safeCrit = !flying && crowd <= 1 && !archers && MeleeDefense.canJump(p, target);
        var move = CombatPlan.melee(gap, inStrike, charge, closing, safeCrit, jumped, airborne, falling, MOB_REACH);
        // A flier above reach is not chased on foot. Wait under it with a guard up.
        if (flying && move == Move.APPROACH && Math.abs(dy) > 1.5) move = Move.HOLD;

        boolean shield = shieldReady(p);
        boolean ready = charge == 0 && (!archer || target.hurtTime == 0);
        boolean drawing = drawing(target) && (archer || gap > 3);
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
        // At melee range an arrow arrives before a newly raised shield can block.
        boolean imminent = archer && draw.imminent(now, drawing, gap);
        // With nothing to block it, cross the line of the next arrow, whichever archer it comes from.
        boolean shooter = shooter(target);
        var feet = shooter && !shield && shot != null && alone(p) && p.onGround()
                ? ArcherRules.footwork(gap, shot.loose(), shot.archer() == target, !archer) : ArcherRules.Footwork.RUSH;
        boolean dodge = feet != ArcherRules.Footwork.RUSH;
        if (shooter) move = CombatPlan.archerMove(gap, inStrike, ready, shield, dodge);
        else if (move == Move.APPROACH && gap < 6 && CombatPlan.frail(p.getHealth(), hardest(p, target))) move = Move.HOLD;
        // Raise the shield for the arrow that is due, whoever shoots it. In between, close in at a run and strike.
        boolean volley = shooter && shield && shot != null && shot.loose() <= ArcherRules.RAISE
                && !(ready && inStrike && shot.loose() == ArcherRules.RAISE);
        boolean block = archer && shield && archerRetry > 0 && tread == null && !inStrike
                || (shooter ? volley || shield && close && !(ready && inStrike)
                : CombatPlan.block(shield, imminent, drawing, close, ready, inStrike));
        if (shield && pinnedByLava(p, target)) {
            // Let the shield come up before the first swing when a shooter
            // covers the pursuer. Re-block between fully charged counters.
            block = !inStrike || !ready || archers && now - engagedAt < 3 * CombatPlan.SHIELD_DELAY;
            move = block ? Move.HOLD : Move.STRIKE;
        }
        Vec3 source = null;
        if (block) {
            if (move == Move.STRIKE || move == Move.JUMP) move = Move.HOLD;
            if ((imminent || volley) && p.onGround()) move = Move.HOLD;
            source = volley ? shot.archer().getEyePosition() : imminent ? target.getEyePosition()
                    : flank != null && flankGap < gap ? flank.getEyePosition() : target.getEyePosition();
            if (guard(p, source)) {
                detail = "guarding against a " + name(target);
            }
        } else if (guarding) {
            stopUse(p);
            guarding = false;
        }
        if (!block) detail = "fighting a " + name(target) + (hits > 0 ? " (" + hits + " hits)" : "");

        switch (move) {
            case STRIKE -> {
                int before = hits;
                strike(p, now, center, falling);
                if (shooter && !shield && hits > before && target.isAlive()) {
                    if (dodge && cross(p, now, feet, gap, center)) return true;
                    if (gap > 1.8) return approach(p, gap, dy, false, false);
                }
            }
            case JUMP -> {
                Navigator.face(p, center, 60f);
                Survival.inputs(p).stopMovement().start(ActionType.JUMP, Action.once());
                jumped = true;
                jumpedAt = now;
            }
            case WAIT, HOLD -> {
                if (routed) {
                    stopApproach(p);
                }
                Survival.inputs(p).stopMovement();
                Navigator.face(p, source != null ? source : center, 60f);
            }
            case APPROACH -> {
                if (!approach(p, gap, dy, charge == 0, block)) return false;
            }
            case BACK_OFF -> step(p, now, true, center);
            // Against several, give ground instead of circling so they stay in front of the shield.
            case STRAFE -> {
                // In a tunnel there is nowhere to step. Standing still would only give the archer time.
                if (dodge) {
                    if (cross(p, now, feet, gap, center)) return true;
                    if (gap > 1.8) return approach(p, gap, dy, charge == 0, false);
                }
                step(p, now, !shooter && crowdCenter != null, center);
            }
        }
        return true;
    }

    // ---- Several at once, or one that hits hard ----

    /** Is this a fight to keep at arm's length rather than trade blows in? */
    private boolean brawl(EntityPlayerMPFake p) {
        if (!brawler(target) || casters) return false;
        // An archer behind it makes even a single one a matter of where to stand.
        if (plan == Plan.LEAVE || heavy(target) || archers && watch.count() > 0) return true;
        int close = 0;
        for (var mob : brawlers) if (mob != target && mob.isAlive() && p.distanceToSqr(mob) <= CROWD * CROWD) close++;
        return close > 0;
    }

    /** Faster than a worker can walk backwards, and two or three hits are the end. */
    private static boolean heavy(Mob mob) { return Hostiles.blow(mob) >= 6; }

    /**
     * Let them come, strike the first one in reach at full charge, and give ground before the rest arrive. Every tick
     * looks at all of them, so a blow at one never ends a step inside another's reach.
     */
    private boolean skirmish(EntityPlayerMPFake p, int now, ItemStack held, double cooldown) {
        int charge = CombatPlan.ticksToCharge(p.getAttackStrengthScale(0), cooldown);
        if (charge == 0 && p.cannotAttackWithItem(held, 0)) charge = 1;
        var foes = new ArrayList<Footwork.Foe>(BRAWLERS + 1);
        Mob front = target, victim = null;
        Creeper blast = null;
        double nearest = Double.MAX_VALUE, first = Double.MAX_VALUE;
        boolean fast = false, fuse = false;
        for (int i = -1; i < brawlers.size(); i++) {
            var mob = i < 0 ? target : brawlers.get(i);
            if (i >= 0 && mob == target || !mob.isAlive() || mob.isRemoved() || Math.abs(mob.getY() - p.getY()) > 2.5) continue;
            // A calm creeper may come as close as a charged blow needs. A swelling one stands still, and everyone clears out.
            boolean creeper = mob instanceof Creeper, lit = creeper && !CreeperDefense.calm((Creeper) mob);
            if (lit && p.distanceToSqr(mob) <= 49) blast = (Creeper) mob;
            double reach = lit ? 6.5 : !creeper ? Hostiles.reach(mob) : charge == 0 ? 2.7 : 3.3;
            var foe = new Footwork.Foe(mob.getX() - p.getX(), mob.getZ() - p.getZ(), reach, lit ? 0 : Hostiles.pace(mob), blow(p, mob));
            foes.add(foe);
            fuse |= creeper && p.distanceToSqr(mob) <= 36;
            fast |= foe.speed() > 0.9 * Footwork.WALK;
            if (foe.gap() < nearest) {
                nearest = foe.gap();
                front = mob;
            }
            // Its own opponent, whoever is on it, or one that no teammate has taken yet.
            if (charge > 0 || mob.hurtTime > 0 || foe.gap() >= first
                    || !p.isWithinAttackRange(held, mob.getBoundingBox(), 0) || mob != target && !open(p, mob)) continue;
            first = foe.gap();
            victim = mob;
        }
        if (victim instanceof Creeper creeper) {
            lower(p);
            if (Navigator.face(p, creeper.getBoundingBox().getCenter(), 60f) && EntityReach.aim(p, creeper) != null
                    && MeleeDefense.strike(p, creeper)) {
                progressAt = now;
                Olympus.LOG.info("event=creeper_hit player={} distance={} alive={} fuse={} health={}", p.getScoreboardName(),
                        p.distanceTo(creeper), creeper.isAlive(), round(creeper.getSwelling(1)), p.getHealth());
                return true;
            }
            victim = null;
        }
        // Every blow at another turns the worker round again, and a fuse leaves no time for that.
        if (blast != null && ground.open(p, now, blast.position())) return clear(p, now, blast);
        if (blast == null && tilt(p, now, charge == 0, victim != null)) return true;
        if (victim != null && victim != target) swap(p, victim, now);
        boolean falling = !p.onGround() && p.getDeltaMovement().y < 0 && p.fallDistance > 0;
        detail = plan == Plan.LEAVE ? "holding off a " + name(front) : "fighting a " + name(target) + (hits > 0 ? " (" + hits + " hits)" : "");
        if (victim != null) {
            lower(p);
            int before = hits;
            strike(p, now, victim.getBoundingBox().getCenter(), falling);
            if (hits > before || lungedAt == now) return true;
        }
        if (blast != null) return clear(p, now, blast);
        double[] toll = null;
        var pushers = new ArrayList<>(foes);
        if (shot != null && shot.loose() <= (shieldReady(p) ? ArcherRules.RAISE : ArcherRules.LEAD) && p.onGround()) {
            if (shieldReady(p) && (nearest > Footwork.MARGIN || sameSide(p, front, shot.archer()))) {
                if (routed) stopApproach(p);
                ground.stand(p);
                guard(p, shot.archer().getEyePosition());
                return true;
            }
            var due = new ArrayList<ArcherRules.Line>(ArcherWatch.LIMIT);
            for (var mob : watch.due()) {
                var toward = toward(p, mob);
                if (toward == null) continue;
                due.add(new ArcherRules.Line(toward, horizontal(p, mob)));
                pushers.add(new Footwork.Foe(mob.getX() - p.getX(), mob.getZ() - p.getZ(), horizontal(p, mob), 0, 0));
            }
            if (!due.isEmpty()) toll = Footwork.toll(due, arrow(p));
        }
        var center = front.getBoundingBox().getCenter();
        if (!p.onGround() && !routed) {
            Navigator.face(p, center, 45f);
            return true;
        }
        // Red from the last blow, it cannot be hurt again yet. Nobody steps up to a creeper.
        charge = Math.max(charge, front.hurtTime);
        if (charge == 0 && nearest > Footwork.MARGIN && toll == null) {
            lower(p);
            if (!fuse) return meet(p, now, front, center, nearest, held);
            if (routed) stopApproach(p);
            Navigator.face(p, center, 60f);
            ground.stand(p);
            return true;
        }
        if (routed) stopApproach(p);
        var room = ground.room(p, now);
        int ahead = Math.clamp(charge + 3, 8, 16);
        var step = toll != null ? Footwork.choose(foes, room, ground.brink(), ahead, pullX(p, room), pullZ(p, room), ground.heading(), toll, pushers)
                : Footwork.choose(foes, room, ground.brink(), ahead, pullX(p, room), pullZ(p, room), ground.heading(),
                fast && charge >= 8 && p.getFoodData().getFoodLevel() > 6);
        // No way to keep clear of the next blow: take it on the shield, and lower that again for the counter.
        if (step.hurt() > 0.3 && charge > 2 && shieldReady(p) && nearest < 1.2) {
            ground.stand(p);
            guard(p, front.getEyePosition());
            return true;
        }
        lower(p);
        if (step.run()) Navigator.face(p, p.getEyePosition().add(Footwork.x(step.heading()) * 4, 0, Footwork.z(step.heading()) * 4), 60f);
        else Navigator.face(p, center, 60f);
        if (step.stand() || !ground.walk(p, step.heading(), step.run())) ground.stand(p);
        return true;
    }

    /** When something last landed on the shield or on the body, and when that was a spear. */
    private int bumpedAt = -100, stabbedAt = -100, stopped;

    private void noteBump(EntityPlayerMPFake p, int now) {
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        if (blocked > stopped || p.hurtTime > 0 && p.hurtTime >= p.hurtDuration - 1) bumpedAt = now;
        stopped = blocked;
    }

    /** One tick before a lowered spear, see {@link Tilt}. False when there is something better to do. */
    private boolean tilt(EntityPlayerMPFake p, int now, boolean ready, boolean inReach) {
        Mob bearer = null;
        int due = Tilt.NEVER;
        for (int i = -1; i < brawlers.size(); i++) {
            var mob = i < 0 ? target : brawlers.get(i);
            if (i >= 0 && mob == target || !mob.isAlive() || mob.isRemoved() || !Riders.lowered(mob)) continue;
            // Walking back before it must not make it look harmless. Running at it brings it here sooner.
            int left = Tilt.due(horizontal(p, mob) - Hostiles.reach(mob), Math.max(Riders.approach(p, mob), Riders.closing(p, mob)));
            if (left >= due) continue;
            due = left;
            bearer = mob;
        }
        if (bearer == null) return false;
        // An arrow from behind it does not spend the spear.
        if (bumpedAt == now && horizontal(p, bearer) <= Hostiles.reach(bearer) + 1) stabbedAt = now;
        var answer = Tilt.answer(shieldReady(p), ready, inReach, Riders.approach(p, bearer) > Footwork.WALK, due, now - stabbedAt);
        if (answer == Tilt.Answer.FIGHT) return false;
        if (routed) stopApproach(p);
        detail = "meeting the spear of a " + name(bearer);
        if (answer == Tilt.Answer.GUARD) {
            ground.stand(p);
            return guard(p, bearer.getEyePosition());
        }
        lower(p);
        Navigator.face(p, bearer.getBoundingBox().getCenter(), 60f);
        if (answer == Tilt.Answer.AWAIT) {
            ground.stand(p);
            return true;
        }
        var step = Footwork.choose(List.of(Tilt.point(bearer.getX() - p.getX(), bearer.getZ() - p.getZ())), ground.room(p, now), ground.brink(), 8,
                0, 0, ground.heading(), false);
        if (step.stand() || !ground.walk(p, step.heading(), false)) ground.stand(p);
        return true;
    }

    /** Can one shield face both? It covers half of the circle. */
    private static boolean sameSide(EntityPlayerMPFake p, Mob a, Mob b) {
        var one = toward(p, a);
        var two = toward(p, b);
        return one != null && two != null && one.dot(two) > 0.2;
    }

    /** One of them is a creeper about to go off. Run from all of them, or take it on the shield. */
    private boolean clear(EntityPlayerMPFake p, int now, Creeper blast) {
        detail = "getting clear of a creeper";
        // The visible swelling is full two ticks before a fuse of thirty ends. A shield needs five to come up.
        double left = 30 - 28 * blast.getSwelling(1);
        if (left < 10 && p.distanceTo(blast) < 5.5 && shieldReady(p)) {
            if (routed) stopApproach(p);
            ground.stand(p);
            guard(p, blast.getEyePosition());
            return true;
        }
        lower(p);
        var foes = new ArrayList<Footwork.Foe>(BRAWLERS + 1);
        foes.add(new Footwork.Foe(blast.getX() - p.getX(), blast.getZ() - p.getZ(), 6.5, 0, blow(p, blast)));
        for (var mob : brawlers) if (mob != blast && mob.isAlive() && !mob.isRemoved()) foes.add(foe(p, mob));
        // Too late to turn round a corner. Whatever adds distance in the ticks left, or not a step nearer.
        if (left < 14) {
            if (routed) stopApproach(p);
            var step = Footwork.choose(foes, ground.room(p, now), ground.brink(), (int) Math.max(left, 4), 0, 0, ground.heading(), true);
            if (step.run()) Navigator.face(p, p.getEyePosition().add(Footwork.x(step.heading()) * 4, 0, Footwork.z(step.heading()) * 4), 60f);
            if (step.stand() || !ground.walk(p, step.heading(), step.run())) ground.stand(p);
            return true;
        }
        // Among others a lane clear of them all keeps changing sides. The blast weighs most, so go by distance from it.
        if (foes.size() > 1) {
            if (routed) stopApproach(p);
            if (ground.run(p, now, foes, 0, 0)) return true;
        } else if (run(p, now, blast)) return true;
        stopApproach(p);
        if (shieldReady(p)) guard(p, blast.getEyePosition());
        else ground.stand(p);
        return true;
    }

    /** The weapon is ready and nobody is in reach yet. */
    private boolean meet(EntityPlayerMPFake p, int now, Mob front, Vec3 center, double nearest, ItemStack held) {
        Navigator.face(p, center, 60f);
        double edge = horizontal(p, front) - front.getBbWidth() / 2;
        // A tap forward at the last moment turns the blow into a sprint hit, which throws it twice as far.
        // A sweeping blow does more against a clump, and vanilla gives one or the other.
        boolean frail = CombatPlan.frail(p.getHealth(), hardest(p, front));
        boolean tap = !frail && edge < 3.5 && p.getFoodData().getFoodLevel() > 6 && !(clumped(front) && held.is(ItemTags.SWORDS));
        var toward = front.position().subtract(p.position()).horizontal();
        if (tap && toward.lengthSqr() > 1e-6 && MeleeDefense.footing(p, toward.normalize())) {
            if (routed) stopApproach(p);
            Survival.inputs(p).setStrafing(0).setForward(1).setSprinting(true);
            return true;
        }
        // It comes by itself. Go to it only when it does not, or when it is still far off.
        if (nearest < 4.5 && (frail || closing > 0.03 || front != target || now - waitedAt < 15)) {
            if (closing > 0.03) waitedAt = now;
            if (routed) stopApproach(p);
            ground.stand(p);
            return true;
        }
        double gap = horizontal(p, target) - target.getBbWidth() / 2 + 0.3;
        return approach(p, gap, Riders.ground(target).y - p.getY(), true, false);
    }

    private int waitedAt;

    private boolean clumped(Mob front) {
        for (var mob : brawlers) if (mob != front && mob.isAlive() && mob.distanceToSqr(front) < 2.2 * 2.2) return true;
        return false;
    }

    /** Toward open ground, and back to where the fight began the further it has moved. */
    private double pullX(EntityPlayerMPFake p, double[] room) {
        double pull = 0;
        for (int i = 0; i < room.length; i++) pull += room[i] * Footwork.x(i) / (2 * room.length);
        return pull + home(p).x;
    }

    private double pullZ(EntityPlayerMPFake p, double[] room) {
        double pull = 0;
        for (int i = 0; i < room.length; i++) pull += room[i] * Footwork.z(i) / (2 * room.length);
        return pull + home(p).z;
    }

    private Vec3 home(EntityPlayerMPFake p) {
        if (anchor == null) return Vec3.ZERO;
        var back = anchor.subtract(p.position()).horizontal();
        double away = back.length(), limit = CombatPlan.leash(anchorRange, provoked, false);
        if (away < 3) return Vec3.ZERO;
        double share = Math.min(1.2, away / Math.max(6, limit));
        return back.scale(1.6 * share * share / away);
    }

    /** Whether this mob has hit the worker lately, and since the last stop. */
    private boolean struck(EntityPlayerMPFake p, Mob mob) {
        return p.getLastHurtByMob() == mob && p.getLastHurtByMobTimestamp() != baseline
                && p.tickCount - p.getLastHurtByMobTimestamp() <= RETALIATE;
    }

    /** May this worker strike a mob that came into its reach? Not one that enough teammates already have. */
    private boolean open(EntityPlayerMPFake p, Mob mob) {
        if (struck(p, mob)) return true;
        long time = p.level().getGameTime();
        int others = 0;
        for (var post : board.values()) if (post.until() >= time && !post.agent().equals(p.getUUID()) && post.target() == mob.getId()) others++;
        var kind = Hostiles.profile(mob);
        return (brawler(mob) || mob instanceof Creeper && !mob.isPersistenceRequired())
                && others < CombatPlan.fighters(kind.danger(), false)
                && (!sweepVeto(p, mob) || !p.getMainHandItem().is(ItemTags.SWORDS));
    }

    /** Turn on another of the same crowd. It is still one fight: the leash, the count and the calls carry on. */
    private void swap(EntityPlayerMPFake p, Mob mob, int now) {
        boolean hitMe = struck(p, mob);
        Olympus.LOG.info("event=combat_engage agent={} target={} id={} reason={} distance={} sighted={} plan={} answering={} busy={} health={} from={}",
                alias, name(mob), mob.getId(), hitMe ? "retaliate" : "reach", round(p.distanceTo(mob)), round(anchorRange), plan,
                helpWanted, busy, p.getHealth(), target.getId());
        target = mob;
        profile = Hostiles.profile(mob);
        bareDuel = null;
        pursuit = null;
        provoked |= hitMe;
        seenAt = null;
        drift = Vec3.ZERO;
        closing = 1;
        blockedAims = 0;
        progressAt = now;
        jumped = false;
        draw = new CombatPlan.BowDraw();
    }

    private void lower(EntityPlayerMPFake p) {
        if (!guarding) return;
        stopUse(p);
        guarding = false;
    }

    /**
     * Leave a fight: push back whoever is at arm's length with a last blow, run from all of them at once, toward an armed
     * teammate if there is one, and stop once they are far enough behind to eat and heal. In a passage, close it behind with what is carried. With nowhere left to run,
     * turn and hold them off, which is still better than being hit in the back.
     */
    private boolean leave(EntityPlayerMPFake p, int now, Tasks tasks) {
        Mob near = target;
        for (var mob : brawlers) if (mob.isAlive() && !mob.isRemoved() && p.distanceToSqr(mob) < p.distanceToSqr(near)) near = mob;
        double distance = p.distanceTo(near);
        if (distance > LEFT || now - engagedAt > 1200) {
            end(p, now, "left", distance > LEFT ? 0 : 200);
            return true;
        }
        var blast = lit(p);
        if (blast != null && ground.open(p, now, blast.position())) return skirmish(p, now);
        if (now < corneredUntil) return hold(p, now);
        if (parting(p, now)) return true;
        if (barricade.tick(p, near.position(), tasks.claims(), now, () -> lower(p))) {
            stopApproach(p);
            detail = "closing the way behind me";
            return true;
        }
        lower(p);
        detail = "getting away from a " + name(near);
        if (run(p, now, near)) return true;
        stopApproach(p);
        lane = null;
        corneredUntil = now + 20;
        return hold(p, now);
    }

    /**
     * A weapon that is ready buys a head start: a blow throws the mob back and stops it for a moment. Only with time
     * to turn round before anyone comes within reach, so a pursuer on the heels does not turn a run into a brawl.
     */
    private boolean parting(EntityPlayerMPFake p, int now) {
        var held = p.getMainHandItem();
        double cooldown = 20 / Math.max(0.05, p.getAttributeValue(Attributes.ATTACK_SPEED));
        if (!p.onGround() || p.cannotAttackWithItem(held, 0) || CombatPlan.ticksToCharge(p.getAttackStrengthScale(0), cooldown) > 0) return false;
        Mob victim = null;
        double first = Double.MAX_VALUE;
        for (int i = -1; i < brawlers.size(); i++) {
            var mob = i < 0 ? target : brawlers.get(i);
            if (i >= 0 && mob == target || !brawler(mob) || !mob.isAlive() || mob.isRemoved() || mob.hurtTime > 0) continue;
            double gap = foe(p, mob).gap();
            if (gap >= first || !p.isWithinAttackRange(held, mob.getBoundingBox(), 0) || mob != target && !open(p, mob)) continue;
            first = gap;
            victim = mob;
        }
        if (victim == null) return false;
        var center = victim.getBoundingBox().getCenter();
        float yaw = (float) Math.toDegrees(Math.atan2(p.getX() - center.x, center.z - p.getZ()));
        double turn = Math.ceil(Math.abs(Heading.difference(yaw, p.getYRot())) / 60);
        for (var mob : brawlers) if (mob.isAlive() && !mob.isRemoved() && foe(p, mob).gap() < (turn + 1) * Hostiles.pace(mob)) return false;
        // One try at a time. A blow that something is in the way of does not hold up the run.
        if (now - partingAt >= 20) partingAt = now;
        else if (now - partingAt > 4) return false;
        if (victim != target) swap(p, victim, now);
        if (routed) stopApproach(p);
        lower(p);
        detail = "pushing back a " + name(victim);
        int before = hits;
        strike(p, now, center, false);
        return hits > before || turn > 1;
    }

    /** One tick of running from every mob close by, the nearest first. False with nowhere to run. */
    private boolean run(EntityPlayerMPFake p, int now, Mob near) {
        var each = new ArrayList<Vec3>(BRAWLERS);
        for (var mob : brawlers) if (mob.isAlive() && !mob.isRemoved() && p.distanceToSqr(mob) <= CROWD * CROWD)
            each.add(p.position().subtract(mob.position()).horizontal().normalize());
        var away = p.position().subtract(near.position()).horizontal().normalize();
        if (away.lengthSqr() < .5) away = p.getLookAngle().horizontal().normalize();
        if (ground.halted(p, now)) {
            var foes = new ArrayList<Footwork.Foe>(BRAWLERS + 1);
            foes.add(foe(p, near));
            for (var mob : brawlers) if (mob != near && mob.isAlive() && !mob.isRemoved()) foes.add(foe(p, mob));
            var mate = rally(p);
            var pull = mate == null ? Vec3.ZERO : mate.subtract(p.position()).horizontal().normalize();
            if (routed) stopApproach(p);
            lane = null;
            return ground.run(p, now, foes, pull.x, pull.z);
        }
        if (lane == null || now - laneAt > 12 || lane.subtract(p.position()).horizontalDistance() < 2.85 || p.horizontalCollision
                || EscapeLane.clearance(lane.subtract(p.position()).horizontal().normalize(), away, each) < 0) {
            var mate = rally(p);
            var toward = mate == null || mate.distanceTo(p.position()) < 3 ? null : mate.subtract(p.position()).horizontal().normalize();
            lane = EscapeLane.choose(p, work.claims(), away, each, toward);
            laneAt = now;
        }
        routed = true;
        return navigator.flee(p, lane) == Navigator.Result.WALKING;
    }

    private static Footwork.Foe foe(EntityPlayerMPFake p, Mob mob) {
        return new Footwork.Foe(mob.getX() - p.getX(), mob.getZ() - p.getZ(), Hostiles.reach(mob), Hostiles.pace(mob), blow(p, mob));
    }

    /** Backed against something: strike what comes, with whatever is in the pack. */
    private boolean hold(EntityPlayerMPFake p, int now) {
        int slot = meleeSlot(p, target);
        if (slot < 0) slot = lastResort(p);
        if (slot >= 0 && slot != p.getInventory().getSelectedSlot()) {
            if (Craft.select(p, slot)) Survival.inputs(p).stopMovement();
            return true;
        }
        return skirmish(p, now);
    }

    private boolean skirmish(EntityPlayerMPFake p, int now) {
        return skirmish(p, now, p.getMainHandItem(), 20 / Math.max(0.05, p.getAttributeValue(Attributes.ATTACK_SPEED)));
    }

    // ---- Footwork before a bow ----

    /** Is every melee mob in view too far off to mind for the next second? Then an archer has the whole attention. */
    private boolean alone(EntityPlayerMPFake p) {
        for (var mob : brawlers) if (mob.isAlive() && !mob.isRemoved() && Math.abs(mob.getY() - p.getY()) <= 3
                && horizontal(p, mob) < (mob instanceof Creeper ? 7 : Hostiles.reach(mob) + 2 + 8 * Hostiles.pace(mob))) return false;
        return true;
    }

    /** Is one of the mobs in this fight a creeper that has lit within reach of its blast? */
    private boolean fused(EntityPlayerMPFake p) {
        return target != null && mode == Mode.MELEE && brawl(p) && lit(p) != null;
    }

    private Creeper lit(EntityPlayerMPFake p) {
        Creeper nearest = null;
        for (var mob : brawlers) if (mob instanceof Creeper creeper && creeper.isAlive() && !CreeperDefense.calm(creeper)
                && p.distanceToSqr(creeper) <= 49 && (nearest == null || p.distanceToSqr(creeper) < p.distanceToSqr(nearest))) nearest = creeper;
        return nearest;
    }

    private static boolean shooter(Mob mob) {
        return RangedCover.archer(mob) || RangedCover.pillager(mob) && RangedCover.threat(mob);
    }

    /**
     * Run across the lines of the arrows about to come, turned the way of the run. Sideways steps with the eyes on the
     * archer are a quarter slower, and at five blocks that is the difference between a miss and a hit.
     */
    private boolean cross(EntityPlayerMPFake p, int now, ArcherRules.Footwork feet, double gap, Vec3 center) {
        var opponent = toward(p, target);
        if (opponent == null) return false;
        boolean waiting = feet == ArcherRules.Footwork.WAIT;
        var due = new ArrayList<ArcherRules.Line>(ArcherWatch.LIMIT);
        if (waiting) due.add(new ArcherRules.Line(opponent, gap));
        else for (var mob : watch.due()) {
            var line = toward(p, mob);
            if (line != null) due.add(new ArcherRules.Line(line, horizontal(p, mob)));
        }
        double pull = mode != Mode.MELEE ? gap < 6 ? -1 : 0 : gap > ArcherRules.WAIT + 0.5 ? 1 : gap > ArcherRules.TRADE ? gap < 4.8 ? -0.6 : 0 : gap > 2.4 ? 0.6 : 0;
        if (now - crossedAt > 3) course = null;
        int tries = 0;
        for (var heading : ArcherRules.headings(due, opponent, pull, course)) {
            if (++tries > 6) break;
            var run = new Vec3(heading.x(), 0, heading.z());
            if (!MeleeDefense.footing(p, run)) continue;
            course = heading;
            crossedAt = now;
            stride(p, run, waiting ? center : p.getEyePosition().add(run.scale(4)), gap);
            return true;
        }
        return false;
    }

    private static ArcherRules.Heading toward(EntityPlayerMPFake p, Mob mob) {
        var line = mob.position().subtract(p.position()).horizontal();
        if (line.lengthSqr() < 1e-6) return null;
        line = line.normalize();
        return new ArcherRules.Heading(line.x, line.z);
    }

    /** Hold the keys for a checked heading, whichever way the eyes are turned. */
    private void stride(EntityPlayerMPFake p, Vec3 heading, Vec3 look, double gap) {
        if (routed) stopApproach(p);
        Navigator.face(p, look, 60f);
        double yaw = Math.toRadians(p.getYRot());
        double forward = heading.x * -Math.sin(yaw) + heading.z * Math.cos(yaw);
        double left = heading.x * Math.cos(yaw) + heading.z * Math.sin(yaw);
        // A sprinting hit throws an archer back out of reach. Slow down for the last step.
        Survival.inputs(p).setForward((float) forward).setStrafing((float) left)
                .setSprinting(forward > 0.65 && (gap > 3.4 || crossedAt == clock) && p.getFoodData().getFoodLevel() > 6 && !p.isUsingItem());
        p.setYHeadRot(p.getYRot());
    }

    /**
     * Run straight at an archer in view over checked ground, jumping up a single step on the way. False when the next
     * step needs a route.
     */
    private boolean charge(EntityPlayerMPFake p, Vec3 toward, double gap) {
        if (!p.onGround() || p.isInLiquid() || toward.lengthSqr() < 1e-6) return false;
        var heading = toward.normalize();
        var center = target.getBoundingBox().getCenter();
        if (MeleeDefense.footing(p, heading)) {
            stride(p, heading, center, gap);
            return true;
        }
        if (!RoughGround.passable(p, heading)) return false;
        stride(p, heading, center, gap);
        if (RoughGround.stepUp(p, heading)) Survival.inputs(p).start(ActionType.JUMP, Action.once());
        return true;
    }

    // ---- One blow ----

    private void strike(EntityPlayerMPFake p, int now, Vec3 center, boolean falling) {
        if (routed) stopApproach(p);
        // A ledge can cover the skeleton's torso while the head is exposed.
        // Try that sight line on the next tick with the same first-hit test.
        // The back of a horse covers a rider up to the waist.
        boolean spared = Riders.spared(target);
        boolean eyes = spared || (RangedCover.archer(target) || RangedCover.pillager(target)) && (blockedAims & 1) != 0;
        if (!Navigator.face(p, eyes ? target.getEyePosition() : center, 60f) || target.hurtTime > 0) {
            if (p.onGround()) Survival.inputs(p).setForward(0).setStrafing(0);
            return;
        }
        if (EntityReach.aim(p, target, eyes) == null) {
            // Something else is in the way. Step aside rather than swing at it.
            if (++blockedAims > 6) step(p, now, false, center);
            return;
        }
        blockedAims = 0;
        if (spared && sweeps(p)) {
            lunge(p, now);
            return;
        }
        // A sprinting hit throws an archer back out of reach and into shooting distance. A rider stays in the saddle.
        if (shooter(target) && !spared && p.isSprinting()) Survival.inputs(p).setSprinting(false);
        boolean sprint = p.isSprinting();
        boolean crit = falling && !sprint;
        // Measured for the log only. The worker goes by what a blow with this weapon usually does.
        float before = target.getHealth();
        var name = name(target);
        float usual = (float) (p.getAttributeValue(Attributes.ATTACK_DAMAGE) * (crit ? CombatPlan.CRIT : 1));
        if (!MeleeDefense.strike(p, target)) return;
        float damage = before - (target.isAlive() ? target.getHealth() : 0);
        wounds.merge(target.getId(), usual, Float::sum);
        hits++;
        if (RangedCover.archer(target)) archerHits++;
        if (pursuit != null && plan == Plan.FIGHT) pursuit.armedHit = true;
        nearest = Double.MAX_VALUE;
        if (crit) crits++;
        dealt += damage;
        progressAt = now;
        jumped = false;
        Olympus.LOG.info("event=defense agent={} outcome=HIT engine=combat target={}", alias, name);
        Olympus.LOG.info("event=combat_hit agent={} target={} damage={} crit={} sprint={} health={} remaining={}",
                alias, name, round(damage), crit, sprint, p.getHealth(), target.isAlive() ? round(target.getHealth()) : 0);
    }

    /** Would this swing sweep, and so reach the mount too? Vanilla sweeps with a charged sword from a stand, never at a sprint, in a jump or short of the full charge. */
    private static boolean sweeps(EntityPlayerMPFake p) {
        return p.getMainHandItem().is(ItemTags.SWORDS) && p.onGround() && !p.isSprinting() && p.getAttackStrengthScale(0.5f) > 0.9f;
    }

    private int lungedAt = -100;

    /**
     * One step at a sprint before the blow, or a hop where there is no room or no breath for that. Somebody who walks back
     * before a spear hops too and keeps walking.
     */
    private void lunge(EntityPlayerMPFake p, int now) {
        lungedAt = now;
        if (Riders.lowered(target) && !shieldReady(p)) {
            Survival.inputs(p).start(ActionType.JUMP, Action.once());
            return;
        }
        var toward = target.position().subtract(p.position()).horizontal();
        if (p.getFoodData().getFoodLevel() > 6 && toward.lengthSqr() > 1e-6 && MeleeDefense.footing(p, toward.normalize()))
            Survival.inputs(p).setStrafing(0).setForward(1).setSprinting(true);
        else Survival.inputs(p).stopMovement().start(ActionType.JUMP, Action.once());
    }

    /** Follow a short knockback, but don't sprint bare-handed after a retreating
     * bow. Count only ground gained along consecutive exposed approaches. */
    static final class BarePursuit {
        boolean armedHit;
        private int last = -2;
        private Vec3 start;

        static BarePursuit begin(boolean busy, String reason, boolean answering) {
            return busy && reason.equals("hostile") && !answering ? new BarePursuit() : null;
        }

        boolean sidestep(int now, Vec3 feet, Vec3 toward, double gap, double closing) {
            if (!armedHit || gap <= ArcherTruce.NEAR) return false;
            if (now != last + 1) start = feet;
            last = now;
            return closing < -.02 && feet.subtract(start).dot(toward.normalize()) >= 1;
        }
    }

    private boolean approach(EntityPlayerMPFake p, double gap, double dy, boolean charged, boolean blocking) {
        var toward = target.position().subtract(p.position()).horizontal();
        if (!p.onGround() && !p.isInWater() && !routed) {
            // Knockback. Keep facing and plan again on landing. A routed climb stays with the navigator.
            Navigator.face(p, target.getBoundingBox().getCenter(), 45f);
            Survival.inputs(p).setStrafing(0).setSprinting(false);
            return true;
        }
        boolean archer = RangedCover.archer(target);
        if (barred(p, gap)) return true;
        // Keep the current duel and its stall budget. A fresh shot still gets
        // its normal dodge and a shooter coming back into reach gets a counter.
        if (pursuit != null && plan == Plan.BARE && busy && archer && !blocking && !routed && tread == null
                && p.onGround() && !p.isInLiquid() && p.hurtTime == 0 && !p.getMainHandItem().isDamageableItem()
                && p.getArmorValue() == 0 && watch.count() == 1 && (crowd == 0 || loneMob == target.getId())
                && !ownsShield(p) && !HuntIntent.wants(p, target) && pursuit.sidestep(clock, p.position(), toward, gap, closing)) {
            step(p, clock, false, target.getBoundingBox().getCenter());
            return true;
        }
        if (shooter(target) && !blocking && (clock >= archerRetry || !archer) && tread == null && charge(p, toward, gap)) return true;
        if ((archer || RangedCover.pillager(target)) && (tread != null || dy >= .9 && gap <= 8)
                && climbTread(p, toward)) return true;
        if (archer && clock < archerRetry) {
            if (blocking) Survival.inputs(p).stopMovement();
            else if (charged && edgeCloser(p, toward, dy)) return true;
            else step(p, clock, false, target.getBoundingBox().getCenter());
            return true;
        }
        if (!archer && toward.lengthSqr() > 1e-6 && gap < 5.5 && Math.abs(dy) < 0.6 && MeleeDefense.footing(p, toward.normalize())) {
            if (routed) stopApproach(p);
            Navigator.face(p, target.getBoundingBox().getCenter(), 45f);
            var input = Survival.inputs(p).setStrafing(0).setForward(1);
            // A charged sprint hit knocks a melee mob back out of its reach. An archer only gains room to shoot.
            input.setSprinting(charged && !blocking && profile.kind() != Kind.RANGED
                    && p.getFoodData().getFoodLevel() > 6 && gap > 2.2);
            return true;
        }
        routed = true;
        // Aim for a safe adjacent stance. The archer itself occupies the target
        // square, and the last step on a slope may be one block above or below.
        var goal = Riders.ground(target);
        var result = !archer ? navigator.tick(p, goal, 1.6)
                : p.getFoodData().getFoodLevel() <= 0 ? navigator.recover(p, goal, 1.6)
                : navigator.charge(p, goal, 1.6);
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) {
            if (!navigator.searching()) archerRetry = 0;
            return true;
        }
        navigator.stop(p);
        routed = false;
        // A fresh arrow used to restart an impossible route every tick and reset both
        // the shield and the visible draw timer. Stay in the fight, using the launcher
        // first or a short checked sidestep to get another angle. The stall limit stands.
        if (archer && launcherSlot(p) < 0) {
            if (archerRetry == 0) Olympus.LOG.info("event=archer_barrier agent={} result={} gap={} height={}",
                    alias, result, round(gap), round(dy));
            archerRetry = clock + 10;
            call(p, true, plan);
            if (shieldReady(p)) guard(p, target.getEyePosition());
            else if (charged && edgeCloser(p, toward, dy)) return true;
            else step(p, clock, false, target.getBoundingBox().getCenter());
            return true;
        }
        unreachable = true;
        return launcherSlot(p) >= 0;
    }


    private boolean crossCut(EntityPlayerMPFake p, Claims claims) {
        if (crossing == null && !guarding) return false;
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        boolean freshBlock = blocked > blockedDamage;
        blockedDamage = blocked;
        if (crossing == null && (!freshBlock || archerRetry == 0 || spans >= 2 || !p.isBlocking())) return false;
        if (RangedCover.archer(target) && crowd == 1 && loneMob == target.getId() && plan == Plan.FIGHT
                && p.getHealth() > 12 && p.getFoodData().getFoodLevel() > 6 && shieldReady(p)) {
            if (crossing == null) {
                crossing = ArcherCrossing.find(p, target, claims);
                if (crossing == null) return false;
                spans++;
                stopUse(p);
                guarding = false;
            }
            if (crossing.tick(p, target)) return true;
        }
        if (crossing != null) stopApproach(p);
        return false;
    }

    /** A three-high tunnel allows one jump from the current tread. A route
     * aimed several blocks uphill cannot verify all those takeoffs at once.
     * Climb just the next visible step and recheck from the new stance. */
    private boolean climbTread(EntityPlayerMPFake p, Vec3 toward) {
        if (tread == null) {
            if (!p.onGround() || toward.lengthSqr() < .5 || !p.hasLineOfSight(target)) return false;
            var next = p.blockPosition().relative(Direction.getApproximateNearest(toward.x, 0, toward.z));
            var terrain = new NavigationTerrain(p, false, true).lavaMargin();
            var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (!surface.level(p.getY() + 1)) return false;
            if (routed) navigator.stop(p);
            tread = new Vec3(next.getX() + .5, surface.y(), next.getZ() + .5);
            routed = true;
        }
        var result = stair.recover(p, tread, .2);
        if (result == Navigator.Result.WALKING) return true;
        stopApproach(p);
        return result == Navigator.Result.ARRIVED;
    }

    /**
     * An archer that a run does not bring any nearer stands across a gap or behind a wall. It can shoot from there for as
     * long as it likes. Without a shield or a bow there is no answer to that but leaving.
     */
    private boolean barred(EntityPlayerMPFake p, double gap) {
        if (gap < nearest - 0.75) {
            nearest = gap;
            nearestAt = clock;
        }
        if (!shooter(target) || gap <= 4 || clock - nearestAt <= BARRED || ownsShield(p) || launcherSlot(p) >= 0
                || !brawlers.isEmpty()) return false;
        // Another arrow from it is no reason to come back. It is left alone until it is close, longer each time.
        futile = unreached == target.getId() ? futile + 1 : 1;
        unreached = target.getId();
        leaveUntil = clock + 300 * Math.min(8, futile * futile);
        boolean bare = busy && plan == Plan.BARE && RangedCover.archer(target);
        end(p, clock, "unreachable", 300);
        leaveArchers(p, clock, "unreachable");
        if (bare && away(clock)) escapedArcher = unreached;
        return true;
    }

    private void stopApproach(EntityPlayerMPFake p) {
        if (crossing != null) {
            crossing.stop(p);
            crossing = null;
        }
        navigator.stop(p);
        if (tread != null) stair.stop(p);
        tread = null;
        routed = false;
    }

    /** When an archer is a fraction beyond reach across a cut, crouch
     * forward on this one verified block. Never step into the gap. */
    private boolean edgeCloser(EntityPlayerMPFake p, Vec3 toward, double dy) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.isUsingItem() || p.isPassenger()
                || Math.abs(dy) > 1.1 || toward.lengthSqr() < 2.8 * 2.8 || toward.lengthSqr() > 3.7 * 3.7
                || p.getDeltaMovement().horizontalDistance() > .12) return false;
        var here = p.blockPosition();
        var offset = p.position().subtract(Vec3.atBottomCenterOf(here));
        var next = offset.add(toward.normalize().scale(.1));
        if (Math.abs(next.x) > .44 || Math.abs(next.z) > .44 || !Protection.canWalk(p, here)
                || !new NavigationTerrain(p).at(new NavigationRoute.Cell(here.getX(), here.getZ())).level(p.getY()))
            return false;
        var inputs = Survival.inputs(p).stopMovement().setSprinting(false);
        if (!Navigator.face(p, target.getEyePosition(), 45f)) return true;
        inputs.setSneaking(true).setForward(.8f);
        edging = true;
        return true;
    }

    private void releaseEdge(EntityPlayerMPFake p) {
        if (!edging) return;
        Survival.inputs(p).stopMovement().setSneaking(false);
        edging = false;
    }

    private void step(EntityPlayerMPFake p, int now, boolean back, Vec3 center) {
        if (routed) stopApproach(p);
        var toward = target.position().subtract(p.position()).horizontal();
        if (toward.lengthSqr() < 1e-6) toward = p.getLookAngle().horizontal();
        toward = toward.normalize();
        if (!Navigator.face(p, center, 45f) && RangedCover.archer(target)) {
            Survival.inputs(p).stopMovement();
            return;
        }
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
        if (p.onGround() && MeleeDefense.footing(p, left.scale(strafe)))
            input.setForward(0).setStrafing((RangedCover.archer(target) ? 1 : 0.8f) * strafe);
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

    static boolean ownsShield(EntityPlayerMPFake p) {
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

    /** Guard before drawing, switching weapons or advancing. Keep the actual arc in front of the shield. */
    private boolean intercept(EntityPlayerMPFake p) {
        if (incoming.returnable() && incoming.path().distance() < 1) return sendBack(p);
        boolean shield = !incoming.splash() && ownsShield(p);
        // An unshielded duelist already sidesteps the observed draw and can strike while moving.
        // Keep updating that draw through release instead of resetting the timing on a flying arrow.
        if (!shield && !incoming.splash() && target != null && RangedCover.archer(target)
                && (mode == Mode.MELEE || shot != null) && (plan == Plan.FIGHT || plan == Plan.BARE)) return false;
        if (!shield && !incoming.splash() && target != null && p.distanceToSqr(target) <= 9
                && p.getAttackStrengthScale(0) >= 1) return false;
        if (arming != null) {
            stopArming(p);
            armRetry = clock + 200;
        }
        if (using && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND) cancelDraw(p);
        if (routed || crossing != null) stopApproach(p);
        Survival.inputs(p).stopMovement().setSprinting(false);
        if (shield && CombatPlan.lateToRaise(incoming.path().ticks(), p.isUsingItem() && p.getUseItem().is(Items.SHIELD))
                && dodgeShot(p)) return true;
        if (shield && shieldReady(p) && guard(p, incoming.source())) {
            detail = "guarding against an incoming shot";
            return true;
        }
        // Splash effects are not stopped by a shield. A dodge must have safe braking room.
        if (guarding) {
            stopUse(p);
            guarding = false;
        }
        return dodgeShot(p);
    }

    /**
     * Stand and hit a fireball back. It flies straight and was aimed at this spot, so standing still brings it within
     * reach, while a step aside only moves the blast a block away. The swing needs no charge. It goes back along the line
     * it has just come down, so nobody stands in its way.
     */
    private boolean sendBack(EntityPlayerMPFake p) {
        if (using && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND) cancelDraw(p);
        else if (using) stopUse(p);
        guarding = false;
        if (routed || crossing != null) stopApproach(p);
        Survival.inputs(p).stopMovement().setSprinting(false);
        detail = "hitting back a fireball";
        var ball = incoming.body();
        Navigator.face(p, ball.getBoundingBox().getCenter(), 90f);
        if (EntityReach.aim(p, ball) == null) return true;
        p.connection.handleAttack(new ServerboundAttackPacket(ball.getId()));
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        Olympus.LOG.info("event=fireball_return agent={} distance={}", alias, round(p.distanceTo(ball)));
        return true;
    }

    /** Run across the line of a shot already in the air. */
    private boolean dodgeShot(EntityPlayerMPFake p) {
        if (!p.onGround()) return false;
        var toward = incoming.source().subtract(p.position()).horizontal();
        if (toward.lengthSqr() < 1e-6) return false;
        double distance = toward.length();
        toward = toward.normalize();
        var line = new ArcherRules.Heading(toward.x, toward.z);
        if (clock - crossedAt > 3) course = null;
        int tries = 0;
        for (var heading : ArcherRules.headings(List.of(new ArcherRules.Line(line, distance)), line, incoming.splash() ? -0.6 : 0, course)) {
            if (++tries > 6) return false;
            var run = new Vec3(heading.x(), 0, heading.z());
            if (!MeleeDefense.footing(p, run)) continue;
            course = heading;
            crossedAt = clock;
            stride(p, run, p.getEyePosition().add(run.scale(4)), distance);
            break;
        }
        detail = incoming.splash() ? "dodging a splash potion" : "dodging an incoming shot";
        return true;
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
        // An arrow for the rider is as likely to end in the mount.
        if (Riders.spared(target)) return Mode.MELEE;
        int slot = launcherSlot(p);
        if (slot < 0 || now < rangedBlockedUntil) return Mode.MELEE;
        var launcher = p.getInventory().getItem(slot).is(Items.CROSSBOW) ? Mode.CROSSBOW : Mode.BOW;
        double gap = horizontal(p, target) - target.getBbWidth() / 2 + 0.3;
        double dy = target.getY() - p.getY();
        if (gap > 28) return Mode.MELEE;
        boolean flying = profile.kind() == Kind.FLYING;
        double keep = mode == Mode.MELEE ? 6.5 : 4.5;
        if (flying && (Math.abs(dy) > 2.5 || gap > 4)) return launcher;
        if (RangedCover.archer(target) && (unreachable || Math.abs(dy) > 3 || meleeSlot(p, null) < 0)) return launcher;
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
        if (routed) stopApproach(p);
        var held = p.getMainHandItem();
        boolean crossbow = held.is(Items.CROSSBOW);
        if (shot != null && shot.loose() <= ArcherRules.LEAD && alone(p) && !ownsShield(p) && p.onGround()) {
            int left = crossbow && CrossbowItem.isCharged(held) ? 0 : (crossbow ? CrossbowItem.getChargeDuration(held, p) : 20)
                    - (using && p.isUsingItem() ? p.getTicksUsingItem() : 0);
            if (left > shot.lands() - ArcherRules.ASIDE) {
                cancelDraw(p);
                detail = "dodging a shot from a " + name(shot.archer());
                if (cross(p, now, ArcherRules.Footwork.CROSS, horizontal(p, target), target.getBoundingBox().getCenter())) return true;
            }
        }
        Survival.inputs(p).stopMovement();
        var mark = mark(p);
        var aim = aim(p, mark, crossbow ? BOLT_SPEED : ARROW_SPEED);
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
        boolean clear = aimed && clearShot(p, mark);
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
        wide++;
        progressAt = Math.max(progressAt, now - STALL / 2);
        Olympus.LOG.info("event=combat_shot agent={} target={} weapon={} distance={} pitch={}", alias, name(target),
                weapon, round(p.distanceTo(target)), round(p.getXRot()));
    }

    /** The middle of the body, or the head when a fence or a low wall covers the rest or has just stopped two arrows. */
    private Vec3 mark(EntityPlayerMPFake p) {
        var center = target.getBoundingBox().getCenter();
        if (wide < 2 && open(p, center)) return center;
        var head = target.getEyePosition();
        return open(p, head) ? head : center;
    }

    private static boolean open(EntityPlayerMPFake p, Vec3 point) {
        return p.level().clip(new ClipContext(p.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p))
                .getType() == HitResult.Type.MISS;
    }

    /** Yaw and pitch for a full-power shot at the target's observed lead, or null when out of range. */
    private float[] aim(EntityPlayerMPFake p, Vec3 center, double speed) {
        var origin = new Vec3(p.getX(), p.getEyeY() - 0.1, p.getZ());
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

    private boolean clearShot(EntityPlayerMPFake p, Vec3 point) {
        var eye = p.getEyePosition();
        if (!open(p, point)) return false;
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
    private static CombatPlan.Weapon bestMelee(EntityPlayerMPFake p, Mob mob) { return bestMelee(p, mob, 20); }

    private static CombatPlan.Weapon bestMelee(EntityPlayerMPFake p, Mob mob, double left) {
        var kit = weapons(p);
        if (kit.isEmpty()) return null;
        int current = p.getInventory().getSelectedSlot();
        // An axe never sweeps. With a sword the blow at a rider costs a step toward it, see strike, and that is a step into its spear.
        boolean rider = mob != null && Riders.spared(mob);
        int slot = CombatPlan.bestWeapon(kit, left, current, rider || mob != null && sweepVeto(p, mob));
        if (slot < 0 && rider) slot = CombatPlan.bestWeapon(kit, left, current, false);
        for (var weapon : kit) if (weapon.slot() == slot) return weapon;
        return null;
    }

    private int meleeSlot(EntityPlayerMPFake p, Mob mob) {
        var weapon = bestMelee(p, mob, mob == null ? 20 : left(mob));
        return weapon == null || weapon.damage() < 4 ? -1 : weapon.slot();
    }

    /** Vanilla sweeps the target's box inflated by (1, 0.25, 1). Anyone there but another hostile is a veto. */
    private static boolean sweepVeto(EntityPlayerMPFake p, Mob mob) {
        // A sword will do for a rider: strike never sweeps at one, so neither its mount nor anybody beside it is hit.
        if (Riders.spared(mob)) return false;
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
        // The red flash anyone can see: somebody hurt it.
        if (target.hurtTime > 0) progressAt = now;
        // An arrow that struck shows as the flash of a hurt mob.
        if (target.hurtTime > 0) wide = 0;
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
        releaseEdge(p);
        if (using && p.isUsingItem()) {
            var item = p.getUseItem();
            if (item.is(Items.BOW) || item.is(Items.CROSSBOW)) cancelDraw(p);
            else stopUse(p);
        }
        using = false;
        guarding = false;
        mode = Mode.MELEE;
        stopApproach(p);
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
