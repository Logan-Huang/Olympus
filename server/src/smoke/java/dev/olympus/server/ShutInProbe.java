package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.DoorBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Three boards are missing on a wall, and the one who carries them stands in the room of a finished house beside the site. At the lodge s09-idle-five bot22 went
 * in by a door that stood open, it was shut later, and 1,236 of 1,240 blocks stood for the rest of the run. In the case {@code shut} the door is shut and the
 * way out is asked for. In the case {@code open} the holder stands outside by the furnaces and the door is open: the way to the wall leads round the house. The mate
 * has no wood, and nothing in this scene grows any.
 * {@code :server:smokeSiteLab -PsiteLab=ShutInProbe}, {@code -PlabCase=shut,open} for some, {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class ShutInProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String[] CASES = System.getProperty("olympus.test.labCase", "shut,shut,shut,open,open,open,open").split(",");
    private static final int BUDGET = 1600, WIDE = 7, LONG = 14;
    /** Where the holder starts, from the lower half of the door. The door looks west, and the wall lies seven blocks south of it. */
    private static final int[][] INSIDE = {{3, 1}, {1, 0}, {5, -2}}, OUTSIDE = {{-4, -2}, {-3, 0}, {-6, -1}, {-2, 1}};

    private final Agent holder = new Agent("Atlas", "Atlas"), mate = new Agent("Hermes", "Hermes");
    private final List<String> wrong = new ArrayList<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, turn, settle, age, inside, out;

    @Override public int limit() { return CASES.length * (BUDGET + 200) + 3000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var agent : List.of(holder, mate)) command.accept("spawn " + agent.alias());
            return false;
        }
        if (Stream.of(holder, mate).anyMatch(agent -> SiteStage.player(server, agent) == null)) return false;
        if (settle == 0 && turn == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            List.of(holder, mate).forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        }
        if (build == null) {
            if (settle++ == 0) stage(server);
            if (settle < 60) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(wall(recipes), site(), List.of(holder, mate), tasks, new SchematicArchive(Path.of("shut-in-" + turn + ".json")), recipes, null);
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            for (var agent : List.of(mate, holder)) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
            age = inside = 0;
            out = -1;
            return false;
        }
        age++;
        var p = SiteStage.player(server, holder);
        for (var agent : List.of(holder, mate)) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
        var at = p.blockPosition().subtract(house());
        if (at.getX() > 0 && at.getX() < WIDE - 1 && at.getZ() > 0 && at.getZ() < WIDE - 1) inside++;
        else if (out < 0) out = age;
        if (age % 200 == 0) LOG.info("LAB_PROGRESS turn={} age={} done={}/{} at={} {}", turn, age, build.verified(), build.total(),
                p.blockPosition().subtract(door()).toShortString(), Stream.of(holder, mate).map(tasks::state).toList());
        boolean over = build.verified() >= build.total();
        if (!over && age < BUDGET) return false;
        boolean open = server.overworld().getBlockState(door()).getValue(DoorBlock.OPEN);
        LOG.info("LAB_RESULT shut-in turn={} case={} finished={} ticks={} out={} inside={} door={} done={}/{}", turn, CASES[turn], over, age, out, inside,
                open ? "open" : "shut", build.verified(), build.total());
        // Whoever opens a door shuts it. One that somebody else has left open is none of theirs.
        if (!over || (shut() ? open : inside > 0)) wrong.add(CASES[turn] + " " + turn + " finished=" + over + " inside=" + inside + " open=" + open);
        for (var agent : List.of(holder, mate)) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.length) return false;
        SiteStage.check(REPORT || wrong.isEmpty(), "Shut in: " + wrong);
        return true;
    }

    private boolean shut() { return CASES[turn].equals("shut"); }
    private BlockPos house() { return new BlockPos(200 + 200 * turn, SiteStage.FLOOR - 1, 200 + SiteStage.shift); }
    private BlockPos door() { return house().offset(0, 1, 3); }
    private BlockPos site() { return house().offset(-4, 1, WIDE + 3); }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        var room = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < WIDE; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < WIDE; z++) {
            boolean edge = x == 0 || z == 0 || x == WIDE - 1 || z == WIDE - 1;
            if ((edge || y == 0 || y == 4) && !(x == 0 && z == 3 && (y == 1 || y == 2))) room.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        for (var half : List.of("lower", "upper")) room.put(new BlockPos(0, half.equals("lower") ? 1 : 2, 3),
                "minecraft:oak_door[facing=east,half=" + half + ",hinge=left,open=" + !shut() + ",powered=false]");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("Room-" + turn, WIDE, 5, WIDE, room));
        SiteStage.stand(server.overworld(), house(), room);
        var all = new BitSet();
        all.set(0, plan.targets.size());
        HomeStoreProbe.archive().record(new SchematicArchive.Site(plan.fingerprint, plan.name, house().getX(), house().getY(), house().getZ(), WIDE, 5, WIDE,
                plan.targets.size(), SchematicArchive.encode(all), List.of(), true, false));
        // The lower row of the wall stands. The three boards on top of it are what the house waits for.
        var row = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < LONG; x++) row.put(new BlockPos(x, 0, 0), "minecraft:cobblestone");
        SiteStage.stand(server.overworld(), site(), row);
        var from = shut() ? INSIDE[turn % INSIDE.length] : OUTSIDE[turn % OUTSIDE.length];
        SiteStage.kit(SiteStage.player(server, holder), Map.of("oak_planks", 3));
        SiteStage.put(SiteStage.player(server, holder), door().offset(from[0], 0, from[1]));
        SiteStage.kit(SiteStage.player(server, mate), Map.of("cobblestone", 8));
        SiteStage.put(SiteStage.player(server, mate), site().offset(2, 0, 4));
    }

    private static SchematicPlan wall(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[2 * LONG];
        for (int x = 0; x < LONG; x++) cells[x] = 1;
        for (int x = LONG - 3; x < LONG; x++) cells[LONG + x] = 2;
        var model = new SchematicFile.Model("schem", LONG, 2, 1, List.of("minecraft:air", "minecraft:cobblestone", "minecraft:oak_planks"), cells, LONG + 3, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("shut-in", model, recipes, Map.of());
    }
}
