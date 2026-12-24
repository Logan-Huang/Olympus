package dev.olympus.server;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Three residents learn what to build with, each in another place: Atlas sees a cherry tree, clay and tuff, Hermes mines one
 * iron ore, and Athena stands in the Nether before a fortress wall and quartz ore. The shipped server has to notice, share and save it.
 * The scene then loads the world folder again, once as it is and once as a version without discoveries left it.
 * {@code :server:smokeSiteLab -PsiteLab=DiscoveryProbe}, or with a real restart {@code :server:smokeTwinRestart -PtwinScene=DiscoveryProbe}:
 * the second start of the server has to show the same discoveries from its first snapshot on, before anybody can have seen a thing.
 * Both starts also read the offer that goes with every Studio request to Astra: the families have to be in it, and only then.
 */
public final class DiscoveryProbe implements SiteLab {
    private static final List<Agent> CREW = List.of("Atlas", "Hermes", "Athena").stream().map(s -> new Agent(s, s)).toList();
    private static final BlockPos GROVE = new BlockPos(200, SiteStage.FLOOR, 0), MINE = new BlockPos(200, SiteStage.FLOOR, 160);
    private static final BlockPos HALL = new BlockPos(8, 70, 8);
    private static final Set<String> WANTED = Set.of("cherry", "clay", "tuff", "iron", "nether", "nether_brick");
    /** Left in the server folder between the two starts. */
    private static final boolean RESUME = Files.exists(Path.of("twin-saved"));
    private static final Path LIVE = Path.of("olympus-live.json"), BEFORE = Path.of("discoveries-before.json");
    /** One block of each family that nobody has seen or held here, and that no other family brings. */
    private static final Map<String, String> SAMPLES = Map.of("cherry", "cherry_stairs", "clay", "brick_stairs", "tuff", "tuff_brick_stairs",
            "iron", "lantern", "nether", "glowstone", "nether_brick", "nether_brick_fence");
    private String first = "";
    private final long opened = System.currentTimeMillis();
    private int age = -1, joining, staged = -1, learned = -1;
    private String mining = "";

    @Override public int limit() { return 8_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (RESUME) return again(server, command);
        if (++age == 0) {
            for (var agent : CREW) command.accept("spawn " + agent.alias());
            return false;
        }
        if (staged < 0) {
            check(++joining < 3_000, "The crew did not join");
            if (!SiteStage.here(server, CREW) || live().access.current() == null) return false;
            var offered = offer();
            for (var family : WANTED) check(!offered.containsKey(family), "Already offered: " + family);
            first = offered.keySet().toString();
            stage(server, command);
            staged = age;
            return false;
        }
        var folder = server.getWorldPath(LevelResource.ROOT);
        // The land around Hermes arrives in its own time, and nobody mines what is not there yet.
        if (mining.isEmpty() && age >= staged + 20) {
            var tasks = StockProbe.tasks();
            var p = SiteStage.player(server, CREW.get(1));
            var cut = ExposedOre.at(p, tasks.claims(), MINE.north(2));
            if (cut != null) {
                mining = "started after " + (age - staged);
                tasks.start(CREW.get(1), p, UUID.randomUUID(), cut, result -> mining += ", " + result.status() + " " + result.detail());
            }
        }
        var saved = read(folder.resolve("olympus-discoveries.json"));
        if (learned < 0) {
            check(age < staged + 3_000, "Not learned: " + WANTED.stream().filter(f -> !saved.contains("\"family\":\"" + f + "\"")).toList()
                    + " mining=" + mining);
            if (!WANTED.stream().allMatch(f -> saved.contains("\"family\":\"" + f + "\""))) return false;
            learned = age;
        }
        // The feed waits ten seconds for more, and the map is saved every half minute.
        if (age < learned + 900) return false;
        judge(folder, saved);
        return true;
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        for (var agent : CREW) {
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
        }
        server.tickRateManager().setTickRate(100);
        var grove = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 5; y++) grove.put(new BlockPos(0, y, -14), "minecraft:cherry_log");
        for (var at : BlockPos.betweenClosed(-2, 4, -16, 2, 6, -12)) grove.putIfAbsent(at.immutable(), "minecraft:cherry_leaves[distance=1]");
        for (int x = 4; x < 8; x++) grove.put(new BlockPos(x, -1, -5), "minecraft:clay");
        for (int y = 0; y < 3; y++) grove.put(new BlockPos(-6, y, -4), "minecraft:tuff");
        SiteStage.stand(server.overworld(), GROVE, grove);
        SiteStage.stand(server.overworld(), MINE, Map.of(new BlockPos(0, 0, -2), "minecraft:iron_ore"));

