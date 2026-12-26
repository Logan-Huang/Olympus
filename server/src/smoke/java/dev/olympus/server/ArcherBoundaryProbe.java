package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Two independent disposable runs of the same empty timber return leg. No staged hostility. */
public final class ArcherBoundaryProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos HOME = START.north(36);
    private static final BlockPos SHELTER = START.north(8).west(6);
    private static final int RANGE = CombatPlan.ARCHER_RANGE;
    private static final int NOTICE = field(Combat.class, null, "NOTICE");
    private final String scenario = System.getProperty("olympus.test.labCase", "wounded");
    private final float hp = switch (scenario) {
        case "wounded", "woundedHome", "woundedSite" -> 8.5f;
        case "healthy", "healthyHome" -> 17;
        default -> throw new IllegalArgumentException("Use -PlabCase=wounded, healthy, woundedHome, healthyHome or woundedSite");
    };
    private final SiteApproach site = scenario.equals("woundedSite") ? new SiteApproach() : null;
    private final Homecoming home = site != null || scenario.endsWith("Home") ? new Homecoming() : null;
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Skeleton bow;
    private Walk walk;
    private Tasks tasks;
    private Object state;
    private Combat fighter;
    private PassTrace trace;
    private int ticks, staged, contact, sight, notice, crossed, firstAim, draw, shot, lastShot, incoming, wound;
    private int engagement, bare, paused, breaks, request, run, strides, lost, clear, safe, reentry, resumed;
    private int arrows, wounds, hits, firstHit, kill, death, walkAtRange;
    private Vec3 origin, spawn, feet, mob, crossing;
    private double approach, bowApproach, withdrawal, walkClose, heldClose, foeClose;
    private float low = hp;
    private boolean working, outward, tracking, running, walkedIn, exposed, danger;
    private String outcome = "active", response = "NONE";

    @Override public int limit() { return 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
        } else if (staged == 0) {
            p = SiteStage.player(server, agent);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, START);
            staged = ticks;
        } else if (walk == null) {
            check(ticks - staged < 500, "BOUNDARY_SETUP terrain never ready");
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(HOME)
                    || !level.isPositionEntityTicking(START.east(12).north(22))) return false;
            // Flat open lane. The western shoulder has an open end on either side.
            for (int i = 8; i <= 15; i++)
                for (int y = 0; y < 3; y++)
                    level.setBlock(START.north(i).west(4).above(y), Blocks.STONE.defaultBlockState(), 2);
            SiteStage.kit(p, Map.of());
            p.setHealth(hp);
            p.getFoodData().setFoodLevel(11);
            walk = new Walk(HOME, site == null ? 8 : 2.5).timberReturn(p.blockPosition(), tasks.claims());
            tasks.start(agent, p, job, walk, result -> {
                check(job.equals(result.id()) && agent.equals(result.agent()), "BOUNDARY_FAILURE wrong walk receipt");
                outcome = result.status();
                if (home != null) home.receipt(age());
                Olympus.LOG.info("BOUNDARY_TASK age={} job={} result={} at={}", age(), job, outcome, p.position());
            });
        } else if (contact == 0) {
            check(ticks - staged < 600 && same() && tasks.assigned(agent, walk), "BOUNDARY_SETUP no active return");
            if (p.onGround() && START.getZ() + .5 - p.getZ() >= 2) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private void encounter() {
        check(Survival.allowed(agent, p) && p.getHealth() == hp && p.getFoodData().getFoodLevel() == 11
                && p.getArmorValue() == 0 && p.getInventory().isEmpty() && !Armory.armed(p) && work() > 0,
                "BOUNDARY_SETUP expected a bare returning worker");
        var terrain = new NavigationTerrain(p);
        for (int i = 0; i <= 7; i++) {
            var step = i == 7 ? SHELTER : START.north(7).west(i);
            var tread = terrain.at(new NavigationRoute.Cell(step.getX(), step.getZ()));
            check(tread.usable() && tread.level(p.getY()) && Protection.canWalk(p, step),
                    "BOUNDARY_SETUP no open lateral exit at " + step);
        }
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(agent);
        check(state != null, "BOUNDARY_SETUP no reflexes");
        fighter = field(state.getClass(), state, "fighter");
        trace = new PassTrace();
        origin = p.position();
        spawn = origin.add(12, 0, -20);
        bow = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(bow != null, "BOUNDARY_SETUP no skeleton");
        bow.getRandom().setSeed(21);
        bow.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        bow.snapTo(spawn, 90, 0);
        check(!bow.isNoAi() && p.level().isPositionEntityTicking(bow.blockPosition()) && p.level().noCollision(bow)
                && p.level().addFreshEntity(bow) && p.hasLineOfSight(bow) && bow.hasLineOfSight(p)
                && bow.getTarget() == null && p.distanceTo(bow) > RANGE, "BOUNDARY_SETUP no open approach");
        var eye = Vec3.atBottomCenterOf(SHELTER).add(0, p.getEyeY() - p.getY(), 0);
        var ray = p.level().clip(new ClipContext(eye, bow.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        check(ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().getX() == START.getX() - 4,
                "BOUNDARY_SETUP no lateral cover");
        contact = ticks;
        Olympus.LOG.info("BOUNDARY_START job={} id={} hp={} food=11 at={} home={} mob={} gap={} side={} wall={}",
                job, bow.getId(), hp, origin, HOME, spawn, p.distanceTo(bow), SHELTER, ray.getBlockPos());
        listen();
    }

    private int age() { return ticks - contact + 1; }
    private boolean same() { return tasks.current(agent, job) && tasks.job(agent) == walk; }
    private int work() { return field(Walk.class, walk, "ticks"); }
    private int counter(String name) { return field(Combat.class, fighter, name); }

    // Sample decisions before physics and movement at the end of that tick. No further setup.
    private void listen() {
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive()) decision(age());
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof AbstractArrow arrow && arrow.getOwner() == bow) {
                if (shot == 0) shot = age();
                lastShot = age();
                arrows++;
                Olympus.LOG.info("BOUNDARY_SHOT age={} id={} arrow={} gap={}", age(), bow.getId(), arrow.getId(), p.distanceTo(bow));
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == bow && source.getDirectEntity() == p) {
                hits++;
                if (hits == 1) {
                    firstHit = age();
                    Olympus.LOG.info("BOUNDARY_PUNCH age={} hp={} gap={} at={} mob={}", firstHit, p.getHealth(),
                            p.distanceTo(bow), p.position(), bow.position());
                }
            }
            if (entity == p && source.getEntity() == bow && source.getDirectEntity() instanceof AbstractArrow arrow) {
                if (wound == 0) wound = age();
                wounds++;
                Olympus.LOG.info("BOUNDARY_WOUND age={} id={} arrow={} hp={} at={}", age(), bow.getId(),
                        arrow.getId(), p.getHealth(), p.position());
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity == bow && source.getEntity() == p) kill = age();
            if (entity == p) {
                death = age();
                Olympus.LOG.info("BOUNDARY_DEATH age={} cause={} sameShooter={}", age(), source.getMsgId(), source.getEntity() == bow);
            }
        });
    }

    // START_LEVEL_TICK follows plan/act, before either body moves. Pick is a local in scan,
    // so record the range input and the stored pass, never the stale target's urgent flag.
    private final class PassTrace {
        private final ArcherWatch watch = field(Combat.class, fighter, "watch");
        private final RangedCover cover = field(state.getClass(), state, "cover");
        private final Object pass = java.util.Arrays.stream(Combat.class.getDeclaredFields())
                .anyMatch(f -> f.getName().equals("pass")) ? field(Combat.class, fighter, "pass") : null;
        private final Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        private ArcherRules.Heading previous, travel, bearing;
        private int previousAt, lastStart, start, shooter, firstDue, opportunities;
        private boolean previousJob;
        private Vec3 velocity;

        void endTick() {
            previous = field(Combat.class, fighter, "course");
            previousAt = counter("crossedAt");
            previousJob = same() && tasks.assigned(agent, walk) && response.equals("NONE");
            velocity = p.getDeltaMovement();
        }

        void sample(int age, int now, boolean asked, boolean fleeing) {
            if (running && !fleeing) summary(age);
            if (!asked && !fleeing) return;
            int since = counter("awaySince");
            if (asked) {
                counts.clear();
                firstDue = opportunities = 0;
                WeakReference<?> saved = pass == null ? null : field(pass.getClass(), pass, "job");
                start = pass == null ? -1 : field(pass.getClass(), pass, "started");
                shooter = pass == null ? -1 : field(pass.getClass(), pass, "shooter");
                travel = pass == null ? null : field(pass.getClass(), pass, "travel");
                double speed = velocity == null ? 0 : velocity.horizontalDistance();
                bearing = speed > .04 ? new ArcherRules.Heading(velocity.x / speed, velocity.z / speed) : null;
                Olympus.LOG.info("BOUNDARY_PASS age={} clock={} id={} gap={} inBowRange={} job={} same={} priorWork={} "
                                + "cover={} busy={} assist={} hurt={} grounded={} preVelocity={} speed={} velocity={} "
                                + "priorStored={} started={} shooter={} storedWalk={} travel={} since={} until={}",
                        age, now, bow.getId(), p.distanceTo(bow), p.distanceTo(bow) <= RANGE, walk.skillName(),
                        same(), previousJob, cover.active(now), field(Combat.class, fighter, "busy"),
                        field(Combat.class, fighter, "assist") != null, p.hurtTime, p.onGround(), velocity, speed,
                        p.getDeltaMovement(), lastStart, start, shooter, saved != null && saved.get() == walk,
                        travel, since, counter("awayUntil"));
                lastStart = start;
            }
            if (!fleeing || counter("crossedAt") != now || watch.count() != 1
                    || watch.due().size() != 1 || watch.due().getFirst() != bow) return;
            if (firstDue == 0) firstDue = age;
            Vec3 source = field(Combat.class, fighter, "awayFrom");
            if (source == null || feet.subtract(source).horizontalDistanceSqr() < 1e-6) return;
            var line = feet.subtract(source).horizontal().normalize();
            var out = new ArcherRules.Heading(line.x, line.z);
            var aim = mob.subtract(feet).horizontal().normalize();
            var shotLine = new ArcherRules.Line(new ArcherRules.Heading(aim.x, aim.z),
                    Math.hypot(feet.x - mob.x, feet.z - mob.z));
            var last = asked || now - previousAt > 3 ? null : previous;
            var ranked = ArcherRules.headings(List.of(shotLine), out, 2, last);
            ArcherRules.Heading actual = field(Combat.class, fighter, "course");
            var first = ranked.getFirst();
            // If begin never ran, compare the two directions to the measured approach only.
            // This is a score comparison, not evidence that either alternative has safe footing.
            var path = travel != null ? travel : bearing;
            int mirror = 0;
            if (last != null && path != null && first.dot(path) < 0 && first.dot(out) > 0
                    && last.dot(out) >= Math.cos(Math.PI / 16)) {
                for (int i = 1; i < 7; i++) {
                    var other = ranked.get(i);
                    if (other.dot(path) > 0 && other.dot(last) > 0 && Math.abs(other.dot(out) - first.dot(out)) < 1e-9
                            && shotLine.cleared(other) + 1e-9 >= shotLine.cleared(first)) {
                        mirror = i;
                        break;
                    }
                }
            }
            boolean blocked = field(Combat.class, fighter, "incoming") != null || p.hurtTime > 0;
            String gate = blocked ? "hurtOrIncoming" : start != since ? "noBegin" : shooter != bow.getId() ? "otherId"
                    : travel == null ? "noTravel" : last == null ? "noCourse" : last.dot(out) < Math.cos(Math.PI / 16)
                    ? "committed" : first.dot(path) >= 0 ? "forward" : mirror == 0 ? "noMirror" : "candidate";
            int seen = counts.merge(gate, 1, Integer::sum);
            if (mirror > 0) opportunities++;
            if (age == firstDue || seen <= 2 || mirror > 0 && opportunities <= 3) {
                ArcherWatch.Shot shot = field(Combat.class, fighter, "shot");
                Olympus.LOG.info("BOUNDARY_RANK age={} clock={} since={} gate={} loose={} out={} previous={} "
                                + "straight={} path={} measuredOnly={} best={} mirrorRank={} mirror={} chosenRank={} actual={}",
                        age, now, since, gate, shot == null ? -1 : shot.loose(), out, last, last == null ? null : last.dot(out),
                        path, travel == null, first, mirror, mirror == 0 ? null : ranked.get(mirror), ranked.indexOf(actual), actual);
            }
        }

        void summary(int age) {
            Olympus.LOG.info("BOUNDARY_PASS_RESULT age={} passPresent={} firstDue={} dueGates={} geometricAlternatives={}",
                    age, pass != null, firstDue, counts, opportunities);
        }
    }

    private void decision(int age) {
        feet = p.position();
        mob = bow.position();
        int now = field(state.getClass(), state, "now");
        boolean current = counter("clock") == now;
        response = field(state.getClass(), state, "response").toString();
        working = same() && tasks.assigned(agent, walk);
        boolean held = same() && !working;
        boolean watching = field(Combat.class, fighter, "target") == bow;
        String plan = field(Combat.class, fighter, "plan").toString();
        boolean asked = current && counter("awaySince") == now && now > 0;
        boolean fleeing = current && counter("awayUntil") > now && held && response.equals("FIGHT") && !watching;
        trace.sample(age, now, asked, fleeing);
        if (held && paused == 0) paused = age;
        if (watching && engagement == 0) engagement = age;
        if (current && watching && held && plan.equals("BARE")) bare++;
        if (asked && request == 0) request = age;
        if (fleeing && run == 0) run = age;
        if (tracking && !watching) breaks++;
        if (working && paused > 0 && resumed == 0) resumed = age;
        IncomingShot arrow = field(Combat.class, fighter, "incoming");
        danger = current && arrow != null && arrow.body().getOwner() == bow;
        if (danger && incoming == 0) incoming = age;

        if (current && crossed == 0 && working && p.distanceTo(bow) > RANGE) {
            Map<Integer, ?> sightings = field(Combat.class, fighter, "sightings");
            Object seen = sightings.get(bow.getId());
            if (seen != null && (int) field(seen.getClass(), seen, "last") == now) {
                if (sight == 0) sight = age;
                if (notice == 0 && now - (int) field(seen.getClass(), seen, "since") >= NOTICE) notice = age;
            }
        }
        var pack = Survival.inputs(p);
        float forward = field(EntityPlayerActionPack.class, pack, "forward");
        float strafe = field(EntityPlayerActionPack.class, pack, "strafing");
        var keys = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
        if (site != null) site.before(age, asked, current && counter("awayUntil") > now, keys);
        if (home != null && home.receipt > 0) {
            home.released = keys.lengthSqr() == 0 && !p.isSprinting();
            home.grounded = home.dry();
        }
        outward = fleeing && p.onGround() && p.hurtTime == 0 && keys.dot(feet.subtract(mob).normalize()) > .2;
        if (sight == age || notice == age || watching != tracking || asked || fleeing != running
                || paused == age || resumed == age || age % 100 == 0)
            Olympus.LOG.info("BOUNDARY_STEP age={} id={} gap={} hp={} action={} plan={} tracking={} reason={} "
                            + "walk={} held={} asked={} running={} outward={} aim={} draw={} at={} mob={}",
                    age, bow.getId(), p.distanceTo(bow), p.getHealth(), response, plan, watching,
                    field(Combat.class, fighter, "reason"), work(), held, asked, fleeing, outward,
                    bow.getTarget() == p, bow.isUsingItem(), feet, mob);
        tracking = watching;
        running = fleeing;
    }

    private void movement(int age, double gap) {
        double before = feet.distanceTo(mob);
        double workerOnly = p.position().distanceTo(mob);
        double bowOnly = feet.distanceTo(bow.position());
        if (crossed == 0) {
            // Signed changes in range. Freeze the bow, then move it to its actual end position.
            approach += before - workerOnly;
            bowApproach += workerOnly - gap;
            if (gap <= RANGE) {
                crossed = age;
                crossing = p.position();
                walkAtRange = work();
                walkedIn = working && before > RANGE && workerOnly < before - .02 && p.hurtTime == 0
                        && origin.z - crossing.z >= 4 && approach > bowApproach;
                Olympus.LOG.info("BOUNDARY_CROSS age={} id={} before={} workerOnly={} bowOnly={} gap={} "
                                + "workerClosed={} bowClosed={} at={} mob={} assigned={} walkedIn={} hp={} aim={} draw={}",
                        age, bow.getId(), before, workerOnly, bowOnly, gap, approach, bowApproach, crossing,
                        bow.position(), working, walkedIn, p.getHealth(), firstAim, draw);
            }
        } else if (firstHit == 0 || firstHit == age) {
            // Which body closed to punching range? Include knockback in net travel, never in escape strides.
            if (working) walkClose += before - workerOnly;
            else if (same()) heldClose += before - workerOnly;
            foeClose += workerOnly - gap;
        }
        if (outward && p.hurtTime == 0 && workerOnly - before > .03) {
            withdrawal += workerOnly - before;
            strides++;
        }
    }

    /** Observe the same last leg as woundedHome, including idle combat after the receipt.
     * No target or goal is fed back into either actor. */
    private final class SiteApproach {
        private int samples, ticksNear, aimed, aggressive, drawing, approaching, closingWithAim, starts, after, lastStart;
        private boolean active, asked, aiming, hostile, drawn, wasNear;
        private int band;
        private double keysOut, closedByBow, closedByWorker;
        private String change = "";

        void before(int age, boolean requested, boolean away, Vec3 keys) {
            asked = requested;
            active = away;
            aiming = bow.getTarget() == p;
            hostile = bow.isAggressive();
            drawn = bow.isUsingItem() && bow.getUseItem().is(Items.BOW);
            keysOut = keys.dot(feet.subtract(mob).horizontal().normalize());
            if (requested) {
                starts++;
                lastStart = age;
                if (home.receipt > 0) after++;
            }
        }

        void after(int age, double gap) {
            if (feet == null || !bow.isAlive()) return;
            double before = feet.distanceTo(mob);
            double workerOnly = p.position().distanceTo(mob);
            double workerStep = before - workerOnly, bowStep = workerOnly - p.position().distanceTo(bow.position());
            double toGoal = p.position().distanceTo(home.goal);
            boolean near = Math.min(before, gap) <= RANGE + 2;
            if (near) {
                ticksNear++;
                if (aiming) aimed++;
                if (hostile) aggressive++;
                if (drawn) drawing++;
                if (bowStep > .02) {
                    approaching++;
                    if (aiming) closingWithAim++;
                }
                closedByWorker += workerStep;
                closedByBow += bowStep;
            }
            String state = response + "/" + working + "/" + active + "/" + aiming + "/" + hostile + "/" + drawn;
            int nextBand = toGoal <= 3 ? 3 : toGoal <= 8 ? 8 : toGoal <= 18 ? 18 : 0;
            boolean edge = near != wasNear || band != nextBand || !state.equals(change);
            boolean relevant = near || wasNear || band != 0 || nextBand != 0;
            band = nextBand;
            change = state;
            wasNear = near;
            // Prioritize decisions and state changes. Sample steady travel sparingly.
            if (samples >= 48 || !(asked || age == home.receipt || relevant && (edge || age % 20 == 0))) return;
            samples++;
            Olympus.LOG.info("BOUNDARY_SITE age={} id={} receipt={} job={} work={} response={} asked={} away={} "
                            + "keysOut={} aim={} aggressive={} draw={} incoming={} gapBefore={} gap={} home={} "
                            + "workerClosed={} bowClosed={} at={} mob={} hp={}",
                    age, bow.getId(), home.receipt, same(), working, response, asked, active, keysOut, aiming, hostile,
                    drawn, danger, before, gap, toGoal, workerStep, bowStep, p.position(), bow.position(), p.getHealth());
        }

        void result(int age) {
            Olympus.LOG.info("BOUNDARY_SITE_RESULT age={} samples={} near18={} aim={} aggressive={} draw={} "
                            + "closing={} closingWithAim={} workerClosed={} bowClosed={} requests={} afterReceipt={} "
                            + "lastRequest={} goalDistance={} blockDistSq={}",
                    age, samples, ticksNear, aimed, aggressive, drawing, approaching, closingWithAim, closedByWorker, closedByBow,
                    starts, after, lastStart, p.position().distanceTo(home.goal), HOME.distSqr(p.blockPosition()));
        }
    }

    /** Continue after the original safety verdict without replacing, restarting or steering the walk. */
    private final class Homecoming {
        private final Vec3 goal = Vec3.atBottomCenterOf(HOME);
        private int gate, receipts, receipt, still, longest, stopped, left, activeAgain, entries, afterEntries;
        private int arrowsAtReceipt, woundsAtReceipt, atRest, firstRest;
        private Vec3 arrival;
        private boolean released, grounded;
        private double drift;

        private boolean dry() {
            return p.onGround() && !p.isInLiquid() && !p.isOnFire() && Math.abs(p.getY() - HOME.getY()) < .01;
        }

        private boolean nearGoal(Vec3 position) {
            if (site == null) return Walk.arrived(position, goal, 8);
            return position.distanceToSqr(goal) <= 9 && HOME.distSqr(BlockPos.containing(position)) <= 9;
        }

        void receipt(int age) {
            receipts++;
            if (!outcome.equals("succeeded")) return;
            receipt = age;
            arrival = p.position();
            arrowsAtReceipt = arrows;
            woundsAtReceipt = wounds;
            Olympus.LOG.info("BOUNDARY_ARRIVAL age={} job={} at={} distance={} dry={} hp={} taskBusy={}",
                    age, job, arrival, arrival.distanceTo(goal), dry(), p.getHealth(), tasks.busy(agent));
        }

        void reentry(int age, double gap) {
            entries++;
            if (receipt > 0) afterEntries++;
            Olympus.LOG.info("BOUNDARY_REENTRY age={} id={} gap={} at={} mob={} hp={} receipt={} assigned={}",
                    age, bow.getId(), gap, p.position(), bow.position(), p.getHealth(), receipt, working);
        }

        void afterPhysics(int age, boolean finished, boolean quiet) {
            if (receipt == 0 || age <= receipt) return;
            boolean near = nearGoal(p.position());
            if (!near && left == 0) left = age;
            if (activeAgain == 0 && (!released || !response.equals("NONE"))) activeAgain = age;
            drift = Math.max(drift, arrival.distanceTo(p.position()));
            boolean stoppedHere = finished && !same() && near && grounded && dry() && released
                    && !p.isSprinting() && feet.distanceToSqr(p.position()) < 1e-8
                    && p.getDeltaMovement().horizontalDistanceSqr() < 1e-8;
            atRest = stoppedHere ? atRest + 1 : 0;
            if (atRest == 20 && firstRest == 0) firstRest = age;
            still = stoppedHere && quiet && response.equals("NONE") ? still + 1 : 0;
            longest = Math.max(longest, still);
            if (still == 20 && stopped == 0) stopped = age;
            if (age == firstRest || age == stopped || age == activeAgain || age == left)
                Olympus.LOG.info("BOUNDARY_STOP age={} receipt={} atRest={} still={} released={} response={} dry={} at={} distance={}",
                        age, receipt, atRest, still, released, response, dry(), p.position(), p.position().distanceTo(goal));
        }

        boolean result(int age, boolean alive, boolean retained, boolean missing, boolean finished) {
            if (gate == 0) {
                gate = age;
                Olympus.LOG.info("BOUNDARY_GATE age={} distance={} job={} outcome={}", age, p.position().distanceTo(goal),
                        job, outcome);
            }
            if (alive && retained && !missing && age < 900) return false;
            if (site != null) site.result(age);
            Olympus.LOG.info("BOUNDARY_HOME case={} age={} gate={} job={} result={} receipts={} receipt={} at={} "
                            + "distance={} dry={} firstRest={} atRest={} stopped={} still={} longest={} activeAgain={} left={} drift={} "
                            + "entries={} afterEntries={} arrows={} afterArrows={} wounds={} afterWounds={} "
                            + "hp={} low={} death={} kill={} clear={} response={} work={} mob={} gap={}",
                    scenario, age, gate, job, outcome, receipts, receipt, p.position(), p.position().distanceTo(goal),
                    dry(), firstRest, atRest, stopped, still, longest, activeAgain, left, drift, entries, afterEntries, arrows,
                    receipt == 0 ? 0 : arrows - arrowsAtReceipt, wounds, receipt == 0 ? 0 : wounds - woundsAtReceipt,
                    p.getHealth(), low, death, kill, clear, response, work(), bow.position(), p.distanceTo(bow));
            check(alive && retained && !missing, "BOUNDARY_HOME_FAILURE death, lost job or missing shooter after safety");
            check(finished && receipts == 1 && receipt > 0 && nearGoal(arrival),
                    "BOUNDARY_HOME_FAILURE no successful original walk receipt in range by tick 900");
            check(still >= 20, "BOUNDARY_HOME_FAILURE did not stay stopped safely on dry ground at home");
            return true;
        }
    }

    private boolean observe(int age) {
        trace.endTick();
        double gap = p.distanceTo(bow);
        low = Math.min(low, p.getHealth());
        if (firstAim == 0 && bow.getTarget() == p) firstAim = age;
        if (draw == 0 && bow.isUsingItem() && bow.getTarget() == p) {
            draw = age;
            Olympus.LOG.info("BOUNDARY_DRAW age={} gap={} hp={} at={} mob={}", draw, gap, p.getHealth(),
                    p.position(), bow.position());
        }
        if (feet != null && bow.isAlive()) movement(age, gap);
        if (site != null) site.after(age, gap);
        boolean alive = death == 0 && p.isAlive();
        boolean finished = outcome.equals("succeeded") && !tasks.busy(agent);
        boolean retained = same() || finished;
        boolean missing = kill == 0 && (!bow.isAlive() || bow.isRemoved());
        boolean hidden = bow.isAlive() && !p.hasLineOfSight(bow) && !bow.hasLineOfSight(p);
        if (crossed > 0 && hidden && lost == 0) lost = age;
        boolean visibleDanger = bow.isAlive() && !hidden && gap <= RANGE;
        if (home != null && safe > 0 && !exposed && visibleDanger) home.reentry(age, gap);
        if (safe > 0 && !exposed && visibleDanger && reentry == 0) reentry = age;
        exposed = visibleDanger;
        boolean quiet = alive && crossed > 0 && p.onGround() && p.hurtTime == 0 && !danger && !tracking
                && (lastShot == 0 || age - lastShot >= 40) && (kill > 0 || hidden || gap > RANGE + 2);
        clear = quiet ? clear + 1 : 0;
        if (clear == 20 && safe == 0) {
            safe = age;
            Olympus.LOG.info("BOUNDARY_SAFE age={} hp={} at={} mob={} gap={} hidden={} kill={} strides={} response={}",
                    age, p.getHealth(), p.position(), bow.position(), gap, hidden, kill, strides, response);
        }
        double north = crossing == null ? 0 : crossing.z - p.getZ();
        boolean progress = finished || working && same() && work() > walkAtRange && north >= 8;
        boolean recovery = same() && response.equals("RECOVER") && clear >= 60;
        boolean settled = clear >= 20 && (progress || recovery);
        if (home != null) {
            home.afterPhysics(age, finished, quiet);
            if (home.gate > 0) return home.result(age, alive, retained, missing, finished);
        }
        if (alive && retained && !missing && age < 900 && (crossed > 0 ? age - crossed < 300 || !settled : age < 160))
            return false;

        if (running) trace.summary(age);
        Olympus.LOG.info("BOUNDARY_APPROACH cross={} toFirstHit={} walkClose={} heldClose={} foeClose={}",
                crossed, firstHit, walkClose, heldClose, foeClose);
        Olympus.LOG.info("BOUNDARY_RESULT startHp={} age={} job={} id={} sight={} notice={} cross={} walkedIn={} "
                        + "aim={} draw={} firstShot={} arrows={} incoming={} wound={} wounds={} hits={} hp={} low={} "
                        + "engagement={} bareTicks={} paused={} breaks={} request={} run={} strides={} withdrawal={} "
                        + "lost={} safe={} reentry={} clear={} kill={} death={} resumed={} result={} response={} "
                        + "same={} work={} north={} progress={} recovery={} gap={} at={} mob={}",
                hp, age, job, bow.getId(), sight, notice, crossed, walkedIn, firstAim, draw, shot, arrows, incoming,
                wound, wounds, hits, p.getHealth(), low, engagement, bare, paused, breaks, request, run, strides,
                withdrawal, lost, safe, reentry, clear, kill, death, resumed, outcome, response, same(), work(), north,
                progress, recovery, gap, p.position(), bow.position());
        check(alive, "BOUNDARY_FAILURE worker died, inspect BOUNDARY_DEATH and crossing");
        check(retained, "BOUNDARY_FAILURE original return lost " + outcome);
        check(!missing, "BOUNDARY_SETUP shooter lost without a confirmed kill");
        check(sight > 0 && crossed >= sight && walkedIn, "BOUNDARY_SETUP no witnessed job-led crossing");
        check(draw > 0 || shot > 0 || hits > 0 || run > 0 && strides > 0,
                "BOUNDARY_SETUP no observed hostile response or physical break");
        check(settled, "BOUNDARY_FAILURE no stable safety with progress or retained recovery");
        return home == null || home.result(age, alive, retained, missing, finished);
    }
}
