package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A building order whose bill can only be met from the Nether: a plinth of two layers on flat ground, a crew with an ordinary
 * iron-age kit and a lit portal forty blocks away. The Nether behind it is generated and untouched. {@code -PlabCase}:
 * {@code quartz} is 200 quartz blocks, {@code porch} 40 of them, {@code trim} blocks, pillars, bricks and slabs of it, {@code late} seven late materials at
 * once. {@code -PlabLoss=death} kills the first traveller in the Nether once, {@code -PlabSpot} moves everything by 800 blocks.
 */
public final class FarOrderProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 48_000);
    private static final int HANDS = Integer.getInteger("olympus.test.labHands", 6);
    private static final Map<String, Map<String, Integer>> BILLS = Map.of(
            "quartz", Map.of("quartz_block", 200),
            "porch", Map.of("quartz_block", 40),
            "trim", ordered("quartz_block", 80, "quartz_pillar", 40, "quartz_bricks", 40, "smooth_quartz", 40),
            "late", ordered("quartz_block", 60, "nether_bricks", 40, "polished_blackstone_bricks", 40, "crimson_planks", 30, "warped_planks", 14,
                    "glowstone", 10, "gold_block", 6));

    private final String scene;
    private final int spot;
    private final BlockPos corner, gate;
    private final List<Agent> crew;
    private final Map<Agent, Integer> again = new HashMap<>(), trips = new LinkedHashMap<>();
    private final Map<Agent, Boolean> away = new HashMap<>();
    private final Map<String, Integer> reasons = new TreeMap<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int age = -100, failures, most, killed = -1, firstHome = -1;

    public FarOrderProbe() { this(System.getProperty("olympus.test.labCase", "quartz"), 0, Integer.getInteger("olympus.test.labSpot", 0)); }

    FarOrderProbe(String scene, int first, int spot) {
        this.scene = scene;
        this.spot = spot;
        corner = new BlockPos(300 + 800 * spot, SiteStage.FLOOR, 60);
        gate = corner.offset(40, 0, 0);
        crew = Roster.SLOTS.subList(first, first + HANDS).stream().map(name -> new Agent(name, name)).toList();
    }

    @Override public int limit() { return BUDGET + 600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        age++;
        if (age == -99) for (var agent : crew) command.accept("spawn " + agent.alias());
        if (age == -51 && !SiteStage.here(server, crew)) age--;
        if (age == -50) for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
        if (age == -30) stage(server);
        if (age < 0) return false;
        if (age == 0) {
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) begin(server, agent);
        }
        int out = 0;
        for (var agent : crew) {
            if (again.getOrDefault(agent, -1) == age) {
                build.transfer(agent, agent);
                begin(server, agent);
            }
            var p = SiteStage.player(server, agent);
            if (p == null) continue;
            boolean nether = p.level().dimension() == Level.NETHER;
            if (nether) out++;
            if (nether && !away.getOrDefault(agent, false)) trips.merge(agent, 1, Integer::sum);
            if (!nether && away.getOrDefault(agent, false) && p.isAlive() && firstHome < 0) firstHome = age;
            away.put(agent, nether);
            if (nether && killed < 0 && "death".equals(System.getProperty("olympus.test.labLoss")) && p.tickCount % 600 == 599) {
                killed = age;
                build.teammateLost(agent);
                p.kill(p.level());
                Olympus.LOG.info("LAB_LOSS age={} agent={}", age, agent.alias());
            }
        }
        most = Math.max(most, out);
        if (age % 400 == 0) Olympus.LOG.info("LAB_ORDER case={} age={} built={}/{} out={} packs={} doing={}", scene, age, build.verified(), build.total(),
                out, packs(server), build.actions());
        if (!build.built() && age < BUDGET) return false;
        int deaths = 0;
        for (var agent : crew) deaths += SiteStage.player(server, agent).getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
        Olympus.LOG.info("LAB_RESULT case={} spot={} hands={} placed={}/{} finished={} age={} trips={} mostAway={} firstHome={} deaths={} failures={} reasons={} packs={}",
                scene, spot, HANDS, build.verified(), build.total(), build.built(), age, trips, most, firstHome, deaths, failures, reasons, packs(server));
        if (!build.built()) throw new AssertionError("Open after " + age + " ticks: " + build.open(12));
        return true;
    }

    private void stage(MinecraftServer server) {
        server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        var level = server.overworld();
        level.getGameRules().set(GameRules.SPAWN_MOBS, !"false".equals(System.getProperty("olympus.test.labMobs")), server);
        tasks = StockProbe.tasks();
        for (int x = -24; x <= 40; x += 8) for (int z = -24; z <= 30; z += 8) level.getChunkAt(corner.offset(x, 0, z));
        FarHaulProbe.portal(level, gate);
        var recipes = SchematicRecipes.capture(server);
        build = new SchematicBuild(plan(recipes, BILLS.get(scene)), corner, crew, tasks, new SchematicArchive(Path.of("far-order.json")), recipes, null);
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("iron_pickaxe", 2, "iron_axe", 1, "bread", 24, "cobblestone", 48, "crafting_table", 1, "flint_and_steel", 1,
                    "iron_sword", 1, "oak_planks", 16, "furnace", 1, "coal", 32));
            FarHaulProbe.armor(p);
            SiteStage.put(p, corner.offset(2 * i, 0, -4));
        }
    }

    private void begin(MinecraftServer server, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), result -> {
            build.finished(result);
            if (result.status().equals("succeeded") || !build.active()) return;
            // The manager sends a builder again after a failed shift, and after a death once it stands again.
            failures++;
            reasons.merge(String.valueOf(result.detail()).replaceAll("-?[0-9]+", "#"), 1, Integer::sum);
            again.put(agent, age + 100);
        });
    }

    private String packs(MinecraftServer server) {
        var all = new TreeMap<String, Integer>();
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            if (p != null) SchematicSupply.held(p).forEach((id, n) -> { if (NetherMaterial.source(id) != null || BILLS.get(scene).containsKey(id)) all.merge(id, n, Integer::sum); });
        }
        return all.toString();
    }

    /** Two layers ten wide, the materials in rows one after the other. */
    private static SchematicPlan plan(List<SchematicMaterials.Recipe> recipes, Map<String, Integer> bill) {
        var palette = new ArrayList<String>(List.of("minecraft:air"));
        var row = new ArrayList<Short>();
        bill.forEach((id, n) -> {
            palette.add("minecraft:" + id + (id.equals("quartz_pillar") ? "[axis=y]" : ""));
            for (int i = 0; i < n; i++) row.add((short) (palette.size() - 1));
        });
        int w = 10, l = Math.ceilDiv(row.size(), 2 * w), h = 2;
        var cells = new short[w * h * l];
        for (int i = 0; i < row.size(); i++) cells[i] = row.get(i);
        var model = new SchematicFile.Model("schem", w, h, l, palette, cells, row.size(), 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("lab-plinth", model, recipes, Map.of());
    }

    private static Map<String, Integer> ordered(Object... pairs) {
        var map = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], (Integer) pairs[i + 1]);
        return map;
    }
}
