package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * A drawing from the fixture's stand-in for Astra all the way to a standing building. {@code controller/test/fixtures/astra-flow.mjs}
 * starts it, answers for the model and never reaches a provider. {@code -PlabCase}:
 * <ul>
 * <li>{@code house}: the crew asks over the authenticated bridge, from its own survey of the ground, and builds what comes back.</li>
 * <li>{@code studio}: a file that the Studio exported lies in the blueprint folder. The owner previews it, reads the report and
 *     approves a crew.</li>
 * <li>{@code cancel}: an owner orders a house and cancels everything while it is drawn. The stand-in answers after that. No house
 *     may start.</li>
 * <li>{@code finish}: a crew begins the lodge of 26 by 14, the owner stops it and says "finish the house". The crew goes on with
 *     that very house.</li>
 * </ul>
 * Nothing is supplied but tools and bread ({@code -PlabKit=empty} leaves those out too). Spruce and oak, rock, sand and whatever
 * {@code -PlabRaw=id:count,...} names stand around the plot before play begins, flowers and grass on the turf and {@code sheep:3}
 * alive. {@code -PlabStock=id:count,...} puts something into the packs instead. {@code -PlabOut=FILE} keeps what stands in the plot
 * every {@code -PlabEvery} ticks and at the end, finished or not, for a picture beside the drawing. The scene compares the world
 * with the cells that the TypeScript side expanded, never with the server's own plan, so a difference between the two readers of
 * the language fails here.
 */
