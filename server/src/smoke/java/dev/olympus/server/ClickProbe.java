package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Small sites on which a click is hard to find, three workers each, who hold exactly what is missing. {@code -PlabCase} is a
 * list of them, and {@code all} plays the whole table on one server, after the single clicks of {@link AimProbe}. One name
 * alone gets {@code -PlabCopies} sites, because a crew never works the same way twice. Everything after the start is the
 * shipped builder. Dirt for the scaffold comes out of the ground, or {@code -PlabDirt=n} puts some into each pack.
 * <ul>
 * <li>{@code tail}: the resumed cottage at 130 of 142. The two end strips of the ridge are missing.
 * <li>{@code beam}: a beam over two posts, a row of stairs hanging on it, and a double chest drawn as its two halves. All
 * of them only go in from a certain side.
 * <li>{@code glass}: the lodge without its panes, some of them behind an opening one block deep.
 * <li>{@code ground}: the furnished lodge without its three doors and two double chests. The crew comes from the north, and
 * the door in the east wall only goes in from the yard behind it.
 * <li>{@code empty}: the same with an empty room. The crafting table and the furnaces are missing as well.
 * <li>{@code roof}: the finished lodge without one plank in the middle of the third roof course, and one builder with planks
 * who is already up there. {@code yard}: the same with the builder on the ground. {@code pair}: both of them. {@code carry}:
 * both, and only the one on the roof has planks. A 3 behind the name leaves three planks in a row open. There is snow on
 * the roof and in the yard.
 * </ul>
 */
