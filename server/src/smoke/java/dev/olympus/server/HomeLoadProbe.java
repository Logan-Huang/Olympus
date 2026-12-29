package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The way home with sand over the wooded hill of seed 2. At a house of the 29th two builders with the last sand went to and fro between 7,64,20 and 25,73,28 for 2,800 and
 * 3,700 ticks, thirty blocks from the house, and it waited for its windows. One after the other is set down on that way and walks home as somebody on a trip does.
 * {@code :server:smokeOrdinaryStudio -PsiteLab=HomeLoadProbe -PwildernessSeed=2}, with {@code -PlabCase=x,y,z;x,y,z} for other places and the last one as the goal.
 * Each has to be home within {@code -PlabTicks=900}. {@code -PlabReport=true} only prints the lines.
 */
public final class HomeLoadProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final int TIME = Integer.getInteger("olympus.test.labTicks", 900), PATIENCE = 3;

    private final Agent agent = new Agent("Atlas", "Atlas");
    private final List<BlockPos> places = new ArrayList<>();
    private final List<String> failed = new ArrayList<>();
    private final BlockPos goal;
    private int settled, waited, turn, clock = -1, tries;
    private StringBuilder trail = new StringBuilder();
    private Skill job;
    private Tasks.Completion end;

    public HomeLoadProbe() {
        for (var place : System.getProperty("olympus.test.labCase", "17,72,31;13,69,24;20,72,28;14,72,37;7,64,20;25,73,28;0,66,59").split(";")) {
            var at = place.split(",");
            places.add(new BlockPos(Integer.parseInt(at[0].trim()), Integer.parseInt(at[1].trim()), Integer.parseInt(at[2].trim())));
        }
        goal = places.removeLast();
    }

    @Override public int limit() { return places.size() * (TIME + 200) + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (waited == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn " + agent.alias());
        }
        if (waited >= 0) {
            check(++waited < 3_000, "The resident did not join");
            if (!SiteStage.here(server, List.of(agent))) return false;
            waited = -1;
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            server.tickRateManager().setTickRate(200);
            return false;
        }
        var tasks = StockProbe.tasks();
        var p = SiteStage.player(server, agent);
        check(p != null && p.isAlive(), "Lost the resident");
        var from = places.get(turn);
        if (clock < 0) {
            SiteStage.kit(p, Map.of("bread", 16, "stone_pickaxe", 1, "stone_shovel", 1, "sand", 16, "dirt", 8));
            // On the ground of that column, wherever the leaves end.
            int y = from.getY();
            while (y > from.getY() - 12 && level.getBlockState(new BlockPos(from.getX(), y - 1, from.getZ())).getCollisionShape(level, from).isEmpty()) y--;
            SiteStage.put(p, new BlockPos(from.getX(), y, from.getZ()));
            p.setHealth(20);
            p.getFoodData().setFoodLevel(20);
            clock = tries = 0;
            trail = new StringBuilder();
            if (turn == 0) for (int z = 12; z <= 62; z += 2) {
                var line = new StringBuilder();
                for (int x = -14; x <= 34; x += 2) {
                    int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                    line.append(String.format("%4d%s", ground, level.getBlockState(new BlockPos(x, ground - 1, z)).getFluidState().isEmpty() ? top > ground ? "*" : " " : "~"));
                }
                LOG.info("LAB_HILL z={}{}", z, line);
            }
        }
        // The first one waits until the country round it is there.
        if (turn == 0 && settled++ < 400) return false;
        clock++;
        if (clock < 40) return false;
        if (clock % 50 == 0) trail.append(' ').append(p.blockPosition().toShortString().replace(" ", ""));
        if (job == null || end != null) {
            if (end != null) {
                LOG.info("LAB_HOME_JOB from={} tick={} at={} {} \"{}\"", from.toShortString(), clock, p.blockPosition().toShortString(), end.status(), end.detail());
                tries++;
            }
            end = null;
            var walk = job = new Walk(goal, 2.5).timberReturn(p.blockPosition(), tasks.claims());
            tasks.start(agent, p, UUID.randomUUID(), walk, done -> { if (job == walk) end = done; });
        }
        boolean home = goal.distSqr(p.blockPosition()) <= 36;
        if (!home && clock < TIME + 40 && tries <= PATIENCE) return false;
        LOG.info("LAB_RESULT scene=home-load from={} home={} ticks={} at={} hp={} tries={} way={}", from.toShortString(), home, clock - 40, p.blockPosition().toShortString(), p.getHealth(), tries, trail);
        if (!home) failed.add(from.toShortString());
        job = null;
        end = null;
        tasks.cancel(agent, p);
        clock = -1;
        if (++turn < places.size()) return false;
        check(Boolean.getBoolean("olympus.test.labReport") || failed.isEmpty(), "Not home: " + failed);
        return true;
    }

    private static void check(boolean valid, String message) { SiteStage.check(valid, message); }
}
