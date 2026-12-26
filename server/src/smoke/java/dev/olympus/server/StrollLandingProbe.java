package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** A stalled job asks for a distant bearing but sends no inputs. Tasks and HoleWatch
 * must earn both flat-ground exits, including the history used for the second. */
public final class StrollLandingProbe implements SiteLab, Skill {
    private static final BlockPos START = new BlockPos(274, SiteStage.FLOOR, 101);
    private static final Vec3 GOAL = Vec3.atBottomCenterOf(START.east(40));
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private HoleExit active;
    private BlockPos landing = START;
    private Vec3 previous;
    private int age, mined, used, exits, resumes;
    private boolean completed;

    @Override public int limit() { return 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn " + agent.alias());
            return false;
        }
        if (age == 0 && !SiteStage.here(server, List.of(agent))) return false;
        var p = SiteStage.player(server, agent);
        if (++age == 1) {
            server.tickRateManager().setTickRate(100);
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of());
        }
        if (age < 30) return false;
        check(p != null && Survival.allowed(agent, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && p.onGround() && !p.isInLiquid() && p.getY() == START.getY() && p.getInventory().isEmpty(),
                "Lost healthy dry empty-handed footing at " + age);
        if (age == 30) {
            check(p.blockPosition().equals(START), "Wrong initial footing");
            mined = HoleProbe.mined(p);
            used = HoleProbe.used(p);
            tasks.start(agent, p, id, this, result -> completed = true);
        }
        check(!completed && tasks.current(agent, id) && tasks.assigned(agent, this), "Stalled job replaced or credited");
        check(previous == null || p.position().distanceToSqr(previous) < .25, "Discontinuous movement");
        previous = p.position();
        check(age < 1200 && !tasks.shutIn(p), "No exit at " + p.blockPosition() + " after " + exits + " strolls");
        if (resumes < 2) return false;
        check(HoleProbe.mined(p) == mined && HoleProbe.used(p) == used, "Mined or placed a block");
        Olympus.LOG.info("LAB_STROLL_PASS tick={} agent={} exits={} at={} gained=0", age, agent.alias(), exits, landing.toShortString());
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        check(active == null, "Recovery gave up before the displaced callback");
        resumes = exits;
        HoleWatch.wants(p, GOAL);
        return Outcome.RUNNING;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        check(active == null && p.blockPosition().equals(landing) && HoleExit.look(p).room(),
                "Expected an open-ground retry at " + landing + ", got " + p.blockPosition());
        Map<UUID, ?> bodies = field(HoleWatch.class, null, "BODIES");
        var body = bodies.get(agent.id());
        active = field(body.getClass(), body, "exit");
        check(active != null && (boolean) field(HoleExit.class, active, "stroll"), "Expected a free stroll");
        Map<BlockPos, Integer> costs = field(HoleExit.class, active, "disliked");
        check(exits == 0 ? costs.isEmpty() : costs.equals(Map.of(landing, HolePlan.REFUSED)),
                "Wrong prior exit costs " + costs);
        Olympus.LOG.info("LAB_STROLL_START tick={} from={} priorCost={}", age, landing.toShortString(), costs.getOrDefault(landing, 0));
        return true;
    }

    @Override public boolean displaced(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        check(active != null && landing.equals(active.start()) && feet.equals(active.exit())
                && active.cuts() == 0 && active.placed() == 0 && feet.getX() - landing.getX() >= 4,
                "No physical eastward stroll from " + landing + " to " + feet);
        landing = feet.immutable();
        active = null;
        exits++;
        return true;
    }

    @Override public String detail() { return "waiting for eastward travel"; }
    @Override public void stop(EntityPlayerMPFake p) {}
}
