package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Where the crew keeps its things, over two starts of the server in one world. Three residents finish a small house with a
 * single chest, a double chest and a barrel. Four chests of the crew stand in the open around it, and one of a player.
 * Beside it is a house from an earlier version with the same boxes. A player keeps things in one of them, which stays private.
 * After the restart one resident comes with a full pack, and another one asks for something out of the chests outside.
 * Everything in the open is set down and filled by residents before the clock starts. {@code -PlabTicks} is the time for each start.
 * {@code gradlew :server:smokeTwinRestart -PtwinScene=HomeStoreProbe}. With {@code -PlabReport=true} it only measures.
 */
public final class HomeStoreProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean SAVE = "save".equals(System.getProperty("olympus.test.twinBoot"));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 6000);
    /** A plateau, because the crew treats everything below 48 as a mine. */
    private static final int FEET = 65;
    private static final BlockPos HOME = new BlockPos(0, FEET, 10), OLD = new BlockPos(32, FEET, 10), PRIVATE = new BlockPos(6, FEET, -6);
    private static final List<BlockPos> OUTSIDE = List.of(new BlockPos(-12, FEET, 4), new BlockPos(-20, FEET, 30),
            new BlockPos(16, FEET, 34), new BlockPos(-4, FEET, 44));
    /** Nothing in this world is made of these, so they can be counted from the first tick to the last. */
    private static final List<Map<String, Integer>> LOADS = List.of(Map.of("andesite", 64, "cobblestone", 64), Map.of("diorite", 64, "granite", 48),
            Map.of("tuff", 32), Map.of());
    private static final List<String> COUNTED = List.of("andesite", "diorite", "granite", "tuff");
    private static final Path NOTE = Path.of("home-store.json");

    private record Note(Map<String, Integer> counted, int outside, int houseTicks, int ticks) {}

    private final List<Agent> crew = List.of("Atlas", "Hermes", "Athena").stream().map(n -> new Agent(n, n)).toList();
    private Note note;
    private boolean called;
    private int waited, stage, step, ticks, houseTicks = -1, cleared = -1, unloaded = -1, fetched = -1;
    private String unload = "none", fetch = "none";
    private Skill setup;
    private int before;

    @Override public int limit() { return 2 * BUDGET + 12_000; }

    static SchematicProbe.Spec house(String name) {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
            b.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            b.put(new BlockPos(x, 4, z), "minecraft:oak_planks");
            if (x > 0 && x < 8 && z > 0 && z < 8) continue;
            for (int y = 1; y <= 3; y++) if (x != 4 || z != 0 || y == 3) b.put(new BlockPos(x, y, z), "minecraft:oak_planks");
        }
        for (var half : List.of("lower", "upper"))
            b.put(new BlockPos(4, half.equals("lower") ? 1 : 2, 0), "minecraft:oak_door[facing=south,half=" + half + ",hinge=left,open=false,powered=false]");
        b.putAll(boxes());
        return new SchematicProbe.Spec(name, 9, 5, 9, b);
    }

    private static Map<BlockPos, String> boxes() {
        var b = new LinkedHashMap<BlockPos, String>();
        b.put(new BlockPos(2, 1, 7), "minecraft:chest[facing=north,type=left,waterlogged=false]");
        b.put(new BlockPos(3, 1, 7), "minecraft:chest[facing=north,type=right,waterlogged=false]");
        b.put(new BlockPos(6, 1, 7), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        b.put(new BlockPos(7, 1, 4), "minecraft:barrel[facing=up,open=false]");
        return b;
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (!called) {
            called = true;
            server.tickRateManager().setTickRate(100);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            if (SAVE) plateau(level);
            else note = new Gson().fromJson(read(), Note.class);
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (crew.stream().anyMatch(a -> body(server, a) == null || !body(server, a).onGround())) {
            TwinStage.check(++waited < 3000, "The crew did not join");
            return false;
        }
        for (var agent : crew) body(server, agent).getFoodData().setFoodLevel(20);
        if (SAVE) return first(server, level, command);
        return second(server, level, command);
    }

    // ---- First start ----

    private boolean first(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        if (stage == 0) {
            if (++step == 1) for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
            if (step < 40) return false;
            for (int i = 0; i < crew.size(); i++) {
                var p = body(server, crew.get(i));
                p.getInventory().clearContent();
                TwinStage.put(p, new BlockPos(2 * i, FEET, 0));
            }
            stage = 1;
            step = 0;
            return false;
        }
        if (stage == 1) return lay(server, level);
        if (stage == 2) {
            // Now the clock starts. The shipped server reads the receipt, calls the crew and sends everybody on.
            var plan = TwinStage.order(server, house("Home-lab"), HOME, without(house("Home-lab")));
            TwinStage.raise(level, plan);
            var old = TwinStage.order(server, house("Old-lab"), OLD, house("Old-lab").blocks());
            TwinStage.raise(level, old);
            var theirs = (BaseContainerBlockEntity) level.getBlockEntity(OLD.offset(6, 1, 7));
            theirs.setItem(0, new ItemStack(TwinStage.item("iron_ingot"), 5));
            theirs.setItem(1, new ItemStack(TwinStage.item("cobblestone"), 20));
            level.setBlock(PRIVATE, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
            var mine = (BaseContainerBlockEntity) level.getBlockEntity(PRIVATE);
            mine.setItem(3, new ItemStack(TwinStage.item("diamond"), 7));
            mine.setItem(4, new ItemStack(TwinStage.item("cobblestone"), 40));
            for (int i = 0; i < crew.size(); i++) {
                var p = body(server, crew.get(i));
                p.getInventory().clearContent();
                TwinStage.put(p, new BlockPos(3 * i, FEET, 2));
                TwinStage.tools(p);
                TwinStage.give(p, "oak_planks", 32);
                TwinStage.give(p, "dirt", 32);
                if (i > 0) continue;
                TwinStage.give(p, "chest", 3);
                TwinStage.give(p, "barrel", 1);
                TwinStage.give(p, "oak_door", 1);
            }
            TwinStage.receipt(archive(), plan);
            var all = new java.util.BitSet();
            all.set(0, old.plan().targets.size());
            archive().record(new SchematicArchive.Site(old.plan().fingerprint, old.plan().name, OLD.getX(), OLD.getY(), OLD.getZ(), 9, 5, 9,
                    old.plan().targets.size(), SchematicArchive.encode(all), List.of(), true, false));
            note = new Note(count(level), outside(level), 0, 0);
            LOG.info("LAB_STAGE outside={} counted={}", note.outside, note.counted);
            for (var agent : crew) command.accept("mode " + agent.alias() + " civilization");
            stage = 3;
            return false;
        }
        ticks++;
        if (ticks % 400 == 0) progress(level);
        if (houseTicks < 0 && archive().sites().stream().anyMatch(s -> s.name().startsWith("Home-lab") && s.complete())) {
            houseTicks = ticks;
            step = 0;
            LOG.info("LAB_HOUSE ticks={} recorded={}", ticks, recorded(level, HOME));
        }
        conserved(level, note.counted);
        // Stop in the middle of it: Hermes has emptied a chest outside and has its contents in the pack.
        if (ticks < BUDGET && (houseTicks < 0 || !carrying(server, command))) return false;
        LOG.info("LAB_SAVED ticks={} house={} outside={} home={} old={} packs={}", ticks, houseTicks, outside(level), recorded(level, HOME),
                recorded(level, OLD), crew.stream().map(a -> StockProbe.tasks().state(a)).toList());
        write(new Note(note.counted, note.outside, houseTicks, ticks));
        return true;
    }

    /** On this bare plateau the crew would look for wood to found a base with for as long as we let it. So the scene gives
     * one resident the errand that the shipped idle order would. True once goods are in the pack, or without such an errand. */
    private boolean carrying(MinecraftServer server, Consumer<String> command) {
        var tasks = StockProbe.tasks();
        if (++step == 1) for (var agent : crew) {
            command.accept("mode " + agent.alias() + " manual");
            if (tasks.busy(agent)) tasks.cancel(agent, body(server, agent));
        }
        if (step < 60) return false;
        var hermes = crew.get(1);
        var p = body(server, hermes);
        if (COUNTED.stream().anyMatch(id -> held(p, id) > 0) && p.containerMenu == p.inventoryMenu) return true;
        if (!tasks.busy(hermes) && step % 20 == 0) {
            var errand = errand(tasks, hermes, p);
            if (errand != null) run(tasks, hermes, p, errand, text -> LOG.info("LAB_ERRAND {}", text));
        }
        return step > 1500;
    }

    /** By name, so that the same scene also runs on code from before there was a tidy-up. */
    private static Skill errand(Tasks tasks, Agent agent, EntityPlayerMPFake p) {
        try {
            var field = Tasks.class.getDeclaredField("tidy");
            field.setAccessible(true);
            var tidy = field.get(tasks);
            var next = tidy.getClass().getDeclaredMethod("next", Agent.class, EntityPlayerMPFake.class, Tasks.class);
            next.setAccessible(true);
            return (Skill) next.invoke(tidy, agent, p, tasks);
        } catch (NoSuchFieldException before) {
            return null;
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** The residents put down and fill the chests themselves, as they did in the open before they had a house. */
    private boolean lay(MinecraftServer server, ServerLevel level) {
        int chest = step / 10, part = step % 10;
        if (chest >= OUTSIDE.size()) {
            stage = 2;
            return false;
        }
        var tasks = StockProbe.tasks();
        var agent = crew.get(chest % crew.size());
        var p = body(server, agent);
        var at = OUTSIDE.get(chest);
        var load = new TreeMap<>(LOADS.get(chest));
        if (setup == null) {
            if (part == 0) {
                TwinStage.put(p, at.north(2));
                TwinStage.give(p, "chest", 1);
                load.forEach((id, n) -> TwinStage.give(p, id, n));
                p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, net.minecraft.world.phys.Vec3.atCenterOf(at));
                setup = tasks.place("chest", at);
            } else if (part <= load.size()) {
                var id = List.copyOf(load.keySet()).get(part - 1);
                setup = new AtBlock(tasks.claims(), at, Transfer.stow(id, load.get(id), at, tasks.storage()));
            } else {
                step = 10 * (chest + 1);
                return false;
            }
        }
        var result = setup.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        setup.stop(p);
        TwinStage.check(result == Skill.Outcome.SUCCESS, "Setting up " + at + ": " + setup.detail());
        setup = null;
        step++;
        return false;
    }

    private static Map<BlockPos, String> without(SchematicProbe.Spec spec) {
        var standing = new LinkedHashMap<>(spec.blocks());
        standing.keySet().removeAll(boxes().keySet());
        standing.keySet().removeAll(Set.of(new BlockPos(4, 1, 0), new BlockPos(4, 2, 0), new BlockPos(4, 4, 4), new BlockPos(5, 4, 4)));
        return standing;
    }

    // ---- Second start ----

    private boolean second(MinecraftServer server, ServerLevel level, Consumer<String> command) {
        ticks++;
        if (stage == 0) {
            if (ticks == 1) LOG.info("LAB_REOPENED outside={} home={} old={}", outside(level), recorded(level, HOME), recorded(level, OLD));
            if (ticks % 400 == 0) progress(level);
            conserved(level, note.counted);
            if (cleared < 0 && outside(level) == 0) cleared = ticks;
            boolean old = recorded(level, OLD) == 3;
            if (ticks < BUDGET && (cleared < 0 || !old || ticks < cleared + 600)) return false;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                if (StockProbe.tasks().busy(agent)) StockProbe.tasks().cancel(agent, body(server, agent));
            }
            stage = 1;
            step = 0;
            return false;
        }
        if (++step < 60) return false;
        var tasks = StockProbe.tasks();
        if (stage == 1) {
            // A full pack beside the house, a chest in it, and nothing to do with it.
            var p = body(server, crew.get(1));
            before = outside(level);
            p.getInventory().clearContent();
            TwinStage.put(p, new BlockPos(-8, FEET, 2));
            TwinStage.tools(p);
            TwinStage.give(p, "chest", 1);
            TwinStage.give(p, "leaf_litter", 64);
            for (int i = 0; i < 28; i++) TwinStage.give(p, "cobblestone", 64);
            TwinStage.check(Prospect.packHeavy(p), "The pack is not full");
            stage = 2;
            step = 40;
            return false;
        }
        if (stage == 2) {
            var p = body(server, crew.get(1));
            var skill = tasks.mineStore.construction(crew.get(1), p, tasks, Set.of());
            if (skill == null) unload = "nowhere";
            else run(tasks, crew.get(1), p, skill, text -> { unload = text; unloaded = step; });
            stage = 3;
            step = 60;
            return false;
        }
        if (stage == 3) {
            if (unload.equals("none") && step < 2500) return false;
            stage = 4;
            step = 60;
            var p = body(server, crew.get(2));
            p.getInventory().clearContent();
            TwinStage.put(p, new BlockPos(20, FEET, 2));
            return false;
        }
        if (stage == 4) {
            if (step < 100) return false;
            var p = body(server, crew.get(2));
            var skill = tasks.furnishings.withdraw(crew.get(2), p, tasks, new HashSet<>(), new StockRun.Need(0, 0, Map.of("diorite", 32)));
            if (skill == null) fetch = "not found";
            else run(tasks, crew.get(2), p, skill, text -> {
                fetch = text + " " + held(p, "diorite");
                fetched = step;
            });
            stage = 5;
            return false;
        }
        if (fetch.equals("none") && step < 2500) return false;
        return report(level);
    }

    private static void run(Tasks tasks, Agent agent, EntityPlayerMPFake p, Skill skill, Consumer<String> done) {
        tasks.start(agent, p, UUID.randomUUID(), skill, result -> done.accept(result.status() + (result.status().equals("succeeded") ? "" : " " + result.detail())));
    }

    private boolean report(ServerLevel level) {
        var mine = (BaseContainerBlockEntity) level.getBlockEntity(PRIVATE);
        boolean untouched = mine != null && mine.getItem(3).is(TwinStage.item("diamond")) && mine.getItem(3).getCount() == 7
                && mine.getItem(4).getCount() == 40 && StockArchive.of(level).known(at(PRIVATE)) == null;
        var theirs = (BaseContainerBlockEntity) level.getBlockEntity(OLD.offset(6, 1, 7));
        boolean kept = theirs != null && held(theirs, "iron_ingot") == 5 && held(theirs, "cobblestone") == 20
                && StockArchive.of(level).known(at(OLD.offset(6, 1, 7))) == null;
        int outside = outside(level), home = recorded(level, HOME), old = recorded(level, OLD);
        LOG.info("LAB_RESULT case=home-store outsideAtStart={} outsideLeft={} clearedAfter={} houseAfter={} newOutside={} homeBoxes={}/4 oldBoxes={}/3 "
                        + "goodsIndoors={} unload=\"{}\" unloadTicks={} fetch=\"{}\" fetchTicks={} privateUntouched={} oldContentsKept={} doorShut={}",
                note.outside, before, cleared < 0 ? -1 : note.ticks + cleared - note.houseTicks, note.houseTicks, outside - before, home, old, indoors(level),
                unload, unloaded - 60, fetch, fetched - 100, untouched, kept, shut(level));
        TwinStage.check(untouched, "Somebody was at the private chest");
        TwinStage.check(kept, "A player's things in the old house are gone");
        if (REPORT) return true;
        TwinStage.check(before == 0 && outside == 0, "Chests in the open: " + before + " then " + outside);
        TwinStage.check(home == 4 && old == 3, "Boxes on record: " + home + " and " + old);
        TwinStage.check(unload.equals("succeeded") && fetch.equals("succeeded 32"), "Unload " + unload + ", fetch " + fetch);
        TwinStage.check(shut(level), "A door stands open");
        return true;
    }

    // ---- Counting ----

    private void progress(ServerLevel level) {
        LOG.info("LAB_PROGRESS ticks={} outside={} home={} old={} goodsIndoors={} {}", ticks, outside(level), recorded(level, HOME), recorded(level, OLD),
                indoors(level), crew.stream().map(a -> a.alias() + " " + body(level.getServer(), a).blockPosition().toShortString() + " "
                        + StockProbe.tasks().state(a)).toList());
    }

    private static boolean inside(BlockPos house, int x, int z) {
        return x >= house.getX() && x < house.getX() + 9 && z >= house.getZ() && z < house.getZ() + 9;
    }

    /** Every chest or barrel on the plateau that stands in neither house, without the player's. */
    private static int outside(ServerLevel level) {
        int n = 0;
        for (var pos : BlockPos.betweenClosed(-60, FEET, -18, 60, FEET + 6, 60)) {
            var state = level.getBlockState(pos);
            if ((state.is(Blocks.CHEST) || state.is(Blocks.BARREL)) && !pos.equals(PRIVATE) && !inside(HOME, pos.getX(), pos.getZ())
                    && !inside(OLD, pos.getX(), pos.getZ())) n++;
        }
        return n;
    }

    private static int recorded(ServerLevel level, BlockPos house) {
        return (int) StockArchive.of(level).entries().stream().filter(e -> e.crew() && inside(house, e.at().x(), e.at().z())
                && e.at().y() >= FEET && !level.getBlockState(new BlockPos(e.at().x(), e.at().y(), e.at().z())).isAir()).count();
    }

    private static int indoors(ServerLevel level) {
        int n = 0;
        for (var house : List.of(HOME, OLD)) for (var cell : boxes().keySet())
            if (level.getBlockEntity(house.offset(cell)) instanceof BaseContainerBlockEntity box) for (var id : COUNTED) n += held(box, id);
        return n;
    }

    private static int held(net.minecraft.world.Container box, String id) {
        int n = 0;
        for (var stack : box) if (stack.is(TwinStage.item(id))) n += stack.getCount();
        return n;
    }
    private static int held(EntityPlayerMPFake p, String id) { return held(p.getInventory(), id); }

    private Map<String, Integer> count(ServerLevel level) {
        var found = new HashMap<String, Integer>();
        var boxes = new ArrayList<net.minecraft.world.Container>();
        for (var pos : BlockPos.betweenClosed(-60, FEET, -18, 60, FEET + 6, 60))
            if (level.getBlockEntity(pos) instanceof BaseContainerBlockEntity box) boxes.add(box);
        for (var agent : crew) boxes.add(body(level.getServer(), agent).getInventory());
        for (var id : COUNTED) {
            int n = boxes.stream().mapToInt(box -> held(box, id)).sum();
            for (var agent : crew) {
                var carried = body(level.getServer(), agent).containerMenu.getCarried();
                if (carried.is(TwinStage.item(id))) n += carried.getCount();
            }
            for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(-64, FEET - 4, -20, 64, FEET + 12, 64)))
                if (drop.getItem().is(TwinStage.item(id))) n += drop.getItem().getCount();
            // Placed as a block, for example as a step.
            var block = BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(id));
            for (var pos : BlockPos.betweenClosed(-60, FEET - 1, -18, 60, FEET + 6, 60)) if (level.getBlockState(pos).is(block)) n++;
            found.put(id, n);
        }
        return found;
    }

    private void conserved(ServerLevel level, Map<String, Integer> expected) {
        if (ticks % 50 != 0) return;
        var now = count(level);
        TwinStage.check(now.equals(expected), "Goods changed from " + expected + " to " + now + " at " + ticks);
    }

    private static boolean shut(ServerLevel level) {
        for (var house : List.of(HOME, OLD)) {
            var door = level.getBlockState(house.offset(4, 1, 0));
            if (door.is(Blocks.OAK_DOOR) && door.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) return false;
        }
        return true;
    }

    static void plateau(ServerLevel level) {
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (int x = -60; x <= 60; x++) for (int z = -18; z <= 60; z++) {
            level.setBlock(new BlockPos(x, FEET - 3, z), Blocks.STONE.defaultBlockState(), flags);
            level.setBlock(new BlockPos(x, FEET - 2, z), Blocks.DIRT.defaultBlockState(), flags);
            level.setBlock(new BlockPos(x, FEET - 1, z), Blocks.GRASS_BLOCK.defaultBlockState(), flags);
            if (x > -60 && x < 60 && z > -18 && z < 60) continue;
            for (int y = 0; y < 3; y++) level.setBlock(new BlockPos(x, FEET + y, z), Blocks.BEDROCK.defaultBlockState(), flags);
        }
    }

    private static StorageLedger.Location at(BlockPos pos) {
        return new StorageLedger.Location("minecraft:overworld", pos.getX(), pos.getY(), pos.getZ());
    }

    private static EntityPlayerMPFake body(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    static SchematicArchive archive() {
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(field.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static String read() {
        try { return Files.readString(NOTE); } catch (IOException error) { throw new AssertionError(error); }
    }
    private static void write(Note note) {
        try { Files.writeString(NOTE, new Gson().toJson(note)); } catch (IOException error) { throw new AssertionError(error); }
    }
}
