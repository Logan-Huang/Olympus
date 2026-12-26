package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A real bow skeleton across a cut, then a crossing for the same pair.
 * With -PlabCase=below the shooter stays four blocks below the worker's ledge instead.
 * With -PlabCase=closeBelow a working timber scout first trades real blows above a two-block bank.
 * With -PlabCase=flat an unarmed worker meets the shooter on uninterrupted open ground.
 * With -PlabCase=blocked the same worker has a wall immediately behind and a side recess ahead. */
public final class ArcherBreakProbe implements SiteLab {
    private final CloseBelowScout closeBelow = "closeBelow".equals(System.getProperty("olympus.test.labCase"))
            ? new CloseBelowScout() : null;
    private static final boolean BELOW = "below".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean FLAT = "flat".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean BLOCKED = "blocked".equals(System.getProperty("olympus.test.labCase"));
    private static final double START_GAP = BLOCKED ? 12 : 13.17;
    private final List<Lane> lanes = BELOW || FLAT || BLOCKED ? List.of(new Lane("Atlas", 216, !BLOCKED))
            : List.of(new Lane("Atlas", 216, true), new Lane("Hermes", 312, false));
    private final List<Agent> crew = lanes.stream().map(l -> l.agent).toList();
    private int ticks, staged, working;
    private Tasks tasks;
    private Reflexes reflexes;

