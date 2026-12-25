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
 * <li>{@code column}: a room with a closed ceiling two planks thick and an open doorway. After a restart four blocks of the
 * crew's own dirt stand in it, and the top one fills the last open cell of the ceiling. From no place does it show while
 * the one under it stands. The plank and the door wait for that. The crew stands before the doorway, where it sees the column.
 * <li>{@code away}: the same with the crew nine blocks off, too far for a column in passing, and with nothing else to do.
 * <li>{@code shut}: a small house with every block laid and its door shut. After a restart one block of the crew's own dirt
 * stands in the room, and both builders are outside. It counts once the dirt is gone, the door is shut and nobody is inside.
 * <li>{@code drift}: the same small house with snow on two cells of the floor in place of the dirt. No receipt names it.
 * <li>{@code meet}: the same small house with nothing left to do and both builders in the room. The second one gets its order
 * at the moment the first has its feet in the doorway, so it looks for a way out while that door stands open.
 * <li>{@code bank}: a house of nine by thirteen places with two open doorways and three blocks of earth before both of them.
 * Two corners of the roof are missing, which nobody can lay from inside, and all three builders are inside.
 * <li>{@code lid}: the same small house with its door shut and nine open tiles in the middle of its roof. One builder is inside
 * with empty hands, the other comes from the yard with the planks. It counts once the roof is on and nobody is inside.
 * <li>{@code pen}: the same without the door and with three blocks of earth before the doorway, so the room is shut.
 * <li>{@code guest}: the same with a visitor of no crew in the room, right under the middle tile, and one builder. The visitor
 * stands still for 600 ticks and is then taken away. LAB_GUEST says how many of the nine tiles are in by then: eight can be.
 * <li>{@code post}: the cottage without the last log of a corner post and the two blocks of the roof above and behind it, the
 * end of an ordinary order. The outer block of the roof gets a temporary face under it, and that face stands before the only
 * open side of the log. It is of stone, two of five have a pickaxe for it and two have nothing. The log comes once the face stands.
 * <li>{@code face}: the same cottage a little later. The outer block of the roof is in and its stone face stands before the
 * open side of the log from the start, so that it does not matter who asks first.
 * <li>{@code moat}: the small house without one plank of its wall. The crew remembers a step of earth of its own
 * fourteen blocks away, and water lies round it. It counts once the plank is in, and nobody has to get at the step.
 * <li>{@code vent}: the lodge without its three doors. The builder with the doors stands in the open gable, seven blocks up on
 * both sides, with eighteen of twenty health from the last way down and not hungry enough to eat. The other has nothing.
 * <li>{@code hall}: the same with the lodge and the support for its plank at 7,5,2, the case that kept two laps open.
 * <li>{@code kiln}: the last furnace of the crew stands behind a finished house, which is the only way through a long wall. Its
 * two doors stand open. As soon as the first builder is in the room the setup shuts both, like a last door that goes in behind
 * somebody. Two mates with pickaxes stand beside the furnace. {@code chase}: the mates have none, so the one in the house has
 * to come out and take it. It counts once the furnace is gone and nobody is inside, with the doors shut if they were.
 * <li>{@code loft}: the small house without its two doors. Both are in the pack of somebody on a pillar of obsidian twelve blocks
 * up, four blocks from the wall, with nothing to climb down with. A mate on the ground has ten boards, and another one has nothing.
 * <li>{@code purlin}: the lodge without two logs under the roof and three planks of the course over them, the end of an ordinary
 * order. The planks wait for the logs. Two builders are left in the yard, with eight and five logs and no earth, and round the
 * house lies bare rock that nobody has a pickaxe for.
 * <li>{@code ridge}: the same yard and the lodge with five planks open in the middle of the roof, four blocks from its edge and
 * further. The two builders have twelve planks each and no earth.
 * <li>{@code pick}: the lodge with a cobblestone in the middle of its floor. The builder beside it has no pickaxe, the one at the far
 * wall has. Each has a board for the place.
 * <li>{@code pond}: the lodge without the lowest logs of its west wall. One builder has 25 logs and starts on the edge of a stone in a
 * pond beside the house. It gets back onto the stone or falls in, and no way on foot leads off. The other one, in the yard, has none.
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
    private static boolean dirt(String name) { return name.equals("column") || name.equals("away"); }
    private static boolean closed(String name) { return name.matches("shut|drift|meet|hall"); }
    private static boolean roofless(String name) { return name.matches("lid|pen|guest"); }
    private static boolean loft(String name) { return name.equals("loft"); }
    private static boolean purlin(String name) { return name.equals("purlin") || name.equals("ridge"); }
    private static boolean kiln(String name) { return name.equals("kiln") || name.equals("chase"); }
    private static int hands(String name) { return post(name) ? 5 : name.equals("vent") || name.equals("moat") || name.equals("pick") || name.equals("pond") || purlin(name) ? 2 : closed(name) || roofless(name) ? 2 : kiln(name) || loft(name) ? 3 : !roof(name) ? HANDS : name.startsWith("pair") || name.startsWith("carry") ? 2 : 1; }

    private static boolean post(String name) { return name.equals("post") || name.equals("face"); }

    /** The last log of a corner post, the block above it, and the one that hangs over the yard behind that. */
    private static final java.util.Set<BlockPos> POST = java.util.Set.of(new BlockPos(5, 3, 5), new BlockPos(5, 4, 5), new BlockPos(5, 4, 6));

    /** Two logs under the third roof course, and three of its planks. */
    private static final java.util.Set<BlockPos> PURLIN = java.util.Set.of(PLANK.below(), PLANK.below().east(), PLANK, PLANK.east(), PLANK.east(2));

    /** Five planks of the flat top in the middle of the lodge. */
    private static final java.util.Set<BlockPos> RIDGE = java.util.Set.of(new BlockPos(17, 11, 5), new BlockPos(16, 11, 6), new BlockPos(17, 11, 6),
            new BlockPos(18, 11, 6), new BlockPos(17, 11, 7));

    /** On the wall in the open gable of the lodge. */
    private static final BlockPos VENT = new BlockPos(2, 8, 6);
    /** A stone with water on all sides, one block deep. */
    private static final BlockPos STONE = new BlockPos(-5, -1, 1);
    /** In the middle of the hall floor. */
    private static final BlockPos BOARD = new BlockPos(12, 0, 6);

    /** What each of the five holds in the case post. The last one gets the log, and still has a long way to go. */
    private static final List<Map<String, Integer>> PACKS = List.of(Map.of(), Map.of(),
            Map.of("sandstone", 3, "cobblestone", 26, "stone_pickaxe", 1), Map.of("wooden_pickaxe", 1), Map.of());

    /** The last block of {@link #POST}, and the ticks after which the log comes without a face as well. */
    private static final BlockPos EAVES = new BlockPos(5, 4, 6);
    private static final int LATE = 1500;
    /** The stone face under {@link #EAVES}. */
    private static final BlockPos FACE = EAVES.below();

    /** In the case moat, the one open plank of the wall, and the step in the pool. */
    private static final BlockPos PLUG = new BlockPos(0, 2, 3), ISLE = new BlockPos(3, 0, -14);

    private static final class Run {
        final int number;
        final String scene;
        final BlockPos origin;
        final List<Agent> crew = new ArrayList<>();
        SchematicBuild build;
        int builtAt = -1, lastPaidAt, longest, paid, due;
        String wrong = "";
        boolean shut;
        /** Who still waits for the order, see the case meet. */
        Agent late;
        /** Stands in the room and belongs to no crew, see the case guest. */
        Agent guest;
        SchematicProbe.Spec spec;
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
        if (++age == 0) for (var run : runs) for (var agent : run.crew) {
            // Whoever is well fed heals a little before it begins.
            if (run.scene.equals("vent") && agent == run.crew.getFirst()) player(server, agent).setHealth(18);
            if (agent != run.late) start(server, run, agent);
        }
        boolean over = true;
        for (var run : runs) {
            if (run.builtAt >= 0) continue;
            for (var agent : run.crew) {
                var p = player(server, agent);
                check(p != null && p.isAlive(), "Lost " + agent.alias());
                p.getFoodData().setFoodLevel(run.scene.equals("vent") ? 17 : 20);
            }
            if (run.late != null && player(server, run.crew.getFirst()).blockPosition().equals(run.origin.offset(DOOR))) {
                LOG.info("LAB_MEET site={} age={} open={}", run.number, age, level.getBlockState(run.origin.offset(DOOR)).getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
                start(server, run, run.late);
                run.late = null;
            }
            if (run.guest != null && age == STAY) {
                LOG.info("LAB_GUEST site={} age={} laid={}", run.number, age, run.build.stats().paid());
                put(player(server, run.guest), run.origin.offset(-12, 0, -12));
            }
            int paid = run.build.stats().paid();
            if (paid > run.paid) { run.paid = paid; run.lastPaidAt = age; }
            run.longest = Math.max(run.longest, age - run.lastPaidAt);
            if (age % 200 == 0) LOG.info("LAB_PROGRESS site={} age={} left={} crew={}", run.number, age, run.build.open(12), run.build.actions());
            if (purlin(run.scene) && age % 200 == 0) LOG.info("LAB_PACKS site={} age={} {}", run.number, age, run.crew.stream()
                    .map(agent -> agent.alias() + "=" + new java.util.TreeMap<>(SchematicSupply.held(player(server, agent)))).toList());
            if (post(run.scene) && !run.shut) {
                boolean face = java.util.Arrays.stream(net.minecraft.core.Direction.values()).anyMatch(side -> level.getBlockState(run.origin.offset(EAVES).relative(side))
                        .is(net.minecraft.world.level.block.Blocks.COBBLESTONE));
                if (face || age >= LATE) {
                    run.shut = true;
                    give(player(server, run.crew.getLast()), "spruce_log", 1);
                    LOG.info("LAB_FACE site={} age={} face={}", run.number, age, face);
                }
            }
            if (post(run.scene) && age % 100 == 50) LOG.info("LAB_POST site={} age={} held={} standing={}", run.number, age, run.build.held(4), run.build.standing(6));
            if (kiln(run.scene) && !run.shut) shutBehind(level, run, player(server, run.crew.getFirst()));
            if (run.build.built() || age >= BUDGET) {
                run.wrong = wrong(server, run);
                if (closed(run.scene) || kiln(run.scene) || run.scene.equals("bank") || roofless(run.scene)) LOG.info("LAB_SHUT case={} site={} ticks={} wrong=\"{}\"", run.scene, run.number, age, run.wrong);
                report(level, run);
            }
            else over = false;
        }
        if (!over) return false;
        for (var run : runs) for (var agent : run.crew) tasks.cancel(agent, player(server, agent));
        LOG.info("LAB_TOTAL case={} sites={} built={} work={} {}", CASE, runs.size(), runs.stream().filter(r -> r.build.built()).count(),
                runs.stream().map(r -> r.scene + "=" + (r.build.built() ? String.valueOf(r.builtAt) : "never")).toList(), SchematicPlace.stats.line());
        check(!missed, "A single click went wrong");
        check(Boolean.getBoolean("olympus.test.labReport") || runs.stream().allMatch(r -> r.build.built() && r.wrong.isEmpty()), "Work was left open");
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
            run.spec = spec;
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
            check(run.due > 0 || closed(run.scene) || kiln(run.scene), "Nothing to build");
            // What the crew remembers of the house after a restart.
            var temporary = new ArrayList<List<Integer>>();
            for (var cell : left(run.scene)) {
                var at = run.origin.offset(cell);
                boolean snow = run.scene.equals("drift");
                level.setBlock(at, (snow ? net.minecraft.world.level.block.Blocks.SNOW : run.scene.equals("face") ? net.minecraft.world.level.block.Blocks.COBBLESTONE : net.minecraft.world.level.block.Blocks.DIRT).defaultBlockState(), 18);
                if (!snow) temporary.add(List.of(at.getX(), at.getY(), at.getZ()));
            }
            var receipt = new SchematicArchive.Site(plan.fingerprint, spec.name(), run.origin.getX(), run.origin.getY(), run.origin.getZ(),
                    spec.w(), spec.h(), spec.l(), plan.targets.size(), SchematicArchive.encode(done), temporary, false, true);
            if (roof(run.scene)) snow(level, run.origin, spec, i);
            if (kiln(run.scene)) behind(level, run.origin);
            if (purlin(run.scene)) rock(level, run.origin, spec);
            if (run.scene.equals("pond")) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0)
                level.setBlock(run.origin.offset(STONE).offset(x, 0, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), 18);
            if (run.scene.equals("pick"))
                level.setBlock(run.origin.offset(BOARD), net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState(), 18);
            if (loft(run.scene)) for (int y = 0; y < LOFT.getY(); y++) level.setBlock(run.origin.offset(LOFT.atY(y)), net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState(), 18);
            if (run.scene.equals("moat")) {
                for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = 1; y <= 3; y++)
                    level.setBlock(run.origin.offset(ISLE).offset(x, -y, z), (y == 3 || x == 0 && z == 0 ? net.minecraft.world.level.block.Blocks.STONE
                            : net.minecraft.world.level.block.Blocks.WATER).defaultBlockState(), 18);
            }
            if (run.scene.equals("bank")) for (int x = -3; x < 18; x++) for (int y = 0; y < 4; y++) for (int z = 1; z <= 4; z++) for (int at : new int[]{-z, 10 + z})
                level.setBlock(run.origin.offset(x, y, at), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
            if (run.scene.equals("pen") || run.scene.equals("guest")) for (int x = 1; x <= 5; x++) for (int y = 0; y < 3; y++) for (int z = 1; z <= 3; z++)
                level.setBlock(run.origin.offset(x, y, -z), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 18);
            for (int k = 0; k < hands(run.scene); k++) {
                var agent = new Agent(CREW.get(next), CREW.get(next++));
                if (run.scene.equals("guest") && k == 0) run.guest = agent;
                else run.crew.add(agent);
                var p = player(server, agent);
                p.getInventory().clearContent();
                if (post(run.scene)) {
                    PACKS.get(k).forEach((id, count) -> give(p, id, count));
                    put(p, k == 4 ? run.origin.offset(2, 0, -60) : run.origin.offset(-2 + 2 * k, 0, k == 0 ? -3 : 9));
                    continue;
                }
                if (run.scene.equals("vent")) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, k == 0 ? run.origin.offset(VENT) : run.origin.offset(-5, 0, 6));
                    continue;
                }
                if (run.scene.equals("pond")) {
                    if (k == 0) scene.kit().forEach((id, count) -> give(p, id, count));
                    put(p, k == 0 ? run.origin.offset(STONE).above() : run.origin.offset(-4, 0, 9));
                    if (k == 0) {
                        p.snapTo(p.position().add(.74, 0, 0));
                        p.connection.resetPosition();
                    }
                    continue;
                }
                if (run.scene.equals("pick")) {
                    scene.kit().forEach((id, count) -> give(p, id, count));
                    if (k == 1) give(p, "wooden_pickaxe", 1);
                    put(p, run.origin.offset(9 + 6 * k, 1, 5));
                    continue;
                }
                boolean up = roof(run.scene) && !run.scene.startsWith("yard") && k == 0;
                if (loft(run.scene) ? k == 0 : up || !run.scene.startsWith("carry") && !(roofless(run.scene) && k == 0)) scene.kit().forEach((id, count) -> give(p, id, count));
                if (loft(run.scene) && k == 1) give(p, "oak_planks", 10);
                if (run.scene.equals("purlin")) give(p, "spruce_log", k == 0 ? 8 : 5);
                if (run.scene.equals("ridge")) give(p, "spruce_planks", 12);
                give(p, "dirt", Integer.getInteger("olympus.test.labDirt", 0));
                var at = up ? run.origin.offset(ON_ROOF) : loft(run.scene) && k == 0 ? run.origin.offset(LOFT) : run.scene.equals("bank") ? run.origin.offset(4 + 3 * k, 1, 5) : run.scene.equals("meet") ? run.origin.offset(3 - 2 * k, 1, 4)
                        : roofless(run.scene) && k == 0 ? run.origin.offset(3, 1, 3) : kiln(run.scene) && k > 0 ? run.origin.offset(OVEN).offset(k == 1 ? -2 : 2, 0, 1)
                        : run.origin.offset(1 + 2 * k, 0, run.scene.equals("column") ? -2 : -5);
                if (kiln(run.scene) && (k == 0 || run.scene.equals("kiln"))) give(p, "iron_pickaxe", 1);
                put(p, at);
            }
            run.build = new SchematicBuild(plan, run.origin, run.crew, tasks, archive, recipes, receipt);
            tasks.claims().reserveYard(run.build, run.build.area());
            if (run.scene.equals("meet")) run.late = run.crew.getLast();
            runs.add(run);
        }
    }

    private static void put(EntityPlayerMPFake p, BlockPos at) {
        p.snapTo(Vec3.atBottomCenterOf(at));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static Scene scene(String name, List<SchematicMaterials.Recipe> recipes) {
        var spec = switch (name) {
            case "tail", "post", "face" -> TwinPlans.cottage();
            case "beam" -> beam();
            case "column", "away" -> column();
            case "shut", "drift", "meet", "lid", "moat" -> shut(false);
            case "pen", "guest" -> pen();
            case "bank" -> bank();
            case "kiln", "chase" -> shut(true);
            case "loft" -> closed();
            case "glass", "ground", "empty", "hall", "vent", "pick", "pond", "purlin", "ridge" -> TwinPlans.lodge();
            default -> {
                check(roof(name), "Unknown case " + name);
                yield TwinPlans.lodge();
            }
        };
        Map<String, Integer> kit = switch (name) {
            case "tail" -> Map.of("sandstone", 4);
            case "post", "face", "purlin", "ridge" -> Map.of();
            case "vent" -> Map.of("spruce_door", 3);
            case "pick" -> Map.of("spruce_planks", 1);
            case "pond" -> Map.of("spruce_log", 25);
            case "beam" -> Map.of("spruce_log", 7, "spruce_stairs", 7, "chest", 2);
            case "column", "away" -> Map.of("oak_planks", 1, "oak_door", 1);
            case "loft" -> Map.of("oak_door", 2);
            case "shut", "drift", "meet", "hall", "kiln", "chase" -> Map.of("dirt", 8);
            case "bank", "moat" -> Map.of("oak_planks", 2, "dirt", 16);
            case "lid", "pen", "guest" -> Map.of("oak_planks", 64, "dirt", 16);
            case "glass" -> Map.of("glass", 32);
            case "empty" -> Map.of("spruce_door", 1, "chest", 2, "crafting_table", 1, "furnace", 1);
            case "ground" -> Map.of("spruce_door", 1, "chest", 2);
            default -> Map.of("spruce_planks", 4);
        };
        java.util.function.BiPredicate<BlockPos, String> open = switch (name) {
            case "post" -> (at, state) -> POST.contains(at);
            case "purlin" -> (at, state) -> PURLIN.contains(at);
            case "ridge" -> (at, state) -> RIDGE.contains(at);
            case "pick" -> (at, state) -> at.equals(BOARD);
            case "pond" -> (at, state) -> at.getX() == 2 && at.getY() == 1 && state.contains("_log[");
            case "face" -> (at, state) -> POST.contains(at) && !at.equals(EAVES);
            case "vent" -> (at, state) -> state.contains("_door[");
            case "moat" -> (at, state) -> at.equals(PLUG);
            case "tail" -> (at, state) -> TwinPlans.cottageGaps().contains(at);
            case "beam" -> (at, state) -> at.getY() == 4 || at.getY() == 1 && at.getZ() == 2;
            case "column", "away" -> (at, state) -> at.equals(COLUMN) || state.contains("_door[");
            case "shut", "drift", "meet", "hall", "kiln", "chase" -> (at, state) -> false;
            case "bank" -> (at, state) -> at.getY() == 4 && (at.getX() == 0 && at.getZ() == 0 || at.getX() == 14 && at.getZ() == 10);
            case "lid", "pen", "guest" -> (at, state) -> at.getY() == 4 && Math.abs(at.getX() - 3) < 2 && Math.abs(at.getZ() - 3) < 2;
            case "glass" -> (at, state) -> state.endsWith("glass");
            case "empty" -> (at, state) -> state.matches(".*(_door|chest|furnace|crafting_table).*");
            case "ground" -> (at, state) -> state.contains("_door[") || state.contains("chest[");
            case "loft" -> (at, state) -> state.contains("_door[");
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

    /** Rock in place of the grass and the earth under it, nineteen blocks all round. */
    private static void rock(ServerLevel level, BlockPos origin, SchematicProbe.Spec spec) {
        for (int x = -19; x < spec.w() + 19; x++) for (int z = -19; z < spec.l() + 19; z++) for (int y = -1; y >= -4; y--) {
            var at = origin.offset(x, y, z);
            var state = level.getBlockState(at);
            if (state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || state.is(net.minecraft.world.level.block.Blocks.DIRT))
                level.setBlock(at, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 18);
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

    /** The open cell in the ceiling of {@link #column}, right over the crew's own dirt. */
    private static final BlockPos COLUMN = new BlockPos(3, 4, 3);

    /** One room of seven by seven, three high, under two layers of planks. */
    private static SchematicProbe.Spec column() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, doorway = x == 3 && z == 0 && (y == 1 || y == 2);
            if (y == 0 || y >= 4 || wall && !doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
            else if (doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        }
        return new SchematicProbe.Spec("column", 7, 6, 7, b);
    }

    private static final BlockPos DOOR = new BlockPos(3, 1, 0);

    /** The crew's own dirt that a restart finds in the house. */
    private static List<BlockPos> left(String name) {
        if (name.equals("moat")) return List.of(ISLE);
        if (name.equals("face")) return List.of(FACE);
        if (dirt(name)) return java.util.stream.IntStream.rangeClosed(1, COLUMN.getY()).mapToObj(COLUMN::atY).toList();
        return !closed(name) || name.equals("meet") ? List.of() : name.equals("shut") ? List.of(new BlockPos(3, 1, 4))
                : name.equals("drift") ? List.of(new BlockPos(3, 1, 4), new BlockPos(1, 1, 1))
                : List.of(new BlockPos(7, 1, 2), new BlockPos(7, 2, 2), new BlockPos(7, 3, 2));
    }

    /** Where the one with both doors stands. */
    private static final BlockPos LOFT = new BlockPos(-4, 12, 3);

    /** The house of {@link #shut} with a door in both walls, both drawn shut. */
    private static SchematicProbe.Spec closed() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        shut(true).blocks().forEach((at, state) -> b.put(at, state.replace("open=true", "open=false")));
        return new SchematicProbe.Spec("loft", 7, 5, 7, b);
    }

    /** The furnace behind the house, on the ground. */
    private static final BlockPos OVEN = new BlockPos(3, 0, 11);

    /** A wall of stone runs on from the house for 24 blocks to either side. */
    private static void behind(ServerLevel level, BlockPos origin) {
        for (int x = -24; x < 31; x++) for (int y = 0; y < 4; y++) if (x < 0 || x > 6)
            level.setBlock(origin.offset(x, y, 3), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 18);
        var at = origin.offset(OVEN);
        level.setBlock(at, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 18);
        ((StorageMark) level.getBlockEntity(at)).olympus$placed(Long.MIN_VALUE);
        KilnArchive.of(level).add(at, origin, at.north());
    }

    private static void shutDoors(ServerLevel level, BlockPos origin) {
        for (int z : new int[]{0, 6}) for (int y = 1; y <= 2; y++) {
            var at = origin.offset(3, y, z);
            level.setBlock(at, level.getBlockState(at).setValue(net.minecraft.world.level.block.DoorBlock.OPEN, false), 18);
        }
    }

    private static void shutBehind(ServerLevel level, Run run, EntityPlayerMPFake first) {
        var at = first.position().subtract(Vec3.atLowerCornerOf(run.origin));
        if (at.x < 1 || at.x > 6 || at.z < 2 || at.z > 5) return;
        shutDoors(level, run.origin);
        run.shut = true;
        LOG.info("LAB_BEHIND site={} the doors are shut", run.number);
    }

    /** One room of five by five under a flat roof, with a door in the north wall and no window. With a second one in the south
     * wall both are drawn open, since a crew takes an open door for one that is still missing. */
    private static SchematicProbe.Spec shut(boolean both) {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            boolean wall = x == 0 || z == 0 || x == 6 || z == 6, door = x == DOOR.getX() && (z == DOOR.getZ() || both && z == 6) && (y == 1 || y == 2);
            if (door) b.put(new BlockPos(x, y, z), "minecraft:oak_door[facing=south,half=" + (y == 1 ? "lower" : "upper") + ",hinge=left,open=" + both + ",powered=false]");
            else if (y == 0 || y == 4 || wall) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec(both ? "through" : "shut", 7, 5, 7, b);
    }

    /** How long the visitor stays. */
    private static final int STAY = 600;

    /** The small house with an open doorway in place of the door. */
    private static SchematicProbe.Spec pen() {
        var b = new java.util.LinkedHashMap<>(shut(false).blocks());
        b.values().removeIf(state -> state.contains("_door["));
        return new SchematicProbe.Spec("pen", 7, 5, 7, b);
    }

    /** A room of nine by thirteen places, three high, with a doorway without a door in both long walls. */
    private static SchematicProbe.Spec bank() {
        var b = new java.util.LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) for (int z = 0; z < 11; z++) for (int x = 0; x < 15; x++) {
            boolean wall = x == 0 || z == 0 || x == 14 || z == 10, doorway = x == 7 && (z == 0 || z == 10) && (y == 1 || y == 2);
            if (y == 0 || y == 4 || wall && !doorway) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        return new SchematicProbe.Spec("bank", 15, 5, 11, b);
    }

    /** What is wrong with a closed house now that the work is over, or nothing. */
    private String wrong(MinecraftServer server, Run run) {
        var level = server.overworld();
        var out = new ArrayList<String>();
        if (!closed(run.scene) && !kiln(run.scene) && !roofless(run.scene)) return "";
        if (run.late != null) out.add("the two never met in the doorway");
        if (kiln(run.scene) && !level.getBlockState(run.origin.offset(OVEN)).isAir()) out.add("the furnace still stands");
        for (var cell : left(run.scene)) if (!level.getBlockState(run.origin.offset(cell)).isAir()) out.add("something at " + cell.toShortString());
        run.spec.blocks().forEach((at, state) -> {
            if (!state.contains("_door[") || kiln(run.scene) && !run.shut) return;
            var door = level.getBlockState(run.origin.offset(at));
            if (!(door.getBlock() instanceof net.minecraft.world.level.block.DoorBlock)) out.add("no door at " + at.toShortString());
            else if (door.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) out.add("an open door at " + at.toShortString());
        });
        // Between the walls. The strip under the eaves of the lodge belongs to the drawing and still is outside.
        var room = !run.scene.equals("hall") ? new net.minecraft.world.phys.AABB(1, 0, 1, 6, roofless(run.scene) ? 4 : 12, 6) : new net.minecraft.world.phys.AABB(3, 0, 2, 23, 12, 12);
        for (var agent : run.crew) if (room.contains(player(server, agent).position().subtract(Vec3.atLowerCornerOf(run.origin)))) out.add(agent.alias() + " is inside");
        return String.join(", ", out);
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
