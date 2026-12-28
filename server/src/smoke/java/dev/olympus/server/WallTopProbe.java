package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One pane is missing under the front windows of the finished lodge, and anybody in the yard could lay it. The only one who has a pane stands five blocks up on the
 * sill before an upper window: four places in a row, glass behind them, the eave overhead and the yard in front. No way leads down on foot, and there is no earth in
 * the pack. In {@code alone} nobody is about. In {@code mate} one of the crew waits right below, and in {@code row} four of them do, one below each place of the sill. In
 * {@code busy} there are twelve more with nothing to do, so that the turns to look for a place are shared as in a large crew. At four lodges of the 26th somebody stood up
 * there for 200 to 400 ticks with what the others waited for.
 * In {@code fallen} it is somebody with the last stairs of the front eave, who comes down four blocks through the gap for a log of the beam onto that sill, and the gap
 * closes behind. Two stairs are due right above. At a lodge of the 26th the same fall took 427 ticks, but there they waited for the next course and began no way round.
 * The other cases never showed a fault with a crew that knows its house, and hold what works.
 * {@code -PlabReport=true} only prints the lines.
 */
public final class WallTopProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 13, SETTLE = 60, SOON = 200, BUDGET = 1_500;
    /** The pane, and the feet of the one who has it. */
    private static final BlockPos PANE = new BlockPos(9, 2, 1), SILL = new BlockPos(5, 5, 1);
    /** The stairs that are due in {@code fallen}, the gap in the beam and the roof, and where the fall begins. */
    private static final List<BlockPos> STAIRS = List.of(new BlockPos(2, 7, 0), new BlockPos(3, 7, 0)), GAP = List.of(new BlockPos(4, 7, 1), new BlockPos(4, 8, 1));
    private static final BlockPos ROOF = new BlockPos(4, 9, 1);
    /** A step off the sill costs two of twenty health. */
    private static final float STEP = 2;
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "alone,mate,row,busy,fallen,alone,mate,row,busy,fallen,alone,mate,row,busy,fallen").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");

    private final List<Agent> crew = new ArrayList<>();
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, age, played, downAt;
    private float landed;
    private boolean open, toured;

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(server, command);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        // Whoever has built the walls has seen the rooms and the yard. The crew has no sight of anything before its first tick.
        if (!toured && ClickAudit.get(build, "sight") instanceof SchematicSight sight) {
            for (var at : BlockPos.betweenClosed(origin.offset(-3, -1, -3), origin.offset(28, 13, 16))) sight.learn(at);
            toured = true;
        }
        var holder = SiteStage.player(server, crew.getFirst());
        if (now == 0 && fallen()) SiteStage.put(holder, origin.offset(ROOF));
        if (open && holder.onGround() && holder.getBlockY() == origin.getY() + SILL.getY()) {
            // A mate lays the log and the boards over it.
            var whole = new LinkedHashMap<>(TwinPlans.lodge().blocks());
            whole.keySet().retainAll(GAP);
            SiteStage.stand(server.overworld(), origin, whole);
            landed = holder.getHealth();
            open = false;
        }
        if (downAt < 0 && holder.onGround() && holder.getBlockY() <= origin.getY() + 1) downAt = now;
        boolean laid = due().stream().noneMatch(at -> server.overworld().getBlockState(origin.offset(at)).isAir());
        if (!laid && now < BUDGET) {
            if (now % 100 == 0) LOG.info("LAB_PROGRESS case={} ticks={} holder={} doing=\"{}\" below={}", scene(), now, holder.blockPosition().subtract(origin).toShortString(),
                    tasks.state(crew.getFirst()), here().stream().skip(1).limit(4).map(agent -> SiteStage.player(server, agent).blockPosition().subtract(origin).toShortString()).toList());
            return false;
        }
        LOG.info("LAB_RESULT wall-top case={} laid={} ticks={} down={} health={} status=\"{}\"", scene(), laid, now, downAt, holder.getHealth(), build.status());
        if (!REPORT) {
            // Two stairs under the eave take a pillar more than one pane. There it counts when somebody is off the sill.
            SiteStage.check(laid && (fallen() ? downAt >= 0 && downAt <= SOON : now <= SOON), scene() + ": laid after " + now + ", down after " + downAt);
            SiteStage.check(holder.getHealth() >= landed - STEP, scene() + ": health " + holder.getHealth() + " after " + landed);
        }
        for (var agent : here()) tasks.cancel(agent, SiteStage.player(server, agent));
        build = null;
        age = 0;
        return ++played >= CASES.size();
    }

    private String scene() { return CASES.get(played); }
    private boolean fallen() { return scene().equals("fallen"); }
    private List<BlockPos> due() { return fallen() ? STAIRS : List.of(PANE); }
    private List<Agent> here() { return crew.subList(0, switch (scene()) { case "alone" -> 1; case "mate", "fallen" -> 2; case "row" -> 5; default -> CREW; }); }

    private void stage(MinecraftServer server, Consumer<String> command) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        origin = new BlockPos(64 * played, SiteStage.FLOOR, SiteStage.shift);
        downAt = -1;
        toured = false;
        landed = 20;
        var level = server.overworld();
        var standing = new LinkedHashMap<>(TwinPlans.lodge().blocks());
        due().forEach(standing::remove);
        if (open = fallen()) GAP.forEach(standing::remove);
        for (int x = -16; x <= 48; x += 16) for (int z = -16; z <= 32; z += 16) level.getChunk((origin.getX() + x) >> 4, (origin.getZ() + z) >> 4);
        SiteStage.stand(level, origin, standing);
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            SiteStage.kit(p, i == 0 ? Map.of("stone_axe", 1, "stone_shovel", 1, "bread", 8, fallen() ? "spruce_stairs" : "glass", fallen() ? 4 : 1) : Map.of("stone_axe", 1, "bread", 8));
            // One below each place of the sill, the first of them right below the holder. The others in the yard, and whoever is not in this case far off.
            SiteStage.put(p, origin.offset(i == 0 ? SILL : i >= here().size() ? new BlockPos(3 * i, 0, 40) : i <= 4 && !fallen() ? new BlockPos(List.of(5, 4, 3, 6).get(i - 1), 0, 0)
                    : new BlockPos(2 * i - 6, 0, -5)));
        }
    }

    private void order(MinecraftServer server) {
        build = new SchematicBuild(SiteStage.plan(server, TwinPlans.lodge()), origin, here(), tasks, new SchematicArchive(Path.of("wall-top-" + played + ".json")),
                SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : here()) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }
}
