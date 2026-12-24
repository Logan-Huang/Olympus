package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Phase 278: small building sites with holes in and around them, one case per plot of a disposable flat world.
 * Builders start at the bottom of a hole, or outside a plot full of holes, with the pack the case names. Everything
 * after the start is the shipped builder. Every case reports whether each body got out on foot, how long that took,
 * the blocks and cuts it cost, damage, the share of time spent in one small patch and the placements per 1,000 ticks.
 * {@code -PholeCases=name,name} runs only those and {@code -PholeReport=true} never fails on a trapped builder.
 */
public final class SiteHoleProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FLOOR = -51, BUDGET = Integer.getInteger("olympus.test.holeTicks", 1200);
    /** Longest time one builder may stand in one pocket. Ten seconds. */
    private static final int LIMIT = Integer.getInteger("olympus.test.holeLimit", 200);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.holeReport");
    private static final String ONLY = System.getProperty("olympus.test.holeCases", "");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Ares", "Apollo", "Iris", "Hades", "Demeter", "Orion");
    private static final Map<String, Integer> NONE = Map.of(), LOGS = Map.of("oak_log", 2), DIRT = Map.of("dirt", 8),
            PICK = Map.of("wooden_pickaxe", 1), BOARDS = Map.of("oak_planks", 192),
            KIT = Map.of("oak_planks", 192, "dirt", 16), FILL = Map.of("oak_planks", 64, "dirt", 32);

    private interface Ground { void carve(ServerLevel level, BlockPos origin); }
    /** @param guest has nothing to do with this house and only wants to walk on */
    private record Hand(BlockPos start, Map<String, Integer> pack, boolean guest) {
        Hand(BlockPos start, Map<String, Integer> pack) { this(start, pack, false); }
    }
    private record Case(String name, Plan plan, Ground ground, List<Hand> hands, int budget) {}
    private enum Plan { HUT, CLOSET, PORCH }

    private static final class Run {
        final Case work;
        final BlockPos origin;
        final List<Agent> crew;
        final Map<Agent, Integer> hurt = new HashMap<>(), used = new HashMap<>(), again = new HashMap<>(), outAt = new HashMap<>(),
                since = new HashMap<>(), longest = new HashMap<>();
        SchematicBuild build;
        int age = -60, builtAt = -1, failures;
        Run(Case work, BlockPos origin, List<Agent> crew) { this.work = work; this.origin = origin; this.crew = crew; }
        String key(Agent a) { return work.name + "/" + a.alias(); }
        boolean guest(Agent a) { return work.hands.get(crew.indexOf(a)).guest; }
    }

    private final PocketWatch holes = new PocketWatch(-64, -30);
    private final ArrayDeque<Case> waiting = new ArrayDeque<>();
    private final List<Run> running = new ArrayList<>();
    private final ArrayDeque<Agent> free = new ArrayDeque<>();
    private final Map<Plan, SchematicPlan> plans = new HashMap<>();
    private final List<String> trapped = new ArrayList<>();
    private final List<String> unfinished = new ArrayList<>();
    private final List<String> spoiled = new ArrayList<>();
    private final Map<String, String> lines = new LinkedHashMap<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private Tasks tasks;
    private int ticks, plots;

    public static int limit() { return 80_000 * Integer.getInteger("olympus.test.holeCopies", 1); }

    private static List<Case> cases() {
        var all = new ArrayList<Case>();
        var bottom = Map.of("1x1", new BlockPos(3, 0, 3), "2x1", new BlockPos(3, 0, 3), "2x2", new BlockPos(3, 0, 3));
        // Straight walls of soil in the footprint, one builder at the bottom.
        for (var hole : List.of("1x1-2", "1x1-3", "2x1-2", "2x1-3", "2x1-5", "2x2-2", "2x2-3", "2x2-5")) {
            int w = hole.charAt(0) - '0', l = hole.charAt(2) - '0', d = hole.charAt(4) - '0';
            var packs = new LinkedHashMap<String, Map<String, Integer>>();
            packs.put("bare", NONE);
            if (hole.equals("1x1-2") || hole.equals("2x1-2") || hole.equals("2x1-3")) packs.put("logs", LOGS);
            if (!hole.equals("2x2-2")) packs.put("dirt", DIRT);
            if (hole.equals("2x1-3") || hole.equals("2x1-5")) packs.put("pick", PICK);
            if (hole.equals("2x1-3") || hole.equals("2x2-3")) packs.put("boards", BOARDS);
            for (var pack : packs.entrySet()) all.add(new Case(hole + "-" + pack.getKey(), Plan.HUT,
                    (level, at) -> dig(level, at.offset(3, 0, 3), w, d, l),
                    List.of(new Hand(bottom.get(hole.substring(0, 3)).below(d), pack.getValue())), BUDGET));
        }
        Ground rock = (level, at) -> {
            fill(level, at.offset(1, -4, 1), at.offset(6, -1, 6), Blocks.STONE.defaultBlockState());
            dig(level, at.offset(3, 0, 3), 2, 3, 1);
        };
        all.add(new Case("rock-2x1-3-bare", Plan.HUT, rock, List.of(new Hand(new BlockPos(3, -3, 3), NONE)), BUDGET));
        all.add(new Case("rock-2x1-3-pick", Plan.HUT, rock, List.of(new Hand(new BlockPos(3, -3, 3), PICK)), BUDGET));
        // Beside the plot: a pit, and a trench along the wall.
        all.add(new Case("beside-2x1-3-bare", Plan.HUT, (level, at) -> dig(level, at.offset(-3, 0, 2), 1, 3, 2),
                List.of(new Hand(new BlockPos(-3, -3, 2), NONE)), BUDGET));
        all.add(new Case("trench-bare", Plan.HUT, (level, at) -> dig(level, at.offset(-1, 0, 0), 1, 2, 7),
                List.of(new Hand(new BlockPos(-1, -2, 3), NONE)), BUDGET));
        all.add(new Case("trench-boards", Plan.HUT, (level, at) -> dig(level, at.offset(-1, 0, 0), 1, 2, 7),
                List.of(new Hand(new BlockPos(-1, -2, 3), BOARDS)), BUDGET));
        // No hole at all: a gully beside the plot, five blocks below the floor, with steps out at its far end.
        Ground gully = (level, at) -> {
            for (int z = 2; z <= 7; z++) dig(level, at.offset(-4, 0, z), 1, Math.min(5, 8 - z), 1);
        };
        all.add(new Case("gully-bare", Plan.HUT, gully, List.of(new Hand(new BlockPos(-4, -5, 2), NONE)), BUDGET));
        all.add(new Case("gully-boards", Plan.HUT, gully, List.of(new Hand(new BlockPos(-4, -5, 2), BOARDS)), BUDGET));
        // A chamber under the floor with one cell open above it.
        Ground cave = (level, at) -> {
            fill(level, at.offset(2, -5, 2), at.offset(4, -3, 4), Blocks.AIR.defaultBlockState());
            dig(level, at.offset(3, 0, 3), 1, 3, 1);
        };
        all.add(new Case("cave-bare", Plan.HUT, cave, List.of(new Hand(new BlockPos(3, -5, 3), NONE)), BUDGET));
        all.add(new Case("cave-dirt", Plan.HUT, cave, List.of(new Hand(new BlockPos(3, -5, 3), DIRT)), BUDGET));
        // Finished walls three high on every side of one cell, and work left on the pad next door.
        for (var pack : Map.of("bare", Map.of("oak_planks", 3), "dirt", Map.of("oak_planks", 3, "dirt", 8)).entrySet())
            all.add(new Case("closet-" + pack.getKey(), Plan.CLOSET, (level, at) -> {
                for (var b : closet().entrySet()) if (b.getKey().getX() < 4) level.setBlock(at.offset(b.getKey()), planks(), 2);
            }, List.of(new Hand(new BlockPos(1, 1, 1), pack.getValue())), BUDGET));
        // On a porch roof four blocks up, one and a half below the main roof, with the last tiles for the far side of it.
        all.add(new Case("porch-kit", Plan.PORCH, (level, at) -> {
            for (var b : porch().entrySet()) if (b.getValue().endsWith("planks")) level.setBlock(at.offset(b.getKey()), planks(), 2);
            for (var b : porch().entrySet()) if (b.getKey().getY() == 5 && b.getKey().getZ() < 6)
                level.setBlock(at.offset(b.getKey()), Blocks.OAK_SLAB.defaultBlockState(), 2);
        }, List.of(new Hand(new BlockPos(3, 4, 0), Map.of("oak_slab", 14, "dirt", 32)), new Hand(new BlockPos(1, 0, -4), Map.of("dirt", 32))), 2 * BUDGET));
        // The ground under one side of the house lies two blocks lower, as in a hollow. The crew fills it in.
        Ground hollow = (level, at) -> {
            fill(level, at.offset(-6, -2, -4), at.offset(3, -1, 10), Blocks.AIR.defaultBlockState());
            fill(level, at.offset(-6, -1, 11), at.offset(3, -1, 11), Blocks.AIR.defaultBlockState());
        };
        var outside = List.of(new BlockPos(1, 0, -7), new BlockPos(5, 0, -7), new BlockPos(9, 0, -7));
        all.add(new Case("hollow-kit", Plan.HUT, hollow, outside.stream().map(at -> new Hand(at, FILL)).toList(), 3 * BUDGET));
        all.add(new Case("hollow-boards", Plan.HUT, hollow, outside.stream().map(at -> new Hand(at, BOARDS)).toList(), 3 * BUDGET));
        // Holes of every size in and around the plot, and a crew that starts outside.
        Ground riddled = (level, at) -> {
            dig(level, at.offset(1, 0, 1), 1, 2, 1);
            dig(level, at.offset(4, 0, 1), 2, 2, 1);
            dig(level, at.offset(1, 0, 4), 2, 3, 2);
            dig(level, at.offset(5, 0, 5), 1, 5, 1);
            dig(level, at.offset(-3, 0, 2), 1, 3, 2);
            dig(level, at.offset(9, 0, 4), 2, 2, 2);
            dig(level, at.offset(1, 0, -1), 5, 2, 1);
        };
        all.add(new Case("riddled-kit", Plan.HUT, riddled, outside.stream().map(at -> new Hand(at, KIT)).toList(), 3 * BUDGET));
        all.add(new Case("riddled-boards", Plan.HUT, riddled, outside.stream().map(at -> new Hand(at, BOARDS)).toList(), 3 * BUDGET));
        // Both builders are in the house, there is a ditch before the only door, and what is missing can only be laid from outside.
        all.add(new Case("door-boards", Plan.HUT, (level, at) -> {
            for (var b : hut().keySet()) if ((b.getX() < 6 || b.getY() == 0 || b.getY() == 1 && b.getZ() < 6 || b.getY() == 2) && (b.getZ() < 6 || b.getY() < 3))
                level.setBlock(at.offset(b), planks(), 2);
            dig(level, at.offset(1, 0, -1), 5, 2, 1);
        }, List.of(new Hand(new BlockPos(2, 1, 2), BOARDS), new Hand(new BlockPos(4, 1, 4), BOARDS)), 2 * BUDGET));
        // One of two is at the bottom with empty hands. The other has the whole kit.
        all.add(new Case("mate", Plan.HUT, (level, at) -> dig(level, at.offset(3, 0, 3), 2, 3, 1),
                List.of(new Hand(new BlockPos(3, -3, 3), NONE), new Hand(new BlockPos(1, 0, -4), KIT)), 2 * BUDGET));
        // Somebody from elsewhere fell into a pit on the path round the house and has nothing in the pack. The crew goes on building.
        all.add(new Case("guest-bare", Plan.HUT, (level, at) -> dig(level, at.offset(-3, 0, 3), 1, 2, 1),
                List.of(new Hand(new BlockPos(1, 0, -4), KIT), new Hand(new BlockPos(5, 0, -4), KIT),
                        new Hand(new BlockPos(-3, -2, 3), NONE, true)), 2 * BUDGET));
        // Stone in the way and no pickaxe, but wood to make one.
        all.add(new Case("stone-logs", Plan.HUT, (level, at) -> fill(level, at.offset(2, 0, 2), at.offset(3, 1, 3), Blocks.STONE.defaultBlockState()),
                List.of(new Hand(new BlockPos(1, 0, -4), Map.of("oak_planks", 192, "dirt", 8, "oak_log", 4))), 2 * BUDGET));
        var names = List.of(ONLY.split(","));
        var some = ONLY.isEmpty() ? all : all.stream().filter(c -> names.stream().anyMatch(c.name::startsWith)).toList();
        // A crew never works the same way twice. What happens once in twenty houses shows only in many of them.
        int copies = Integer.getInteger("olympus.test.holeCopies", 1);
        if (copies < 2) return some;
        var many = new ArrayList<Case>();
        for (int i = 1; i <= copies; i++) for (var c : some) many.add(new Case(c.name + "#" + i, c.plan, c.ground, c.hands, c.budget));
        return many;
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            for (int i = 1; i < CREW.size(); i++) command.accept("spawn " + CREW.get(i));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.holeRate", 80));
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("site-holes.json"));
            for (var plan : Plan.values()) plans.put(plan, analyze(plan));
            waiting.addAll(cases());
            check(!waiting.isEmpty() || sills(), "No such case " + ONLY);
            return false;
        }
        if (ticks == 40) for (var name : CREW) {
            command.accept("mode " + name + " manual");
            free.add(new Agent(name, name));
        }
        if (ticks < 60) return false;
        // Large crews start as soon as enough hands are free. Order does not matter to a case.
        for (var it = waiting.iterator(); it.hasNext(); ) {
            var next = it.next();
            if (free.size() < next.hands.size()) continue;
            it.remove();
            var crew = new ArrayList<Agent>();
            for (int i = 0; i < next.hands.size(); i++) crew.add(free.removeFirst());
            var run = new Run(next, new BlockPos(200 + 64 * plots++, FLOOR, 0), crew);
            running.add(run);
            for (int i = 0; i < crew.size(); i++) put(player(server, crew.get(i)), run.origin.offset(2 * i, 0, -7));
        }
        for (var it = running.iterator(); it.hasNext(); ) {
            var run = it.next();
            if (advance(server, level, run)) continue;
            free.addAll(run.crew);
            it.remove();
        }
        if (!running.isEmpty() || !waiting.isEmpty() || (ONLY.isEmpty() || ONLY.contains("yard")) && !yards(server, level)
                || sills() && !sill(server, level)) return false;
        lines.values().forEach(LOG::info);
        LOG.info("SITE_HOLES cases={} stuck={} names={} unfinished={}", lines.size(), trapped.size(), trapped, unfinished);
        check(REPORT || spoiled.isEmpty(), "A house with a guest beside it was not finished as planned: " + spoiled);
        check(REPORT || trapped.isEmpty(), "Builders stood too long in a pocket (limit " + LIMIT + " ticks, more for deep ones and rock): " + trapped);
        return true;
    }

    private static boolean sills() { return ONLY.isEmpty() || ONLY.contains("sill"); }

    private static final int SILL_TIME = 1500;
    private int sillAge;
    private final List<Agent> sitters = new ArrayList<>();
    private final Map<Agent, Integer> sillDown = new HashMap<>(), sillOut = new HashMap<>();
    private final Map<Agent, Float> sillHurt = new HashMap<>();

    /**
     * In a window six blocks up, in no crew, with somewhere to go and nothing in the pack. The first has the ground outside
     * below, the second a lintel before the head on that side and so only the floor of the house. Both step down by
     * themselves. The third is hurt and stays.
     */
    private boolean sill(MinecraftServer server, ServerLevel level) {
        sillAge++;
        for (int i = 0; i < 3; i++) {
            var corner = new BlockPos(200 + 64 * (plots + 4 + i), FLOOR, 0);
            if (sillAge == 1) {
                sitters.add(free.removeFirst());
                put(player(server, sitters.get(i)), corner.offset(0, 0, -7));
                continue;
            }
            var agent = sitters.get(i);
            var p = player(server, agent);
            if (sillAge == 40) {
                tower(level, corner);
                if (i == 1) level.setBlock(corner.offset(2, 7, -1), planks(), 2);
                p.getInventory().clearContent();
                p.setHealth(i == 2 ? 12 : p.getMaxHealth());
                // Enough to step down and not enough to heal.
                p.getFoodData().setFoodLevel(17);
                put(p, corner.offset(2, 6, 0));
            }
            if (sillAge < 60) continue;
            var goal = corner.offset(2, 0, -6);
            if (p.onGround() && p.getBlockY() <= FLOOR + 1 && sillDown.putIfAbsent(agent, sillAge - 60) == null)
                sillHurt.put(agent, p.getMaxHealth() - p.getHealth());
            if (p.position().distanceTo(Vec3.atBottomCenterOf(goal)) < 2) sillOut.putIfAbsent(agent, sillAge - 60);
            if (sillAge % 20 == 0 && !sillOut.containsKey(agent) && tasks.state(agent).equals("idle"))
                tasks.start(agent, p, UUID.randomUUID(), new Walk(goal, 1), result -> {});
            if (sillAge % 200 == 0) LOG.info("SITE_SILL progress age={} {} at={} hp={} {}", sillAge, agent.alias(),
                    p.blockPosition().subtract(corner).toShortString(), p.getHealth(), tasks.state(agent));
        }
        if (sillAge < SILL_TIME) return false;
        LOG.info("SITE_SILL down={} out={} hurt={}", sitters.stream().map(sillDown::get).toList(), sitters.stream().map(sillOut::get).toList(),
                sitters.stream().map(sillHurt::get).toList());
        check(sillOut.containsKey(sitters.get(0)) && sillOut.containsKey(sitters.get(1)), "Somebody stayed up in a window of a finished house");
        check(!sillDown.containsKey(sitters.get(2)), "Somebody hurt stepped out of a window");
        return true;
    }

    /** Four walls nine high with a floor, a roof, a doorway to the north and a window six blocks above it. */
    private static void tower(ServerLevel level, BlockPos corner) {
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) for (int y = -1; y < 10; y++) {
            boolean wall = x == 0 || x == 4 || z == 0 || z == 4;
            boolean gap = x == 2 && z == 0 && (y == 0 || y == 1 || y == 6 || y == 7);
            if (y == -1 || y == 9 || wall && !gap) level.setBlock(corner.offset(x, y, z), planks(), 2);
        }
    }

    private int yardAge;
    private final List<Agent> yardHands = new ArrayList<>();
    private boolean offLadder;

    /** Last of all, ordinary walks out of a hole: in a plot by one who builds there and by a passer-by, who must leave the
     * ground alone, and beside a plot by another passer-by, who has earth to put under the feet. */
    private boolean yards(MinecraftServer server, ServerLevel level) {
        yardAge++;
        for (int i = 0; i < 3; i++) {
            var corner = new BlockPos(200 + 64 * (plots + i), FLOOR, 0);
            var mouth = corner.offset(i == 2 ? -2 : 2, 0, 3);
            if (yardAge == 1) {
                yardHands.add(free.removeFirst());
                put(player(server, yardHands.get(i)), corner.offset(0, 0, -7));
                continue;
            }
            var agent = yardHands.get(i);
            var p = player(server, agent);
            if (yardAge == 40) {
                dig(level, mouth, 1, 3, 2);
                p.getInventory().clearContent();
                if (i == 2) give(p, "dirt", 8);
                put(p, mouth.below(3));
                var yard = new YardHole(i == 0 ? agent : null, corner);
                tasks.claims().reserveYard(yard, yard.area());
            }
            if (yardAge == 60) tasks.start(agent, p, UUID.randomUUID(), new Walk(corner.offset(-2, 0, -9), 1), result -> {});
        }
        ladder(server, level);
        if (yardAge < 460) return false;
        boolean own = player(server, yardHands.get(0)).getBlockY() >= FLOOR, other = player(server, yardHands.get(1)).getBlockY() >= FLOOR,
                beside = player(server, yardHands.get(2)).getBlockY() >= FLOOR;
        int cut = 0;
        for (int i = 1; i < 3; i++) cut += holes.dug(new AABB(new BlockPos(200 + 64 * (plots + i), FLOOR, 0)).inflate(12));
        LOG.info("SITE_YARD own_out={} beside_out={} other_out={} other_cuts={} off_ladder={}", own, beside, other, cut, offLadder);
        check(own && beside && cut == 0, "Somebody stayed in a hole of their own plot or beside one, or dug in another's");
        check(offLadder, "A builder at the foot of the way up to the roof could not walk away");
        return true;
    }

    /** The cell of the ladder up an unfinished wall, where a builder ends whom something calls off the climb. */
    private void ladder(MinecraftServer server, ServerLevel level) {
        var foot = new BlockPos(200 + 64 * (plots + 3), FLOOR, 3);
        if (yardAge == 1) {
            yardHands.add(free.removeFirst());
            put(player(server, yardHands.get(3)), foot.offset(0, 0, 7));
            return;
        }
        var agent = yardHands.get(3);
        var p = player(server, agent);
        if (yardAge == 40) {
            for (int y = 0; y < 3; y++) {
                level.setBlock(foot.offset(0, y, -1), Blocks.OAK_LOG.defaultBlockState(), 2);
                level.setBlock(foot.above(y), Blocks.LADDER.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH), 2);
            }
            p.getInventory().clearContent();
            put(p, foot);
        }
        var goal = foot.offset(0, 0, 4);
        if (yardAge == 60) tasks.start(agent, p, UUID.randomUUID(), new Walk(goal, 0.5), result -> {});
        if (yardAge > 60 && yardAge <= 160) offLadder |= p.position().distanceTo(Vec3.atBottomCenterOf(goal)) < 1;
    }

    /** True while this case still runs. */
    /** In a pocket, or still at the bottom of the gully. */
    private boolean stuck(Run run, Agent agent, EntityPlayerMPFake p) {
        return holes.trapped(run.key(agent)) || run.work.name.startsWith("gully") && p.getBlockY() < run.origin.getY() - 2;
    }

    private boolean advance(MinecraftServer server, ServerLevel level, Run run) {
        run.age++;
        if (run.age == -20) {
            run.work.ground.carve(level, run.origin);
            for (int i = 0; i < run.crew.size(); i++) {
                var p = player(server, run.crew.get(i));
                var hand = run.work.hands.get(i);
                p.getInventory().clearContent();
                hand.pack.forEach((id, count) -> give(p, id, count));
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                put(p, run.origin.offset(hand.start));
            }
            return true;
        }
        if (run.age < 0) return true;
        if (run.age == 0) {
            var plan = plans.get(run.work.plan);
            run.build = new SchematicBuild(plan, run.origin, run.crew.stream().filter(a -> !run.guest(a)).toList(), tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            for (var agent : run.crew) {
                var p = player(server, agent);
                run.hurt.put(agent, p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN));
                run.used.put(agent, temporary(p));
                start(server, run, agent);
            }
            return true;
        }
        for (var agent : run.crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + run.key(agent));
            p.getFoodData().setFoodLevel(20);
            holes.tick(level, run.key(agent), p, run.age, tasks.state(agent));
            if (run.guest(agent)) for (var step : run.build.pillars())
                check(!tasks.claims().foreignPath(step, agent.id()), "A guest may take a step of the crew at " + step.toShortString());
            if (stuck(run, agent, p)) {
                run.longest.merge(agent, run.age - run.since.computeIfAbsent(agent, a -> run.age), Math::max);
                run.outAt.remove(agent);
            } else {
                run.since.remove(agent);
                run.outAt.putIfAbsent(agent, run.age);
            }
            if (run.again.getOrDefault(agent, -1) == run.age) {
                if (!run.guest(agent)) run.build.transfer(agent, agent);
                start(server, run, agent);
            }
        }
        if (run.age % 200 == 0) LOG.info("SITE_HOLES progress case={} age={} status=\"{}\" crew={}", run.work.name, run.age,
                run.build.status(), run.crew.stream().map(a -> a.alias() + " " + offset(run, player(server, a)) + " "
                        + tasks.state(a)).toList());
        // Whoever is in a hole when the house is done has the usual time to get out.
        if (run.build.built() && run.builtAt < 0) run.builtAt = run.age;
        boolean over = run.builtAt >= 0 && (run.crew.stream().allMatch(run.outAt::containsKey) || run.age - run.builtAt > LIMIT)
                || run.age >= run.work.budget;
        // Nothing to build with: the case ends some time after the last body is out.
        boolean broke = run.work.plan != Plan.PORCH && run.work.hands.stream().allMatch(h -> !h.pack.containsKey("oak_planks"));
        if (broke && run.crew.stream().allMatch(a -> run.outAt.containsKey(a) && run.age - run.outAt.get(a) > 200)) over = true;
        if (!over) return true;
        finish(server, level, run);
        return false;
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        if (run.guest(agent)) {
            tasks.start(agent, player(server, agent), UUID.randomUUID(), new Walk(run.origin.offset(-3, 0, -9), 1), result -> {
                if (!result.status().equals("succeeded") && run.build.active()) run.again.put(agent, run.age + 20);
            });
            return;
        }
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (result.status().equals("succeeded") || run.build.built() || !run.build.active()) return;
            // The manager sends a builder again after a failed shift.
            run.failures++;
            run.again.put(agent, run.age + 60);
        });
    }

    /** Five blocks up without a block in the pack take five cuts of soil. A hand needs 150 ticks for one block of stone. */
    private static int limit(String copy) {
        String name = copy.replaceAll("#.*", "");
        return name.startsWith("rock-") && name.endsWith("-bare") ? 4 * LIMIT : name.equals("cave-bare") ? 3 * LIMIT : name.contains("-5-") ? 2 * LIMIT : LIMIT;
    }

    private void finish(MinecraftServer server, ServerLevel level, Run run) {
        int worst = 0, pit = 0, used = 0, patch = 0;
        float hurt = 0;
        boolean out = true;
        var times = new ArrayList<String>();
        for (var agent : run.crew) {
            var p = player(server, agent);
            boolean stuck = stuck(run, agent, p);
            out &= !stuck;
            worst = Math.max(worst, run.longest.getOrDefault(agent, 0));
            pit += holes.pit(run.key(agent));
            patch += holes.patch(run.key(agent));
            used += temporary(p) - run.used.get(agent);
            hurt += (p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) - run.hurt.get(agent)) / 10f;
            times.add(stuck ? "never" : String.valueOf(run.longest.getOrDefault(agent, 0)));
        }
        String line = String.format(Locale.ROOT, "SITE_CASE %-20s out=%-5s ticks=%-18s trapped=%d%% patch=%d%% used=%d cuts=%d hurt=%.1f "
                        + "placed=%d/%d per1000=%d failures=%d age=%d built=%s", run.work.name, out, String.join("/", times),
                100 * pit / Math.max(1, run.age * run.crew.size()), patch / run.crew.size(), used,
                holes.dug(run.build.area().inflate(8)), hurt, run.build.verified(), run.build.total(),
                1000 * run.build.clicks() / Math.max(1, run.builtAt < 0 ? run.age : run.builtAt), run.failures,
                run.builtAt < 0 ? run.age : run.builtAt, run.build.built());
        LOG.info(line);
        lines.put(run.work.name, line);
        // On a wall or a porch roof nobody is in a pocket, but the work left is on the ground.
        boolean perched = run.work.plan != Plan.HUT && !run.build.built()
                && run.crew.stream().anyMatch(a -> player(server, a).getBlockY() > run.origin.getY() + 1);
        if (worst > limit(run.work.name) || !out || perched) trapped.add(run.work.name);
        if (run.crew.stream().anyMatch(run::guest)) {
            var odd = odd(level, run);
            LOG.info("SITE_GUEST case={} built={} odd={}", run.work.name, run.build.built(), odd);
            if (!run.build.built() || !odd.isEmpty()) spoiled.add(run.work.name);
        }
        // Every crew has all it needs. One alone may be out of boards or time.
        if (run.crew.size() > 1 && !run.build.built()) unfinished.add(run.work.name);
        run.build.pause();
        for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(24))) item.discard();
    }

    /** Where the house, the ground under it or the air round it is not as it should be. */
    private static List<String> odd(ServerLevel level, Run run) {
        var hut = hut();
        var odd = new ArrayList<String>();
        for (var at : BlockPos.betweenClosed(-4, -3, -4, 10, 5, 10)) {
            boolean plan = at.getX() >= 0 && at.getX() < 7 && at.getZ() >= 0 && at.getZ() < 7;
            if (at.getY() < 0 && !plan) continue;
            var state = level.getBlockState(run.origin.offset(at));
            boolean right = at.getY() < 0 ? !state.isAir() : hut.containsKey(at) ? state.equals(planks()) : state.isAir();
            if (!right) odd.add(at.toShortString() + " " + BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
        }
        return odd;
    }

    /** Blocks put down that no plan here asks for. */
    private static int temporary(EntityPlayerMPFake p) {
        int n = 0;
        for (var id : List.of("dirt", "coarse_dirt", "cobblestone", "oak_log", "grass_block", "gravel", "crafting_table"))
            n += p.getStats().getValue(Stats.ITEM_USED, BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)));
        return n;
    }

    private static String offset(Run run, EntityPlayerMPFake p) {
        var d = p.blockPosition().subtract(run.origin);
        return d.getX() + "," + d.getY() + "," + d.getZ();
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        for (int left = count; left > 0; ) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            left -= stack.getCount();
            check(p.getInventory().add(stack), "Cannot carry " + id);
        }
    }

    /** A hole this wide and long whose floor lies {@code deep} blocks below the ground. */
    private static void dig(ServerLevel level, BlockPos corner, int wide, int deep, int along) {
        fill(level, corner.below(deep), corner.offset(wide - 1, -1, along - 1), Blocks.AIR.defaultBlockState());
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (var pos : BlockPos.betweenClosed(from, to)) level.setBlock(pos.immutable(), state, 2);
    }

    private static BlockState planks() { return Blocks.OAK_PLANKS.defaultBlockState(); }

    /** A floor, walls two high with a doorway to the north, and a flat roof. */
    private static Map<BlockPos, String> hut() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) for (int y : new int[]{0, 3}) b.put(new BlockPos(x, y, z), "oak_planks");
        for (int y = 1; y <= 2; y++) for (int i = 0; i < 7; i++) for (var at : List.of(new BlockPos(i, y, 0), new BlockPos(i, y, 6),
                new BlockPos(0, y, i), new BlockPos(6, y, i))) if (at.getX() != 3 || at.getZ() != 0) b.put(at, "oak_planks");
        return b;
    }

    /** A cell with walls three high on every side, and three boards beside it. */
    private static Map<BlockPos, String> closet() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) for (int y = 0; y <= 3; y++)
            if (y == 0 || x != 1 || z != 1) b.put(new BlockPos(x, y, z), "oak_planks");
        for (int z = 0; z < 3; z++) b.put(new BlockPos(7, 0, z), "oak_planks");
        return b;
    }

    /** Walls four high under a roof with a layer of slabs, and a porch roof along the front. */
    private static Map<BlockPos, String> porch() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) {
            b.put(new BlockPos(x, 3, 0), "oak_planks");
            for (int z = 1; z < 8; z++) {
                if (x == 0 || x == 6 || z == 1 || z == 7) for (int y = 0; y <= 3; y++) b.put(new BlockPos(x, y, z), "oak_planks");
                b.put(new BlockPos(x, 4, z), "oak_planks");
                b.put(new BlockPos(x, 5, z), "oak_slab");
            }
        }
        return b;
    }

    private SchematicPlan analyze(Plan plan) {
        var blocks = plan == Plan.HUT ? hut() : plan == Plan.CLOSET ? closet() : porch();
        int w = 1 + blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int h = 1 + blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int l = 1 + blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
        var cells = new short[w * h * l];
        blocks.forEach((at, id) -> cells[(at.getY() * l + at.getZ()) * w + at.getX()] = (short) (id.equals("oak_planks") ? 1 : 2));
        var model = new SchematicFile.Model("schem", w, h, l,
                List.of("minecraft:air", "minecraft:oak_planks", "minecraft:oak_slab[type=bottom,waterlogged=false]"), cells, blocks.size(),
                0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("holes-" + plan.name().toLowerCase(Locale.ROOT), model, recipes, Map.of());
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
