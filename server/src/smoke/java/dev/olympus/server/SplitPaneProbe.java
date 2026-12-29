package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** A real pane order first without a donor, then with exactly one bench batch split across two packs. */
public final class SplitPaneProbe implements SiteLab {
    private static final Agent MAKER = new Agent("Atlas", "Atlas"), DONOR = new Agent("Hermes", "Hermes");
    private static final List<Agent> PAIR = List.of(MAKER, DONOR);
    private static final BlockPos ORIGIN = new BlockPos(120, SiteStage.FLOOR, 80);
    private static final BlockPos BENCH = ORIGIN.offset(1, 0, -3);
    private static final String PANE = "minecraft:glass_pane";
    private static final SchematicProbe.Spec ORDER = new SchematicProbe.Spec("Split-pane", 3, 1, 3, Map.of(
            BlockPos.ZERO, PANE, new BlockPos(2, 0, 0), PANE,
            new BlockPos(0, 0, 2), PANE, new BlockPos(2, 0, 2), PANE));
    private Tasks tasks;
    private SchematicBuild site;
    private int ticks, start, age, sandAt, askedAt;
    private boolean pair, received, grid;

    @Override public int limit() { return 6_000; }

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
            SiteStage.kit(player(server, MAKER), Map.of("glass", 4));
            SiteStage.kit(player(server, DONOR), Map.of());
            SiteStage.put(player(server, MAKER), ORIGIN.north(2));
            SiteStage.put(player(server, DONOR), ORIGIN.north(12));
            server.overworld().setBlockAndUpdate(BENCH, Blocks.CRAFTING_TABLE.defaultBlockState());
            start = ticks + 30;
        }
        if (ticks < start) return false;
        var maker = player(server, MAKER);
        var donor = player(server, DONOR);
        for (var a : PAIR) {
            var p = player(server, a);
            check(p != null && p.isAlive() && Survival.allowed(a, p), "Lost survival carrier " + a.alias());
            check(!(p.containerMenu instanceof AbstractFurnaceMenu)
                    && p.getStats().getValue(Stats.ITEM_USED, Items.FURNACE) == 0
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.GLASS) == 0, "Unexpected furnace or new glass");
        }
        if (site == null) begin(server, maker, donor);
        age++;
        check(tasks.claims().loads.holding(SiteKiln.cell(ORIGIN), "glass") == 0, "Glass in a kiln");
        int held = maker.getInventory().countItem(Items.GLASS), spare = donor.getInventory().countItem(Items.GLASS);
        int panes = maker.getInventory().countItem(Items.GLASS_PANE) + donor.getInventory().countItem(Items.GLASS_PANE);
        int dropped = donor.getStats().getValue(Stats.ITEM_DROPPED, Items.GLASS);
        int picked = maker.getStats().getValue(Stats.ITEM_PICKED_UP, Items.GLASS);
        int made = maker.getStats().getValue(Stats.ITEM_CRAFTED, Items.GLASS_PANE);
        int used = maker.getStats().getValue(Stats.ITEM_USED, Items.GLASS_PANE)
                + donor.getStats().getValue(Stats.ITEM_USED, Items.GLASS_PANE);
        check(maker.getStats().getValue(Stats.ITEM_DROPPED, Items.GLASS) == 0
                && donor.getStats().getValue(Stats.ITEM_PICKED_UP, Items.GLASS) == 0
                && donor.getStats().getValue(Stats.ITEM_CRAFTED, Items.GLASS_PANE) == 0, "Reversed the glass handoff");
        if (!pair) {
            if (held != 4 || spare + dropped + picked + made + used + panes != 0 || site.built()
                    || site.verified() != 0 || site.stats().paid() != 0 || site.clicks() != 0)
                throw new AssertionError("Control age=" + age + " glass=" + held + "+" + spare + " dropped=" + dropped
                        + " picked=" + picked + " crafted=" + made + " used=" + used + " panes=" + panes
                        + " built=" + site.built() + " verified=" + site.verified() + " paid=" + site.stats().paid()
                        + " clicks=" + site.clicks() + " actions=" + site.actions());
            if (sandAt == 0 && site.scouting().stream().anyMatch(raw -> "glass".equals(SmeltPlan.smelted(raw))))
                sandAt = age;
            if (age < 240) return false;
            // Groundwork includes unseen cells. A solo worker may already be out for sand before seeing every footing.
            var level = server.overworld();
            long clear = ORDER.blocks().keySet().stream().map(ORIGIN::offset).filter(at -> level.getBlockState(at).isAir()
                    && level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP)).count();
            int turns = site.stats().ticks(), fetch = site.stats().spent(SiteStats.Use.FETCH);
            int due = site.due().getOrDefault("glass_pane", 0);
            String evidence = "age=" + age + " workTicks=" + turns + " fetchTicks=" + fetch + " firstSandTrip=" + sandAt
                    + " groundwork=" + site.groundwork() + " clearSupported=" + clear + " due=" + due
                    + " glass=" + held + " paid=" + site.stats().paid() + " actions=" + site.actions();
            Olympus.LOG.info("SPLIT_PANE control {}", evidence);
            check(turns >= 100 && fetch > 0 && sandAt > 0 && clear == 4 && due == 4, "Control did not work the order " + evidence);
            site.pause();
            tasks.cancel(MAKER, maker);
            // Independent second scene. Keep the maker's four untouched and supply only the donor's pair.
            SiteStage.put(maker, ORIGIN.north(2));
            SiteStage.put(donor, ORIGIN.east(2).north(2));
            SiteStage.give(donor, "glass", 2);
            pair = true;
            site = null;
            start = ticks + 30;
            return false;
        }
        // Observe the first request after muster. Only the drop, pickup and both physical packs confirm it.
        if (askedAt == 0 && tasks.state(MAKER).contains("waiting for glass from ")) {
            askedAt = age;
            Olympus.LOG.info("SPLIT_PANE request ticks={} workTicks={} actions={}", age, site.stats().ticks(), site.actions());
        }
        check(held + spare <= 6 && dropped <= 2 && picked <= dropped && made <= 16, "Unexpected stock or second batch");
        if (!received && held == 6 && spare == 0 && picked == 2 && dropped == 2) {
            received = true;
            Olympus.LOG.info("SPLIT_PANE pickup ticks={} askedAt={} dropped={} picked={} packs=6+0", age, askedAt, dropped, picked);
        }
        if (maker.containerMenu instanceof CraftingMenu table && table.getInputGridSlots().stream()
                .filter(s -> s.getItem().is(Items.GLASS)).mapToInt(s -> s.getItem().getCount()).sum() == 6) grid = true;
        check(made == 0 || received && grid, "Craft without the observed pickup and six paid inputs");
        check(site.verified() <= used && used <= made, "Unpaid pane placement");
        if (age % 200 == 0 || site.built())
            Olympus.LOG.info("SPLIT_PANE ticks={} packs={}+{} dropped={} picked={} grid={} made={} used={} left={} paid={} actions={}",
                    age, held, spare, dropped, picked, grid, made, used, panes, site.stats().paid(), site.actions());
        if (age >= 4_000 && !site.built()) throw new AssertionError("Split panes stalled " + site.open(4) + " " + site.actions());
        if (!site.built()) return false;
        check(received && grid && made == 16 && used == 4 && panes == 12 && held + spare == 0, "Wrong pane payment");
        check(site.prefilled() == 0 && site.verified() == 4 && site.stats().paid() == 4, "Missing paid receipts");
        for (var pos : ORDER.blocks().keySet())
            check(server.overworld().getBlockState(ORIGIN.offset(pos)).equals(Blocks.GLASS_PANE.defaultBlockState()),
                    "Wrong pane at " + pos);
        Olympus.LOG.info("LAB_RESULT split-pane ticks={} controlPaid=0 picked=2 smelted=0 crafted=16 paid=4 left=12", age);
        return true;
    }

    private void begin(MinecraftServer server, EntityPlayerMPFake maker, EntityPlayerMPFake donor) {
        var crew = pair ? PAIR : List.of(MAKER);
        check(maker.getInventory().countItem(Items.GLASS) == 4 && donor.getInventory().countItem(Items.GLASS) == (pair ? 2 : 0),
                "Wrong starting glass");
        check(BENCH.equals(Workshop.withinReach(maker, Blocks.CRAFTING_TABLE, pos -> true)), "Unreachable bench");
        for (var pos : ORDER.blocks().keySet()) check(server.overworld().getBlockState(ORIGIN.offset(pos)).isAir(), "Occupied target");
        var plan = SiteStage.plan(server, ORDER);
        site = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of(pair ? "split-pane.json" : "no-donor.json")),
                SchematicRecipes.capture(server), null);
        check(site.total() == 4 && site.due().equals(Map.of("glass_pane", 4)), "Wrong pane bill " + site.due());
        tasks.claims().reserveYard(site, site.area());
        for (var a : crew) tasks.start(a, player(server, a), UUID.randomUUID(), site.member(a), site::finished);
        age = 0;
    }
}
