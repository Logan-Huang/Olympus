package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Does a builder start looking for iron when the only ingots belong to a distant nonmember? */
public final class RemoteIronProbe implements SiteLab {
    private static final Agent LOCAL = new Agent("Atlas", "Atlas"), HAULER = new Agent("Hermes", "Hermes"),
            OWNER = new Agent("Athena", "Athena");
    private static final List<Agent> CREW = List.of(LOCAL, HAULER), ALL = List.of(LOCAL, HAULER, OWNER);
    private static final BlockPos SITE = new BlockPos(200, SiteStage.FLOOR, 192);
    private static final Map<String, Integer> BILL = Map.of("lantern", 3);
    private static final int DISTANCE = 166;

    private Tasks tasks;
    private LiveSnapshot live;
    private SchematicBuild site;
    private SchematicArchive archive;
    private Skill builder, carrier;
    private CompletableFuture<Void> estimates;
    private int tick, staged, start, approached;

    @Override public int limit() { return 2600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++tick == 1) {
            for (var a : ALL) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, ALL)) return false;
            for (var a : ALL) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            server.tickRateManager().setTickRate(100);
            stage(server);
            staged = tick;
            return false;
        }
        var local = player(server, LOCAL);
        var far = player(server, HAULER);
        var owner = player(server, OWNER);
        if (start == 0) {
            check(tick - staged < 1500, "No fresh material estimate for the staged packs");
            if (!SiteStage.here(server, ALL) || tick - staged < 40) return false;
            if (estimates == null) {
                // Wait for the real desk to sample every pack. The crew comparison includes the approaching raw ore.
                var global = live.access.current();
                if (global == null || global.facts.stock().getOrDefault("iron_ingot", 0) != 4
                        || global.facts.stock().getOrDefault("raw_iron", 0) != 8) return false;
                var crew = live.access(SITE, List.of(local, far));
                check(crew.facts.stock().getOrDefault("raw_iron", 0) == 3 && !crew.facts.stock().containsKey("iron_ingot"),
                        "Unexpected crew stock " + crew.facts.stock());
                estimates = CompletableFuture.runAsync(() -> compare(global, crew));
                return false;
            }
            if (!estimates.isDone()) return false;
            estimates.join();
            check(SchematicSupply.fieldReady(local) && site.away(far.blockPosition()) == DISTANCE, "Bad departure");
            tasks.claims().reserveYard(site, site.area());
            carrier = begin(HAULER, far);
            builder = begin(LOCAL, local);
            start = tick;
            return false;
        }

        int age = tick - start, away = site.away(far.blockPosition());
        check(tasks.assigned(LOCAL, builder) && tasks.assigned(HAULER, carrier), "Lost crew task " + site.actions());
        check(away > CrewStock.NEAR && site.away(owner.blockPosition()) > CrewStock.NEAR
                && far.getInventory().getFreeSlot() < 0 && far.getInventory().countItem(Items.RAW_IRON) == 3
                && owner.getInventory().countItem(Items.IRON_INGOT) == 4, "Remote stock or range changed");
        check(site.verified() <= 3 && site.clicks() == 0 && !site.built()
                && local.getInventory().countItem(Items.IRON_INGOT) == 0 && local.getInventory().countItem(Items.RAW_IRON) == 0
                && local.getInventory().countItem(Items.IRON_NUGGET) == 0 && local.getInventory().countItem(Items.LANTERN) == 0,
                "Unexpected payment or credit " + site.actions());
        Skill approach = field(carrier.getClass(), carrier, "siteApproach");
        if (approached == 0 && approach instanceof LoadedReturn && away <= DISTANCE - 2) approached = age;
        Skill step = field(builder.getClass(), builder, "child");
        if (step instanceof SiteErrand errand) step = field(SiteErrand.class, errand, "child");
        if (step instanceof Procure dig && dig.wants().stream().anyMatch(w -> w.item().equals("iron_ingot") && w.count() > 0)) {
            Procurement.Step run = field(Procure.class, dig, "running");
            Skill search = field(Procure.class, dig, "current");
            if (approached > 0 && approach instanceof LoadedReturn && run != null && run.kind() == Procurement.Kind.MINE && run.item().equals("raw_iron")
                    && run.count() > 0 && search != null) {
                var snapshot = site.snapshot();
                check(site.verified() == 3 && snapshot.materials().equals(BILL), "Wrong open bill " + site.open(6));
                check(snapshot.workers().equals(CREW.stream().map(Agent::alias).toList()), "Wrong crew " + snapshot.workers());
                Olympus.LOG.info("REMOTE_IRON_RESULT age={} approachingAt={} away={} wants={} run={} search={} verified={}/{} clicks={}",
                        age, approached, away, dig.wants(), run, search.skillName(), site.verified(), site.total(), site.clicks());
                site.pause();
                tasks.cancel(LOCAL, local);
                tasks.cancel(HAULER, far);
                archive.close();
                return true;
            }
        }
        if (age % 100 == 0) Olympus.LOG.info("REMOTE_IRON_WAIT age={} away={} open={} work={} detail={}",
                age, away, site.open(6), site.actions(), builder.detail());
        check(age < 300, "No local iron search during loaded approach " + approached + " " + site.actions());
        return false;
    }

    private static void compare(MaterialAccess global, MaterialAccess crew) {
        var order = MaterialOrder.of(BILL, global);
        var need = crew.plan(BILL);
        Olympus.LOG.info("REMOTE_IRON_ESTIMATE global={} crewGather={} crewGaps={}", order, need.gather(), need.missing());
        check(order.gaps().isEmpty() && order.more() == 0 && order.jobs().stream().noneMatch(j -> j.item().equals("iron_ingot"))
                && order.jobs().stream().anyMatch(j -> j.item().equals("iron_nugget") && j.work().equals("craft") && j.count() == 27)
                && order.jobs().stream().anyMatch(j -> j.item().equals("lantern") && j.work().equals("craft") && j.count() == 3),
                "The global order did not use the distant ingots " + order);
        check(need.missing().isEmpty() && need.shut().isEmpty() && need.gather().equals(Map.of("iron_ingot", 3)),
                "Unexpected crew estimate " + need);
    }

    private Skill begin(Agent agent, EntityPlayerMPFake p) {
        var worker = site.member(agent);
        tasks.start(agent, p, UUID.randomUUID(), worker, site::finished);
        return worker;
    }

    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        live = field(Tasks.class, tasks, "live");
        var blocks = new HashMap<BlockPos, String>();
        for (int x = 0; x < 3; x++) {
            blocks.put(new BlockPos(x, 0, 0), "minecraft:stone_bricks");
            blocks.put(new BlockPos(x, 1, 0), "minecraft:lantern[hanging=false,waterlogged=false]");
        }
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("remote-iron", 3, 2, 1, blocks));
        var paid = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).y() == 0) paid.set(t);
        check(paid.cardinality() == 3 && plan.targets.size() == 6, "Expected three supports and three lamps");
        blocks.keySet().removeIf(pos -> pos.getY() != 0);
        SiteStage.stand(server.overworld(), SITE, blocks);
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, SITE.getX(), SITE.getY(), SITE.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(paid), List.of(), false, true);
        archive = new SchematicArchive(Path.of("remote-iron.json"));
        site = new SchematicBuild(plan, SITE, CREW, tasks, archive, SchematicRecipes.capture(server), receipt);
        var local = player(server, LOCAL);
        SiteStage.put(local, SITE.offset(1, 0, -3));
        SiteStage.kit(local, Map.of("torch", 3, "crafting_table", 1, "furnace", 1, "stone_pickaxe", 1, "coal", 8, "bread", 8));
        var far = player(server, HAULER);
        SiteStage.put(far, SITE.offset(1, 0, DISTANCE));
        SiteStage.kit(far, Map.of("raw_iron", 3, "furnace", 1, "coal", 18, "crafting_table", 1, "torch", 1,
                "stick", 7, "cobblestone", 30 * 64));
        var owner = player(server, OWNER);
        SiteStage.put(owner, SITE.offset(1, 0, 396));
        SiteStage.kit(owner, Map.of("iron_ingot", 4, "raw_iron", 5, "coal", 11, "stick", 3, "crafting_table", 1));
    }
}
