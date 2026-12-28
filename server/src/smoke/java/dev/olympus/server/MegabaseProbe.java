package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * A small megabase from one approval to the last lantern: a store, a keep, a tower, a bridge between the two, a road, a garden
 * and lanterns on the open ground, some 2,000 blocks. The drawing goes in as a file with a master plan, the order through the
 * command that Studio uses. The material lies in a finished storehouse of the crew beside the site. {@code -PlabCrew} residents (12) join,
 * {@code -PlabTicks} is the budget. {@code -PlabCase=stop} has the owner stop and restart the base and move a section forward.
 * {@code -PlabCase=stuck} leaves out the gravel, which this world does not have, so that the road never gets done.
 * {@code -PlabCase=hamlet} builds a file that Studio itself has written, three small houses and a cellar.
 * {@code -PlabFile} names any other drawing with a master plan, and {@code -PlabCase=load} only works on it for as long as the
 * budget lasts, to see what a base of tens of thousands of blocks costs the server.
 * Everything after the order is the shipped server.
 */
public final class MegabaseProbe implements SiteLab {
    private static final String CASE = System.getProperty("olympus.test.labCase", "plain"), DRAWN = System.getProperty("olympus.test.labFile", ""),
            FILE = CASE.equals("hamlet") ? "Lab-Hamlet" : DRAWN.isEmpty() ? "Lab-Castle" : "Lab-City";
    private static final Path PAUSE = Path.of("megabase-pause.txt");
    /** {@code smokeTwinRestart -PtwinScene=MegabaseProbe} runs the scene over two starts of the server. The first stops with
     * several sections open. */
    private static final String BOOT = Integer.getInteger("olympus.test.phase", 282) != 281 ? "" : Files.exists(PAUSE) ? "resume" : "save";
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 12);
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 30_000);
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.labRate", "400"));
    /** The turf of a plateau, because the crew treats everything below 48 as a mine and fetches nothing from a house down there. */
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);
    private static final int EDGE = 40;
    private static final int JOIN = 3_000;

    private final List<Agent> crew = Roster.SLOTS.subList(0, CREW).stream().map(slot -> new Agent(slot, slot)).toList();
    private final Map<String, Integer> finishedAt = new LinkedHashMap<>();
    private final List<Integer> pace = new ArrayList<>();
    private SchematicProbe.Spec spec;
    /** Cells the drawing wants empty. */
    private final java.util.Set<BlockPos> air = new java.util.HashSet<>();
    /** Where the first cell of the drawing lies, below the turf if there is a cellar. */
    private BlockPos corner = ORIGIN;
    private String fingerprint;
    private boolean called, staged, ordered;
    private int waited, ticks, mostOpen, atStop, settled = -1, blocksBefore, sectionsBefore;
    /** The longest time in which no block was added, and where it began. */
    private int highest, grownAt, gap, gapAt;
    private long nanos, worst;
    /** When the slowest tick was, and how many took longer than four ticks should. */
    private int worstAt, slow;

    @Override public int limit() { return BUDGET + JOIN + 500; }

    // ---- The drawing ----

    private static void box(Map<BlockPos, String> b, int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) b.put(new BlockPos(x, y, z), block);
    }

    private static void walls(Map<BlockPos, String> b, int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++)
            if (x == x0 || x == x1 || z == z0 || z == z1) b.put(new BlockPos(x, y, z), block);
    }

    private static void door(Map<BlockPos, String> b, int x, int z, String facing) {
        for (String half : new String[]{"lower", "upper"}) b.put(new BlockPos(x, half.equals("lower") ? 1 : 2, z),
                "minecraft:spruce_door[facing=" + facing + ",half=" + half + ",hinge=left,open=false,powered=false]");
    }

    static SchematicProbe.Spec castle() {
        String brick = "minecraft:stone_bricks", plank = "minecraft:spruce_planks", lamp = "minecraft:lantern[hanging=false,waterlogged=false]";
        var b = new LinkedHashMap<BlockPos, String>();
        // Keep, 13 x 13, two rooms on top of each other and battlements.
        box(b, 0, 0, 0, 12, 0, 12, brick);
        walls(b, 0, 1, 0, 12, 9, 12, brick);
        box(b, 1, 5, 1, 11, 5, 11, plank);
        box(b, 0, 10, 0, 12, 10, 12, brick);
        for (int i = 0; i <= 12; i += 2) for (int[] c : new int[][]{{i, 0}, {i, 12}, {0, i}, {12, i}}) b.put(new BlockPos(c[0], 11, c[1]), brick);
        for (int y : new int[]{2, 3, 7, 8}) for (int i : new int[]{3, 9}) {
            b.put(new BlockPos(i, y, 0), "minecraft:glass");
            b.put(new BlockPos(0, y, i), "minecraft:glass");
        }
        for (int[] c : new int[][]{{2, 1, 2}, {10, 1, 2}, {2, 1, 10}, {10, 1, 10}, {2, 6, 2}, {10, 6, 2}, {2, 6, 10}, {10, 6, 10}}) b.put(new BlockPos(c[0], c[1], c[2]), lamp);
        door(b, 6, 12, "north");
        for (int y = 1; y <= 4; y++) b.put(new BlockPos(1, y, 6), "minecraft:ladder[facing=east,waterlogged=false]");
        b.put(new BlockPos(1, 5, 6), "minecraft:ladder[facing=east,waterlogged=false]");
        // Tower, 7 x 7, three floors.
        box(b, 26, 0, 3, 32, 0, 9, brick);
        walls(b, 26, 1, 3, 32, 14, 9, brick);
        for (int y : new int[]{5, 10}) box(b, 27, y, 4, 31, y, 8, plank);
        box(b, 26, 15, 3, 32, 15, 9, brick);
        door(b, 29, 9, "north");
        b.put(new BlockPos(28, 1, 5), lamp);
        b.put(new BlockPos(28, 6, 5), lamp);
        b.put(new BlockPos(28, 11, 5), lamp);
        // Bridge from the upper room of the keep to the tower. Both ends open into the walls.
        box(b, 13, 5, 5, 25, 5, 7, plank);
        for (int x = 13; x <= 25; x++) for (int z : new int[]{5, 7}) b.put(new BlockPos(x, 6, z), "minecraft:spruce_fence");
        for (int y = 6; y <= 7; y++) { b.remove(new BlockPos(12, y, 6)); b.remove(new BlockPos(26, y, 6)); }
        // Road along the doors.
        box(b, 0, 0, 13, 33, 0, 15, "minecraft:gravel");
        // Store, 13 x 9, with a roof and four double chests.
        box(b, 8, 0, 16, 20, 0, 24, plank);
        walls(b, 8, 1, 16, 20, 4, 24, plank);
        box(b, 8, 5, 16, 20, 5, 24, "minecraft:spruce_slab[type=bottom,waterlogged=false]");
        door(b, 14, 16, "south");
        for (int x : new int[]{9, 11, 16, 18}) for (int i = 0; i < 2; i++) b.put(new BlockPos(x + i, 1, 23),
                "minecraft:chest[facing=north,type=" + (i == 0 ? "left" : "right") + ",waterlogged=false]");
        for (int[] c : new int[][]{{13, 1, 23}, {9, 1, 17}, {19, 1, 17}}) b.put(new BlockPos(c[0], c[1], c[2]), lamp);
        // Garden with a hedge of fences.
        box(b, 26, 0, 20, 35, 0, 29, "minecraft:dirt");
        for (int i = 0; i < 10; i++) for (int[] c : new int[][]{{26 + i, 20}, {26 + i, 29}, {26, 20 + i}, {35, 20 + i}})
            if (c[0] != 30 || c[1] != 20) b.put(new BlockPos(c[0], 1, c[1]), "minecraft:spruce_fence");
        // Lanterns on posts between the sections.
        for (int[] c : new int[][]{{4, 20}, {4, 28}, {23, 19}, {23, 28}, {39, 6}, {39, 18}}) {
            b.put(new BlockPos(c[0], 0, c[1]), brick);
            b.put(new BlockPos(c[0], 1, c[1]), "minecraft:spruce_fence");
            b.put(new BlockPos(c[0], 2, c[1]), lamp);
        }
        return new SchematicProbe.Spec(FILE, 42, 18, 34, b);
    }

    /** Everything the finished base is compared with comes from the file, so that a restart needs nothing else. */
    private void read(SchematicFile.Model model) {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < model.height(); y++) for (int z = 0; z < model.length(); z++) for (int x = 0; x < model.width(); x++) {
            String state = model.state(x, y, z);
            if (state == null || state.equals("minecraft:structure_void")) continue;
            if (state.equals("minecraft:air")) air.add(new BlockPos(x, y, z));
            else blocks.put(new BlockPos(x, y, z), state);
        }
        spec = new SchematicProbe.Spec(FILE, model.width(), model.height(), model.length(), blocks);
        corner = ORIGIN.below(model.ground());
    }

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve(FILE + ".schem"); }

    private static String section(String name, String kind, int phase, int x, int y, int z, int w, int h, int d) {
        return "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"phase\":" + phase + ",\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z
                + ",\"width\":" + w + ",\"height\":" + h + ",\"depth\":" + d + "}";
    }

    static String plan() {
        return "[" + String.join(",", section("Keep", "keep", 3, 0, 0, 0, 13, 13, 13), section("North tower", "tower", 3, 26, 0, 3, 7, 17, 7),
                section("Sky bridge", "bridge", 4, 13, 5, 5, 13, 4, 3), section("Main road", "road", 2, 0, 0, 13, 34, 3, 3),
                section("Store", "storage", 2, 8, 0, 16, 13, 7, 9), section("Garden", "garden", 7, 26, 0, 20, 10, 3, 10)) + "]";
    }

    // ---- The scene ----

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 4, server);
            if (!BOOT.equals("resume")) draw(level);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), ORIGIN.offset(18, 1, 38), 0, 0));
            for (var agent : crew) command.accept("spawn " + agent.alias());
            if (BOOT.equals("resume")) {
                // From here on the scene only watches. The base, its sections and its chests come from the files of the world.
                staged = ordered = true;
                try {
                    read(SchematicFile.read(file()));
                    var before = Files.readString(PAUSE).split(" ");
                    ticks = Integer.parseInt(before[0]);
                    before(Integer.parseInt(before[1]), Integer.parseInt(before[2]));
                } catch (IOException missing) {
                    throw new AssertionError(missing);
                }
                SiteStage.check(desk() != null && desk().views().size() == 1, "The base was forgotten");
                server.tickRateManager().setTickRate(RATE);
            }
            return false;
        }
        if (!staged) {
            SiteStage.check(++waited < JOIN, "The crew did not join");
            if (!SiteStage.here(server, crew)) return false;
            stage(server, level);
            command.accept("preview " + FILE + ".schem");
            staged = true;
            return false;
        }
        var desk = desk();
        if (!ordered) {
            // The preview is read on its own thread.
            if (++waited % 20 != 0) return false;
            SiteStage.check(waited < JOIN + 2_000, "The order was not accepted");
            if (desk == null || desk.views().isEmpty()) {
                var center = ORIGIN.offset((spec.w() - 1) / 2, 0, (spec.l() - 1) / 2);
                command.accept("hallcrew " + crew.getFirst().alias() + " near " + center.getX() + " " + center.getY() + " " + center.getZ());
                return false;
            }
            fingerprint = desk.views().getFirst().fingerprint();
            server.tickRateManager().setTickRate(RATE);
            ordered = true;
        }
        ticks++;
        long spent = server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        nanos += spent;
        if (spent > worst) {
            worst = spent;
            worstAt = ticks;
        }
        if (spent > 200_000_000) slow++;
        if (ticks % 20 == 0) mostOpen = Math.max(mostOpen, SiteAudit.jobs().size());
        var view = desk.views().isEmpty() ? null : desk.views().getFirst();
        if (view != null && ticks % 20 == 0) for (var s : view.sections())
            if (s.status().equals("complete")) finishedAt.putIfAbsent(s.name(), ticks);
        if (view != null && ticks % 20 == 0) {
            if (view.completed() > highest || grownAt == 0) {
                highest = Math.max(highest, view.completed());
                grownAt = ticks;
            } else if (ticks - grownAt > gap) {
                gap = ticks - grownAt;
                gapAt = grownAt;
            }
        }
        if (view != null && ticks % 1_000 == 0) {
            pace.add(view.completed());
            Olympus.LOG.info("LAB_BASE ticks={} blocks={}/{} phase={} open={} mspt={} {}", ticks, view.completed(), view.total(), view.phase(),
                    SiteAudit.jobs().size(), String.format("%.1f", nanos / 1e6 / ticks), view.sections().stream()
                            .map(s -> s.name() + ":" + s.status() + " " + s.completed() + "/" + s.total() + " " + s.workers().size()
                                    + (s.status().equals("building") || s.status().equals("complete") ? "" : " (" + s.detail() + ")")).toList());
        }
        if (view != null && CASE.equals("stop")) stop(command, view);
        if (BOOT.equals("save") && view != null && view.completed() >= spec.blocks().size() * 2 / 5 && ticks % 20 == 0 && SiteAudit.jobs().size() > 1) {
            try {
                Files.writeString(PAUSE, ticks + " " + view.completed() + " " + finishedAt.size());
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
            Olympus.LOG.info("LAB_PAUSE ticks={} blocks={} sections={} open={}", ticks, view.completed(), finishedAt, SiteAudit.jobs().size());
            return true;
        }
        // Counted again from what stands, and never less than what the receipts of the first start say.
        if (BOOT.equals("resume") && view != null && settled < 0 && view.sections().stream().anyMatch(s -> s.status().equals("building"))) {
            settled = ticks;
            Olympus.LOG.info("LAB_RESUMED ticks={} blocks={} before={} complete={} before={}", ticks, view.completed(), blocksBefore,
                    view.sections().stream().filter(s -> s.status().equals("complete")).count(), sectionsBefore);
            SiteStage.check(view.sections().stream().filter(s -> s.status().equals("complete")).count() >= sectionsBefore, "A finished section was forgotten");
            SiteStage.check(view.completed() >= blocksBefore * 9 / 10, "Blocks were forgotten");
        }
        // The road waits for good, and everything else has to finish all the same.
        boolean rest = CASE.equals("stuck") && view != null && view.sections().stream().allMatch(s -> s.name().equals("Main road") != s.status().equals("complete"));
        if (rest) Olympus.LOG.info("LAB_STUCK ticks={} road={} reports={}", ticks, view.sections().stream().filter(s -> s.name().equals("Main road")).toList(), desk.reports());
        if (view != null && !rest && ticks < BUDGET) return false;
        int wrong = 0, extra = 0;
        var examples = new ArrayList<String>();
        var left = new TreeMap<String, Integer>();
        for (int y = 0; y < spec.h(); y++) for (int z = 0; z < spec.l(); z++) for (int x = 0; x < spec.w(); x++) {
            var cell = new BlockPos(x, y, z);
            var here = level.getBlockState(corner.offset(cell));
            var want = spec.blocks().get(cell);
            // Lanterns on the open ground belong to no box, so the turf around them stays.
            if (want != null ? !right(SiteStage.state(want), here) : corner.getY() + y > ORIGIN.getY() && !here.isAir()
                    || corner.getY() + y < ORIGIN.getY() && air.contains(cell) && !here.isAir()) {
                if (want != null) wrong++;
                else {
                    extra++;
                    left.merge(BuiltInRegistries.BLOCK.getKey(here.getBlock()).getPath(), 1, Integer::sum);
                }
                if (examples.size() < 10) examples.add(cell.toShortString() + " " + BuiltInRegistries.BLOCK.getKey(here.getBlock()).getPath() + " for " + want);
            }
        }
        Olympus.LOG.info("LAB_RESULT case={} crew={} done={} ticks={} blocks={} per1000={} crews={} gap={} at={} mspt={} worst={} at={} slow={} wrong={} extra={} {} sections={} pace={}", CASE, CREW,
                view == null, ticks, spec.blocks().size(), 1000 * (view == null ? spec.blocks().size() : view.completed()) / Math.max(1, ticks), mostOpen, gap, gapAt, String.format("%.1f", nanos / 1e6 / ticks),
                worst / 1_000_000, worstAt, slow, wrong, extra, examples, finishedAt, pace);
        if (CASE.equals("load")) return true;
        SiteStage.check(view == null || rest, "TIMED OUT: " + desk.reports());
        if (rest) return true;
        SiteStage.check(wrong == 0, "Finished with " + wrong + " wrong blocks: " + examples);
        SiteStage.check(extra == 0, "The crew left blocks standing that nobody drew: " + left + " " + examples);
        return true;
    }

    /** The rule by which the builder itself takes a cell for finished. Turf counts as the earth that it grew on. */
    private static boolean right(BlockState want, BlockState here) {
        return here.is(want.getBlock()) || SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(want)),
                SchematicRules.State.parse(BlockStateParser.serialize(here))) != SchematicRules.Match.WRONG;
    }

    private void before(int blocks, int sections) { blocksBefore = blocks; sectionsBefore = sections; }

    /** The owner stops the whole base, waits, goes on and wants the garden next. */
    private void stop(Consumer<String> command, LiveSnapshot.Site view) {
        String at = " " + corner.getX() + " " + corner.getY() + " " + corner.getZ() + " " + fingerprint;
        if (ticks == 2_000) command.accept("construction stop" + at);
        if (ticks == 2_020) atStop = view.completed();
        if (ticks == 4_000) {
            SiteStage.check(view.status().equals("paused") && SiteAudit.jobs().stream().noneMatch(ConstructionJob::active), "The stop did not hold: " + view.status());
            SiteStage.check(view.completed() <= atStop + 2, "Somebody went on building after the stop");
            command.accept("construction start" + at);
            command.accept("construction first" + at + " 5");
        }
        if (ticks == 6_000) SiteStage.check(view.sections().get(5).completed() > 0, "The garden did not come first");
    }

    /** Before anybody joins: the file, and twelve layers of ground under the whole site with a rim. */
    private void draw(ServerLevel level) {
        var file = file();
        try {
            if (CASE.equals("hamlet")) try (var drawn = java.util.Objects.requireNonNull(MegabaseProbe.class.getResourceAsStream("/designs/hamlet.schem"))) {
                Files.createDirectories(file.getParent());
                Files.copy(drawn, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else if (!DRAWN.isEmpty()) {
                Files.createDirectories(file.getParent());
                Files.copy(Path.of(DRAWN), file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else SchematicProbe.write(file, castle(), plan());
            read(SchematicFile.read(file));
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int x = -EDGE; x <= spec.w() + EDGE; x++) for (int z = -EDGE; z <= spec.l() + EDGE; z++) for (int y = 0; y > -12; y--) level.setBlock(ORIGIN.offset(x, y, z),
                (y == 0 ? Blocks.GRASS_BLOCK : y > -4 ? Blocks.DIRT : y > -11 ? Blocks.STONE : Blocks.BEDROCK).defaultBlockState(), flags);
        for (int x = -EDGE; x <= spec.w() + EDGE; x++) for (int z = -EDGE; z <= spec.l() + EDGE; z++)
            if (x == -EDGE || z == -EDGE || x == spec.w() + EDGE || z == spec.l() + EDGE)
                for (int y = 1; y <= 3; y++) level.setBlock(ORIGIN.offset(x, y, z), Blocks.BEDROCK.defaultBlockState(), flags);
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        SchematicFile.Model model;
        try {
            model = SchematicFile.read(file());
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
        var recipes = SchematicRecipes.capture(server);
        var whole = SchematicPlan.analyze(FILE + ".schem", model, recipes, Map.of());
        SiteStage.check(whole.report.skipped().isEmpty() && whole.master != null, "Every block must be placeable: " + whole.report.skipped());
        // Doubled, since a crew that finds a chest short does not mine the rest on this flat ground.
        var goods = new TreeMap<String, Integer>(whole.bill);
        goods.replaceAll((item, n) -> n + Math.max(16, n / 5));
        if (CASE.equals("stuck")) goods.remove("gravel");
        stock(server, level, goods);
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("iron_pickaxe", 1, "iron_axe", 1, "iron_shovel", 1, "bread", 24, "dirt", 48, "crafting_table", 1));
            SiteStage.put(p, ORIGIN.offset(6 + i % 8 * 3, 1, spec.l() + 3 + i / 8 * 2));
        }
        Olympus.LOG.info("LAB_START case={} crew={} blocks={} bill={}", CASE, CREW, spec.blocks().size(), whole.bill);
    }

    /**
     * The finished storehouse west of the site with rows of barrels. Every item lies in several of them, so that nobody waits
     * for one box. The receipts say what a crew leaves behind that has built and filled it.
     */
    private void stock(MinecraftServer server, ServerLevel level, Map<String, Integer> goods) {
        depot(server, level, goods, depth -> ORIGIN.offset(-18, 0, Math.max(0, spec.l() / 2 - depth / 2)));
    }

    /** @param corner the north-west corner of the floor, for a house 11 wide with its door in the east that is so deep */
    static BlockPos depot(MinecraftServer server, ServerLevel level, Map<String, Integer> goods, java.util.function.IntFunction<BlockPos> corner) {
        var stacks = new ArrayList<ItemStack>();
        goods.forEach((id, count) -> {
            var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
            for (int left = count; left > 0; ) {
                int n = Math.min(left, new ItemStack(item).getMaxStackSize());
                stacks.add(new ItemStack(item, n));
                left -= n;
            }
        });
        // Half full, so that no box counts as crowded.
        int boxes = Math.max(12, Math.ceilDiv(stacks.size(), 14)), rows = Math.ceilDiv(boxes, 6), depth = 3 * rows + 3;
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 11; x++) for (int z = 0; z < depth; z++) for (int y = 0; y <= 4; y++)
            if (y == 0 || y == 4 || x == 0 || x == 10 || z == 0 || z == depth - 1) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        for (var half : List.of("lower", "upper"))
            b.put(new BlockPos(10, half.equals("lower") ? 1 : 2, 1), "minecraft:oak_door[facing=west,half=" + half + ",hinge=left,open=false,powered=false]");
        var spots = new ArrayList<BlockPos>();
        for (int row = 0; row < rows; row++) for (int x = 2; x <= 7 && spots.size() < boxes; x++) spots.add(new BlockPos(x, 1, 3 + 3 * row));
        for (var spot : spots) b.put(spot, "minecraft:barrel[facing=up,open=false]");
        var house = new SchematicProbe.Spec("Depot", 11, 5, depth, b);
        var at = corner.apply(depth);
        var order = TwinStage.order(server, house, at, b);
        TwinStage.raise(level, order);
        var all = new java.util.BitSet();
        all.set(0, order.plan().targets.size());
        HomeStoreProbe.archive().record(new SchematicArchive.Site(order.plan().fingerprint, order.plan().name, at.getX(), at.getY(), at.getZ(), 11, 5, depth,
                order.plan().targets.size(), SchematicArchive.encode(all), List.of(), true, false));
        var ledger = StockArchive.of(level);
        for (int box = 0; box < boxes; box++) {
            var pos = at.offset(spots.get(box));
            var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
            var held = new HashMap<String, Integer>();
            for (int slot = 0; box + slot * boxes < stacks.size(); slot++) {
                var stack = stacks.get(box + slot * boxes);
                held.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
                barrel.setItem(slot, stack);
            }
            var mark = (StorageMark) barrel;
            mark.olympus$placed(900_000 + box);
            var key = new StorageLedger.Location(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
            ledger.put(new StorageLedger.Entry(key, "barrel", mark.olympus$placement(), mark.olympus$revision(), System.currentTimeMillis(), true, held, held, Map.of(), "Depot"), mark);
        }
        return at;
    }

    private static MegabaseDesk desk() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var bases = AgentManager.class.getDeclaredField("bases");
            bases.setAccessible(true);
            return (MegabaseDesk) bases.get(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
