package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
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

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** ArcherBreakProbe closeBelow. -PlabBank=ration repeats the rigid bank with one carried loaf. */
final class CloseBelowScout {
    private static final String BANK = System.getProperty("olympus.test.labBank", "close");
    private static final boolean RATION = BANK.equals("ration");
    private static final boolean RIGID = BANK.equals("rigid") || RATION;
    private static final BlockPos START = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos SIDE = START.north(3).west(2);
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Skeleton mob;
    private Tasks tasks;
    private Gather work;
    private Combat fighter;
    private Object state;
    private int ticks, staged, contact, paused, hits, lastHit, unexpected, dropped, retries, lastRetry, barrier;
    private int shots, wounds, lastArrow = -1, death, afterDrop, barrierShot, run, cover, incoming, longestQuiet;
    private int workAtBarrier, resumed, strides, safe, separated;
    private int lowArrow = -1, injured, committed, eating, hunger, ate, fed, healed, scouting;
    private float beforeMeal;
    private float low = 12;
    private Vec3 from, before;
    private String prior = "";
    private boolean fell, retreating;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            check(RIGID || BANK.equals("close"), "Use -PlabBank=close, rigid or ration");
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
        } else if (staged == 0) {
            p = SiteStage.player(server, scout);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, START);
            staged = ticks;
        } else if (work == null) {
            check(ticks - staged < 500, "Bank not ready");
            // The close wall stopped the shooter within punching distance. Give knockback one
            // more block of landing room without changing the lip, initial blows or escape route.
            int rear = RIGID ? 7 : 6;
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(START.south(rear))
                    || !level.isPositionEntityTicking(START.north(20))) return false;
            // A short level approach, then a two-deep pocket beyond a low fence. The sides end at
            // the scout's starting row, leaving the rear open and solid cover around either corner.
            var wall = Blocks.STONE.defaultBlockState();
            for (int z = 0; z <= rear; z++) for (int y = -2; y <= 2; y++) {
                for (int x : new int[]{-1, 1}) level.setBlock(START.offset(x, y, z), wall, 2);
                if (z == rear) level.setBlock(START.offset(0, y, z), wall, 2);
            }
            for (int z = 4; z < rear; z++) {
                level.setBlock(START.south(z).below(3), wall, 2);
                for (int y = 1; y <= 2; y++) level.setBlock(START.south(z).below(y), Blocks.AIR.defaultBlockState(), 2);
            }
            level.setBlock(START.south(4).below(2), Blocks.NETHER_BRICK_FENCE.defaultBlockState(), 2);
            SiteStage.kit(p, RATION ? Map.of("bread", 1) : Map.of());
            p.setHealth(low);
            if (RATION) {
                // At 17 food a wounded worker would eat before its first survey. Start at 18
                // with no saturation and let ordinary exhaustion and healing spend that point.
                p.getInventory().setSelectedSlot(1);
                p.getFoodData().setFoodLevel(18);
                p.getFoodData().setSaturation(0);
            } else p.getFoodData().setFoodLevel(17);
            work = new Gather(tasks.claims(), 46, null, 24).ofWood("spruce").forCrew();
            tasks.start(scout, p, job, work, result -> Olympus.LOG.info("BANK_TASK result={}", result.status()));
        } else if (contact == 0) {
            check(ticks - staged < 550 && tasks.assigned(scout, work), "Missing active timber job");
            if (workTicks() > 0) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private void encounter() {
        check(Survival.allowed(scout, p) && p.onGround() && p.blockPosition().equals(START) && p.getHealth() == 12
                && p.getArmorValue() == 0 && p.getOffhandItem().isEmpty()
                && (RATION ? p.getInventory().countItem(Items.BREAD) == 1 && p.getMainHandItem().isEmpty()
                && p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 0 && p.getFoodData().getFoodLevel() == 18
                && stage().equals("SCAN") : p.getInventory().isEmpty()), "Wrong scout");
        var terrain = new NavigationTerrain(p);
        // Back out far enough to see the whole turn from the initial stance.
        for (int n = 1; n <= 5; n++) {
            var step = n <= 3 ? START.north(n) : START.north(3).west(n - 3);
            check(terrain.at(new NavigationRoute.Cell(step.getX(), step.getZ())).level(p.getY())
                    && Protection.canWalk(p, step), "No side exit " + step);
        }
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(scout);
        check(state != null, "Missing scout reflexes");
        fighter = field(state.getClass(), state, "fighter");
        mob = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(mob != null, "No shooter");
        mob.getRandom().setSeed(21);
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        mob.snapTo(p.position().add(0, 0, 1.5), 180, 0);
        mob.setYHeadRot(180);
        check(!mob.isNoAi() && p.level().noCollision(mob) && p.level().addFreshEntity(mob)
                && p.hasLineOfSight(mob) && mob.hasLineOfSight(p) && inReach(), "Missing close opening");
        mob.setTarget(p);
        contact = ticks;
        listen();
        Olympus.LOG.info("BANK_START id={} at={} mob={} hp={} job={} work={} ticks={} bank={}",
                mob.getId(), p.position(), mob.position(), low, job, work.detail(), workTicks(), BANK);
    }

    private int workTicks() { return field(Gather.class, work, "ticks"); }
    private String stage() { return field(Gather.class, work, "stage").toString(); }
    private int counter(String name) { return field(Combat.class, fighter, name); }
    private boolean target() { return field(Combat.class, fighter, "target") == mob; }
    private boolean inReach() { return p.isWithinAttackRange(p.getMainHandItem(), mob.getBoundingBox(), 0); }

    // The lab ticks at END_SERVER_TICK. Damage callbacks and pre-physics decisions belong to the next sample.
    private int age() { return ticks - contact + 1; }

    private void listen() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof AbstractArrow arrow && arrow.getOwner() == mob) {
                shots++;
                boolean below = hits >= 2 && mob.onGround() && Math.abs(mob.getY() - START.getY() + 2) < .01;
                if (below) afterDrop++;
                boolean reach = inReach();
                if (below && !reach && barrier > 0 && barrierShot == 0) barrierShot = age();
                if (RATION && below && !reach && barrier > 0) lowArrow = arrow.getId();
                Olympus.LOG.info("BANK_SHOT age={} id={} arrow={} hits={} barrier={} below={} reach={} at={} mob={}",
                        age(), mob.getId(), arrow.getId(), hits, barrier, below, reach, p.position(), mob.position());
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == p) wound(source);
            if (entity != mob || source.getDirectEntity() != p) return;
            if (target() && p.getMainHandItem().isEmpty() && inReach() && p.hasLineOfSight(mob)) {
                hits++;
                lastHit = age();
            } else unexpected++;
            Olympus.LOG.info("BANK_HIT age={} id={} hits={} unexpected={} damage={} hp={} at={} mob={}",
                    age(), mob.getId(), hits, unexpected, taken, p.getHealth(), p.position(), mob.position());
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity != p) return;
            death = age();
            wound(source);
            Olympus.LOG.info("BANK_DEATH age={} cause={}", death, source.getMsgId());
        });
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive() && mob.isAlive()) decision(age());
        });
    }

    private void wound(DamageSource source) {
        if (source.getEntity() != mob || !(source.getDirectEntity() instanceof AbstractArrow arrow)
                || lastArrow == arrow.getId()) return;
        lastArrow = arrow.getId();
        wounds++;
        if (RATION && injured == 0 && wounds >= 2 && lastArrow == lowArrow && p.getHealth() <= 6) injured = age();
        Olympus.LOG.info("BANK_WOUND age={} id={} hp={} at={}", age(), mob.getId(), p.getHealth(), p.position());
    }

    private void decision(int age) {
        before = p.position();
        String action = field(state.getClass(), state, "response").toString();
        boolean pausedNow = tasks.current(scout, job) && !tasks.assigned(scout, work);
        boolean tracking = target();
        int now = field(state.getClass(), state, "now");
        int retry = counter("archerRetry");
        boolean current = now == counter("clock");
        double horizontal = before.subtract(mob.position()).horizontalDistance(), dy = mob.getY() - p.getY();
        boolean seen = p.hasLineOfSight(mob) && mob.hasLineOfSight(p);
        if (paused == 0 && pausedNow && tracking && (boolean) field(Combat.class, fighter, "busy")) paused = age;
        boolean below = mob.onGround() && p.onGround() && Math.abs(dy + 2) < .01;
        if (below && dropped == 0) dropped = age;
        // Combat.approach writes clock + 10 only on a failed archer route. A later frame with
        // the same timer, or a fresh timer while the shooter is still falling, cannot qualify.
        boolean failed = current && tracking && retry == now + 10 && retry != lastRetry;
        if (failed) {
            lastRetry = retry;
            retries++;
            if (barrier == 0 && below && pausedNow && seen && !inReach() && horizontal <= 4
                    && hits >= 2 && counter("hits") >= 2 && lastHit < age && mob.getMainHandItem().is(Items.BOW)) {
                var side = Vec3.atBottomCenterOf(SIDE).add(0, p.getEyeY() - p.getY(), 0);
                var ray = p.level().clip(new ClipContext(side, mob.getEyePosition(), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, p));
                check(ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().getX() == START.getX() - 1,
                        "Missing lateral cover at the barrier");
                barrier = age;
                from = before;
                workAtBarrier = workTicks();
            }
        }
        int quiet = now - counter("progressAt");
        if (tracking && barrier > 0) longestQuiet = Math.max(longestQuiet, quiet);
        if (counter("awaySince") == now && now > 0 && run == 0) run = age;
        if (RATION && injured > 0 && run == age && pausedNow && !tracking && action.equals("FIGHT")
                && counter("awayUntil") > now) committed = age;
        if (action.equals("COVER")) cover++;
        IncomingShot shot = field(Combat.class, fighter, "incoming");
        boolean arrow = current && shot != null && shot.body().getOwner() == mob;
        if (arrow && !tracking) incoming++;
        if (failed || dropped == age || run == age || !action.equals(prior) || age % 40 == 0)
            Olympus.LOG.info("BANK_STEP age={} id={} action={} target={} incoming={} hits={} drop={} failed={} barrier={} "
                            + "gap={} dy={} seen={} reach={} quiet={} hp={} shots={} at={} mob={}",
                    age, mob.getId(), action, tracking, arrow, hits, dropped, failed, barrier, horizontal, dy, seen,
                    inReach(), quiet, p.getHealth(), shots, before, mob.position());
        prior = action;
        var pack = Survival.inputs(p);
        float forward = field(EntityPlayerActionPack.class, pack, "forward");
        float strafe = field(EntityPlayerActionPack.class, pack, "strafing");
        var input = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
        retreating = barrier > 0 && pausedNow && p.onGround() && p.hurtTime == 0 && input.z < -.2;
    }

    private boolean observe(int age) {
        low = Math.min(low, p.getHealth());
        fell |= p.getY() < START.getY() - .5;
        boolean same = tasks.current(scout, job) && tasks.job(scout) == work;
        boolean alive = death == 0 && p.isAlive() && mob.isAlive() && !mob.isRemoved();
        if (barrier > 0 && alive && same) {
            if ((!RATION || committed > 0) && retreating && p.hurtTime == 0 && before.z - p.getZ() > .03) strides++;
            boolean clear = !p.hasLineOfSight(mob) && !mob.hasLineOfSight(p) || p.distanceTo(mob) > CombatPlan.ARCHER_RANGE;
            safe = clear && !target() && strides >= 2 && from.z - p.getZ() >= 2 && p.onGround()
                    && !p.isInLiquid() && p.hurtTime == 0 ? safe + 1 : 0;
            if (safe >= 10 && separated == 0) separated = age;
            if (resumed == 0 && tasks.assigned(scout, work) && workTicks() > workAtBarrier) resumed = age;
        }
        if (RATION && alive && same) observeMeal(age);
        boolean escaped = separated > 0 && safe >= 10 && resumed > 0 && tasks.assigned(scout, work);
        if (age < 720 && same && alive && !fell && (!escaped || RATION && scouting == 0)) return false;
        Olympus.LOG.info("BANK_RESULT age={} id={} paused={} hits={} lastHit={} unexpected={} drop={} retries={} barrier={} "
                        + "quiet={} run={} cover={} incomingNoTarget={} shots={} afterDrop={} wounds={} death={} low={} "
                        + "fell={} same={} work={} now={} strides={} safe={} separated={} resumed={} at={} mob={} mobHp={} "
                        + "bank={} barrierShot={}",
                age, mob.getId(), paused, hits, lastHit, unexpected, dropped, retries, barrier, longestQuiet, run, cover,
                incoming, shots, afterDrop, wounds, death, low, fell, same, workAtBarrier, workTicks(), strides, safe,
                separated, resumed, p.position(), mob.position(), mob.getHealth(), BANK, barrierShot);
        if (RATION) Olympus.LOG.info("BANK_RATION age={} arrow={} injured={} committed={} separated={} eating={} ate={} "
                        + "food={}->{} hp={}->{} healed={} job={} resumed={} scouting={} stage={} used={} bread={}",
                age, lowArrow, injured, committed, separated, eating, ate, hunger, fed, beforeMeal, p.getHealth(),
                healed, job, resumed, scouting, stage(), p.getStats().getValue(Stats.ITEM_USED, Items.BREAD),
                p.getInventory().countItem(Items.BREAD));
        check(unexpected == 0, "Unexplained strike, see BANK_RESULT");
        check(death == 0 && low > 0 && p.isAlive() && !fell && same, "Lost scout, ledge or job, see BANK_RESULT");
        check(paused > 0 && barrier > 0, "Missed prior hits or two-down barrier, see BANK_RESULT");
        check(alive, "Shooter lost before escape, see BANK_RESULT");
        check(afterDrop > 0, "No shot from below, see BANK_RESULT");
        if (RIGID) check(barrierShot > 0, "No grounded shot out of reach after the barrier, see BANK_RESULT");
        if (RATION) {
            check(injured > 0 && committed > injured && separated > committed, "No wounded escape, see BANK_RATION");
            check(eating > separated && ate > eating && healed > ate, "No paid meal and recovery, see BANK_RATION");
            check(resumed >= healed && scouting > resumed && p.getHealth() > 6 && p.getInventory().countItem(Items.BREAD) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 1
                    && p.getStats().getValue(Stats.ITEM_DROPPED, Items.BREAD) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.BREAD) == 0, "Missing paid return, see BANK_RATION");
        }
        check(escaped, "No sustained escape and work progress, see BANK_RESULT");
        return true;
    }

    private void observeMeal(int age) {
        int bread = p.getInventory().countItem(Items.BREAD);
        int food = p.getFoodData().getFoodLevel();
        if (eating == 0 && safe >= 10 && !tasks.assigned(scout, work) && bread == 1
                && p.isUsingItem() && p.getUseItem().is(Items.BREAD) && food < 18 && p.getHealth() <= 6) {
            eating = age;
            hunger = food;
            beforeMeal = p.getHealth();
        }
        if (eating > 0 && ate == 0 && safe >= 10 && bread == 0 && food > hunger
                && p.getStats().getValue(Stats.ITEM_USED, Items.BREAD) == 1) {
            ate = age;
            fed = food;
        }
        if (ate > 0 && healed == 0 && p.getHealth() > 6 && p.getHealth() > beforeMeal) healed = age;
        // A released checkpoint is insufficient. Finish the original survey and start scouting.
        if (healed > 0 && resumed > 0 && scouting == 0 && tasks.assigned(scout, work)
                && workTicks() > workAtBarrier + 1 && stage().equals("SCOUT")) scouting = age;
    }
}
