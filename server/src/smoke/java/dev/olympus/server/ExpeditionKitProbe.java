package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Observe the first wide dispatch. The torch case then pays for a batch from that same pack. */
public final class ExpeditionKitProbe implements SiteLab {
    private static final BlockPos SITE = new BlockPos(104, SiteStage.FLOOR, 100);
    private static final String LOG = "spruce_log";
    private final String scene = System.getProperty("olympus.test.labCase", "craft");
    private final boolean light = scene.equals("torch") || scene.equals("torchProtected");
    private final boolean craft = scene.equals("craft") || scene.equals("torch");
    private final boolean peer = scene.equals("peer"), busy = scene.equals("busy");
    private final boolean reserved = scene.equals("protected") || scene.equals("torchProtected");
    private final int oak = craft || peer || reserved ? 3 : 0;
    private final List<Agent> crew = Roster.SLOTS.stream().limit(3).map(name -> new Agent(name, name)).toList();
    private final Skill[] workers = new Skill[3];
    private final Map<String, Integer> bill = bill();
    private Tasks tasks;
    private SchematicBuild build;
    private int joined, settle, age, preparing = -1, made = -1;
    private int departure = -1;
    private Tasks.Completion torches;

    private Map<String, Integer> bill() {
        var cost = new LinkedHashMap<String, Integer>();
        cost.put(LOG, 24);
        if (reserved) cost.put("oak_planks", 12);
        if (light) cost.put("torch", 1);
        return Map.copyOf(cost);
    }

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(light || List.of("craft", "peer", "busy", "empty", "protected").contains(scene), "Unknown kit case " + scene);
            tasks = StockProbe.tasks();
            command.accept("spawn " + crew.getFirst().alias());
            return false;
        }
        // Join in order so the bare worker gets first refusal, even in the equipped-peer case.
        if (joined < crew.size()) {
            var agent = crew.get(joined);
            if (!SiteStage.here(server, List.of(agent))) return false;
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            if (++joined < crew.size()) command.accept("spawn " + crew.get(joined).alias());
            return false;
        }
        if (settle++ == 0) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 120));
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                SiteStage.put(p, start(i));
                SiteStage.kit(p, i == 0 && light ? Map.of("oak_log", oak, "coal", 1)
                        : i == 0 && oak > 0 ? Map.of("oak_log", oak)
                        : i == 1 && (peer || busy) ? Map.of("stone_axe", 1) : Map.of());
            }
            return false;
        }
        if (settle < 24) return false;
        if (build == null) {
            begin(server);
            return false;
        }
        var first = player(server, crew.getFirst());
        if (++age % 100 == 0)
            Olympus.LOG.info("LAB_KIT case={} age={} actions={} pack={}", scene, age, build.actions(), SchematicSupply.held(first));
        check(age < 500, "Kit case timed out in " + scene + " " + build.actions());
        check(build.verified() == 0 && build.stats().paid() == 0 && bill.equals(build.due()), "Unexpected construction credit");
        if (departure >= 0) return checkTorches(first);
        if (preparing < 0 && read(workers[0], "child") instanceof Armory) preparing = age;
        check(craft || preparing < 0, "Unexpected axe preparation in " + scene);
        if (made < 0 && first.getInventory().countItem(Items.WOODEN_AXE) > 0) made = age;
        for (int i = 0; i < workers.length; i++) {
            var agent = crew.get(i);
            var p = player(server, agent);
            check(p != null && Survival.allowed(agent, p) && tasks.assigned(agent, workers[i]), "Lost worker " + agent.alias());
            var trip = read(workers[i], "expedition");
            if (trip == null) continue;
            check(trip == read(workers[i], "child") && trip instanceof MaterialTrip run && run.item().equals(LOG)
                    && !run.homebound() && build.scouting().equals(List.of(LOG)), "Wrong trip " + build.actions());
            check(i == (peer ? 1 : 0), "Wrong scout " + agent.alias() + " in " + scene);
            if (peer) check((boolean) read(read(workers[0], "expeditionKit"), "passNext"), "Bare worker never yielded");
            if (busy) check(read(workers[1], "child") != null && read(workers[1], "child") == read(workers[1], "siteApproach"),
                    "Equipped volunteer was not on approach");
            verify(first);
            check(Combat.readyForArrows(p) == (craft || peer), "Unexpected readiness at departure");
            if (light && craft) {
                // The dispatch itself is autonomous. Cancel it before travel and test the quoted
                // surplus with an ordinary 2x2 job, with no further grants or pack edits.
                departure = age;
                tasks.start(agent, p, UUID.randomUUID(), tasks.craft("torch", 1), result -> torches = result);
                return false;
            }
            Olympus.LOG.info("LAB_RESULT case=expeditionKit mode={} age={} scout={} prep={} axeTick={} oakSpent={} boards={} sticks={} table={} woodenAxes={} stoneAxes={} ready={} due={}",
                    scene, age, agent.alias(), preparing, made, oak - first.getInventory().countItem(Items.OAK_LOG),
                    first.getInventory().countItem(Items.OAK_PLANKS), first.getInventory().countItem(Items.STICK),
                    first.getInventory().countItem(Items.CRAFTING_TABLE), p.getInventory().countItem(Items.WOODEN_AXE),
                    p.getInventory().countItem(Items.STONE_AXE), Combat.readyForArrows(p), build.due());
            return true;
        }
        return false;
    }

    private boolean checkTorches(EntityPlayerMPFake p) {
        if (torches == null) return false;
        var bag = p.getInventory();
        check(torches.status().equals("succeeded") && p.containerMenu == p.inventoryMenu
                && p.inventoryMenu.getCarried().isEmpty(), "Incomplete torch job " + torches);
        check(p.getStats().getValue(Stats.ITEM_CRAFTED, Items.TORCH) == 4 && bag.countItem(Items.TORCH) == 4
                && bag.countItem(Items.COAL) == 0 && bag.countItem(Items.STICK) == 1
                && bag.countItem(Items.OAK_LOG) == 0 && bag.countItem(Items.OAK_PLANKS) == 3
                && bag.countItem(Items.CRAFTING_TABLE) == 1 && bag.countItem(Items.WOODEN_AXE) == 1,
                "Wrong torch payment " + SchematicSupply.held(p));
        Olympus.LOG.info("LAB_RESULT case=expeditionKit mode={} prep={} axeTick={} dispatch={} torchTick={} pack={} due={}",
                scene, preparing, made, departure, age, SchematicSupply.held(p), build.due());
        return true;
    }

    private BlockPos start(int i) {
        if (i == 0) return SITE.offset(8, 0, -6);
        if (i == 1 && (peer || busy)) return SITE.offset(16, 0, busy ? -15 : -6);
        // Real crew members on their way to the yard, outside the dispatch radius.
        return SITE.offset(6 * i, 0, 128);
    }

    private void begin(MinecraftServer server) {
        var wall = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 12; x++) for (int y = 0; y < 2; y++)
            wall.put(new BlockPos(x, y, 0), "minecraft:spruce_log[axis=y]");
        if (reserved) for (int x = 0; x < 12; x++) wall.put(new BlockPos(x, 2, 0), "minecraft:oak_planks");
        // A standing torch on this wall owes material now but must wait for its support.
        if (light) wall.put(new BlockPos(0, reserved ? 3 : 2, 0), "minecraft:torch");
        // Two normal survey ticks give every member a turn before the first expedition decision.
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("ExpeditionKit", 24, 16, 24, wall));
        var core = peer || busy ? List.of(crew.getFirst(), crew.getLast()) : crew;
        build = new SchematicBuild(plan, SITE, core, tasks, new SchematicArchive(Path.of("expedition-kit.json")),
                SchematicRecipes.capture(server), null);
        SiteStage.looked(build, "spruce_log");
        check(build.due().equals(bill) && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Invalid kit bill " + build.due());
        tasks.claims().reserveYard(build, build.area());
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            var p = player(server, agent);
            check(p.onGround() && p.blockPosition().equals(start(i)) && Protection.permits(p, start(i))
                    && Survival.allowed(agent, p), "Bad start for " + agent.alias());
            check(p.getInventory().countItem(Items.OAK_LOG) == (i == 0 ? oak : 0)
                    && p.getInventory().countItem(Items.COAL) == (i == 0 && light ? 1 : 0)
                    && p.getInventory().countItem(Items.TORCH) == 0
                    && p.getInventory().countItem(Items.STONE_AXE) == (i == 1 && (peer || busy) ? 1 : 0)
                    && p.getInventory().countItem(Items.WOODEN_AXE) == 0, "Unexpected start kit");
            workers[i] = core.contains(agent) ? build.member(agent) : build.volunteer(agent, p);
            check(workers[i] != null, "Worker did not join " + agent.alias());
            tasks.start(agent, p, UUID.randomUUID(), workers[i], build::finished);
        }
    }

    private void verify(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        int batches = craft ? 1 : 0;
        if (craft) check(preparing >= 0 && made > preparing && age > made, "No paid axe before wide departure");
        check(p.containerMenu == p.inventoryMenu && p.inventoryMenu.getCarried().isEmpty(), "Unfinished menu");
        check(bag.countItem(Items.COAL) == (light ? 1 : 0) && bag.countItem(Items.TORCH) == 0
                && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.TORCH) == 0, "Unexpected torch inputs or output");
        check(p.getStats().getValue(Stats.ITEM_CRAFTED, Items.OAK_PLANKS) == 12 * batches
                && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.STICK) == 4 * batches
                && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.CRAFTING_TABLE) == batches
                && p.getStats().getValue(Stats.ITEM_CRAFTED, Items.WOODEN_AXE) == batches, "Wrong crafting receipts");
        check(bag.countItem(Items.OAK_LOG) == oak - 3 * batches && bag.countItem(Items.OAK_PLANKS) == 3 * batches
                && bag.countItem(Items.STICK) == 2 * batches && bag.countItem(Items.CRAFTING_TABLE) == batches
                && bag.countItem(Items.WOODEN_AXE) == batches && (made >= 0) == craft,
                "Wrong balance after preparation " + SchematicSupply.held(p));
    }

    /** Read-only observation distinguishes a wide dispatch from an ordinary gather for the same item. */
    private static Object read(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