public final class AstraFlowProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String CASE = System.getProperty("olympus.test.labCase", "house");
    private static final boolean CANCEL = CASE.equals("cancel"), FINISH = CASE.equals("finish"), HOUSE = CANCEL || CASE.equals("house"), EMPTY = "empty".equals(System.getProperty("olympus.test.labKit"));
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", HOUSE ? 3 : 6);
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 24_000);
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.labRate", "200"));
    private static final String OUT = System.getProperty("olympus.test.labOut");
    private static final int EVERY = Integer.getInteger("olympus.test.labEvery", 2_000);
    private static final int FLOOR = -51, JOIN = 3_000, QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** The middle of the open ground. Raw material starts {@link #CLEAR} blocks away: for a house inside the 24 that a survey
     *  samples, otherwise outside the ground round a site, where a crew takes nothing but logs and rock. */
    private static final BlockPos MIDDLE = new BlockPos(0, FLOOR, 0);
    private static final int CLEAR = Integer.getInteger("olympus.test.labClear", HOUSE ? 15 : 32);

    /** What the drawing says, cell by cell, as the TypeScript side read it. */
    private record Want(int width, int height, int depth, Map<BlockPos, BlockState> cells, Map<BlockPos, Set<String>> named, Set<BlockPos> ground) {}

    private final List<Agent> crew = Roster.SLOTS.subList(0, CREW).stream().map(slot -> new Agent(slot, slot)).toList();
    private final Map<BlockPos, BlockState> before = new HashMap<>();
    private AgentManager manager;
    private SchematicBuild build;
    private SchematicPlan plan;
    private boolean called, staged, previewed;
    private int waited, ticks, started = -1, first = -1;
    private int standing, since, gap;
    private final Set<String> learned = new HashSet<>();

    @Override public int limit() { return BUDGET + JOIN + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            if (!HOUSE) try {
                // The desktop's native host saves an export here. Its own tests cover that copy.
                Files.createDirectories(blueprint().getParent());
                if (FINISH) SchematicProbe.write(blueprint(), TwinPlans.lodge());
                else Files.copy(Path.of(System.getProperty("olympus.test.labFile")), blueprint());
            } catch (IOException error) { throw new AssertionError(error); }
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 2, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), MIDDLE.offset(0, 0, 9), 0, 0));
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (!staged) {
            check(++waited < JOIN, "The crew did not join: " + list.getPlayerCount() + " of " + crew.size());
            if (list.getPlayerCount() < crew.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            stage(server, level);
            staged = true;
            return false;
        }
        ticks++;
        if (CANCEL) return cancelled(server);
        if (started < 0) {
            check(ticks < 4_000, "Nothing was started. " + manager.projectStatus());
            order();
            build = manager.schematicBuild();
            if (build == null) return false;
            plan = plan(build);
            // A crew that is sent to a position builds there and nowhere else.
            check(HOUSE || build.origin.equals(HousePlace.corner(MIDDLE.below(), plan.width(), plan.length())),
                    "Approved at " + MIDDLE.below().toShortString() + ", begun at " + build.origin.toShortString());
            started = ticks;
            first = 0;
            LOG.info("LAB_FLOW case={} started tick={} file={} origin={} targets={} crew={} report={}", CASE, ticks, plan.name,
                    build.origin.toShortString(), plan.targets.size(), build.snapshot().workers(), plan.report.materials());
            return false;
        }
        if (FINISH) return finished(server);
        int age = ticks - started;
        if (first == 0 && build.verified() > build.prefilled()) first = age;
        if (age % EVERY == 0) keep(level, String.valueOf(age));
        if (build.verified() != standing) {
            gap = Math.max(gap, age - since);
            standing = build.verified();
            since = age;
        }
        if (age % 1_000 == 0) {
            var known = ((LiveSnapshot) field(AgentManager.class, manager, "live")).discoveries().families();
            LOG.info("LAB_PACE case={} age={} blocks={}/{} longestGap={} nowIdle={} families={} new={}", CASE, age, standing, plan.targets.size(),
                    gap, age - since, known.size(), known.stream().filter(f -> !learned.contains(f)).toList());
            learned.addAll(known);
        }
        if (age % 400 == 0) LOG.info("LAB_FLOW case={} age={} built={}/{} due={} doing={}", CASE, age, build.verified(),
                plan.targets.size(), build.due(), build.actions());
        if (!build.built()) {
            if (age >= BUDGET) keep(level, "end");
            check(age < BUDGET, "TIMED OUT after " + age + " ticks with " + build.verified() + "/" + plan.targets.size()
                    + " due=" + build.due() + " wrong=" + wrong(level, want()).stream().limit(12).toList());
            return false;
        }
        keep(level, "end");
        var want = want();
        check(want.width == plan.width() && want.height == plan.height() && want.depth == plan.length(),
                "The file is " + plan.width() + "x" + plan.height() + "x" + plan.length() + ", the drawing "
                        + want.width + "x" + want.height + "x" + want.depth);
        var wrong = wrong(level, want);
        check(wrong.isEmpty(), wrong.size() + " cells differ from the drawing: " + wrong.stream().limit(20).toList());
        var left = leftovers(level, want);
        check(left.isEmpty(), "Left behind: " + left.stream().limit(20).toList());
        LOG.info("LAB_RESULT case={} FINISHED blocks={} prefilled={} air={} kinds={} crew={} kit={} ticks={} firstBlock={} longestGap={} seconds={}", CASE, want.cells.size(), build.prefilled(),
                want.width * want.height * want.depth - want.cells.size() - want.ground.size(), kinds(want), crew.size(), EMPTY ? "empty" : "tools", age, first, gap, age / 20);
        return true;
    }

    /** Writes the blocks of the plot in the same form as the wanted cells. */
    private void keep(ServerLevel level, String age) {
        if (OUT == null) return;
        var cells = new ArrayList<List<Object>>();
        for (var at : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(plan.width() - 1, plan.height() - 1, plan.length() - 1))) {
            var state = level.getBlockState(build.origin.offset(at));
            if (!state.isAir()) cells.add(List.of(at.getX(), at.getY(), at.getZ(), text(state)));
        }
        try {
            Files.writeString(Path.of(OUT + "-" + age + ".json"), new Gson().toJson(Map.of("width", plan.width(), "depth", plan.length(),
                    "height", plan.height(), "age", ticks - started, "cells", cells)));
        } catch (IOException error) { throw new AssertionError(error); }
    }

    private int asked = -1, calledOff = -1;

    private boolean cancelled(MinecraftServer server) {
        var house = (AstraHouse) field(AgentManager.class, manager, "drawing");
        // Afterwards the crew must not start on a home of its own, either.
        boolean drawing = house != null && (house.ordered || calledOff >= 0);
        if (asked < 0) {
            check(ticks < 4_000, "No drawing was asked for. " + manager.projectStatus());
            if (ticks % 40 == 0) try {
                var order = AgentManager.class.getDeclaredMethod("orderHouse", java.util.UUID.class, BlockPos.class,
                        net.minecraft.core.Direction.class);
                order.setAccessible(true);
                LOG.info("LAB_FLOW order {}", order.invoke(manager, java.util.UUID.randomUUID(), MIDDLE, net.minecraft.core.Direction.SOUTH));
                asked = ticks;
            } catch (java.lang.reflect.InvocationTargetException notYet) {
                if (ticks % 400 == 0) LOG.info("LAB_FLOW waiting tick={} {}", ticks, notYet.getCause().getMessage());
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            return false;
        }
        if (calledOff < 0) {
            check(drawing, "The drawing came back before anybody could cancel it");
            if (ticks < asked + 100) return false;
            LOG.info("LAB_FLOW cancel tick={} reply=\"{}\"", ticks, manager.cancelAll());
            calledOff = ticks;
            return false;
        }
        check(!drawing && manager.schematicBuild() == null,
                "A house after everything was cancelled: drawing=" + drawing + " " + manager.projectStatus());
        // The stand-in answers five seconds after it was asked. At this rate that is over by then.
        if (ticks < calledOff + 2_400) return false;
        LOG.info("LAB_RESULT case=cancel FINISHED quietTicks={}", ticks - calledOff);
        return true;
    }

    private TestOwner owner;
    private int stoppedAt = -1, receipts;
    private boolean returned;

    private boolean finished(MinecraftServer server) {
        if (stoppedAt < 0) {
            check(ticks - started < 6_000, "Too slow to stop: " + build.verified() + "/" + plan.targets.size() + " " + build.actions());
            if (build.verified() < build.prefilled() + 24) return false;
            receipts = build.verified();
            LOG.info("LAB_FLOW stop tick={} built={} reply=\"{}\"", ticks, receipts, manager.replaceProject());
            stoppedAt = ticks;
            return false;
        }
        int since = ticks - stoppedAt;
        if (owner == null) {
            check(!build.active(), "Still building after the stop");
            if (since < 100) return false;
            owner = new TestOwner(server);
            owner.say("finish the house");
            return false;
        }
        if (!returned) {
            var heard = owner.heard();
            var again = manager.schematicBuild();
            boolean working = again != null && again.active();
            check(working || since < 1_600, "Nobody returned to the house. The owner heard " + heard + ". " + manager.projectStatus());
            if (!working) return false;
            owner.leave();
            LOG.info("LAB_FLOW return tick={} origin={} built={} heard={}", ticks, again.origin.toShortString(), again.verified(), heard);
            check(heard.stream().anyMatch(line -> line.startsWith("Returning to")), "The owner heard " + heard);
            check(again.origin.equals(build.origin), "Stopped at " + build.origin.toShortString() + ", went on at " + again.origin.toShortString());
            build = again;
            returned = true;
            return false;
        }
        check(since < 8_000, "Went on, but stands at " + build.verified() + " of " + receipts + " before the stop: " + build.actions());
        if (build.verified() < receipts + 40) return false;
        LOG.info("LAB_RESULT case=finish FINISHED stoppedAt={} now={} of={} ticks={}", receipts, build.verified(), plan.targets.size(), since);
        return true;
    }

    /** Asks the way a player does: {@code house} by an order over the bridge, {@code studio} by a preview and an approval. */
    private void order() {
        try {
            if (HOUSE) {
                if (ticks % 40 == 0 && manager.schematicBuild() == null) manager.base(crew.get(0), crew.get(1), crew.get(2), null);
                return;
            }
            if (!previewed) {
                LOG.info("LAB_FLOW preview {}", manager.preview(blueprint().getFileName().toString()));
                previewed = true;
            } else if (ticks % 40 == 0) LOG.info("LAB_FLOW approve {}",
                    manager.hallCrew(crew.stream().map(Agent::alias).collect(Collectors.joining("+")), MIDDLE.below()));
        } catch (IllegalStateException notYet) {
            if (ticks % 400 == 0) LOG.info("LAB_FLOW waiting tick={} {}", ticks, notYet.getMessage());
        }
    }

    private static SchematicPlan plan(SchematicBuild build) { return (SchematicPlan) field(SchematicBuild.class, build, "plan"); }

    private static Object field(Class<?> owner, Object from, String name) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(from);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static Path blueprint() {
        return FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve("Studio-Flow.schem");
    }

    // ---- Staging, before play begins ----

    private void stage(MinecraftServer server, ServerLevel level) {
        manager = (AgentManager) field(Olympus.class, null, "manager");
        // 45 spruces and 27 oaks. A crew also uses wood for benches, chests and steps.
        for (int i = 0; i < 8; i++) for (int j = 0; j < 9; j++)
            tree(level, MIDDLE.offset(CLEAR + 2 + i * 5, 0, -20 + j * 5 + i % 2 * 2), i % 3 == 1);
        // Bare rock at the height of the feet, with coal in it, and a beach.
        for (int x = -12; x <= 12; x++) for (int z = 0; z < 9; z++) for (int y = -1; y <= 0; y++)
            set(level, MIDDLE.offset(x, y, -CLEAR - z), (Math.floorMod(x * 7 + z * 3 + y * 5, 11) == 0 ? Blocks.COAL_ORE : Blocks.STONE).defaultBlockState());
        for (int x = 0; x < 10; x++) for (int z = -10; z <= 10; z++) for (int y = -2; y < 0; y++)
            set(level, MIDDLE.offset(-CLEAR - x, y, z), Blocks.SAND.defaultBlockState());
        raw(level);
        for (int i = 0; i < crew.size(); i++) {
            var p = body(server, crew.get(i));
            p.getInventory().clearContent();
            if (!EMPTY) {
                for (var id : List.of("iron_pickaxe", "iron_axe", "iron_shovel")) SiteStage.give(p, id, 1);
                SiteStage.give(p, "bread", 24);
            }
            var stock = parts("olympus.test.labStock");
            for (int k = i; k < stock.size(); k += crew.size()) SiteStage.give(p, stock.get(k)[0], Integer.parseInt(stock.get(k)[1]));
            p.getFoodData().setFoodLevel(20);
            SiteStage.put(p, MIDDLE.offset(-6 + i * 2, 0, 10));
        }
        for (var at : BlockPos.betweenClosed(MIDDLE.offset(-CLEAR, -1, -CLEAR), MIDDLE.offset(CLEAR, 24, CLEAR))) {
            var state = level.getBlockState(at);
            if (!state.isAir()) before.put(at.immutable(), state);
        }
        server.tickRateManager().setTickRate(RATE);
    }

    private static List<String[]> parts(String key) {
        var text = System.getProperty(key, "");
        return text.isBlank() ? List.of() : java.util.Arrays.stream(text.split(",")).map(part -> part.split(":")).toList();
    }

    /** More raw blocks of the owner's world, in rows south of the plot: {@code clay:64,poppy:8,sheep:3}. Plants stand on the turf. */
    private static void raw(ServerLevel level) {
        int row = 0;
        for (var pair : parts("olympus.test.labRaw")) {
            for (int i = 0; i < Integer.parseInt(pair[1]); i++) {
                var at = MIDDLE.offset(-12 + i % 24, -1, CLEAR + row + i / 24);
                if (pair[0].equals("sheep")) {
                    // Nothing that marks them as somebody's: a resident leaves those alone.
                    var sheep = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
                    sheep.setColor(DyeColor.WHITE);
                    sheep.snapTo(at.getX() + i * 4 + 0.5, FLOOR, at.getZ() + 0.5, 0, 0);
                    level.addFreshEntity(sheep);
                    continue;
                }
                var state = SiteStage.state("minecraft:" + pair[0]);
                set(level, state.canOcclude() || !state.getCollisionShape(level, at).isEmpty() ? at : at.above(), state);
            }
            row += Math.ceilDiv(Integer.parseInt(pair[1]), 24) + 1;
        }
    }

    private static void tree(ServerLevel level, BlockPos foot, boolean oak) {
        var leaves = (oak ? Blocks.OAK_LEAVES : Blocks.SPRUCE_LEAVES).defaultBlockState();
        for (int y = 0; y < 6; y++) set(level, foot.above(y), (oak ? Blocks.OAK_LOG : Blocks.SPRUCE_LOG).defaultBlockState());
        for (int y = 3; y <= 6; y++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int off = Math.abs(dx) + Math.abs(dz);
            if (y < 6 && off == 0 || off > (y % 2 == 1 ? 2 : 1)) continue;
            set(level, foot.offset(dx, y, dz), leaves.setValue(BlockStateProperties.DISTANCE, Math.max(1, off)));
        }
    }

    // ---- What the drawing says and what stands ----

    private static Want want() {
        try {
            var root = new Gson().fromJson(Files.readString(Path.of(System.getProperty("olympus.test.labWant"))), JsonObject.class);
            var cells = new HashMap<BlockPos, BlockState>();
            var named = new HashMap<BlockPos, Set<String>>();
            for (var cell : root.getAsJsonArray("cells")) {
                var c = cell.getAsJsonArray();
                var at = new BlockPos(c.get(0).getAsInt(), c.get(1).getAsInt(), c.get(2).getAsInt());
                var text = c.get(3).getAsString();
                cells.put(at, SiteStage.state("minecraft:" + text));
                // Only what the drawing names. Panes, fences and stair corners take the rest from their neighbours.
                named.put(at, text.contains("[") ? java.util.Arrays.stream(text.substring(text.indexOf('[') + 1, text.length() - 1).split(","))
                        .map(pair -> pair.substring(0, pair.indexOf('='))).collect(Collectors.toSet()) : Set.of());
            }
            int width = root.get("width").getAsInt();
            // Cells of the lowest layer that the drawing leaves alone keep the ground they have.
            var ground = new HashSet<BlockPos>();
            for (var cell : root.getAsJsonArray("ground")) ground.add(new BlockPos(cell.getAsInt() % width, 0, cell.getAsInt() / width));
            return new Want(width, root.get("height").getAsInt(), root.get("depth").getAsInt(), cells, named, ground);
        } catch (IOException error) { throw new AssertionError(error); }
    }

    private List<String> wrong(ServerLevel level, Want want) {
        var wrong = new ArrayList<String>();
        for (var at : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(want.width - 1, want.height - 1, want.depth - 1))) {
            var have = level.getBlockState(build.origin.offset(at));
            var asked = want.cells.get(at);
            if (want.ground.contains(at)) continue;
            // Open earth beside a lawn is green within minutes.
            if (asked != null && asked.is(Blocks.DIRT) && have.is(Blocks.GRASS_BLOCK)) continue;
            boolean fine = asked == null ? have.isAir() || partner(want, at, have)
                    : have.is(asked.getBlock()) && want.named.get(at).stream().allMatch(name -> value(have, name).equals(value(asked, name)));
            if (!fine) wrong.add(at.toShortString().replace(" ", "") + "=" + (asked == null ? "air" : text(asked)) + "(" + text(have) + ")");
        }
        return wrong;
    }

    /** A drawing names the lower half of a door and the foot of a bed. The other half belongs to it. */
    private static boolean partner(Want want, BlockPos at, BlockState have) {
        for (var side : net.minecraft.core.Direction.values()) {
            var other = want.cells.get(at.relative(side));
            if (other != null && have.is(other.getBlock())) {
                var half = SchematicPlan.partner(other, at.relative(side));
                if (at.equals(half)) return true;
            }
        }
        return false;
    }

    /** Anything on the open ground round the building that was not there before play and is no part of the drawing. */
    private List<String> leftovers(ServerLevel level, Want want) {
        var found = new ArrayList<String>();
        var yard = new HashSet<BlockPos>();
        for (var at : BlockPos.betweenClosed(build.origin.offset(-3, 1, -3), build.origin.offset(want.width + 2, want.height + 3, want.depth + 2))) {
            var local = at.subtract(build.origin);
            boolean inside = local.getX() >= 0 && local.getX() < want.width && local.getZ() >= 0 && local.getZ() < want.depth && local.getY() < want.height;
            if (inside || !yard.add(at.immutable())) continue;
            var state = level.getBlockState(at);
            if (state.isAir() || before.containsKey(at) && before.get(at).is(state.getBlock())) continue;
            if (state.is(net.minecraft.tags.BlockTags.REPLACEABLE) || state.is(net.minecraft.tags.BlockTags.LEAVES)) continue;
            found.add(local.toShortString().replace(" ", "") + "=" + text(state));
        }
        return found;
    }

    private static Map<String, Integer> kinds(Want want) {
        var kinds = new TreeMap<String, Integer>();
        want.cells.values().forEach(state -> kinds.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), 1, Integer::sum));
        return kinds;
    }

    private static String value(BlockState state, String name) {
        for (var property : state.getProperties()) if (property.getName().equals(name)) return String.valueOf(state.getValue(property)).toLowerCase(java.util.Locale.ROOT);
        return "";
    }

    private static String text(BlockState state) { return BlockStateParser.serialize(state).replace("minecraft:", ""); }
    private static EntityPlayerMPFake body(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }
    private static void set(ServerLevel level, BlockPos at, BlockState state) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, state, QUIET);
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
