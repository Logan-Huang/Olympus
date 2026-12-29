package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/**
 * One unworked dirt tile and its wheat on a surveyed floor. By default two builders start empty
 * beside it and the third starts twelve steps below with six seeds and the only hoe. Use separate
 * runs with -PlabCase=floor (no climb) or noHoe (no tool or available timber).
 * The near case keeps the apron hill but starts only five blocks outside the surveyed footprint.
 * With spruce, two builders each carry a log and a fourth can scout while the floor carrier tends one seed.
 */
public final class LastSeedProbe implements SiteLab {
    private static final int RISE = 12, GRADE = 13, WIDTH = 11, RADIUS = 30;
    private static final int HOLDER = 2, SCOUT = 3;
    private static final BlockPos SOIL = new BlockPos(144, SiteStage.FLOOR + RISE - 1, 40);
    private final String scene = System.getProperty("olympus.test.labCase", "apron");
    private final boolean control = scene.equals("noHoe"), spruce = scene.equals("spruce");
    private final List<Agent> crew = Roster.SLOTS.stream().limit(spruce ? 4 : 3).map(name -> new Agent(name, name)).toList();
    private final int initialSeeds = spruce ? 1 : 6;
    private final int budget = Integer.getInteger("olympus.test.labTicks", control ? 1200 : spruce ? 400 : 3600);
    private Tasks tasks;
    private SchematicBuild build;
    private SchematicPlan plan;
    private final Map<Agent, Skill> watchEarth = new HashMap<>();
    private int row = -RADIUS, settle, age, arrived = -1, tilled = -1, planted = -1;
    private int departed = -1, moved = -1;
    private boolean soughtHoe, approached;

