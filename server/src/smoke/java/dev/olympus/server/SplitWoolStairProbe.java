package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/**
 * Wrenstep's two straight stairs on an open, level floor. Only the first three residents get the
 * order. The other two have to join through normal offers and the wool has to change hands.
 * One core worker has shears. Use -PlabCase=shears to remove tool procurement as a variable.
 */
public final class SplitWoolStairProbe implements SiteLab {
    private static final String NAME = "split-wool-stairs", STAIRS = "white_wool_stairs";
    private static final String STATE = "minecraft:" + STAIRS + "[facing=south,half=bottom,shape=straight,waterlogged=false]";
    private static final BlockPos FIRST = new BlockPos(200, SiteStage.FLOOR, 200), TABLE = FIRST.north(3);
    private static final List<BlockPos> START = List.of(FIRST.west(3), FIRST.east(4), FIRST.south(4),
            FIRST.north(2).west(), FIRST.north(2).east());
    private static final int[] SPLIT = {1, 0, 0, 4, 2};
    private final List<Agent> team = Roster.SLOTS.stream().limit(SPLIT.length).map(name -> new Agent(name, name)).toList();
    private final Set<Agent> joined = new HashSet<>(), pooled = new HashSet<>(), loaded = new HashSet<>();
    private final String scene = System.getProperty("olympus.test.labCase", "split");
    private final int budget = Integer.getInteger("olympus.test.labTicks", 3600);
    private final BlockState want = SiteStage.state(STATE);
    private final Item wool = Blocks.WOOL.white().asItem(), stairs = want.getBlock().asItem();
    private AgentManager manager;
    private Tasks tasks;
    private SchematicBuild build;
    private Agent crafter;
    private int settle, age, lastPickup, lastDrop, lastUse;

