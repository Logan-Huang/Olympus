package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Same 19 open north stairs in each yard. Observe the first replacement run through the real workers and menus. */
public final class WrenstepStairStockProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(100, SiteStage.FLOOR, 100);
    private static final String STAIRS = "cobbled_deepslate_stairs";
    private static final int DUE = 19, RAW = 60; // Enough for two complete loads.
    private final Agent holder = new Agent("Atlas", "Atlas"), maker = new Agent("Hermes", "Hermes");
    private final String scene = System.getProperty("olympus.test.labCase", "failed");
    private final List<Agent> crew = switch (scene) {
        case "failed", "delivered" -> List.of(holder, maker);
        case "absent" -> List.of(maker);
        default -> throw new IllegalArgumentException("Use failed, delivered or absent");
    };
    private final int budget = Integer.getInteger("olympus.test.labTicks", 3600);
    private int ticks, start, firstCraft, firstPickup, requested = -1, settled = -1;
    private Tasks tasks;
    private SchematicBuild build;
    private Skill receiver;
    private CrewGift handoff;

    @Override public int limit() { return budget + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var agent : crew) command.accept("spawn " + agent.alias());
            server.tickRateManager().setTickRate(100);
            tasks = StockProbe.tasks();
            return false;
        }
        if (start == 0) {
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            setup(server);
            start = ticks + 30;
        }
        if (ticks < start) return false;
        int age = ticks - start;
        var p = SiteStage.player(server, maker);
        for (var agent : crew) {
            var worker = SiteStage.player(server, agent);
            check(worker != null && worker.isAlive() && Survival.allowed(agent, worker), "Lost survival worker");
            if (age == 0) {
                check(worker.onGround() && Protection.permits(worker, worker.blockPosition()), "Invalid worker start");
                var skill = build.member(agent);
                if (agent == maker) receiver = skill;
                tasks.start(agent, worker, UUID.randomUUID(), skill, build::finished);
            }
        }
        if (age == 0) {
            firstCraft = p.getStats().getValue(Stats.ITEM_CRAFTED, Items.COBBLED_DEEPSLATE_STAIRS);
            firstPickup = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COBBLED_DEEPSLATE_STAIRS);
            check(SchematicSupply.onSite(tasks, p, STAIRS, DUE) == null, "A reachable bench would skip the request");
        }
        if (handoff == null && receiver.detail().contains("waiting for " + STAIRS + " from ")) {
            handoff = request(receiver);
            if (handoff != null) {
                check(handoff.item().equals(STAIRS) && handoff.recipient() == p, "Wrong request");
                requested = age;
            }
        }
        if (settled < 0 && handoff != null && handoff.ended() != 0) settled = age;
        int made = p.getStats().getValue(Stats.ITEM_CRAFTED, Items.COBBLED_DEEPSLATE_STAIRS) - firstCraft;
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COBBLED_DEEPSLATE_STAIRS) - firstPickup;
        int got = stairs(p);
        int left = crew.contains(holder) ? stairs(SiteStage.player(server, holder)) : 0;
        int spent = RAW - p.getInventory().countItem(Items.COBBLED_DEEPSLATE);
        int blocked = build.stats().deferrals("no reachable click");
        check(build.verified() == 0 && build.stats().paid() == 0, "Blocked face unexpectedly credited");
        if (made > 0 && crew.contains(holder))
            check(settled >= 0 && settled < age && handoff.failed(), "Craft before a failed transfer");
        if (age % 400 == 0 || age == budget)
            Olympus.LOG.info("LAB_STAIR_STOCK case={} age={} holder={} maker={} crafted={} pickup={} blocked={} reasons={} work={}",
                    scene, age, left, got, made, picked, blocked, build.stats().reasons(4), build.actions());
        check(age < budget, "No settled payment or blocked face in " + scene + " " + build.stats().line(START));
        // A drag can put the entire stack on the table several ticks before any result is collected.
        if (p.containerMenu != p.inventoryMenu || got == 0 || blocked == 0) return false;
        if (scene.equals("delivered")) {
            check(handoff != null && !handoff.failed(), "No successful handoff");
            if (handoff.ended() == 0) return false;
            // Whoever lays them as well keeps a share of the load, and nobody makes a single one.
            check(picked > 0 && got == picked && left == DUE - picked && made == 0 && spent == 0, "Paid again after delivery, picked="
                    + picked + " held=" + got + " left=" + left + " made=" + made + " raw spent=" + spent);
        } else {
            if (scene.equals("failed")) {
                check(handoff != null && handoff.failed() && left == DUE, "No failed handoff with funded holder");
                // One recipe once two faces have refused a stair, or the load once before anybody has tried a face. Never more.
                if (blocked < 2) return false;
                check(made == 4 && spent == 6 || made == DUE + 1 && spent == RAW / 2, "Expected one replacement, made="
                        + made + " raw spent=" + spent + " " + build.stats().reasons(4));
            } else check(handoff == null && left == 0 && got == 20, "Missing ordinary unstocked batch");
            check(picked == 0 && got == made && made > 0 && made % 4 == 0 && spent == 6 * (made / 4),
                    "Unpaid or missing craft, made=" + made + " raw spent=" + spent + " held=" + got);
        }
        for (int i = 0; i < DUE; i++)
            check(server.overworld().getBlockState(START.east(i)).isAir(), "Unexpected stair or obstruction");
        Olympus.LOG.info("LAB_RESULT case=stairStock mode={} age={} asked={} settled={} blocked={} holder={} pickup={} rawSpent={} crafted={} maker={} due={}",
                scene, age, requested, settled, blocked, left, picked, spent, made, got, DUE);
        return true;
    }

    private void setup(MinecraftServer server) {
        var level = server.overworld();
        var cells = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < DUE; x++)
            cells.put(new BlockPos(x, 0, 0), "minecraft:" + STAIRS + "[facing=north,half=bottom,shape=straight,waterlogged=false]");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("StairStock", DUE, 1, 1, cells));
        check(plan.targets.size() == DUE && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Invalid order");
        // A continuous backing and lintel leave a visible front but no south stance for a north-facing click.
        for (int x = -4; x < DUE + 4; x++) {
            for (int y = 0; y <= 2; y++) level.setBlock(START.offset(x, y, 1), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(START.offset(x, 1, 0), Blocks.STONE.defaultBlockState(), 2);
        }
        // Keep the two workers in the yard, on the same level, but deny a throw through the wall.
        if (scene.equals("failed")) for (var pos : BlockPos.betweenClosed(START.offset(-1, 0, -36), START.offset(-1, 4, 12)))
            level.setBlock(pos.immutable(), Blocks.GLASS.defaultBlockState(), 2);
        var p = SiteStage.player(server, maker);
        SiteStage.put(p, START.offset(2, 0, -3));
        SiteStage.kit(p, Map.of("cobbled_deepslate", RAW, "crafting_table", 1));
        if (crew.contains(holder)) {
            var donor = SiteStage.player(server, holder);
            SiteStage.put(donor, START.offset(-2, 0, -3));
            SiteStage.kit(donor, Map.of(STAIRS, DUE));
        }
        build = new SchematicBuild(plan, START, crew, tasks, new SchematicArchive(Path.of("stair-stock.json")),
                SchematicRecipes.capture(server), null);
        tasks.claims().reserveYard(build, build.area());
    }

    private static int stairs(EntityPlayerMPFake p) {
        return p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS);
    }

    /** Read only the real request's outcome. Never inject a request, job, timer, inventory change or route during play. */
    private static CrewGift request(Skill worker) {
        try {
            var field = worker.getClass().getDeclaredField("taking");
            field.setAccessible(true);
            return (CrewGift) field.get(worker);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