    @Override public int limit() { return 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (closeBelow != null) return closeBelow.tick(server, command);
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            for (var a : crew) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, crew)) return false;
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            tasks = StockProbe.tasks();
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " true");
                lane.stage(SiteStage.player(server, lane.agent));
            }
            ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
                if (entity instanceof AbstractArrow arrow)
                    for (var l : lanes) if (l.mob != null && arrow.getOwner() == l.mob && !l.done) l.shots++;
            });
            ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
                for (var l : lanes) if (l.mob != null && !l.done && taken > 0) {
                    if (entity == l.p && source.getEntity() == l.mob && source.getDirectEntity() instanceof AbstractArrow)
                        l.wounds++;
                    if (entity == l.mob && source.getDirectEntity() == l.p && l.broke > 0) {
                        l.meleeHits++;
                        if (BLOCKED && !blocked) l.counterHit(taken);
                    }
                }
            });
            staged = ticks;
            return false;
        }
        if (working == 0) {
            if (ticks - staged < 20 || !SiteStage.here(server, crew) || lanes.stream().anyMatch(l ->
                    !level.isPositionEntityTicking(l.lip.south(FLAT || BLOCKED ? 13 : 6)) || !level.isPositionEntityTicking(l.lip.north(20)))) return false;
            for (var l : lanes) l.watch();
            working = ticks;
            return false;
        }
        if (ticks - working < 5) return false;
        for (var l : lanes) if (!l.done) {
            if (l.mob == null) l.contact();
            else l.observe();
        }
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        if (BLOCKED) {
            var l = lanes.getFirst();
            check(l.broke > 0 && l.broke <= 8 && l.yielded && l.drew, "Missing blocked bow opening, see BLOCKED_RESULT");
            check(!l.fell && l.low > 0, "Fall or death, see BLOCKED_RESULT");
            if (l.close > 0) check(l.hitAt >= l.close, "Archer closed without a confirmed counter, see BLOCKED_RESULT");
            else check(l.separated > 0, "No close contact and no safe separation, see BLOCKED_RESULT");
            return true;
        }
        if (FLAT) {
            var l = lanes.getFirst();
            check(l.decision > 0 && l.decision <= 8 && l.yielded && l.drew, "Missing busy first encounter, see FLAT_RESULT");
            check(l.early > 0 && l.early <= 40 && l.advance < 3 && l.longestPursuit < 12,
                    "No early voluntary withdrawal before damage, see FLAT_RESULT");
            check(!l.fell && l.low > 0 && l.separated > 0, "No safe separation, see FLAT_RESULT");
            return true;
        }
        if (BELOW) {
            var l = lanes.getFirst();
            check(l.barrier > 0 && l.shots > 0 && l.yielded, "Missing close vertical bow encounter, see LOW_RESULT");
            check(!l.fell && l.low > 0 && l.separated > 0 && l.resumed > 0,
                    "No safe withdrawal and return to work above the archer, see LOW_RESULT");
            return true;
        }
        for (var l : lanes) {
            check(l.broke > 0 && l.shots > 0 && l.yielded && l.bridged,
                    "Missing unreachable bow encounter for " + l.agent.alias() + ", see BREAK_RESULT");
            check(!l.fell && l.low > 0, "Fall or death for " + l.agent.alias() + ", see BREAK_RESULT");
        }
        var open = lanes.getFirst();
        check(open.keptRun, "Lost the open retreat on its decision tick, see BREAK_DECISION");
        check(open.separated > 0 && open.longestPursuit < 20,
                "No safe break in the open lane, see BREAK_RESULT");
        return true;
    }

    private final class Lane {
        final Agent agent;
        final boolean open;
        final BlockPos lip;
        final UUID job = UUID.randomUUID();
        EntityPlayerMPFake p;
        Skeleton mob;
        WatchRound watch;
        Combat fighter;
        Object state;
        Vec3 from;
        int age, engaged, broke, shots, wounds, meleeHits, cover, running, awayInputs, firstAway, resumed;
        int close, reengaged, pursuit, longestPursuit, safe, separated, coverInputs;
        int barrier, lastRetry, wide, releases, firstResume;
        int decision, early, hurt;
        int retryUntil, hitAt;
        boolean closedDuringRetry;
        double advance, unhurtGap;
        boolean drew;
        boolean wasPaused;
        double gain, bestGap, coverGain;
        float low;
        boolean yielded, keptRun, bridged, fell, done;

        Lane(String name, int x, boolean open) {
            agent = new Agent(name, name);
            this.open = open;
            lip = new BlockPos(x, SiteStage.FLOOR, 216);
        }

        void stage(EntityPlayerMPFake player) {
            p = player;
            if (FLAT || BLOCKED) {
                SiteStage.put(p, lip.north());
                if (BLOCKED) {
                    // A level approach. All initial retreat headings are blocked. One step forward opens a recess.
                    var stone = Blocks.STONE.defaultBlockState();
                    for (int z = -2; z <= 13; z++) for (int y = 0; y < 3; y++) {
                        p.level().setBlock(lip.offset(-1, y, z), stone, 2);
                        p.level().setBlock(lip.offset(z == 0 ? 2 : 1, y, z), stone, 2);
                        if (z == -2) p.level().setBlock(lip.offset(0, y, z), stone, 2);
                    }
                }
                SiteStage.kit(p, Map.of());
                p.getFoodData().setFoodLevel(17);
                p.setHealth(14.5f);
                low = p.getHealth();
                return;
            }
            var level = p.level();
            var wall = Blocks.STONE.defaultBlockState();
            level.getChunkAt(lip);
            level.getChunkAt(lip.north(24));
            // Level firing line with a four-wide, four-deep dry cut. No side route around it.
            for (int z = -24; z <= 7; z++) for (int y = 0; y < 3; y++) {
                level.setBlock(lip.offset(-1, y, z), wall, 2);
                level.setBlock(lip.offset(1, y, z), wall, 2);
                if (z == 7 || !open && z == -2) level.setBlock(lip.offset(0, y, z), wall, 2);
            }
            if (BELOW) {
                // A permanent four-block drop immediately south of the watch post. No late bridge.
                for (int z = 0; z <= 4; z++) {
                    level.setBlock(lip.south(z).below(5), wall, 2);
                    for (int y = 1; y <= 4; y++) for (int x = -1; x <= 1; x++)
                        level.setBlock(lip.offset(x, -y, z), x == 0 && z < 4 ? Blocks.AIR.defaultBlockState() : wall, 2);
                }
                level.setBlock(lip.south(2).below(4), Blocks.NETHER_BRICK_FENCE.defaultBlockState(), 2);
            } else {
                for (int z = 1; z <= 4; z++) for (int y = 1; y <= 4; y++)
                    level.setBlock(lip.south(z).below(y), Blocks.AIR.defaultBlockState(), 2);
                // As in the ranged duel gap, a low fence on the far bank stops a strafe but leaves the firing line open.
                level.setBlock(lip.south(5), Blocks.NETHER_BRICK_FENCE.defaultBlockState(), 2);
            }
            SiteStage.kit(p, Map.of());
            p.getFoodData().setFoodLevel(17);
            p.setHealth(BELOW ? 20 : 16);
            low = p.getHealth();
            SiteStage.put(p, lip.north());
        }

        void watch() {
            watch = new WatchRound(tasks.claims(), List.of(), List.of(p.position()), 0);
            tasks.start(agent, p, job, watch, ignored -> {});
        }

        void contact() {
            check(tasks.assigned(agent, watch) && p.onGround() && p.blockPosition().equals(lip.north()), "No guard at post");
            var terrain = new NavigationTerrain(p);
            for (int z = 2; z <= (BLOCKED ? 2 : 6); z++) {
                var s = terrain.at(new NavigationRoute.Cell(lip.getX(), lip.getZ() - z));
                check((s.usable() && s.level(p.getY())) == open, "Unexpected approach to rear lane " + z);
            }
            Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
            state = states.get(agent);
            check(state != null, "No reflex state for " + agent.alias());
            fighter = field(state.getClass(), state, "fighter");
            mob = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
            check(mob != null, "Missing skeleton");
            mob.getRandom().setSeed(21);
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            var at = FLAT || BLOCKED ? p.position().add(0, 0, START_GAP)
                    : BELOW ? Vec3.atBottomCenterOf(lip.south(3).below(4)).add(0, 0, -.21)
                    : Vec3.atBottomCenterOf(lip.south(6));
            mob.snapTo(at, 180, 0);
            mob.setYHeadRot(mob.getYRot());
            check(p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p), "Missing firing line");
            if (FLAT || BLOCKED) {
                from = p.position();
                check(p.getHealth() == 14.5f && p.getInventory().isEmpty() && p.getArmorValue() == 0
                        && p.getOffhandItem().isEmpty() && Math.abs(p.distanceTo(mob) - START_GAP) < .01, "Wrong level start");
            }
            if (BELOW) check(!p.isWithinAttackRange(p.getMainHandItem(), mob.getBoundingBox(), 0), "Archer in reach");
            mob.setTarget(p);
            Olympus.LOG.info("BREAK_CONTACT open={} agent={} id={} from={} mob={} gap={} hp={}",
                    open, agent.alias(), mob.getId(), p.position(), mob.position(), p.distanceTo(mob), p.getHealth());
        }

        // Second disposable setup only. Both lanes get the same crossing after the first retreat decision.
        void bridge() {
            check(p.getBoundingBox().maxZ <= lip.getZ() + 1.5 && mob.getBoundingBox().minZ >= lip.getZ() + 4.5
                    && p.getY() >= lip.getY() && mob.getY() >= lip.getY(), "Body in the cut");
            for (int z = 1; z <= 4; z++)
                p.level().setBlock(lip.south(z).below(), Blocks.STONE.defaultBlockState(), 2);
            p.level().setBlock(lip.south(5), Blocks.AIR.defaultBlockState(), 2);
            bridged = true;
            Olympus.LOG.info("BREAK_BRIDGE open={} age={} from={} mob={} gap={} hp={}",
                    open, age, p.position(), mob.position(), p.distanceTo(mob), p.getHealth());
        }

        int counter(String name) { return field(Combat.class, fighter, name); }

        double inputZ() {
            double yaw = Math.toRadians(p.getYRot());
            return p.zza * Math.cos(yaw) + p.xxa * Math.sin(yaw);
        }

        // A charge by the worker alone does not exercise a closing shooter.
        void closing(int at, double gap) {
            double approach = from.z + START_GAP - mob.getZ();
            if (close != 0 || gap > 5 || approach < 1 || !p.hasLineOfSight(mob)) return;
            close = at;
            closedDuringRetry = counter("clock") < retryUntil;
            Olympus.LOG.info("BLOCKED_CLOSE age={} id={} retry={} gap={} shooterAdvance={} workerAdvance={} hp={}",
                    at, mob.getId(), closedDuringRetry, gap, approach, p.getZ() - from.z, p.getHealth());
        }

        // Positive direct damage to this skeleton, sampled before knockback can widen the gap.
        void counterHit(float damage) {
            if (hitAt > 0) return;
            double gap = p.distanceTo(mob);
            closing(age + 1, gap);
            if (close == 0) return;
            hitAt = age + 1;
            Olympus.LOG.info("BLOCKED_HIT age={} id={} gap={} damage={} hp={}", hitAt, mob.getId(), gap, damage, p.getHealth());
        }

        void observeBlocked(boolean same, boolean paused, boolean target, String response, double gap) {
            int now = counter("clock"), retry = counter("awayRetry");
            drew |= shots > 0 || mob.isUsingItem() && mob.getUseItem().is(Items.BOW);
            if (hurt == 0 && wounds > 0) hurt = age;
            if (broke == 0 && counter("awaySince") == now && retry == now + 60 && counter("awayUntil") == 0) {
                boolean busy = field(Combat.class, fighter, "busy");
                check(busy && !target && low == 14.5f && gap > 9.8 && p.hasLineOfSight(mob), "Wrong blocked opening");
                broke = age;
                retryUntil = retry;
                Olympus.LOG.info("BLOCKED_RUN age={} id={} response={} gap={} hp={} now={} retryUntil={}",
                        age, mob.getId(), response, gap, low, now, retry);
            }
            if (broke > 0) {
                if (paused) yielded = true;
                if (response.equals("COVER")) cover++;
                if (firstAway == 0 && paused && inputZ() < -.2) firstAway = age;
                closing(age, gap);
                boolean clear = gap > CombatPlan.ARCHER_RANGE || !p.hasLineOfSight(mob) && !mob.hasLineOfSight(p);
                safe = clear && !target && p.onGround() && !p.isInLiquid() && p.position().distanceToSqr(from) >= 1
                        ? safe + 1 : 0;
                if (safe >= 10) separated = age;
            }
            done = !p.isAlive() || !mob.isAlive() || fell || !same || (close == 0
                    ? age >= 160 || separated > 0 : hitAt > 0 || age >= close + 60);
            if (!done) return;
            String result = close == 0 ? "NO_CLOSE" : hitAt > 0 ? "COUNTER" : "MISSED_COUNTER";
            Olympus.LOG.info("BLOCKED_RESULT result={} age={} id={} blocked={} cover={} firstAway={} engaged={} close={} "
                            + "closedDuringRetry={} hit={} hits={} separated={} shots={} wounds={} hurt={} minHp={} at={} mob={}",
                    result, age, mob.getId(), broke, cover, firstAway, engaged, close, closedDuringRetry, hitAt, meleeHits,
                    separated, shots, wounds, hurt, low, p.position(), mob.position());
            teardown();
        }

        void observeFlat(boolean same, boolean paused, boolean target, String response, double gap) {
            int now = counter("clock");
            RangedCover shelter = field(state.getClass(), state, "cover");
            boolean covering = response.equals("COVER") && shelter.archer(now)
                    && mob.getUUID().equals(field(RangedCover.class, shelter, "target"));
            Map<Integer, ?> seen = field(Combat.class, fighter, "sightings");
            boolean fleeing = response.equals("FIGHT") && counter("awayUntil") > now && seen.containsKey(mob.getId());
            drew |= shots > 0 || mob.isUsingItem() && mob.getUseItem().is(Items.BOW);
            if (hurt == 0 && (wounds > 0 || low < 14.5f)) hurt = age;
            if (decision == 0 && paused && (target || covering || fleeing)) {
                decision = age;
                yielded = true;
                boolean busy = field(Combat.class, fighter, "busy");
                Olympus.LOG.info("FLAT_DECISION age={} id={} busy={} response={} plan={} target={} running={} gap={} hp={} shots={}",
                        age, mob.getId(), busy, response, field(Combat.class, fighter, "plan"), target, fleeing, gap, p.getHealth(), shots);
                check(busy && hurt == 0 && gap > 10 && gap <= CombatPlan.ARCHER_RANGE && p.hasLineOfSight(mob),
                        "Expected a busy worker facing a visible distant archer before damage");
            }
            // COVER can precede the fighter's first scan by a few ticks.
            if (engaged == age && decision != age)
                Olympus.LOG.info("FLAT_ENGAGE age={} id={} plan={} gap={} hp={}",
                        age, mob.getId(), field(Combat.class, fighter, "plan"), gap, p.getHealth());
            double away = from.z - p.getZ(), forward = inputZ();
            advance = Math.max(advance, -away);
            pursuit = paused && target && gap > 5 && forward > .2 ? pursuit + 1 : 0;
            longestPursuit = Math.max(longestPursuit, pursuit);
            if (covering) cover++;
            if (fleeing) running++;
            if (hurt == 0 && decision > 0) {
                unhurtGap = Math.max(unhurtGap, gap);
                gain = Math.max(gain, away);
                // The returning watch and arrow knockback cannot earn withdrawal credit.
                if (paused && !target && (covering || fleeing) && forward < -.2) {
                    if (firstAway == 0) firstAway = age;
                    awayInputs++;
                }
                if (early == 0 && awayInputs >= 2 && away >= 2 && paused && !target) {
                    early = age;
                    Olympus.LOG.info("FLAT_AWAY age={} id={} inputs={} gain={} gap={} hp={} shots={}",
                            age, mob.getId(), awayInputs, away, gap, p.getHealth(), shots);
                }
            }
            boolean clear = gap > CombatPlan.ARCHER_RANGE || !p.hasLineOfSight(mob) && !mob.hasLineOfSight(p);
            safe = early > 0 && away >= 2 && clear && !target && p.onGround() && !p.isInLiquid() ? safe + 1 : 0;
            if (safe >= 10) separated = age;
            done = !p.isAlive() || !mob.isAlive() || fell || !same || age >= 160 || separated > 0;
            if (!done) return;
            Olympus.LOG.info("FLAT_RESULT age={} id={} decision={} engaged={} cover={} running={} firstAway={} awayInputs={} "
                            + "early={} gainBeforeDamage={} maxGapBeforeDamage={} advance={} pursuit={} drew={} shots={} wounds={} "
                            + "hurt={} minHp={} mobHp={} separated={} gap={} at={} mob={}",
                    age, mob.getId(), decision, engaged, cover, running, firstAway, awayInputs, early, gain, unhurtGap,
                    advance, longestPursuit, drew, shots, wounds, hurt, low, mob.getHealth(), separated, gap, p.position(), mob.position());
            teardown();
        }

        // A failed navigator approach is not itself a run decision. A real withdrawal can also come through COVER.
        void observeBelow(boolean same, boolean paused, boolean target, String response, double gap) {
            double horizontal = p.position().subtract(mob.position()).horizontalDistance();
            int now = counter("clock"), retry = counter("archerRetry");
            if (target && retry > now && retry != lastRetry) {
                lastRetry = retry;
                double dy = mob.getY() - p.getY();
                if (barrier == 0 && horizontal <= 4 && Math.abs(dy + 4) < .01 && p.hasLineOfSight(mob)) {
                    barrier = age;
                    from = p.position();
                    Olympus.LOG.info("LOW_BARRIER age={} id={} horizontal={} dy={} gap={} hp={} shots={}",
                            age, mob.getId(), horizontal, dy, gap, p.getHealth(), shots);
                }
            }
            if (barrier > 0) {
                if (wide == 0 && horizontal > 4) wide = age;
                if (broke == 0 && counter("awaySince") == now && counter("unreached") == mob.getId()) broke = age;
                if (response.equals("COVER")) cover++;
                if (paused && age > barrier && inputZ() < -.2) {
                    if (firstAway == 0) firstAway = age;
                    awayInputs++;
                }
                if (same && wasPaused && !paused && ++releases == 1) firstResume = age;
                double away = from.z - p.getZ();
                gain = Math.max(gain, away);
                // The lip itself provides cover within a few steps. Require a deliberate move and actual occlusion.
                safe = away >= 2 && awayInputs >= 2 && !target && p.onGround() && !p.isInLiquid()
                        && !p.hasLineOfSight(mob) && !mob.hasLineOfSight(p) ? safe + 1 : 0;
                if (safe >= 10 && separated == 0) separated = age;
                if (safe >= 10 && same && !paused && releases > 0) resumed = age;
            }
            wasPaused = paused;
            done = !p.isAlive() || !mob.isAlive() || fell || !same || age >= 520 || resumed > 0;
            if (!done) return;
            Olympus.LOG.info("LOW_RESULT age={} id={} engaged={} barrier={} wide={} broke={} cover={} firstAway={} "
                            + "awayInputs={} gain={} firstResume={} releases={} shots={} wounds={} minHp={} fell={} "
                            + "separated={} resumedSafe={} at={} mob={}",
                    age, mob.getId(), engaged, barrier, wide, broke, cover, firstAway, awayInputs, gain, firstResume, releases,
                    shots, wounds, low, fell, separated, resumed, p.position(), mob.position());
            teardown();
        }

        void observe() {
            age++;
            low = Math.min(low, p.getHealth());
            fell |= Math.min(p.getY(), mob.getY() + (BELOW ? 4 : 0)) < lip.getY() - .5;
            boolean same = tasks.current(agent, job) && tasks.job(agent) == watch;
            boolean paused = same && !tasks.assigned(agent, watch);
            boolean target = field(Combat.class, fighter, "target") == mob;
            var response = field(state.getClass(), state, "response").toString();
            double gap = p.distanceTo(mob);
            if (target && engaged == 0) engaged = age;
            if (target && paused) yielded = true;
            if (BLOCKED) {
                observeBlocked(same, paused, target, response, gap);
                return;
            }
            if (FLAT) {
                observeFlat(same, paused, target, response, gap);
                return;
            }
            if (BELOW) {
                observeBelow(same, paused, target, response, gap);
                return;
            }
            // awaySince survives a release within the very tick that logged archer_run.
            if (broke == 0 && engaged > 0 && counter("unreached") == mob.getId()
                    && counter("awaySince") == counter("clock") && counter("leaveUntil") > counter("clock")) {
                broke = age;
                from = p.position();
                keptRun = response.equals("FIGHT") && counter("awayUntil") > counter("clock");
                Olympus.LOG.info("BREAK_DECISION open={} age={} response={} id={} runUntil={} now={} at={} gap={} hp={} shots={}",
                        open, age, response, mob.getId(), counter("awayUntil"), counter("clock"), from, gap, p.getHealth(), shots);
            }
            if (broke > 0 && !fell && p.isAlive() && mob.isAlive()) {
                if (age == broke + 4) bridge();
                if (fighter.detail().equals("running from an archer") && response.equals("FIGHT")) running++;
                if (same && !paused && resumed == 0) resumed = age;
                if (age > broke && close == 0 && gap <= 5 && p.hasLineOfSight(mob)) {
                    close = age;
                    Olympus.LOG.info("BREAK_CLOSE open={} age={} id={} gap={} hp={} response={} bridge={} at={} mob={}",
                            open, age, mob.getId(), gap, p.getHealth(), response, bridged, p.position(), mob.position());
                }
                if (age > broke && reengaged == 0 && target) {
                    reengaged = age;
                    Olympus.LOG.info("BREAK_REENGAGE open={} age={} id={} gap={} hp={} response={}",
                            open, age, mob.getId(), gap, p.getHealth(), response);
                }
                // The archer starts south. Count a northward input separately from arrow knockback.
                double inputZ = inputZ();
                boolean withdrawing = paused && inputZ < -.2 && age > broke;
                if (withdrawing) {
                    if (firstAway == 0) firstAway = age;
                    awayInputs++;
                }
                double away = from.z - p.getZ();
                if (response.equals("COVER")) {
                    cover++;
                    if (withdrawing) coverInputs++;
                    coverGain = Math.max(coverGain, away);
                }
                gain = Math.max(gain, away);
                bestGap = Math.max(bestGap, gap);
                // Allow a charged counter within reach. Sustained forward inputs after reacquiring
                // the same archer out of reach are the behavior under test.
                boolean chase = paused && target && reengaged > 0 && inputZ > .2
                        && mob.getZ() > p.getZ() && !p.isWithinAttackRange(p.getMainHandItem(), mob.getBoundingBox(), 0);
                pursuit = chase ? pursuit + 1 : 0;
                longestPursuit = Math.max(longestPursuit, pursuit);
                boolean clear = gap > CombatPlan.ARCHER_RANGE || !p.hasLineOfSight(mob) && !mob.hasLineOfSight(p);
                safe = bridged && away >= 4 && awayInputs > 0 && clear && !target && p.onGround() && !p.isInLiquid()
                        ? safe + 1 : 0;
                if (safe >= 10 && separated == 0) separated = age;
            }
            done = !p.isAlive() || !mob.isAlive() || fell || !same || age >= 320
                    || broke > 0 && (age - broke >= (open ? 160 : 60) || separated > 0 && resumed > 0);
            if (done) finish();
        }

        void finish() {
            Olympus.LOG.info("BREAK_RESULT open={} agent={} id={} age={} engaged={} yielded={} broke={} bridge={} "
                            + "cover={} coverInputs={} coverGain={} running={} firstAway={} awayInputs={} gain={} "
                            + "maxGap={} close={} reengaged={} "
                            + "pursuit={} meleeHits={} shots={} wounds={} minHp={} mobHp={} fell={} separated={} resumed={} at={}",
                    open, agent.alias(), mob.getId(), age, engaged, yielded, broke, bridged, cover, coverInputs, coverGain,
                    running, firstAway, awayInputs, gain, bestGap, close, reengaged, longestPursuit, meleeHits, shots, wounds, low,
                    mob.getHealth(), fell, separated, resumed, p.position());
            teardown();
        }

        // Trial teardown, only after its measurements have ended.
        void teardown() {
            if (mob.isAlive()) mob.discard();
            if (p.isAlive() && tasks.current(agent, job)) tasks.cancel(agent, p);
        }
    }
}
