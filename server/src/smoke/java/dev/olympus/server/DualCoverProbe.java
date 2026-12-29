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

/** Disposable withdrawal diagnostic. Start at the two-shooter decision, without reenacting earlier damage.
 * The bank is hypothetical. -PlabCase=open omits only the four blocks of the lateral wall. */
public final class DualCoverProbe implements SiteLab {
    private static final boolean OPEN = "open".equals(System.getProperty("olympus.test.labCase"));
    private static final BlockPos FOOT = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos SIDE = FOOT.west(2);
    private static final float HP = 6.84255f;
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private Gather timber;
    private Object state;
    private Combat fighter;
    private ArcherWatch watch;
    private RangedCover cover;
    private final Skeleton[] archers = new Skeleton[2];
    private final int[] shots = new int[2], wounds = new int[2];
    private int ticks, staged, contact, drew, counters, otherHits, crossfire, exposedShots, readyTicks;
    private int lastArrow = -1, death;
    private int paused, stoppedAt, resumed, two, runs, blocked, leaves, renewals, resets, changes;
    private int previousRun, previousRetry, previousLeave, previousBalked, previousScan, previousIndex;
    private UUID previousSource;
    private int scans, cursorSteps, coverTicks, evadeTicks, fallbackTicks, wallGoal, behindWall;
    private int firstBreak, regained, longest, streak, safe;
    private float low = HP;

