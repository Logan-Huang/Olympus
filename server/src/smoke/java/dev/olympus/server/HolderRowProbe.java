package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A long low wall lacks its last bricks. One builder has all of them and stands beside some of the gaps, the other one has none and stands at the far end beside three
 * more. In {@code row} there are eight gaps in a row beside the holder. In {@code left} there is one, nearer to the holder than to the mate, so the mate leaves it to that
 * one. At a lodge of the 26th the holder was called over the whole house in both cases, and came back for its own gaps later. Each case twice.
 * In {@code boards} and {@code logs} it is the other way round: eight build a larger house with 30 gaps on all sides, and one of them has everything that they take, as boards or as
 * logs. In {@code two} a second one on the other side of the house has fourteen boards. At another lodge of that day one had 71 of 100 pieces of wood in its pack and the
 * next one 14, up to 31 cells stood free for 900 ticks, and only three got something from it.
 * In {@code stack} there are twice as many gaps, in two courses, and one has forty logs for all of them. At a lodge of that day one had 200 logs and sawed 16 to 32 boards at a
 * time, with 40 to 67 places free, and in 1,400 ticks nobody else had more than a few.
 * In {@code roof} the last five slabs lie up under the roof, four on the west side and one on the east side, and one builder has six. It lays three bricks before that, and
 * three mates without a slab stand round the house. At a lodge of the 26th that one carried slabs to two of them for 413 ticks, both gifts failed, and then it
 * laid three of the slabs in 77 ticks. In {@code stuck} the one with the slabs stands between blocks of obsidian and cannot get out, and the others have what it takes to make some.
 * In {@code shut} that one walks about in a room without a door beside the house and has the three panes for the wall as well. The others have boards, sand and a furnace. At a lodge
 * of the 26th the last three slabs lay in such a pack from tick 7,600 on, and nobody made any for 12,000 ticks.
 * In {@code stairs} eight build a ring of boards and 36 stairs on top of it. Seven have boards for the ring and few to spare, and one has boards and forty logs. At a lodge
 * of the 26th five made four or eight stairs each, one after the other, from what was left in their packs. One with 63 logs laid boards meanwhile, 27 cells stood free,
 * and the last stair lay 1,000 ticks after the last board.
 * {@code -PlabReport=true} only prints the lines.
 */