public final class ClickProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CREW = Roster.SLOTS;
    private static final int GROUND = -51, HANDS = 3;
    private static final String CASE = System.getProperty("olympus.test.labCase", "tail");
    private static final boolean ALL = CASE.equals("all");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);
    private static final List<String> SITES = ALL ? List.of("empty", "empty", "ground", "ground", "beam", "glass", "tail", "tail")
            : CASE.contains(",") ? List.of(CASE.split(",")) : java.util.Collections.nCopies(Integer.getInteger("olympus.test.labCopies", 3), CASE);

    /** One situation: a drawing, the cells that are still open, and what each worker holds. */
    private record Scene(SchematicProbe.Spec spec, SchematicPlan plan, java.util.Set<BlockPos> gaps, Map<String, Integer> kit) {}

    /** The open roof plank, and where a builder stands who is up there already: eight blocks away, on the flat top. */
    private static final BlockPos PLANK = new BlockPos(12, 10, 3), ON_ROOF = new BlockPos(20, 12, 6);

    private static boolean roof(String name) { return name.matches("(roof|yard|pair|carry)3?"); }
    private static int hands(String name) { return !roof(name) ? HANDS : name.startsWith("pair") || name.startsWith("carry") ? 2 : 1; }

    private static final class Run {
        final int number;
        final String scene;
        final BlockPos origin;
        final List<Agent> crew = new ArrayList<>();
        SchematicBuild build;
        int builtAt = -1, lastPaidAt, longest, paid, due;
        Run(int number, String scene, BlockPos origin) { this.number = number; this.scene = scene; this.origin = origin; }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, ready, age = -1;
    private AimProbe clicks = ALL ? new AimProbe() : null;
    private boolean missed;

    @Override public int limit() { return BUDGET + 4000; }

    /** The analysed plan of a fixture. */
    static SchematicPlan plan(SchematicProbe.Spec spec, List<SchematicMaterials.Recipe> recipes) {
        var palette = new ArrayList<>(List.of("minecraft:air"));
        var cells = new short[spec.w() * spec.h() * spec.l()];
        spec.blocks().forEach((at, state) -> {
            if (!palette.contains(state)) palette.add(state);
            cells[(at.getY() * spec.l() + at.getZ()) * spec.w() + at.getX()] = (short) palette.indexOf(state);
        });
        return SchematicPlan.analyze(spec.name(), new SchematicFile.Model("schem", spec.w(), spec.h(), spec.l(), palette, cells,
                spec.blocks().size(), 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1), recipes, Map.of());
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (clicks != null) {
            try {
                if (clicks.tick(server, command)) clicks = null;
            } catch (AssertionError failure) {
                LOG.error("LAB_RESULT case=aim failed", failure);
                missed = true;
                clicks = null;
            }
            return false;
        }
        int hands = SITES.stream().mapToInt(ClickProbe::hands).sum();
        if (++ticks == 1) {
            check(hands >= 1 && hands <= CREW.size(), "Too many sites");
            for (int i = 0; i < hands; i++) if (player(server, new Agent(CREW.get(i), CREW.get(i))) == null) command.accept("spawn " + CREW.get(i));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            tasks = StockProbe.tasks();
            return false;
        }
        // A join takes as long as it takes.
        if (ready == 0) {
            for (int i = 0; i < hands; i++) if (player(server, new Agent(CREW.get(i), CREW.get(i))) == null) return false;
            ready = ticks;
            for (int i = 0; i < hands; i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
            }
        }
        if (ticks == ready + 20) stage(server, level);
        if (ticks < ready + 60) return false;
        if (++age == 0) for (var run : runs) for (var agent : run.crew) start(server, run, agent);
        boolean over = true;
        for (var run : runs) {
            if (run.builtAt >= 0) continue;
            for (var agent : run.crew) {
                var p = player(server, agent);
                check(p != null && p.isAlive(), "Lost " + agent.alias());
                p.getFoodData().setFoodLevel(20);
            }
            int paid = run.build.stats().paid();
            if (paid > run.paid) { run.paid = paid; run.lastPaidAt = age; }
            run.longest = Math.max(run.longest, age - run.lastPaidAt);
            if (age % 200 == 0) LOG.info("LAB_PROGRESS site={} age={} left={} crew={}", run.number, age, run.build.open(12), run.build.actions());
            if (run.build.built() || age >= BUDGET) report(level, run);
            else over = false;
        }
        if (!over) return false;
        for (var run : runs) for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        LOG.info("LAB_TOTAL case={} sites={} built={} work={} {}", CASE, runs.size(), runs.stream().filter(r -> r.build.built()).count(),
                runs.stream().map(r -> r.scene + "=" + (r.build.built() ? String.valueOf(r.builtAt) : "never")).toList(), SchematicPlace.stats.line());
        check(!missed, "A single click went wrong");
        check(Boolean.getBoolean("olympus.test.labReport") || runs.stream().allMatch(r -> r.build.built()), "Work was left open");
        return true;
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        var recipes = SchematicRecipes.capture(server);
        var archive = new SchematicArchive(Path.of("click-probe.json"));
        var scenes = new java.util.HashMap<String, Scene>();
        int next = 0;
        for (int i = 0; i < SITES.size(); i++) {
            var scene = scenes.computeIfAbsent(SITES.get(i), name -> scene(name, recipes));
            var run = new Run(i + 1, SITES.get(i), new BlockPos(100 + 64 * i, GROUND, 0));
            var spec = scene.spec();
            var plan = scene.plan();
            var done = new BitSet();
            spec.blocks().forEach((at, state) -> {
                if (!scene.gaps().contains(at)) level.setBlock(run.origin.offset(at), TwinStage.state(state), 18);
            });
            for (int t = 0; t < plan.targets.size(); t++) {
                var at = plan.targets.get(t);
                if (!scene.gaps().contains(new BlockPos(at.x(), at.y(), at.z()))) done.set(t);
            }
            run.due = plan.targets.size() - done.cardinality();
            check(run.due > 0, "Nothing to build");
            // What the crew remembers of the house after a restart.
            var receipt = new SchematicArchive.Site(plan.fingerprint, spec.name(), run.origin.getX(), run.origin.getY(), run.origin.getZ(),
                    spec.w(), spec.h(), spec.l(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
            if (roof(run.scene)) snow(level, run.origin, spec, i);
            for (int k = 0; k < hands(run.scene); k++) {
                var agent = new Agent(CREW.get(next), CREW.get(next++));
                run.crew.add(agent);
                var p = player(server, agent);
                p.getInventory().clearContent();
                boolean up = roof(run.scene) && !run.scene.startsWith("yard") && k == 0;
                if (up || !run.scene.startsWith("carry")) scene.kit().forEach((id, count) -> give(p, id, count));
                give(p, "dirt", Integer.getInteger("olympus.test.labDirt", 0));
                var at = up ? run.origin.offset(ON_ROOF) : run.origin.offset(1 + 2 * k, 0, -5);
                p.snapTo(Vec3.atBottomCenterOf(at));
                p.setDeltaMovement(Vec3.ZERO);
                p.connection.resetPosition();
            }
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, receipt);
            tasks.claims().reserveYard(run.build, run.build.area());
            runs.add(run);
        }
    }

    private static Scene scene(String name, List<SchematicMaterials.Recipe> recipes) {
        var spec = switch (name) {
            case "tail" -> TwinPlans.cottage();
            case "beam" -> beam();
            case "glass", "ground", "empty" -> TwinPlans.lodge();
            default -> {
                check(roof(name), "Unknown case " + name);
                yield TwinPlans.lodge();
            }
        };
        Map<String, Integer> kit = switch (name) {
            case "tail" -> Map.of("sandstone", 4);
            case "beam" -> Map.of("spruce_log", 7, "spruce_stairs", 7, "chest", 2);
            case "glass" -> Map.of("glass", 32);
            case "empty" -> Map.of("spruce_door", 1, "chest", 2, "crafting_table", 1, "furnace", 1);
            case "ground" -> Map.of("spruce_door", 1, "chest", 2);
            default -> Map.of("spruce_planks", 4);
        };
        java.util.function.BiPredicate<BlockPos, String> open = switch (name) {
            case "tail" -> (at, state) -> TwinPlans.cottageGaps().contains(at);
            case "beam" -> (at, state) -> at.getY() == 4 || at.getY() == 1 && at.getZ() == 2;
            case "glass" -> (at, state) -> state.endsWith("glass");
            case "empty" -> (at, state) -> state.matches(".*(_door|chest|furnace|crafting_table).*");
            case "ground" -> (at, state) -> state.contains("_door[") || state.contains("chest[");
            default -> (at, state) -> at.getY() == PLANK.getY() && at.getZ() == PLANK.getZ()
                    && Math.abs(at.getX() - PLANK.getX()) <= (name.endsWith("3") ? 1 : 0);
        };
        var gaps = spec.blocks().entrySet().stream().filter(e -> open.test(e.getKey(), e.getValue())).map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toSet());
        return new Scene(spec, plan(spec, recipes), gaps, kit);
    }

    /** One or two layers on six of ten columns of the yard and the roof, as in the scene of the two houses. */
    private static void snow(ServerLevel level, BlockPos origin, SchematicProbe.Spec spec, long seed) {
        var random = new java.util.Random(seed * 17 + 3);
        for (int x = -8; x < spec.w() + 8; x++) for (int z = -8; z < spec.l() + 8; z++) {
            double chance = random.nextDouble();
            if (chance > 0.6 || x == ON_ROOF.getX() && z == ON_ROOF.getZ()) continue;
            var at = origin.offset(x, spec.h() + 1, z);
            while (at.getY() > GROUND - 3 && level.getBlockState(at).isAir()) at = at.below();
            var snow = net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, chance < 0.2 ? 2 : 1);
            if (snow.canSurvive(level, at.above())) level.setBlock(at.above(), snow, 18);
        }
    }

    /** Nine wide on a floor of planks. The ends of the beam are free, so its first log can get a temporary face there. */
    private static SchematicProbe.Spec beam() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 3; z++) b.put(new BlockPos(x, 0, z), "minecraft:spruce_planks");
        for (int y = 1; y <= 3; y++) for (int x : new int[]{1, 7}) b.put(new BlockPos(x, y, 1), "minecraft:spruce_log[axis=y]");
        for (int x = 1; x <= 7; x++) {
            b.put(new BlockPos(x, 4, 1), "minecraft:spruce_log[axis=x]");
            b.put(new BlockPos(x, 4, 0), "minecraft:spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
        }
        b.put(new BlockPos(3, 1, 2), "minecraft:chest[facing=north,type=left,waterlogged=false]");
        b.put(new BlockPos(4, 1, 2), "minecraft:chest[facing=north,type=right,waterlogged=false]");
        return new SchematicProbe.Spec("beam", 9, 5, 3, b);
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), run.build.member(agent), run.build::finished);
    }

    private void report(ServerLevel level, Run run) {
        run.builtAt = age;
        if (run.scene.equals("beam")) LOG.info("LAB_CHEST site={} usable={}", run.number, usable(level, run.origin.offset(3, 1, 2)));
        if (run.scene.equals("ground") || run.scene.equals("empty")) for (int x : new int[]{8, 15}) LOG.info("LAB_CHEST site={} usable={}", run.number, usable(level, run.origin.offset(x, 1, 11)));
        if (run.scene.equals("ground") || run.scene.equals("empty")) for (var at : List.of(new BlockPos(12, 1, 1), new BlockPos(13, 1, 1), new BlockPos(23, 1, 6)))
            LOG.info("LAB_DOOR site={} at={} state={}", run.number, at.toShortString(), level.getBlockState(run.origin.offset(at)));
        var stats = run.build.stats();
        LOG.info("LAB_RESULT case={} site={} built={} ticks={} placed={}/{} longestGap={} {} left={}", run.scene, run.number, run.build.built(), age,
                stats.paid(), run.due, run.longest, stats.line(run.origin), run.build.open(12));
    }

    /** One container of 54 places behind both halves, and nothing that keeps the lid shut. */
    private static String usable(ServerLevel world, BlockPos left) {
        var state = world.getBlockState(left);
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock chest)) return "none: " + state;
        var all = net.minecraft.world.level.block.ChestBlock.getContainer(chest, state, world, left, false);
        return (all == null ? "shut" : all.getContainerSize() + " places") + " " + state + " " + world.getBlockState(left.east());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (count > 0) check(p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count)),
                "Cannot carry " + id);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