    @Override public int limit() { return budget + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            check(List.of("apron", "near", "floor", "noHoe", "spruce").contains(scene), "Unknown last seed case " + scene);
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
            return false;
        }
        if (row == -RADIUS) {
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 120));
        }
        if (row <= RADIUS) {
            terrace(level, row++);
            return false;
        }
        if (settle++ == 0) {
            level.setBlock(SOIL, Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(SOIL.north(4), SiteStage.state("minecraft:stone_slab[type=top,waterlogged=true]"), 2);
            level.setBlock(SOIL.north(2), Blocks.SEA_LANTERN.defaultBlockState(), 2);
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                SiteStage.put(p, start(i));
                SiteStage.kit(p, i == HOLDER ? Map.of("wheat_seeds", initialSeeds) : Map.of());
                if (i == HOLDER && !control) SiteStage.give(p, "wooden_hoe", 1);
                if (spruce && i < HOLDER) SiteStage.give(p, "spruce_log", 1);
            }
            return false;
        }
        if (settle < 25) return false;
        if (build == null) {
            check(level.getBlockState(SOIL).is(Blocks.DIRT) && level.getBlockState(SOIL.above()).isAir(),
                    "The target must start untilled and unsown");
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                check(p != null && p.onGround() && p.blockPosition().equals(start(i)), "Bad start for " + crew.get(i));
                check(p.getInventory().countItem(Items.WHEAT_SEEDS) == (i == HOLDER ? initialSeeds : 0)
                        && p.getInventory().countItem(Items.WOODEN_HOE) == (i == HOLDER && !control ? 1 : 0)
                        && p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == 0
                        && p.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE) == 0, "Expected fresh seed fixture");
                if (spruce) check(p.getInventory().countItem(Items.SPRUCE_LOG) == (i < HOLDER ? 1 : 0)
                        && Farm.ready(p) && !CaveAscent.underBank(p) && p.getHealth() > 12
                        && p.getFoodData().getFoodLevel() >= 12, "Bad expedition setup for " + crew.get(i));
            }
            begin(server);
        }
        return observe(server);
    }

    private BlockPos start(int i) {
        // The crew sees the dirt and the empty cell above it under one worker's feet.
        if (i == 0 && (scene.equals("near") || spruce)) return SOIL.above();
        if (i == SCOUT) return SOIL.above().west(2);
        if (i < 2) return SOIL.offset(i == 0 ? -2 : 2, 1, 0);
        return scene.equals("floor") || spruce ? SOIL.above().south(2) : SOIL.offset(0, 1 - RISE, RADIUS);
    }

    /** One strip per setup tick. Two blocks of run per rise on every side, without a drop at the edges. */
    private static void terrace(ServerLevel level, int z) {
        for (int x = -RADIUS; x <= RADIUS; x++) {
            var top = SOIL.offset(x, 0, z);
            level.getChunkAt(top);
            int down = Math.max(0, (Math.max(Math.abs(x), Math.abs(z)) - 6) / 2);
            for (int y = down; y < RISE; y++) level.setBlock(top.below(y), Blocks.STONE.defaultBlockState(), 2);
        }
    }

    private void begin(MinecraftServer server) {
        var recipes = SchematicRecipes.capture(server);
        // The extended margins keep the rally fixed and give everyone a survey tick before dispatch.
        int length = scene.equals("near") || spruce ? 49 : WIDTH;
        int height = GRADE + (spruce ? 14 : scene.equals("near") ? 3 : 2);
        int soilZ = (length - 3) / 2;
        var origin = SOIL.offset(-5, -GRADE, -soilZ);
        var cells = new short[WIDTH * length * height];
        Arrays.fill(cells, (short) -1);
        var palette = List.of("minecraft:farmland[moisture=0]", "minecraft:wheat[age=0]", "minecraft:spruce_log[axis=y]");
        var model = new SchematicFile.Model("schem", WIDTH, height, length, spruce ? palette : palette.subList(0, 2),
                cells, spruce ? 119 : 2, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1, null, GRADE);
        cells[model.index(5, GRADE, soilZ)] = 0;
        cells[model.index(5, GRADE + 1, soilZ)] = 1;
        // A real 9 by 13 log wall at the north edge of the terrace, clear of both garden cells.
        if (spruce) for (int y = GRADE + 1; y < height; y++)
            for (int x = 1; x <= 9; x++) cells[model.index(x, y, soilZ - 6)] = 2;
        plan = SchematicPlan.analyze("Studio-Site-Last-Seed.schem", model, recipes, Map.of());
        check(plan.targets.size() == model.specified() && plan.targets.getFirst().mode() == SchematicPlan.Mode.TILL
                && plan.targets.stream().filter(t -> t.item().equals("wheat_seeds")).count() == 1, "Expected till and seed targets");
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("last-seed.json")), recipes, null);
        if (spruce) {
            // Four workers allow two expeditions. Two already carry logs, leaving two eligible scouts.
            var due = build.due();
            var second = TimberSearch.next(due, item -> item.equals("spruce_log") ? 2 : 0, List.of("spruce_log"), crew.size());
            check(build.atSiteFloor(start(HOLDER)) && tasks.claims().vision.forage.localFirst("spruce_log")
                    && due.equals(Map.of("dirt", 1, "wheat_seeds", 1, "spruce_log", 117))
                    && second != null && second.item().equals("spruce_log"), "Expected a second eligible spruce trip " + due);
        }
        if (scene.equals("near")) check(build.away(start(2)) == 5 && !build.needsApproach(start(2), 0)
                && build.rally().equals(SOIL.south()), "Distance alone must not trigger the near approach");
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) {
            var worker = build.member(agent);
            if (spruce) watchEarth.put(agent, worker);
            tasks.start(agent, player(server, agent), UUID.randomUUID(), worker, build::finished);
        }
    }

    /** The public action only names the fetched item. Inspect the worker's first earth job in this lab. */
    private void traceEarth(Agent agent, Skill worker) {
        try {
            var field = worker.getClass().getDeclaredField("job");
            field.setAccessible(true);
            var job = field.get(worker);
            check(job != null, "Earth trip without a job for " + agent.alias());
            var index = job.getClass().getDeclaredField("target");
            index.setAccessible(true);
            int t = index.getInt(job);
            var target = t < 0 ? null : plan.targets.get(t);
            var child = worker.getClass().getDeclaredField("child");
            child.setAccessible(true);
            var load = EarthLoad.class.getDeclaredField("load");
            load.setAccessible(true);
            Olympus.LOG.info("LAB_SEED_EARTH tick={} agent={} job={} target={} wanted={} due={}",
                    age, agent.alias(), job, target, load.getInt(child.get(worker)), build.due());
            check(target == null || target.mode() != SchematicPlan.Mode.TILL,
                    "Dirt trip for the existing till tile by " + agent.alias());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Observe the actual assigned trip and travel. A planned load or an ordinary supply errand is insufficient. */
    private boolean competing(MinecraftServer server) {
        var actions = build.actions();
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            if (watchEarth.containsKey(agent) && actions.get(i).contains("[earth]"))
                traceEarth(agent, watchEarth.remove(agent));
        }
        if (planted < 0) check(!actions.get(HOLDER).contains("[materialtrip]"),
                "Hoe holder left before planting at tick " + age + " " + actions);
        var scout = actions.get(SCOUT);
        if (departed < 0 && scout.contains("[materialtrip]")) {
            // An expedition records a bearing at dispatch. A local search waits until its first leg.
            check((tilled < 0 || tilled == age) && build.scouting().equals(List.of("spruce_log"))
                    && !tasks.claims().vision.forage.localFirst("spruce_log"),
                    "Expected a single competing spruce expedition at tilling time " + actions);
            departed = age;
            Olympus.LOG.info("LAB_SEED_DEPART tick={} holder={} scout={} actions={}", age, crew.get(HOLDER).alias(),
                    crew.get(SCOUT).alias(), actions);
        }
        var feet = player(server, crew.get(SCOUT)).blockPosition();
        if (departed > 0 && moved < 0 && scout.contains("[materialtrip]") && build.scouting().contains("spruce_log")
                && start(SCOUT).atY(feet.getY()).distSqr(feet) >= 16) {
            moved = age;
            Olympus.LOG.info("LAB_SEED_TRAVEL tick={} scout={} at={}", age, crew.get(SCOUT).alias(), feet.toShortString());
        }
        if (moved < 0 || planted < 0 || !build.active()) return false;
        var due = build.due();
        return build.verified() >= 2 && due.size() == 1 && due.containsKey("spruce_log");
    }

    private boolean observe(MinecraftServer server) {
        age++;
        if (scene.equals("near") && !approached && build.actions().getLast().contains("walking to the site")) {
            var feet = player(server, crew.getLast()).blockPosition();
            check(feet.equals(start(2)) && !build.needsApproach(feet, build.stats().deferrals()),
                    "Expected a direct climb from the low yard before forced recovery");
            approached = true;
            Olympus.LOG.info("LAB_SEED_APPROACH case={} tick={} actions={}", scene, age, build.actions());
        }
        var level = server.overworld();
        int seeds = 0, hoes = 0, wear = 0, uses = 0, sowings = 0;
        for (var agent : crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive() && p.level() == level && Survival.allowed(agent, p), "Lost worker " + agent);
            var bag = p.getInventory();
            seeds += bag.countItem(Items.WHEAT_SEEDS);
            hoes += bag.countItem(Items.WOODEN_HOE);
            for (var stack : bag.getNonEquipmentItems()) if (stack.is(Items.WOODEN_HOE)) wear += stack.getDamageValue();
            uses += p.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE);
            sowings += p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS);
            if (arrived < 0 && agent.equals(crew.get(HOLDER)) && p.onGround() && build.atSiteFloor(p.blockPosition()))
                arrived = age;
        }
        boolean farm = level.getBlockState(SOIL).is(Blocks.FARMLAND);
        boolean crop = level.getBlockState(SOIL.above()).is(Blocks.WHEAT);
        if (farm && tilled < 0) tilled = age;
        if (crop && planted < 0) planted = age;
        int retries = build.stats().deferrals("wooden_hoe");
        if (!soughtHoe && (retries > 0 || build.actions().stream().anyMatch(a -> a.contains("hoe")))) {
            soughtHoe = true;
            Olympus.LOG.info("LAB_SEED_REQUEST case={} tick={} actions={}", scene, age, build.actions());
        }
        if (control) check(!farm && !crop && !build.built() && build.verified() == 0
                && seeds == 6 && hoes == 0 && uses == 0 && sowings == 0, "Progress without a hoe at tick " + age);
        boolean competed = spruce && competing(server);
        boolean end = competed || build.built() || !build.active() || age >= budget;
        if (end || age % 200 == 0 || age == tilled || age == planted)
            Olympus.LOG.info("LAB_SEED case={} tick={} arrived={} tilled={} planted={} verified={} seeds={} hoes={} wear={} uses={} sowings={} retries={} actions={}",
                    scene, age, arrived, tilled, planted, build.verified(), seeds, hoes, wear, uses, sowings, retries, build.actions());
        if (!end) return false;
        var holder = player(server, crew.get(HOLDER)).getStats();
        boolean complete = spruce ? competed && holder.getValue(Stats.ITEM_USED, Items.WOODEN_HOE) == 1
                && holder.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == 1 : build.built() && build.verified() == 2;
        boolean passed = control ? age >= budget && soughtHoe && arrived > 0
                : complete && farm && crop && arrived > 0 && tilled <= planted
                && seeds == initialSeeds - 1 && hoes == 1 && wear == 1 && uses == 1 && sowings == 1
                && (!scene.equals("near") || approached);
        for (var agent : crew) {
            var stats = player(server, agent).getStats();
            Olympus.LOG.info("LAB_SEED_WORKER agent={} hoeUses={} seedUses={}", agent.alias(),
                    stats.getValue(Stats.ITEM_USED, Items.WOODEN_HOE), stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS));
        }
        if (build.active()) build.pause();
        for (var agent : crew) tasks.cancel(agent, player(server, agent));
        check(passed, "Last seed " + scene + " after " + age + " ticks, open=" + build.open(2)
                + " reasons=" + build.stats().reasons(4) + " soughtHoe=" + soughtHoe + " departed=" + departed + " moved=" + moved);
        return true;
    }
}