        var nether = server.getLevel(Level.NETHER);
        for (var at : BlockPos.betweenClosed(HALL.offset(-5, 0, -5), HALL.offset(5, 4, 5))) {
            nether.getChunkAt(at);
            nether.setBlock(at.immutable(), Blocks.AIR.defaultBlockState(), 2);
        }
        for (var at : BlockPos.betweenClosed(HALL.offset(-6, -1, -6), HALL.offset(6, -1, 6))) nether.setBlock(at.immutable(), Blocks.NETHERRACK.defaultBlockState(), 2);
        for (var at : BlockPos.betweenClosed(HALL.offset(-3, 0, -6), HALL.offset(3, 4, -6))) nether.setBlock(at.immutable(), Blocks.NETHER_BRICKS.defaultBlockState(), 2);
        for (var at : BlockPos.betweenClosed(HALL.offset(-3, 0, 6), HALL.offset(3, 4, 6))) nether.setBlock(at.immutable(), Blocks.NETHER_QUARTZ_ORE.defaultBlockState(), 2);

        for (var agent : CREW) SiteStage.kit(SiteStage.player(server, agent), agent.alias().equals("Hermes") ? Map.of("stone_pickaxe", 1) : Map.of("bread", 4));
        SiteStage.put(SiteStage.player(server, CREW.get(0)), GROVE);
        SiteStage.put(SiteStage.player(server, CREW.get(1)), MINE);
        check(SiteStage.player(server, CREW.get(2)).teleportTo(nether, HALL.getX() + 0.5, HALL.getY(), HALL.getZ() + 0.5, Set.of(), 0, 0, true), "No way into the Nether");
    }

    private void judge(Path folder, String saved) {
        for (var absent : List.of("quartz", "gold", "copper", "purpur", "end_stone"))
            check(!saved.contains("\"family\":\"" + absent + "\""), "Nobody has earned " + absent);
        check(saved.contains("\"id\":\"quartz\""), "The quartz ore left no clue");
        check(saved.contains("\"by\":\"Hermes\"") && saved.contains("\"by\":\"Athena\""), "The finders are missing");

        // What the desktop reads: the families and their finders, never the places.
        var live = read(LIVE);
        int from = live.indexOf("\"discoveries\":");
        check(from > 0, "No discoveries in the snapshot");
        var part = live.substring(from);
        for (var family : WANTED) check(part.contains("\"id\":\"" + family + "\""), "The snapshot lacks " + family);
        check(!part.contains("\"where\"") && !part.contains("\"x\":"), "A place left the server");
        int lines = live.split("\"status\":\"discovery\"", -1).length - 1;
        // One line for all that turned up within ten seconds.
        check(lines > 0 && lines <= 1 + age / 200, lines + " feed lines");

        String offered = offered();
        var stock = live().access.current().facts.stock();
        for (var made : SAMPLES.values()) check(!stock.containsKey(made), "Stock out of nothing: " + made);

        var again = new LiveSurface(folder).discoveries();
        for (var family : WANTED) check(again.knows(family), "Forgot " + family);
        check(again.known().containsAll(List.of("cherry_stairs", "brick_wall", "tuff_brick_stairs", "iron_bars", "lantern", "nether_brick_fence", "glowstone")),
                "Families are incomplete after the reload");
        check(!again.known().contains("quartz_block") && !again.known().contains("gold_block"), "The reload knows too much");
        int older;
        try {
            Files.writeString(BEFORE, saved);
            var copy = Files.createTempDirectory("discovery-older");
            for (var name : List.of("olympus-world-id", "olympus-surface.json")) Files.copy(folder.resolve(name), copy.resolve(name));
            var upgraded = new LiveSurface(copy).discoveries();
            for (var family : List.of("cherry", "clay", "tuff", "nether_brick")) check(upgraded.knows(family), "The older world lost " + family);
            older = upgraded.families().size();
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        for (var row : again.finds()) if (WANTED.contains(row.family()))
            Olympus.LOG.info("LAB_NOTE family={} by={} how={} via={}", row.family(), row.by(), row.how(), row.via());
        Olympus.LOG.info("LAB_NOTE offeredBefore={} offeredAfter={}", first, offered);
        Olympus.LOG.info("LAB_RESULT scene=discovery learnedAfter={} families={} blocks={} olderFamilies={} feedLines={} mining=\"{}\"",
                learned - staged, again.families().size(), again.known().size(), older, lines, mining);
    }

    /** The blocks by family in the offer of a Studio request, with their states: "iron obtainable". */
    private static Map<String, String> offer() {
        var result = new LinkedHashMap<String, String>();
        for (var line : live().access.current().offer(true)) result.merge(line.family(), line.state() + " " + line.blocks(), (a, b) -> a + " " + b);
        return result;
    }

    /** What every resident's request carries now. The offer belongs to the civilization, so there is one for all. */
    private static String offered() {
        var offer = offer();
        var states = new TreeMap<String, String>();
        SAMPLES.forEach((family, block) -> {
            check(offer.getOrDefault(family, "").matches(".*[\\[ ]" + block + "[,\\]].*"), "Not offered: " + block + " in " + offer.get(family));
            states.put(family, live().access.current().get(BlockFamilies.row(block).item()).state().id());
        });
        for (var absent : List.of("quartz", "gold")) check(!offer.containsKey(absent), "Offered without a find: " + absent);
        return states.toString();
    }

    private static LiveSnapshot live() {
        try {
            var manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var live = AgentManager.class.getDeclaredField("live");
            live.setAccessible(true);
            return (LiveSnapshot) live.get(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** After the restart. The only resident is a newcomer in an empty place, so all that is known comes from the saved world. */
    private boolean again(MinecraftServer server, Consumer<String> command) {
        if (++age == 0) command.accept("spawn Apollo");
        check(age < 3_000, "No snapshot after the restart");
        String live = read(LIVE);
        long written;
        try {
            written = Files.exists(LIVE) ? Files.getLastModifiedTime(LIVE).toMillis() : 0;
        } catch (IOException replaced) {
            return false;
        }
        if (age < 300 || written < opened || !live.contains("\"discoveries\":") || live().access.current() == null
                || SiteStage.player(server, new Agent("Apollo", "Apollo")) == null) return false;
        var part = JsonParser.parseString(live).getAsJsonObject().getAsJsonObject("discoveries").getAsJsonArray("families");
        var shown = new HashMap<String, String>();
        for (var row : part) shown.put(row.getAsJsonObject().get("id").getAsString(), row.toString());
        var before = JsonParser.parseString(read(BEFORE)).getAsJsonObject().getAsJsonArray("finds");
        for (var row : before) {
            var find = row.getAsJsonObject();
            String family = find.get("family").getAsString(), now = shown.get(family);
            check(now != null, "The restart lost " + family);
            for (var key : List.of("by", "at", "how", "via"))
                if (find.has(key)) check(now.contains("\"" + key + "\":" + find.get(key)), family + " has another " + key + " now: " + now);
        }
        check(shown.keySet().containsAll(WANTED), "The restart forgot some of " + WANTED);
        long start = BlockFamilies.all().stream().filter(BlockFamilies.Family::start).count();
        check(shown.size() > before.size() + start || !live.contains("\"status\":\"discovery\""), "Old discoveries were announced again");
        Olympus.LOG.info("LAB_RESULT scene=discovery boot=2 saved={} shown={} residents={} offered={}", before.size(), shown.size(),
                server.getPlayerList().getPlayerCount(), offered());
        return true;
    }

    private static String read(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException replaced) {
            return "";
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
