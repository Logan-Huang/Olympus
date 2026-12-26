package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** A real one-block order with a witnessed hanging vine and a simulated prior round of empty moss trips. */
public final class VineErrandProbe implements SiteLab {
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private static final List<Agent> CREW = List.of(ATLAS);
    private static final BlockPos SITE = new BlockPos(120, SiteStage.FLOOR, 90), START = SITE.north(8);
    private static final BlockPos VINE = SITE.north(25).above(), MOSS = SITE.east(3).north(3).above();
    private static final String WALL = "mossy_cobblestone";
    private final boolean iron = Boolean.getBoolean("olympus.test.labVineIron");
    private Tasks tasks;
    private SchematicBuild site;
    private EmptyTrips misses;
    private boolean ironGrid;
    private int ticks, staged, start, assigned, cut, received;

    @Override public int limit() { return 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("spawn Atlas");
            return false;
        }
        if (!SiteStage.here(server, CREW) && site == null) return false;
        var p = player(server, ATLAS);
        if (tasks == null) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 160));
            SiteStage.put(p, START);
            SiteStage.kit(p, iron ? Map.of("cobblestone", 2, "iron_ingot", 2) : Map.of("cobblestone", 2, "shears", 1));
            var level = server.overworld();
            level.getChunkAt(VINE);
            // Only the upper vine has a backing block. The lower strand hangs free at eye height.
            var strand = SiteStage.state("minecraft:vine[south=true]");
            level.setBlockAndUpdate(VINE.above().south(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(VINE.above(), strand);
            level.setBlockAndUpdate(VINE, strand);
            level.setBlockAndUpdate(MOSS.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(MOSS, Blocks.MOSS_BLOCK.defaultBlockState());
            staged = ticks;
            return false;
        }
        check(p != null && p.isAlive() && Survival.allowed(ATLAS, p), "Lost survival worker");
        if (site == null) {
            // Let ordinary sight and the material desk open both routes before starting the order.
            if (ticks - staged < 150) return false;
            var recipes = SchematicRecipes.capture(server);
            var routes = tasks.routes(recipes);
            if (!routes.source("moss_block") || !routes.source("vine")) {
                check(ticks - staged < 850, "Closed sources moss=" + routes.source("moss_block") + " vine=" + routes.source("vine"));
                return false;
            }
            var spec = new SchematicProbe.Spec("Vine-errand", 1, 1, 1, Map.of(BlockPos.ZERO, "minecraft:" + WALL));
            site = new SchematicBuild(SiteStage.plan(server, spec), SITE, CREW, tasks,
                    new SchematicArchive(Path.of("vine-errand.json")), recipes, null);
            var claims = tasks.claims();
            claims.reserveYard(site, site.area());
            var hit = new OutcropSight(claims, "vine", SITE, SITE).inspect(p, Sight.ray(p, Vec3.atCenterOf(VINE)));
            check(hit != null && hit.pos().equals(VINE) && claims.inYard(MOSS) && !claims.nearSettlement(VINE),
                    "No legal vine sighting from " + p.position());
            boolean lead = SchematicSupply.vineLead(tasks, p, site.due());
            check(site.due().equals(Map.of(WALL, 1)) && (iron || lead)
                    && SchematicSupply.fieldReady(p), "Missing lead, worker or target " + site.due());
            var price = SchematicMaterials.plan(site.due(), SchematicSupply.held(p), routes);
            check(price.gather().equals(Map.of("moss_block", 1)), "Ordinary route was not moss " + price.gather());
            if (iron) {
                var pack = SchematicSupply.held(p);
                check(pack.getOrDefault("iron_ingot", 0) == 2 && !pack.containsKey("shears")
                        && CraftPlan.prepare("shears", 1, 2, MenuActions.inventory(p)).isPresent(), "Missing payable tool inputs");
                var map = claims.vision.forage;
                int x = p.getBlockX(), z = p.getBlockZ(), now = server.getTickCount();
                check(map.sighted("vine", x, z, MaterialTrip.KNOWN, now), "Missing witnessed vine");
                var direct = MossRecipes.choose(routes.ways(WALL), pack, false, map, x, z, now);
                // Price a raw vine request past the storage checks. Never start this skill for the worker.
                var raw = SchematicSupply.next(tasks, ATLAS, p, "vine", 1, 6, recipes, SITE, SITE);
                check(raw instanceof Craft, "No payable raw vine preparation " + raw);
                Olympus.LOG.info("VINE_IRON start iron=2 shears=0 eligibleLead={} mossLead={} direct={} raw={}", lead,
                        map.sighted("moss_block", x, z, MaterialTrip.KNOWN, now), MossRecipes.plant(direct), raw.detail());
            }
            misses = cooldown(site, server.getTickCount());
            tasks.start(ATLAS, p, UUID.randomUUID(), site.member(ATLAS), site::finished);
            start = ticks;
            return false;
        }
        return audit(server, p, ticks - start);
    }

    /** Test setup only. Leave the planner, job selection, receipts and sight records alone. */
    private static EmptyTrips cooldown(SchematicBuild site, int now) {
        try {
            var field = SchematicBuild.class.getDeclaredField("empties");
            field.setAccessible(true);
            var misses = (EmptyTrips) field.get(site);
            for (int i = 0; i < EmptyTrips.ROUND; i++) misses.again("moss_block", now, EmptyTrips.ROUND);
            return misses;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private boolean audit(MinecraftServer server, EntityPlayerMPFake p, int age) {
        int wait = misses.wait("moss_block", server.getTickCount());
        var stats = p.getStats();
        var inv = p.getInventory();
        int tools = stats.getValue(Stats.ITEM_CRAFTED, Items.SHEARS);
        int ingots = inv.countItem(Items.IRON_INGOT);
        if (iron && !ironGrid) ironGrid = p.inventoryMenu.getInputGridSlots().stream()
                .filter(slot -> slot.getItem().is(Items.IRON_INGOT)).mapToInt(slot -> slot.getItem().getCount()).sum() == 2;
        if (iron) check(tools <= 1 && inv.countItem(Items.SHEARS) <= tools
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.SHEARS) == 0
                && stats.getValue(Stats.ITEM_PICKED_UP, Items.IRON_INGOT) == 0
                && (tools == 0 || ironGrid && ingots == 0), "Duplicate or unpaid shears");
        if (assigned == 0 && site.scouting().contains("vine")) {
            // Direct sourcing can also prepare the tool and leave for vines without starting a SiteErrand.
            boolean errand = site.actions().getFirst().contains("[errand] a load of vine");
            check(wait > 0 && (errand || iron && tools == 1),
                    "Expected a real vine errand during cooldown, wait=" + wait + " " + site.actions());
            if (iron) Olympus.LOG.info("VINE_IRON departure age={} errand={} tools={} ingots={}", age, errand, tools, ingots);
            assigned = age;
        }
        if (assigned == 0 && wait == 0) throw new AssertionError("No vine trip during cooldown age=" + age
                + " ingots=" + ingots + " grid=" + ironGrid + " craftedShears=" + tools + " paid=" + site.stats().paid()
                + " actions=" + site.actions() + " waits=" + site.stats().waits(3));
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.VINE);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.VINE);
        int made = stats.getValue(Stats.ITEM_CRAFTED, Items.MOSSY_COBBLESTONE);
        int used = stats.getValue(Stats.ITEM_USED, Items.MOSSY_COBBLESTONE);
        int shears = StudioHarvest.shears(p);
        check((shears >= 0 || iron && tools == 0 && mined == 0) && stats.getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK) == 0
                && inv.countItem(Items.MOSS_BLOCK) == 0 && !site.scouting().contains("moss_block"), "Lost shears or used moss");
        if (cut == 0 && mined == 1) cut = age;
        if (received == 0 && picked == 1 && inv.countItem(Items.VINE) == 1) received = age;
        check(mined <= 1 && picked <= mined && made <= picked && used <= made && site.verified() <= used
                && (mined == 0 || assigned > 0) && (made == 0 || received > 0), "Unpaid work " + site.actions());
        if (age % 200 == 0 || site.built())
            Olympus.LOG.info("VINE_ERRAND age={} assigned={} mined={} picked={} made={} used={} actions={} detail={}",
                    age, assigned, mined, picked, made, used, site.actions(), tasks.state(ATLAS));
        check(age < 2_800, "Vine order stalled " + site.open(2) + " " + site.actions());
        if (!site.built()) return false;
        if (iron) check(tools == 1 && ingots == 0 && inv.countItem(Items.SHEARS) == 1, "Missing paid shears");
        check(assigned > 0 && cut >= assigned && received >= cut && made == 1 && used == 1
                && inv.getItem(shears).getDamageValue() == 1 && inv.countItem(Items.COBBLESTONE) == 1
                && inv.countItem(Items.VINE) == 0 && inv.countItem(Items.MOSSY_COBBLESTONE) == 0, "Wrong vine payment");
        check(site.prefilled() == 0 && site.stats().paid() == 1 && site.verified() == 1
                && server.overworld().getBlockState(SITE).is(Blocks.MOSSY_COBBLESTONE), "Missing paid target");
        Olympus.LOG.info("LAB_RESULT vine-errand age={} assigned={} cut={} pickup={} crafted={} paid=1 spare=1 ironStart={} craftedShears={}",
                age, assigned, cut, received, made, iron, tools);
        return true;
    }
}
