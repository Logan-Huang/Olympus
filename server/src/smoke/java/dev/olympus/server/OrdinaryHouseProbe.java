package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Phases 245-247: a house in ordinary play. An empty-handed crew joins at the natural spawn of a generated
 * world with the production defaults. Nothing is given, moved or built, and no site is chosen for them.
 * 245 waits for the crew's own founding home. 246 says "build a house near me" with no Studio design saved.
 * 247 says it with one saved. The order starts where the shipped chat route does after its permission checks,
 * from a point the owner could stand on. Finding that point reads the heightmap, for the test's owner only.
 * With {@code houseBoot} the first server of a pair stops at half a house, and the second must finish that house.
 * The probe logs what every resident is doing at intervals, so a stall names its reason.
 * {@link PocketWatch} counts how long each resident stood in a pocket without a way out on foot.
 * {@link TreeAudit} counts the trees the crew left half cut. {@code houseAfter} keeps the world running that many
 * ticks after the house stands, as an owner does, so that trees the crew still finishes do not count as left behind.
 */
public final class OrdinaryHouseProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int PHASE = Integer.getInteger("olympus.test.phase", 0);
    private static final String DESIGN = "Studio-Mossmere-Cottage.schem";
    /** "build a simple house near me", which leaves a saved Studio design alone. */
    private static final boolean SIMPLE = Boolean.getBoolean("olympus.test.houseSimple");

    private static final String DESIGN_NAME = System.getProperty("olympus.test.houseDesign", "small");
    /** The two houses of the live game, drawn at the moment of the order from what the crew has seen by then. */
    private static final boolean DRAWN = DESIGN_NAME.equals("lodge") || DESIGN_NAME.equals("cottage");

    private final int budget = Integer.getInteger("olympus.test.houseTicks", 48_000);
    private final int crew = Math.clamp(Integer.getInteger("olympus.test.houseCrew", 10), 3, Roster.SLOTS.size());
    private final float rate = Float.parseFloat(System.getProperty("olympus.test.houseRate", "100"));
    private final int askAt = Integer.getInteger("olympus.test.houseAsk", 600);
    /** Percent of the house after which one builder is called away once, as a night fight does. Zero leaves the crew alone. */
    private final int interruptAt = Integer.getInteger("olympus.test.houseInterrupt", 0);
    private final boolean relief = Boolean.getBoolean("olympus.test.houseRelief");
    private BaseProject interruptedSite;
    private Agent departed;
    private int departedSlot;
    private boolean replaced;
    private static final String BOOT = System.getProperty("olympus.test.houseBoot", "");
    private final int every = Integer.getInteger("olympus.test.houseLog", 600);
    private final int after = Integer.getInteger("olympus.test.houseAfter", 0);
    private final Map<String, Integer> deaths = new HashMap<>();
    private int finishedAt = -1;
    private TreeAudit audit;
    private final BenchAudit benches = new BenchAudit();
    private final PocketWatch holes = new PocketWatch(40, 130);
    private AgentManager manager;
    private Tasks tasks;
    private Initiative initiative;
    private Object lastEvent;
    private String lastStatus = "";
    private int ticks, projects, siteTick = -1, firstBlock = -1;
    private Object lastProject;
    private boolean ordered, interrupted;
    private int orderedAt;
    private BlockPos stand;
    private long started;
    private OrderTimeline timeline;
    private final WayCount ways = new WayCount(LOG);

    public static List<String> crew() {
        return Roster.SLOTS.subList(0, Math.clamp(Integer.getInteger("olympus.test.houseCrew", 10), 3, Roster.SLOTS.size()));
    }

    public static int limit() { return Integer.getInteger("olympus.test.houseTicks", 48_000) + Integer.getInteger("olympus.test.houseAfter", 0) + 6000; }

    public boolean tick(MinecraftServer server, java.util.function.Consumer<String> command) {
        var list = server.getPlayerList();
        var world = server.overworld();
        if (ticks == 0) {
            if (list.getPlayerCount() < crew) return false;
            for (var slot : crew()) {
                var p = list.getPlayer(new Agent(slot, slot).id());
                if (p == null || !p.onGround()) return false;
                check(BOOT.equals("return") || p.getInventory().isEmpty(), "Expected no starting items for " + slot);
            }
            begin(server, world);
        }
        ticks++;
        audit.tick(world);
        if (finishedAt >= 0) {
            if (ticks % every == 0) report(server);
            if (ticks - finishedAt < after) return false;
            report(server);
            audit.report(server, "after");
            benches(world, "after");
            return true;
        }
        for (var slot : crew()) {
            var p = list.getPlayer(new Agent(slot, slot).id());
            if (p == null) continue;
            int dead = p.getStats().getValue(Stats.CUSTOM, Stats.DEATHS);
            Integer before = deaths.put(slot, dead);
            if (before != null && dead > before) LOG.info("ORDINARY death agent={} tick={}", slot, ticks);
            holes.tick(world, slot, p, ticks, tasks.state(new Agent(slot, slot)));
            benches.tick(world, slot, p, ticks, tasks.state(new Agent(slot, slot)));
            ways.look(slot, (carpet.patches.EntityPlayerMPFake) p, state(new Agent(slot, slot)), ticks);
        }
        events();
        if (PHASE != 245 && !ordered && ticks >= askAt && (ticks - askAt) % 1200 == 0) order(server);
        if (DRAWN && ordered && ticks <= orderedAt + 600 && (ticks - orderedAt) % 200 == 0) {
            LiveSnapshot live = field(manager, "live");
            var plan = DESIGN_NAME.equals("lodge") ? TwinPlans.lodge() : TwinPlans.cottage();
            PlotMap.log(LOG, ticks, world, live.districtChart(), stand.relative(Direction.SOUTH, Math.max(plan.w(), plan.l()) / 2 + 3), plan.w(), plan.l());
        }
        BaseProject project = field(manager, "project");
        SchematicBuild schematic = field(manager, "schematic");
        if (ordered) {
            if (timeline == null) timeline = new OrderTimeline(LOG, ticks);
            // While a saved design is still being read there is no site. The crew's own first home is not the order.
            timeline.tick(ticks, crew().stream().map(slot -> new Agent(slot, slot)).toList(),
                    agent -> (carpet.patches.EntityPlayerMPFake) list.getPlayer(agent.id()), this::state, schematic,
                    PHASE == 247 && !SIMPLE ? null : project, world);
        }
        if (ordered && targets > 0 && schematic != null) {
            int placements = (int) field(schematic, "n");
            check(placements == targets, "The drawing of " + targets + " blocks has " + placements + " left on this seed");
        }
        if (schematic != null) late.computeIfAbsent(schematic, key -> new LateBlocks(LOG, "order-" + (late.size() + 1))).look(schematic, ticks);
        Object current = project != null ? project : schematic;
        if (current != null && current != lastProject) {
            projects++;
            LOG.info("ORDINARY project number={} tick={} status={}", projects, ticks, manager.projectStatus());
        }
        lastProject = current;
        String status = manager.projectStatus();
        String brief = status.replaceAll("[0-9]+ checked, [0-9]+ feasible", "");
        if (!brief.equals(lastStatus)) {
            LOG.info("ORDINARY status tick={} {}", ticks, status);
            lastStatus = brief;
        }
        int placed = placements(status);
        if (siteTick < 0 && status.contains(" at ") && (project == null || project.active())) siteTick = ticks;
        if (firstBlock < 0 && placed > 0) {
            firstBlock = ticks;
            LOG.info("ORDINARY first_block tick={} status={}", ticks, status);
        }
        if (interruptAt > 0 && !interrupted && project != null && project.active() && placed * 100 >= interruptAt * project.total()) {
            var build = project;
            var builder = project.builders().stream().filter(build::working).findFirst().orElse(project.builders().getFirst());
            LOG.info("ORDINARY interrupt tick={} agent={} status={}", ticks, builder.alias(), status);
            if (relief) {
                // Exercise a different backpack, even when the original builder is nearest.
                interruptedSite = project;
                departed = builder;
                departedSlot = project.builders().indexOf(builder);
                project.approaches.failed(builder, server.getTickCount());
            }
            tasks.cancel(builder, (carpet.patches.EntityPlayerMPFake) list.getPlayer(builder.id()));
            interrupted = true;
        }
        if (relief && interrupted && !replaced && project == interruptedSite) {
            var next = project.builders().get(departedSlot);
            if (!next.equals(departed) && project.working(next)) {
                replaced = true;
                LOG.info("ORDINARY relief tick={} previous={} replacement={}", ticks, departed.alias(), next.alias());
            }
        }
        if (ticks % every == 0) report(server);
        if (ticks % 3000 == 0) ways.report("sofar");
        if (BOOT.equals("save") && project != null && project.active() && placed * 2 >= project.total()) {
            LOG.info("ORDINARY saved tick={} status={}", ticks, status);
            return true;
        }
        if ((PHASE != 247 || SIMPLE) && done(world) || schematic != null && schematic.built()) {
            report(server);
            check(!BOOT.equals("save"), "The house was finished before the restart");
            check(interruptAt == 0 || interrupted && projects > 1, "The house was never interrupted");
            check(!relief || replaced && interruptedSite.built(), "A different worker must take over and finish the same house");
            LOG.info("ORDINARY_PASS phase={} seed={} crew={} projects={} site={} firstBlock={} built={} status={}", PHASE,
                    world.getSeed(), crew, projects, siteTick, firstBlock, ticks, status);
            audit.report(server, "built");
            benches(world, "built");
            holes.report("built");
            ways.report("built", world);
            if (timeline != null) timeline.report(schematic);
            map(world);
            finishedAt = ticks;
            return after == 0;
        }
        if (ticks < budget) return false;
        report(server);
        audit.report(server, "unfinished");
        benches(world, "unfinished");
        holes.report("unfinished");
        ways.report("unfinished", world);
        if (timeline != null) timeline.report(schematic);
        map(world);
        throw new AssertionError("No finished house after " + ticks + " ticks. projects=" + projects + " site=" + siteTick
                + " firstBlock=" + firstBlock + " status=" + status);
    }

    private void benches(ServerLevel world, String when) {
        SchematicBuild schematic = field(manager, "schematic");
        benches.report(world, when, schematic == null ? null : schematic.area());
    }

    /** The pockets on a blueprint's site and a few blocks around it, before the crew came and now. */
    private void map(ServerLevel world) {
        SchematicBuild schematic = field(manager, "schematic");
        if (schematic != null) holes.map(world, schematic.area().inflate(6, 5, 6));
    }

    private void begin(MinecraftServer server, ServerLevel world) {
        manager = field(null, "manager");
        tasks = field(manager, "tasks");
        initiative = field(manager, "initiative");
        server.tickRateManager().setTickRate(rate);
        started = System.nanoTime();
        var spawn = world.getRespawnData().pos();
        audit = new TreeAudit(tasks, initiative, spawn, 16);
        // A given place, such as where the owner really stood, or else a little way out of the protected spawn.
        String place = System.getProperty("olympus.test.houseAt", "");
        if (!place.isEmpty()) {
            var at = place.split(",");
            int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
            world.getChunk(x >> 4, z >> 4);
            stand = new BlockPos(x, world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        }
        for (int r = 20; r <= 48 && stand == null; r += 4) for (int side = 0; side < 4 && stand == null; side++) {
            var at = Direction.from2DDataValue(side);
            int x = spawn.getX() + at.getStepX() * r, z = spawn.getZ() + at.getStepZ() * r;
            var feet = new BlockPos(x, world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            if (world.getFluidState(feet.below()).isEmpty()) stand = feet;
        }
        if (PHASE == 247 && !DRAWN) try (var design = OrdinaryHouseProbe.class.getResourceAsStream("/designs/" + DESIGN_NAME + ".schem")) {
            // Exports from the desktop's own designer: small is 11 x 11, tiny 9 x 9, default the Studio's 19 x 34 plot.
            var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
            java.nio.file.Files.createDirectories(folder);
            java.nio.file.Files.copy(design, folder.resolve(DESIGN));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        LOG.info("ORDINARY begin phase={} seed={} crew={} spawn={} owner={} budget={}", PHASE, world.getSeed(), crew,
                spawn.toShortString(), stand == null ? "none" : stand.toShortString(), budget);
        for (var slot : crew()) {
            var p = server.getPlayerList().getPlayer(new Agent(slot, slot).id());
            LOG.info("ORDINARY joined agent={} at={} on={}", slot, p.blockPosition().toShortString(),
                    BuiltInRegistries.BLOCK.getKey(world.getBlockState(p.getOnPos()).getBlock()).getPath());
        }
    }

    private void order(MinecraftServer server) {
        check(stand != null, "No dry ground for the owner");
        if (PHASE == 247 && DRAWN && !draw(server)) {
            LOG.info("ORDINARY order tick={} refused=\"No building materials known yet\"", ticks);
            return;
        }
        try {
            var place = new HousePlace(stand, Direction.SOUTH, false);
            LOG.info("ORDINARY order tick={} reply=\"{}\"", ticks, manager.orderHouse(UUID.randomUUID(), place, SIMPLE, false));
            ordered = true;
            orderedAt = ticks;
        } catch (RuntimeException refused) {
            // The owner reads this message in chat, waits a minute and asks again.
            LOG.info("ORDINARY order tick={} refused=\"{}\"", ticks, refused.getMessage());
        }
    }

    /** Blocks of the drawing. */
    private int targets;

    /**
     * Astra draws with what the crew can gather. This takes the same survey and puts the wood it offers into a drawing of
     * the live game: the lodge of 1,240 blocks or the cottage of 142, here of cobblestone instead of sandstone.
     */
    private boolean draw(MinecraftServer server) {
        LiveSnapshot live = field(manager, "live");
        var players = crew().stream().map(slot -> (carpet.patches.EntityPlayerMPFake) server.getPlayerList().getPlayer(new Agent(slot, slot).id()))
                .filter(java.util.Objects::nonNull).toList();
        var survey = AstraHouse.survey(live, stand.below(), players, 0, false);
        if (survey == null) return false;
        List<String> gatherable = field(survey, "gatherable");
        String wood = gatherable.stream().filter(block -> block.endsWith("_log"))
                // The list may begin with the stripped log, and there are no stripped planks.
                .map(block -> block.substring(block.startsWith("stripped_") ? 9 : 0, block.length() - 4)).findFirst().orElse(null);
        LOG.info("ORDINARY survey tick={} wood={} gatherable={}", ticks, wood, gatherable);
        if (wood == null) return false;
        var drawn = DESIGN_NAME.equals("lodge") ? TwinPlans.lodge() : TwinPlans.cottage();
        var cells = new java.util.LinkedHashMap<BlockPos, String>();
        drawn.blocks().forEach((cell, state) -> cells.put(cell, state.replace("minecraft:spruce_", "minecraft:" + wood + "_")
                .replace("minecraft:sandstone", "minecraft:cobblestone")));
        try {
            var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
            java.nio.file.Files.createDirectories(folder);
            targets = TwinPlans.targets(drawn);
            SchematicProbe.write(folder.resolve(DESIGN), new SchematicProbe.Spec(drawn.name(), drawn.w(), drawn.h(), drawn.l(), cells));
            return true;
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private final java.util.Set<BlockPos> blasted = new java.util.HashSet<>();

    private boolean done(ServerLevel world) {
        ProjectJournal journal = field(manager, "journal");
        var entry = journal.latest();
        if (entry == null || !entry.state().equals("built")) return false;
        check(entry.verified().size() == entry.cells().size(), "Built house without a complete receipt");
        int gaps = 0;
        for (var b : entry.cells()) {
            var pos = new BlockPos(entry.x() + b.x(), entry.y() + b.y(), entry.z() + b.z());
            var state = world.getBlockState(pos);
            if (!(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(b.item())) instanceof BlockItem block)) continue;
            if (state.is(block.getBlock()) || block.getBlock() == Blocks.TORCH && state.is(Blocks.WALL_TORCH)) continue;
            // A creeper can take a wall while the roof is still going up. The crew has to close it again before this passes.
            if (state.isAir() && BlastDamage.matches(world, pos, b.item())) {
                if (blasted.add(pos)) LOG.info("ORDINARY blast_gap tick={} item={} at={}", ticks, b.item(), pos.toShortString());
                gaps++;
                continue;
            }
            check(false, "Expected " + b.item() + " at " + pos.toShortString() + ", found " + BlockStateParser.serialize(state)
                    + (blasted.contains(pos) ? ", lost to a creeper and never repaired" : ""));
        }
        if (gaps > 0) return false;
        if (!blasted.isEmpty()) LOG.info("ORDINARY blast_repaired tick={} gaps={}", ticks, blasted.size());
        LOG.info("ORDINARY verified name={} cells={} at={},{},{}", entry.name(), entry.cells().size(), entry.x(), entry.y(), entry.z());
        return true;
    }

    /** Every live message the owner's dashboard would show. */
    private void events() {
        java.util.ArrayDeque<LiveSnapshot.Event> history = field(field(manager, "live"), "history");
        boolean fresh = lastEvent == null || !history.contains(lastEvent);
        for (var event : history) {
            if (fresh) {
                LOG.info("ORDINARY event tick={} {}", ticks, event);
                check(!event.detail().equals("unexpected interaction error"),
                        "A task threw during ordinary construction for " + event.agent() + " at tick " + ticks);
            }
            if (event == lastEvent) fresh = true;
        }
        if (!history.isEmpty()) lastEvent = history.getLast();
    }

    private final Map<Object, LateBlocks> late = new HashMap<>();

    /** How much of a blueprint's own room is still ground and trees, by height over the floor. Tells a slow crew from a stuck one. */
    private void ground(ServerLevel world) {
        SchematicBuild schematic = field(manager, "schematic");
        if (schematic == null) return;
        var box = schematic.area();
        var layers = new java.util.TreeMap<Integer, Integer>();
        int all = 0, loose = 0;
        for (var at : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX - 1, box.maxY - 1, box.maxZ - 1))) {
            var state = world.getBlockState(at);
            if (GroundTime.of(state) == GroundTime.Stuff.SAND) loose++;
            if (!(state.is(BlockTags.DIRT) || state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                    || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES))) continue;
            all++;
            layers.merge(at.getY() - (int) box.minY, 1, Integer::sum);
        }
        LOG.info("ORDINARY ground tick={} left={} layers={} sand={}", ticks, all, layers, loose);
    }

    private void report(MinecraftServer server) {
        LOG.info("ORDINARY progress tick={} day={} tps={} budget={} status={}", ticks, server.overworld().getOverworldClockTime(),
                String.format(Locale.ROOT, "%.0f", ticks / Math.max(0.001, (System.nanoTime() - started) / 1e9)),
                manager.performance.active().name(), manager.projectStatus());
        ground(server.overworld());
        for (var slot : crew()) {
            var agent = new Agent(slot, slot);
            var p = server.getPlayerList().getPlayer(agent.id());
            if (p == null) {
                LOG.info("ORDINARY agent={} absent", slot);
                continue;
            }
            int logs = 0, planks = 0, stone = p.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE);
            for (var stack : p.getInventory().getNonEquipmentItems()) {
                if (stack.is(ItemTags.LOGS)) logs += stack.getCount();
                if (stack.is(ItemTags.PLANKS)) planks += stack.getCount();
            }
            String state = state(agent);
            var goal = initiative.goal(agent, state);
            LOG.info("ORDINARY agent={} at={} hp={} food={} logs={} planks={} stone={} goal={} waiting={} state={}", slot,
                    p.blockPosition().toShortString(), Math.round(p.getHealth()), p.getFoodData().getFoodLevel(), logs, planks, stone,
                    goal == null ? "-" : goal.objective(), goal == null || goal.waiting().isEmpty() ? "-" : goal.waiting(), state);
        }
    }

    private String state(Agent agent) {
        try {
            var state = AgentManager.class.getDeclaredMethod("state", Agent.class);
            state.setAccessible(true);
            return (String) state.invoke(manager, agent);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static int placements(String status) {
        var m = java.util.regex.Pattern.compile("(\\d+)/\\d+").matcher(status);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String name) {
        try {
            var type = target == null ? Olympus.class : target.getClass();
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(target);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
