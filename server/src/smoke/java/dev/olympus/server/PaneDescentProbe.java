package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** The four-glass holder can work at the bench but cannot scout. The other two glass are outside the yard. */
public final class PaneDescentProbe implements SiteLab {
    private static final Agent MAKER = new Agent("Atlas", "Atlas"), DONOR = new Agent("Hermes", "Hermes");
    private static final List<Agent> PAIR = List.of(MAKER, DONOR);
    private static final BlockPos ORIGIN = new BlockPos(120, SiteStage.FLOOR + 2, 88);
    private static final BlockPos START = ORIGIN.east().north(2), BENCH = START.east(2);
    private static final String PANE = "minecraft:glass_pane";
    private static final String EXIT = "climbing down to fetch glass_pane";
    private Tasks tasks;
    private SchematicBuild site;
    private Skill donorJob;
    private int ticks, start, age, routes, noChildLabel, descent, returns, paused;
    private boolean following, below, seenApron;

    @Override public int limit() { return 2_400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            PAIR.forEach(a -> command.accept("spawn " + a.alias()));
            return false;
        }
        if (tasks == null) {
            if (!SiteStage.here(server, PAIR)) return false;
            tasks = StockProbe.tasks();
            for (var a : PAIR) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 160));
            stage(server);
            start = ticks + 30;
        }
        if (ticks < start) return false;
        var maker = player(server, MAKER);
        var donor = player(server, DONOR);
        if (site == null) {
            check(maker.blockPosition().equals(START) && Farm.ready(maker)
                    && BENCH.equals(Workshop.withinReach(maker, Blocks.CRAFTING_TABLE, at -> true)), "Bench out of reach");
            var plan = SiteStage.plan(server, new SchematicProbe.Spec("Pane-descent", 3, 1, 3, Map.of(
                    BlockPos.ZERO, PANE, new BlockPos(2, 0, 0), PANE,
                    new BlockPos(0, 0, 2), PANE, new BlockPos(2, 0, 2), PANE)));
            site = new SchematicBuild(plan, ORIGIN, PAIR, tasks, new SchematicArchive(Path.of("pane-descent.json")),
                    SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(site, site.area());
            tasks.start(MAKER, maker, UUID.randomUUID(), site.member(MAKER), site::finished);
            donorJob = site.member(DONOR);
            tasks.start(DONOR, donor, UUID.randomUUID(), donorJob, site::finished);
        }
        age++;
        if (tasks.job(DONOR) == donorJob && !tasks.assigned(DONOR, donorJob)) paused++;
        check(maker.isAlive() && donor.isAlive() && maker.getHealth() > 6 && !SchematicSupply.fieldReady(maker)
                && donor.getHealth() <= 6 && site.away(donor.blockPosition()) > CrewStock.YARD, "Changed crew eligibility");
        check(maker.getInventory().countItem(Items.GLASS) == 4 && donor.getInventory().countItem(Items.GLASS) == 2
                && maker.getStats().getValue(Stats.ITEM_PICKED_UP, Items.GLASS) == 0
                && donor.getStats().getValue(Stats.ITEM_DROPPED, Items.GLASS) == 0, "Changed split stock");
        check(site.scouting().isEmpty() && site.verified() == 0 && site.stats().paid() == 0
                && tasks.claims().loads.holding(SiteKiln.cell(ORIGIN), "glass") == 0, "Unexpected supply or credit");
        var action = site.actions().getFirst();
        boolean route = action.contains("[follow] " + EXIT);
        if (route && !following) {
            routes++;
            Olympus.LOG.info("PANE_DESCENT start age={} actions={}", age, site.actions());
        }
        following = route;
        if (action.contains("[-] " + EXIT)) noChildLabel++;
        if (!seenApron && site.stats().ticks() > 0 && age % 20 == 0)
            seenApron = site.standable(maker, START.north(3).below(2));
        if (maker.onGround()) {
            if (route && !below && maker.getBlockY() < START.getY()) {
                below = true;
                descent++;
            } else if (below && maker.getBlockY() >= START.getY()) {
                below = false;
                returns++;
            }
        }
        if (age < 800) return false;
        var stats = site.stats();
        Olympus.LOG.info("LAB_RESULT pane-descent age={} turns={} paused={} seenApron={} routes={} descents={} returns={} noChildLabel={} fetch={} waits={} actions={}",
                age, stats.ticks(), paused, seenApron, routes, descent, returns, noChildLabel, stats.spent(SiteStats.Use.FETCH), stats.waits(4), site.actions());
        check(paused >= 600 && stats.ticks() >= 600 && (seenApron || routes > 0)
                && site.due().equals(Map.of("glass_pane", 4)), "Control not exercised");
        check(Boolean.getBoolean("olympus.test.labReport") || descent == 0, "Descended for panes with no payable supply step");
        return true;
    }

    /** The bank steps down twice between the open floor and the workshop apron. No sand, fuel or furnace. */
    private void stage(MinecraftServer server) {
        server.overworld().getChunkAt(ORIGIN);
        for (int depth = 1; depth <= 2; depth++) {
            int radius = depth + 2;
            var middle = ORIGIN.east().south().below(depth);
            for (var at : BlockPos.betweenClosed(middle.offset(-radius, 0, -radius), middle.offset(radius, 0, radius)))
                server.overworld().setBlock(at, Blocks.STONE.defaultBlockState(), 2);
        }
        server.overworld().setBlockAndUpdate(BENCH, Blocks.CRAFTING_TABLE.defaultBlockState());
        for (var a : PAIR) {
            var p = player(server, a);
            SiteStage.kit(p, Map.of("glass", a == MAKER ? 4 : 2));
            SiteStage.put(p, a == MAKER ? START : ORIGIN.west(27).below(2));
            p.setHealth(a == MAKER ? 8 : 4);
            p.getFoodData().setFoodLevel(14);
            p.getFoodData().setSaturation(0);
        }
    }
}