    @Override public int limit() { return 1_000; }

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
            p = SiteStage.player(server, scout);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, FOOT);
            staged = ticks;
        } else if (timber == null) {
            check(ticks - staged < 500, "Bank never became ready");
            if (ticks - staged < 20 || !p.onGround() || !level.isPositionEntityTicking(FOOT.south(14))
                    || !level.isPositionEntityTicking(FOOT.north(5))) return false;
            // No direct uphill step. Both shoulders rise one block at a time beyond the broken lip.
            for (int x = -5; x <= 5; x++) for (int z = 1; z <= 5; z++) {
                int height = z >= 4 ? 3 : z >= 2 || Math.abs(x) < 4 ? 2 : 1;
                for (int y = 0; y < height; y++)
                    level.setBlock(FOOT.offset(x, y, -z), Blocks.STONE.defaultBlockState(), 2);
            }
            if (!OPEN) for (int x = 2; x <= 3; x++) for (int y = 0; y <= 1; y++)
                level.setBlock(FOOT.offset(-x, y, 1), Blocks.STONE.defaultBlockState(), 2);
            SiteStage.kit(p, Map.of("wooden_axe", 1));
            p.getFoodData().setFoodLevel(17);
            p.setHealth(HP);
            // This is the interruptible search within the expedition. A fresh departure refuses low HP.
            timber = new Gather(tasks.claims(), 46, null, 24).ofWood("spruce").forCrew();
            tasks.start(scout, p, job, timber, result -> Olympus.LOG.info("DUAL_TASK result={}", result.status()));
        } else if (contact == 0) {
            check(ticks - staged < 550 && tasks.assigned(scout, timber), "No active timber scan");
            if (workTicks() > 0) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private int workTicks() { return field(Gather.class, timber, "ticks"); }

    private void encounter() {
        check(FOOT.equals(p.blockPosition()) && p.onGround() && p.getHealth() == HP && p.getArmorValue() == 0
                && p.getOffhandItem().isEmpty() && Armory.armed(p) && p.getInventory().countItem(Items.WOODEN_AXE) == 1,
                "Wrong scout or stance at contact");
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(scout);
        check(state != null, "No scout reflexes");
        fighter = field(state.getClass(), state, "fighter");
        watch = field(Combat.class, fighter, "watch");
        cover = field(state.getClass(), state, "cover");
        var terrain = new NavigationTerrain(p);
        for (int n = 1; n <= 2; n++) {
            var pos = FOOT.west(n);
            var step = terrain.at(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            check(step.usable() && step.level(p.getY()) && Protection.canWalk(p, pos), "No lateral path " + n);
        }
        var wall = SIDE.south();
        if (!OPEN) check(Sight.sees(p, wall) && Sight.sees(p, wall.above()), "Wall not witnessed from work");
        var eye = Vec3.atBottomCenterOf(SIDE).add(0, p.getEyeY() - p.getY(), 0);
        contact = ticks;
        for (int i = 0; i < 2; i++) {
            var mob = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
            check(mob != null, "Missing archer");
            archers[i] = mob;
            mob.getRandom().setSeed(21 + i);
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            mob.snapTo(Vec3.atBottomCenterOf(FOOT).add(i == 0 ? 1 : -1, 0, 11 + 2 * i), 180, 0);
            mob.setYHeadRot(180);
            check(!mob.isNoAi() && p.level().noCollision(mob) && p.level().isPositionEntityTicking(mob.blockPosition())
                    && p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p), "No firing line " + i);
            var front = CoverGeometry.wall(mob.getX() - eye.x, mob.getZ() - eye.z);
            check(front != null && SIDE.offset(front.x(), 0, front.z()).equals(wall)
                    && lateral(eye, mob) == !OPEN, "Wrong shelter geometry " + i);
            mob.setTarget(p);
        }
        // No more setup or writes. Count actual projectiles and damage, including shots between shooters.
        listen();
        Olympus.LOG.info("DUAL_START open={} at={} side={} work={} hp={} gaps={},{}",
                OPEN, p.position(), SIDE, timber.detail(), p.getHealth(), p.distanceTo(archers[0]), p.distanceTo(archers[1]));
    }

    private boolean lateral(Vec3 eye, Skeleton mob) {
        var ray = p.level().clip(new ClipContext(eye, mob.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (ray.getType() != HitResult.Type.BLOCK) return false;
        var at = ray.getBlockPos();
        return at.getZ() == SIDE.getZ() + 1 && (at.getX() == SIDE.getX() || at.getX() == SIDE.getX() - 1);
    }

    private void listen() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof AbstractArrow arrow)
                for (int i = 0; i < 2; i++) if (arrow.getOwner() == archers[i]) shots[i]++;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blockedHit) -> {
            if (blockedHit || taken <= 0) return;
            for (int i = 0; i < 2; i++) {
                var mob = archers[i];
                if (source.getEntity() == mob && source.getDirectEntity() instanceof AbstractArrow arrow) {
                    if (entity == archers[1 - i]) crossfire++;
                    if (entity == p) wound(i, arrow);
                }
                if (entity == mob && source.getDirectEntity() == p) {
                    var hand = p.getMainHandItem();
                    if (hand.is(Items.WOODEN_AXE) && p.isWithinAttackRange(hand, mob.getBoundingBox(), 0)) counters++;
                    else otherHits++;
                }
            }
        });
        // A lethal arrow may have no AFTER_DAMAGE event. Keep the original player even if it respawns.
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity != p) return;
            death = ticks - contact;
            if (source.getDirectEntity() instanceof AbstractArrow arrow)
                for (int i = 0; i < 2; i++) if (source.getEntity() == archers[i]) wound(i, arrow);
            Olympus.LOG.info("DUAL_DEATH age={} cause={} at={}", death, source.getMsgId(), p.position());
        });
    }

    private void wound(int i, AbstractArrow arrow) {
        if (lastArrow == arrow.getId()) return;
        lastArrow = arrow.getId();
        wounds[i]++;
        if (counters == 0) exposedShots++;
        Olympus.LOG.info("DUAL_ARROW age={} from={} hp={} gap={} counters={} at={}",
                ticks - contact, i, p.getHealth(), p.distanceTo(archers[i]), counters, p.position());
    }

    // Read the decisions that survived this tick. Never call destination(), takeLeave() or scan() here.
    private void decisions(int age) {
        int now = field(state.getClass(), state, "now");
        int since = field(Combat.class, fighter, "awaySince");
        int retry = field(Combat.class, fighter, "awayRetry");
        int leave = field(RangedCover.class, cover, "leavingUntil");
        int balked = field(RangedCover.class, cover, "balked");
        int scan = field(RangedCover.class, cover, "scanStarted");
        int index = field(RangedCover.class, cover, "index");
        int fallback = field(RangedCover.class, cover, "fallbackUntil");
        UUID source = field(RangedCover.class, cover, "target");
        Vec3 goal = field(RangedCover.class, cover, "goal");
        String response = field(state.getClass(), state, "response").toString();
        boolean start = since > previousRun, box = retry > previousRetry, order = leave > previousLeave;
        if (start) {
            runs++;
            if (two == 0 && watch.count() == 2 && (boolean) field(Combat.class, fighter, "busy")) two = age;
        }
        if (box) blocked++;
        if (source != null && previousSource != null && !source.equals(previousSource)) changes++;
        if (order) {
            leaves++;
            if (previousLeave > now && source != null && source.equals(previousSource)) {
                renewals++;
                if (previousBalked > balked) resets++;
            }
        }
        if (response.equals("COVER")) {
            coverTicks++;
            if (cover.leaving(now)) evadeTicks++;
            if (fallback > now) fallbackTicks++;
        }
        // The cursor can be cleared within a tick. Deltas are lower bounds, not exact ray counts.
        boolean fresh = scan > previousScan;
        if (fresh) scans++;
        cursorSteps += Math.max(0, index - (fresh ? 0 : previousIndex));
        if (wallGoal == 0 && !OPEN && !cover.leaving(now) && fallback == 0 && goal != null
                && BlockPos.containing(goal).equals(SIDE)) wallGoal = age;
        if (start || box || order || fresh || wallGoal == age || age % 40 == 0)
            Olympus.LOG.info("DUAL_STEP age={} now={} action={} seen={} run={} retry={} leave={} prior={} balked={}->{} "
                            + "scan={} cursor={} goal={} at={} hp={}", age, now, response, watch.count(), since, retry,
                    leave, previousLeave, previousBalked, balked, scan, index, goal, p.position(), p.getHealth());
        previousRun = since;
        previousRetry = retry;
        previousLeave = leave;
        previousBalked = balked;
        previousScan = scan;
        previousIndex = index;
        previousSource = source;
    }

    private boolean observe(int age) {
        low = Math.min(low, p.getHealth());
        boolean same = tasks.current(scout, job) && tasks.job(scout) == timber;
        if (same && !tasks.assigned(scout, timber) && paused == 0) {
            paused = age;
            stoppedAt = workTicks();
        }
        if (paused > 0 && same && tasks.assigned(scout, timber) && workTicks() > stoppedAt && resumed == 0) resumed = age;
        decisions(age);
        boolean hidden = true, clear = true, wall = !OPEN, ready = false;
        for (int i = 0; i < 2; i++) {
            var mob = archers[i];
            if (mob.isUsingItem() && mob.getUseItem().is(Items.BOW) || shots[i] > 0) drew |= 1 << i;
            if (!mob.isAlive() || mob.isRemoved() || !p.isAlive()) {
                hidden = wall = false;
                continue;
            }
            double gap = p.distanceTo(mob);
            boolean seen = p.hasLineOfSight(mob) || mob.hasLineOfSight(p);
            hidden &= !seen;
            clear &= !seen || gap > CombatPlan.ARCHER_RANGE;
            wall = wall && !seen && gap <= 24 && lateral(p.getEyePosition(), mob);
            var hand = p.getMainHandItem();
            ready |= hand.is(Items.WOODEN_AXE) && p.getAttackStrengthScale(0) >= .98f && mob.hurtTime == 0
                    && p.isWithinAttackRange(hand, mob.getBoundingBox(), 0) && p.hasLineOfSight(mob);
        }
        if (ready) readyTicks++;
        if (wall && behindWall == 0) behindWall = age;
        if (hidden && firstBreak == 0) firstBreak = age;
        if (!hidden && firstBreak > 0 && regained == 0 && archers[0].isAlive() && archers[1].isAlive()) regained = age;
        streak = hidden ? streak + 1 : 0;
        longest = Math.max(longest, streak);
        safe = clear && p.isAlive() && p.onGround() && !p.isInLiquid() ? safe + 1 : 0;
        if (age < 240 && same && death == 0 && p.isAlive() && (age < 100 || safe < 30 || resumed == 0)) return false;
        Olympus.LOG.info("DUAL_RESULT open={} age={} two={} runs={} blocked={} leaves={} renewals={} balkResets={} "
                        + "sourceChanges={} cover={} evade={} fallback={} scanStarts={} cursorSteps={} wallGoal={} wallBreak={} "
                        + "lost={} again={} longest={} safe={} drew={} shots={},{} wounds={},{} beforeCounter={} crossfire={} "
                        + "readyTicks={} counters={} otherHits={} hp={} low={} alive={} same={} paused={} resumed={} at={} work={}",
                OPEN, age, two, runs, blocked, leaves, renewals, resets, changes, coverTicks, evadeTicks, fallbackTicks,
                scans, cursorSteps, wallGoal, behindWall, firstBreak, regained, longest, safe, drew, shots[0], shots[1],
                wounds[0], wounds[1], exposedShots, crossfire, readyTicks, counters, otherHits, p.getHealth(), low,
                p.isAlive(), same, paused, resumed, p.position(), timber.detail());
        check(two > 0 && paused > 0 && drew == 3, "Missing two active shooters and busy retreat, see DUAL_RESULT");
        check(blocked > 0 && leaves > 0, "Missed blocked run or cover handoff, see DUAL_RESULT");
        check(same && death == 0 && low > 0 && p.isAlive() && otherHits == 0, "Death, lost work or unexplained hit, see DUAL_RESULT");
        check(safe >= 10, "No sustained separation from both shooters, see DUAL_RESULT");
        return true;
    }
}
