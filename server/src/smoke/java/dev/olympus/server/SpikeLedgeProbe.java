package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A known fault, red so far: a ledge in the side of an ice spike beside the spawn of seed 4. The game sets new players down on it, four of 25 stood there for a whole
 * house (29th December). The ground above is two blocks high, the next cells of the ledge touch only at their corners, it goes down sixteen blocks and more, and the
 * protected spawn allows neither digging nor laying. One after the other is set down where they stood and wants to walk to a place 40 blocks away.
 * {@code :server:smokeOrdinaryStudio -PsiteLab=SpikeLedgeProbe -PwildernessSeed=4}, with {@code -PlabCase=x,y,z;x,y,z} for other places. Each has to be eight blocks
 * away within {@code -PlabTicks=1500}, with ten of twenty health at the least. {@code -PlabReport=true} only prints the lines.
 */
public final class SpikeLedgeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final int TIME = Integer.getInteger("olympus.test.labTicks", 1_500), AWAY = 8;

    private final Agent agent = new Agent("Atlas", "Atlas");
    private final List<BlockPos> places = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private int waited, turn, clock = -1;
    private Skill job;
    private Tasks.Completion end;

    public SpikeLedgeProbe() {
        for (var place : System.getProperty("olympus.test.labCase", "-113,65,4;-112,65,5;-114,65,3;-114,68,5").split(";")) {
            var at = place.split(",");
            places.add(new BlockPos(Integer.parseInt(at[0].trim()), Integer.parseInt(at[1].trim()), Integer.parseInt(at[2].trim())));
        }
    }

    @Override public int limit() { return places.size() * (TIME + 200) + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (waited == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn " + agent.alias());
        }
        if (waited >= 0) {
            SiteStage.check(++waited < 3_000, "The resident did not join");
            if (!SiteStage.here(server, List.of(agent))) return false;
            waited = -1;
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            server.tickRateManager().setTickRate(200);
            return false;
        }
        var tasks = StockProbe.tasks();
        var p = SiteStage.player(server, agent);
        SiteStage.check(p != null && p.isAlive(), "Lost the resident at " + places.get(turn));
        var from = places.get(turn);
        if (clock < 0) {
            SiteStage.kit(p, Map.of("bread", 16, "stone_pickaxe", 1));
            SiteStage.put(p, from);
            p.setHealth(20);
            p.getFoodData().setFoodLevel(20);
            for (int y = 3; y >= -16; y--) {
                var line = new StringBuilder();
                for (int z = -3; z <= 3; z++) {
                    line.append(" |");
                    for (int x = -3; x <= 3; x++) line.append(' ').append(name(level, from.offset(x, y, z)));
                }
                LOG.info("LAB_LEDGE at={} y={}{}", from.toShortString(), from.getY() + y, line);
            }
        }
        if (++clock < 40) return false;
        if (job == null || end != null) {
            if (end != null) LOG.info("LAB_LEDGE_JOB at={} tick={} {} \"{}\"", from.toShortString(), clock, end.status(), end.detail());
            end = null;
            var goal = new BlockPos(from.getX() - 40, from.getY(), from.getZ() + 30);
            var walk = job = new Walk(goal, 6).surfaceTrip(p.blockPosition());
            tasks.start(agent, p, UUID.randomUUID(), walk, done -> { if (job == walk) end = done; });
        }
        boolean out = from.distSqr(p.blockPosition()) >= AWAY * AWAY;
        if (!out && clock < TIME) return false;
        LOG.info("LAB_RESULT scene=spike-ledge from={} out={} ticks={} at={} hp={} on={}", from.toShortString(), out, clock, p.blockPosition().toShortString(), p.getHealth(),
                name(level, p.blockPosition().below()));
        if (!out || p.getHealth() < 10) failed.add(from.toShortString());
        job = null;
        end = null;
        tasks.cancel(agent, p);
        clock = -1;
        if (++turn < places.size()) return false;
        SiteStage.check(Boolean.getBoolean("olympus.test.labReport") || failed.isEmpty(), "Still up there: " + failed);
        return true;
    }

    private static String name(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.isAir() ? "." : FieldOfView.id(state).replace("minecraft:", "");
    }
}