    @Override public int limit() { return budget + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (manager == null) {
            check(scene.equals("split") || scene.equals("shears"), "Unknown wool case " + scene);
            manager = TwinSitesProbe.field(Olympus.class, null, "manager");
            tasks = StockProbe.tasks();
            for (var agent : team) command.accept("spawn " + agent.alias());
            return false;
        }
        if (build != null) return observe(server);
        if (!SiteStage.here(server, team)) return false;
        if (++settle == 1) {
            for (var agent : team) command.accept("mode " + agent.alias() + " manual");
            stage(server);
            return false;
        }
        if (settle < 25 || !manager.projectStatus().contains("preview ready")) {
            check(settle < 1200, "Wool preview failed " + manager.projectStatus());
            return false;
        }
        for (int i = 0; i < team.size(); i++) {
            var agent = team.get(i);
            var p = player(server, agent);
            check(p.blockPosition().equals(START.get(i)) && Farm.ready(p) && Protection.permits(p, p.blockPosition())
                    && !tasks.busy(agent) && p.getInventory().countItem(wool) == SPLIT[i] && p.getInventory().countItem(stairs) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, wool) == 0 && p.getStats().getValue(Stats.ITEM_DROPPED, wool) == 0
                    && p.getStats().getValue(Stats.ITEM_CRAFTED, stairs) == 0 && p.getStats().getValue(Stats.ITEM_USED, stairs) == 0,
                    "Expected a fresh idle worker " + agent);
            if (i >= 3) check(TABLE.equals(Workshop.withinReach(p, Blocks.CRAFTING_TABLE, pos -> true)), "Table out of reach");
        }
        for (var agent : team) command.accept("mode " + agent.alias() + " civilization");
        manager.hallCrew(String.join("+", team.subList(0, 3).stream().map(Agent::alias).toList()), FIRST);
        build = manager.schematicBuild();
        check(build.corner().equals(FIRST.offset(-5, 0, -2)) && build.total() == 2 && build.verified() == 0
                && build.due().equals(Map.of(STAIRS, 2)) && server.overworld().isEmptyBlock(FIRST)
                && server.overworld().isEmptyBlock(FIRST.east()), "Expected two unpaid stairs " + build.due());
        for (int i = 3; i < team.size(); i++)
            check(!tasks.busy(team.get(i)) && !build.working(team.get(i)), "Donor started on the core");
        return false;
    }

    private void stage(MinecraftServer server) {
        server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 120));
        var level = server.overworld();
        level.getChunkAt(FIRST);
        for (var cell : List.of(FIRST, FIRST.east())) {
            level.setBlock(cell.below(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
            level.setBlock(cell.north().below(), Blocks.OAK_PLANKS.defaultBlockState(), 2);
        }
        level.setBlock(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState(), 2);
        for (int i = 0; i < team.size(); i++) {
            var p = player(server, team.get(i));
            SiteStage.put(p, START.get(i));
            SiteStage.kit(p, Map.of("bread", 8));
            if (SPLIT[i] > 0) SiteStage.give(p, "white_wool", SPLIT[i]);
            if (i == 1 || scene.equals("shears")) SiteStage.give(p, "shears", 1);
        }
        // Eleven by five leaves room for both volunteers. The table is outside the drawing.
        var cell = new BlockPos(5, 0, 2);
        var file = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve(NAME + ".schem");
        try {
            SchematicProbe.write(file, new SchematicProbe.Spec(NAME, 11, 1, 5, Map.of(cell, STATE, cell.east(), STATE)));
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
        manager.preview(file.getFileName().toString());
    }

    /** Only observe after approval. No calls to volunteer, dispatch, supply or handover. */
    private boolean observe(MinecraftServer server) {
        age++;
        int raw = 0, products = 0, drops = 0, pickups = 0, made = 0, uses = 0;
        boolean changed = false;
        for (int i = 0; i < team.size(); i++) {
            var agent = team.get(i);
            var p = player(server, agent);
            check(p != null && p.isAlive() && p.level() == server.overworld() && Survival.allowed(agent, p), "Lost " + agent);
            if (build.volunteers(agent)) changed |= joined.add(agent);
            var stats = p.getStats();
            int picked = stats.getValue(Stats.ITEM_PICKED_UP, wool), dropped = stats.getValue(Stats.ITEM_DROPPED, wool);
            int crafted = stats.getValue(Stats.ITEM_CRAFTED, stairs), held = p.getInventory().countItem(wool);
            int grid = 0;
            if (p.containerMenu instanceof CraftingMenu menu) {
                for (var slot : menu.getInputGridSlots()) if (slot.getItem().is(wool)) grid += slot.getItem().getCount();
                var result = menu.getResultSlot().getItem();
                if (grid == 6 && result.is(stairs) && result.getCount() == 4 && pooled.contains(agent))
                    changed |= loaded.add(agent);
            }
            // A throw can be in flight. Nobody can hold more than their own initial stock plus net pickups.
            check(held + grid + 6 * (crafted / 4) <= SPLIT[i] + picked - dropped && stats.getValue(Stats.ITEM_CRAFTED, wool) == 0,
                    "Unaccounted wool for " + agent + " at " + age);
            if (held >= 6 && picked > 0) changed |= pooled.add(agent);
            if (crafted > 0) {
                check(crafted == 4 && loaded.contains(agent) && (crafter == null || crafter.equals(agent)),
                        "Expected one paid six-wool table craft by the recipient " + agent);
                changed |= crafter == null;
                crafter = agent;
            }
            raw += held;
            products += p.getInventory().countItem(stairs);
            drops += dropped;
            pickups += picked;
            made += crafted;
            uses += stats.getValue(Stats.ITEM_USED, stairs);
        }
        check(pickups <= drops && products + uses <= made, "Outside wool or stairs entered the order at " + age);
        boolean end = !build.active() || age >= budget;
        if (end || changed || drops != lastDrop || pickups != lastPickup || uses != lastUse || age == 1 || age % 200 == 0) {
            var need = build.need();
            Olympus.LOG.info("LAB_SPLIT_WOOL case={} tick={} joined={} open={} room={} woolNeeded={} packs={} drops={} pickups={} pooled={} grid={} crafter={} made={} stairs={} used={} paid={} verified={} actions={}",
                    scene, age, joined, need.open(), need.room(), need.inputs().wool(),
                    team.stream().map(a -> a.alias() + "=" + player(server, a).getInventory().countItem(wool) + "/" + tasks.skill(a)).toList(),
                    drops, pickups, pooled, loaded, crafter, made, products, uses, build.stats().paid(), build.verified(), build.actions());
        }
        lastDrop = drops;
        lastPickup = pickups;
        lastUse = uses;
        if (!end) return false;
        check(joined.containsAll(team.subList(3, 5)), "Missing wool volunteers " + joined);
        check(crafter != null && made == 4 && pickups == drops && raw == 1, "Split wool did not reach one paid batch");
        check(build.built() && build.verified() == 2 && build.stats().paid() == 2 && uses == 2 && products == 2
                && server.overworld().getBlockState(FIRST) == want && server.overworld().getBlockState(FIRST.east()) == want,
                "Expected two exact paid stair placements and two spare stairs " + build.stats().reasons(4));
        return true;
    }
}
