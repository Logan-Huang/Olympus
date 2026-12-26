package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A bare spruce scout can run north, then east around the end of a wall.
 * Once the four ordinary pursuers are present the scene only observes. */
public final class CrowdBreakProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(216, SiteStage.FLOOR, 216);
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private final List<Zombie> pack = new ArrayList<>();
    private final double[] initialZ = new double[4];
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private MaterialTrip trip;
    private Combat fighter;
    private Vec3 from, previous;
    private Zombie last, lost;
    private int ticks, staged, age, leave, obscured, otherSeen, fresh, sameAgain, resumed, changes;
    private int followers, away, blows, counters, wounds, safe, separated, pursuit, longest, chased;
    private double advance, most, gain;
    private float low = 20;

    @Override public int limit() { return 1_500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
            return false;
        }
        if (staged == 0) {
            p = SiteStage.player(server, scout);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            // Three-wide approach. No ledge or drop. The only exit follows the trip's east bearing.
            for (int x = -2; x <= 24; x++) for (int z = -6; z <= 8; z++) {
                if (x >= -1 && x <= 1 && z >= -5 && z <= 7 || x >= 2 && z >= -5 && z <= -2) continue;
                for (int y = 0; y < 3; y++) level.setBlock(START.offset(x, y, z), Blocks.STONE.defaultBlockState(), 2);
            }
            SiteStage.put(p, START);
            check(p.getInventory().isEmpty(), "Expected an empty scout");
            staged = ticks;
            return false;
        }
        if (trip == null) {
            if (ticks - staged < 20 || !p.onGround() || !level.isPositionEntityTicking(START.south(7))
                    || !level.isPositionEntityTicking(START.north(4).east(24))) return false;
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 46, START, START.offset(1, 1, 1),
                    15 ^ (1 << Direction.EAST.get2DDataValue()));
            tasks.start(scout, p, job, trip, ignored -> {});
            return false;
        }
        if (pack.isEmpty()) {
            if ((int) field(MaterialTrip.class, trip, "ticks") == 0) return false;
            check(tasks.assigned(scout, trip) && !trip.homebound() && Survival.allowed(scout, p) && p.onGround()
                    && p.blockPosition().equals(START) && p.getHealth() == 20 && p.getInventory().isEmpty()
                    && p.getArmorValue() == 0 && p.getOffhandItem().isEmpty(), "Missing active bare scout");
            AgentManager manager = field(Olympus.class, null, "manager");
            Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
            Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
            var state = states.get(scout);
            check(state != null, "Missing scout reflexes");
            fighter = field(state.getClass(), state, "fighter");
            from = previous = p.position();
            // The closest starts on the inside of the turn. The other file has a longer sight line.
            add(.45, 3.9);
            add(-1, 4.35);
            add(.95, 5.45);
            add(-.55, 5.9);
            ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
                if (blocked || taken <= 0) return;
                if (entity == p && pack.contains(source.getDirectEntity())) wounds++;
                if (source.getDirectEntity() == p && entity instanceof Zombie z && pack.contains(z)) {
                    blows++;
                    if (leave > 0 && p.isWithinAttackRange(p.getMainHandItem(), z.getBoundingBox(), 0)) counters++;
                }
            });
            Olympus.LOG.info("CROWD_START at={} task={} visible={}", from, trip.detail(), pack.stream().map(Zombie::getId).toList());
            return false;
        }
        return observe();
    }

    private void add(double x, double z) {
        var mob = EntityTypes.ZOMBIE.create(p.level(), EntitySpawnReason.EVENT);
        check(mob != null, "No zombie");
        mob.getRandom().setSeed(1500 + pack.size());
        mob.snapTo(Vec3.atBottomCenterOf(START).add(x, 0, z), 180, 0);
        mob.setTarget(p);
        check(!mob.isBaby() && !mob.isNoAi() && p.level().addFreshEntity(mob) && p.hasLineOfSight(mob)
                && mob.hasLineOfSight(p) && p.distanceTo(mob) < 8, "Missing crowded approach");
        initialZ[pack.size()] = mob.getZ();
        pack.add(mob);
    }

    private boolean observe() {
        age++;
        low = Math.min(low, p.getHealth());
        boolean same = tasks.current(scout, job) && tasks.job(scout) == trip;
        boolean paused = same && !tasks.assigned(scout, trip);
        Zombie target = field(Combat.class, fighter, "target");
        String plan = field(Combat.class, fighter, "plan").toString();
        int crowd = field(Combat.class, fighter, "crowd");
        if (target != last && ++changes <= 12)
            Olympus.LOG.info("CROWD_TARGET age={} id={} plan={} crowd={} paused={} at={} hp={}",
                    age, target == null ? -1 : target.getId(), plan, crowd, paused, p.position(), p.getHealth());
        if (leave == 0 && paused && plan.equals("LEAVE") && crowd >= 4 && pack.contains(target)
                && (boolean) field(Combat.class, fighter, "busy")) {
            leave = age;
            Olympus.LOG.info("CROWD_LEAVE age={} id={} gap={} at={}", age, target.getId(), p.distanceTo(target), p.position());
        }
        if (leave > 0 && lost == null && last != null && target != last && last.isAlive() && !p.hasLineOfSight(last)) {
            lost = last;
            obscured = age;
            Olympus.LOG.info("CROWD_LOST age={} id={} gap={} at={}", age, lost.getId(), p.distanceTo(lost), p.position());
        }
        last = target;
        if (leave > 0 && same && !paused && resumed == 0) resumed = age;
        double gap = Double.POSITIVE_INFINITY;
        int advancing = 0;
        for (int i = 0; i < pack.size(); i++) {
            var z = pack.get(i);
            if (!z.isAlive()) continue;
            if (initialZ[i] - z.getZ() >= 1) advancing++;
            gap = Math.min(gap, p.distanceTo(z));
            if (lost != null && z != lost && otherSeen == 0 && separated == 0 && p.distanceTo(z) < 13 && p.hasLineOfSight(z))
                otherSeen = age;
        }
        followers = Math.max(followers, advancing);
        boolean seen = target != null && target.isAlive() && p.hasLineOfSight(target);
        if (lost != null && seen && separated == 0) {
            if (target == lost && sameAgain == 0) sameAgain = age;
            if (target != lost && fresh == 0) {
                fresh = age;
                Olympus.LOG.info("CROWD_FRESH age={} id={} plan={} gap={} closest={}", age, target.getId(), plan, p.distanceTo(target), gap);
            }
        }
        var step = p.position().subtract(previous).horizontal();
        previous = p.position();
        double yaw = Math.toRadians(p.getYRot());
        var keys = new Vec3(p.xxa, 0, p.zza).yRot((float) -yaw);
        if (leave > 0 && paused && keys.x - keys.z > .3 && step.x - step.z > .04) away++;
        gain = Math.max(gain, p.position().subtract(from).horizontalDistance());
        // Neither an approaching zombie, a reachable counter, a knockback nor the job's own walk
        // counts as pursuit. Require repeated combat inputs AND physical advance toward the target.
        boolean chase = lost != null && separated == 0 && paused && seen && gap > 4 && p.hurtTime == 0
                && !p.isWithinAttackRange(p.getMainHandItem(), target.getBoundingBox(), 0)
                && (plan.equals("BARE") || plan.equals("FIGHT"));
        var toward = chase ? target.position().subtract(p.position()).horizontal().normalize() : Vec3.ZERO;
        if (chase && keys.dot(toward) > .4 && step.dot(toward) > .04) {
            longest = Math.max(longest, ++pursuit);
            advance += step.dot(toward);
            most = Math.max(most, advance);
            if (chased == 0 && pursuit >= 8 && advance >= 1.5) {
                chased = age;
                Olympus.LOG.info("CROWD_PURSUIT age={} id={} plan={} advance={} gap={}", age, target.getId(), plan, advance, gap);
            }
        } else {
            pursuit = 0;
            advance = 0;
        }
        safe = lost != null && Double.isFinite(gap) && gap > 13 && target == null && p.onGround()
                && p.getX() - from.x >= 6 ? safe + 1 : 0;
        if (safe >= 8 && separated == 0) separated = age;
        boolean dry = p.getY() >= START.getY() && !p.isInLiquid() && !p.isOnFire();
        if (age < 400 && same && p.isAlive() && dry && (separated == 0 || age - obscured < 40)) return false;
        Olympus.LOG.info("CROWD_RESULT age={} followers={} leave={} lost={} alternate={} fresh={} sameAgain={} away={} gain={} "
                        + "pursuit={} advance={} chased={} hits={} counters={} wounds={} minHp={} closest={} separated={} resumed={} at={}",
                age, followers, leave, obscured, otherSeen, fresh, sameAgain, away, gain, longest, most, chased, blows, counters, wounds, low,
                gap, separated, resumed, p.position());
        check(leave > 0 && followers >= 2 && away >= 3 && gain >= 2, "Missing active crowd retreat");
        check(lost != null && otherSeen > 0, "Missing sight loss or exposure to a second zombie");
        check(chased == 0, "Sustained pursuit before safe separation");
        check(same && dry && p.isAlive() && separated > 0, "No safe exit with the original job");
        return true;
    }
}