public final class HolderRowProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LONG = 34, DEEP = 7, SETTLE = 40, SOON = 160, BUDGET = 1_500;
    private static final int CREW = 8, WIDE = 20, BROAD = 16, GAPS = 30, SPREAD = 300, STAIRS = 36;
    /** The house with slabs on top. Three bricks, the way to one side, four slabs, the way to the other side and the last one take one builder about 450 ticks. */
    private static final int FEW = 4, LENGTH = 24, DEPTH = 10, TOP = 7, ROOF = 450, FREED = 700;
    /** Ticks for the ring and the stairs: some twelve blocks for each, and one makes the stairs meanwhile. */
    private static final int TOPPED = 450;
    /** Ticks until the shut-in case is broken off. Three panes from sand take a furnace 600, and somebody has to notice first. The slabs are still due after {@link #FREED}. */
    private static final int BURNED = 3_000;
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "row,left,row,left,boards,logs,two,boards,logs,two").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");

    private final List<Agent> crew = new ArrayList<>();
    private final List<Integer> took = new ArrayList<>();
    private final Map<BlockPos, Integer> laid = new LinkedHashMap<>();
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, age;

    @Override public int limit() { return CASES.stream().mapToInt(scene -> (scene.equals("shut") ? BURNED : BUDGET) + 200).sum() + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        for (var gaps : List.of(own(), far())) for (var gap : gaps) if (!server.overworld().getBlockState(origin.offset(gap)).isAir()) laid.putIfAbsent(gap, now);
        int budget = shut() ? BURNED : BUDGET;
        if (!build.built() && now < budget) return false;
        int beside = own().stream().mapToInt(gap -> laid.getOrDefault(gap, budget)).max().orElseThrow();
        LOG.info("LAB_RESULT holder-row case={} built={} ticks={} beside_holder={} far={} mean={} half={} status=\"{}\"", scene(), build.built(), now, beside,
                far().stream().mapToInt(gap -> laid.getOrDefault(gap, budget)).max().orElse(0),
                java.util.stream.Stream.concat(own().stream(), far().stream()).mapToInt(gap -> laid.getOrDefault(gap, budget)).sum() / (own().size() + far().size()),
                laid.values().stream().sorted().skip((own().size() + far().size()) / 2).findFirst().orElse(budget), build.status());
        for (var agent : here()) tasks.cancel(agent, SiteStage.player(server, agent));
        String scene = scene();
        int due = stairs() ? TOPPED : many() ? SPREAD : scene.equals("roof") ? ROOF : roof() ? FREED : SOON;
        took.add(beside);
        if (!REPORT) SiteStage.check(beside <= due, scene + ": the gaps took " + beside);
        build = null;
        laid.clear();
        age = 0;
        return took.size() >= CASES.size();
    }

    private String scene() { return CASES.get(took.size()); }
    private boolean roof() { return scene().equals("roof") || scene().equals("stuck") || shut(); }
    private boolean shut() { return scene().equals("shut"); }
    private boolean stack() { return scene().equals("stack"); }
    private boolean stairs() { return scene().equals("stairs"); }
    private boolean many() { return !scene().equals("row") && !scene().equals("left") && !roof(); }
    private List<Agent> here() { return crew.subList(0, many() ? CREW : roof() ? FEW : 2); }

    /** The gaps for which the holder stands ready. */
    private List<BlockPos> own() { return stairs() ? ring(2).stream().limit(STAIRS).toList() : roof() ? List.of(new BlockPos(0, TOP, 3), new BlockPos(0, TOP, 4), new BlockPos(0, TOP, 5), new BlockPos(0, TOP, 6), new BlockPos(LENGTH - 1, TOP, 4)) : stack() ? java.util.stream.Stream.concat(round().stream(), round(3).stream()).toList() : many() ? round() : scene().equals("row") ? java.util.stream.IntStream.range(2, 10).mapToObj(x -> new BlockPos(x, 1, 0)).toList() : List.of(new BlockPos(11, 1, 0)); }

    private List<BlockPos> far() { return stairs() ? ring(1) : roof() ? List.of(new BlockPos(10, TOP - 1, DEPTH - 1), new BlockPos(11, TOP - 1, DEPTH - 1), new BlockPos(12, TOP - 1, DEPTH - 1)) : many() ? List.of() : List.of(new BlockPos(LONG - 4, 1, 0), new BlockPos(LONG - 3, 1, 0), new BlockPos(LONG - 2, 1, 0)); }

    /** One course all round, without the corners and the way in. */
    private static List<BlockPos> ring(int y) {
        var ring = new ArrayList<BlockPos>();
        for (int i = 1; i < WIDE - 1; i++) {
            if (i < BROAD - 1) for (int x : new int[]{0, WIDE - 1}) ring.add(new BlockPos(x, y, i));
            for (int z : new int[]{0, BROAD - 1}) if (z == 0 || i != WIDE / 2) ring.add(new BlockPos(i, y, z));
        }
        return ring;
    }

    /** Every second cell of the second course, on all four sides, without the corners. */
    private static List<BlockPos> round() { return round(1); }

    private static List<BlockPos> round(int y) {
        var gaps = new ArrayList<BlockPos>();
        for (int x = 2; x < WIDE - 1; x += 2) for (int z : new int[]{0, BROAD - 1}) gaps.add(new BlockPos(x, y, z));
        for (int z = 2; z < BROAD - 1; z += 2) for (int x : new int[]{0, WIDE - 1}) gaps.add(new BlockPos(x, y, z));
        return gaps.stream().filter(gap -> !(gap.getZ() == BROAD - 1 && gap.getX() == WIDE / 2)).limit(GAPS).toList();
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        origin = new BlockPos(64 * took.size(), SiteStage.FLOOR, SiteStage.shift);
        var level = server.overworld();
        wall().forEach((at, id) -> {
            var pos = origin.offset(at);
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            if (!own().contains(at) && !far().contains(at)) level.setBlock(pos, SiteStage.state(id), 2);
        });
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            if (roof()) {
                roof(server, p, i);
                continue;
            }
            if (many()) {
                SiteStage.kit(p, stairs() ? i == 0 ? Map.of("stone_axe", 1, "bread", 8, "oak_planks", 24, "oak_log", 40) : Map.of("stone_axe", 1, "bread", 8, "oak_planks", 10, "crafting_table", i == 1 ? 1 : 0) : i == 2 && scene().equals("two") ? Map.of("stone_axe", 1, "bread", 8, "oak_planks", 14) : i > 0 ? Map.of("stone_axe", 1, "bread", 8) : scene().equals("logs") || stack() ? Map.of("stone_axe", 1, "bread", 8, "oak_log", stack() ? 40 : 26, "crafting_table", 1)
                        : Map.of("stone_axe", 1, "bread", 8, "oak_planks", 64, "crafting_table", 1));
                // Two on each side of the house.
                int side = i % 4, second = i / 4 * 6 + 5;
                SiteStage.put(p, origin.offset(side == 0 ? second : side == 1 ? WIDE + 2 : side == 2 ? second : -3, 0, side == 0 ? -3 : side == 2 ? BROAD + 2 : second));
                continue;
            }
            if (i > 1) {
                SiteStage.put(p, origin.offset(6 * i, 0, 60));
                continue;
            }
            SiteStage.kit(p, i == 0 ? Map.of("stone_pickaxe", 1, "stone_shovel", 1, "bread", 8, "stone_bricks", 14) : Map.of("stone_pickaxe", 1, "bread", 8));
            SiteStage.put(p, origin.offset(i == 0 ? 1 : LONG - 1, 0, -3));
        }
    }

    /** The holder in front of the bricks, or shut in. The others on the three other sides. */
    private void roof(MinecraftServer server, EntityPlayerMPFake p, int i) {
        if (i >= FEW) {
            SiteStage.put(p, origin.offset(6 * i, 0, 60));
            return;
        }
        if (shut()) {
            shut(server, p, i);
            return;
        }
        boolean stuck = scene().equals("stuck");
        SiteStage.kit(p, i == 0 ? Map.of("stone_axe", 1, "bread", 8, "dirt", 16, "oak_slab", 6, "stone_bricks", 3)
                : stuck ? Map.of("stone_axe", 1, "bread", 8, "dirt", 16, "oak_planks", 6, "crafting_table", 1) : Map.of("stone_axe", 1, "bread", 8, "dirt", 16));
        if (i == 0 && stuck) {
            var cell = origin.offset(11, 0, DEPTH + 6);
            for (int y = 0; y < 3; y++) for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL)
                server.overworld().setBlock(cell.relative(side).above(y), SiteStage.state("minecraft:obsidian"), 2);
            server.overworld().setBlock(cell.above(2), SiteStage.state("minecraft:obsidian"), 2);
            SiteStage.put(p, cell);
            return;
        }
        SiteStage.put(p, origin.offset(i == 0 ? 11 : i == 1 ? -3 : i == 2 ? LENGTH + 2 : 11, 0, i == 0 ? DEPTH + 2 : i == 3 ? -3 : 4));
    }

    /** The holder has five by five blocks to walk about in. */
    private void shut(MinecraftServer server, EntityPlayerMPFake p, int i) {
        SiteStage.kit(p, i == 0 ? Map.of("stone_axe", 1, "bread", 8, "oak_slab", 6, "glass", 3)
                : Map.of("stone_axe", 1, "bread", 8, "dirt", 16, "oak_planks", 6, "crafting_table", 1, "sand", 3, "furnace", 1, "coal", 1));
        if (i > 0) {
            SiteStage.put(p, origin.offset(i == 1 ? -3 : i == 2 ? LENGTH + 2 : 11, 0, i == 3 ? -3 : 4));
            return;
        }
        for (int x = 8; x < 15; x++) for (int y = -1; y < 4; y++) for (int z = DEPTH + 4; z < DEPTH + 11; z++)
            if (x == 8 || x == 14 || y == -1 || y == 3 || z == DEPTH + 4 || z == DEPTH + 10)
                server.overworld().setBlock(origin.offset(x, y, z), SiteStage.state("minecraft:obsidian"), 2);
        SiteStage.put(p, origin.offset(11, 0, DEPTH + 7));
    }

    private int high() { return stack() ? 4 : stairs() ? 3 : 2; }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("holder-row", roof() ? LENGTH : many() ? WIDE : LONG, roof() ? TOP + 1 : high(), roof() ? DEPTH : many() ? BROAD : DEEP, wall()));
        build = new SchematicBuild(plan, origin, here(), tasks, new SchematicArchive(Path.of("holder-row-" + took.size() + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : here()) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    /** A floor and one course round it, with a way in on the far side. */
    private Map<BlockPos, String> wall() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        if (roof()) {
            for (int y = 0; y < TOP; y++) for (int x = 0; x < LENGTH; x++) for (int z = 0; z < DEPTH; z++)
                if (y == 0 || (x == 0 || x == LENGTH - 1 || z == 0 || z == DEPTH - 1) && !(z == 0 && x == LENGTH / 2 && y < 3)) blocks.put(new BlockPos(x, y, z), "minecraft:stone_bricks");
            for (int z = 1; z < DEPTH - 1; z++) for (int x : new int[]{0, LENGTH - 1}) blocks.put(new BlockPos(x, TOP, z), "minecraft:oak_slab");
            if (shut()) far().forEach(pane -> blocks.put(pane, "minecraft:glass"));
            return blocks;
        }
        if (stairs()) {
            for (int x = 0; x < WIDE; x++) for (int z = 0; z < BROAD; z++) blocks.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            far().forEach(at -> blocks.put(at, "minecraft:oak_planks"));
            own().forEach(at -> blocks.put(at, "minecraft:oak_stairs[facing=" + (at.getX() == 0 ? "east" : at.getX() == WIDE - 1 ? "west" : at.getZ() == 0 ? "south" : "north") + "]"));
            return blocks;
        }
        int wide = many() ? WIDE : LONG, deep = many() ? BROAD : DEEP;
        for (int y = 0; y < high(); y++) for (int x = 0; x < wide; x++) for (int z = 0; z < deep; z++) {
            boolean edge = x == 0 || x == wide - 1 || z == 0 || z == deep - 1;
            if (y == 0 || edge && !(z == deep - 1 && x == wide / 2)) blocks.put(new BlockPos(x, y, z), many() ? "minecraft:oak_planks" : "minecraft:stone_bricks");
        }
        return blocks;
    }
}
