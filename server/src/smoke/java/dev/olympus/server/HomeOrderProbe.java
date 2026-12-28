package dev.olympus.server;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An order through the manager, as an owner gives it, while the crew stands beside its storehouse, sixty blocks from the place of the new house. Every other scene starts
 * its builders by itself, so none of them noticed on the 26th that the first question at the order took the server down: the site had not had a tick yet.
 * In {@code stock} the boxes hold the logs, the stones and the panes for the house and the packs hold tools. In {@code row} the boxes are empty, the stones and the panes lie
 * burnt in a row of furnaces beside the storehouse, and the packs hold the boards. {@code resume} is {@code stock}, stopped half way and ordered once more with everybody
 * back at the storehouse, so the site comes from its receipt. {@code forgot} is {@code row} after a restart, with an empty furnace beside the others: the crew's own list says
 * where they stand, and nobody may know what is in them before somebody has opened one. It is run by itself, {@code -PlabCase=forgot}. No tree and no rock stands around.
 * The same crew gets one order after the other.
 * {@code out} is the tick at which the first of it leaves the box or the furnace, {@code enough} the one at which what the house takes is out of the row.
 * {@code -PlabReport=true} only prints the lines.
 */
public final class HomeOrderProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "stock,row,resume").split(","));
    private static final int CREW = 8, WIDE = 14, DEEP = 10, PANES = 8, AWAY = 66, KILNS = 6, BRICKS = 78, BUDGET = 6_000, SETTLE = 60;
    /** Ticks until somebody has the first of it in the pack. The way to the site alone takes longer. */
    private static final int OUT = 200;
    private static final String FILE = "home-order";

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private AgentManager manager;
    private Tasks tasks;
    private SchematicBuild build;
    private boolean stopped;
    private int ticks, turn, age, out, enough, again, stock;

    @Override public int limit() { return CASES.size() * (BUDGET + 2_000) + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            return false;
        }
        if (age == 0 && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(server, command);
        if (age < SETTLE || build == null && !manager.projectStatus().contains("preview ready")) return false;
        if (build == null) {
            order();
            age = SETTLE;
            stock = lies(server);
        }
        int now = age - SETTLE;
        if (out < 0 && lies(server) < stock) out = now;
        if (forgot() && out < 0) {
            int known = tasks.claims().loads.holding(Hearth.of(home())).values().stream().mapToInt(Integer::intValue).sum();
            SiteStage.check(known == 0, "The crew knows of " + known + " pieces that nobody has seen");
        }
        if (row() && enough < 0 && inside(server, Items.STONE) <= 32 * (KILNS - 1) - BRICKS && inside(server, Items.GLASS) <= 16 - PANES) enough = now;
        // Half way: the owner stops it, everybody goes home, and the owner orders it once more.
        if (scene().equals("resume") && again == 0 && build.verified() * 2 > build.total()) {
            again = now;
            stopped = true;
            manager.construction("stop", build.corner(), build.fingerprint());
            for (int i = 0; i < CREW; i++) home(server, i);
            manager.preview(FILE + turn + ".schem");
        }
        if (stopped) {
            if (!manager.projectStatus().contains("preview ready")) return false;
            order();
            stopped = false;
        }
        if (now % 400 == 0) LOG.info("LAB_PROGRESS case={} ticks={} done={}/{} lies={} {}", scene(), now, build.verified(), build.total(), lies(server), build.actions());
        if (!build.built() && now < BUDGET) return false;
        LOG.info("LAB_RESULT home-order case={} built={} ticks={} out={} enough={} again={} left={}/{} done={}/{} status=\"{}\"", scene(), build.built(), now, out, enough, again, lies(server), stock,
                build.verified(), build.total(), build.status());
        if (!build.built()) late.add(scene() + " not finished");
        if (out < 0 || out > OUT) late.add(scene() + " first out at " + out);
        if (build.active()) manager.construction("stop", build.corner(), build.fingerprint());
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        build = null;
        age = 0;
        if (++turn < CASES.size()) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Home order: " + late);
        return true;
    }

    private String scene() { return CASES.get(turn); }
    private boolean forgot() { return scene().equals("forgot"); }
    private boolean row() { return scene().equals("row") || forgot(); }
    /** A meadow in the air for each case. Nobody uses a store under the ground, and the flat world lies deep. */
    private BlockPos corner() { return new BlockPos(200 + 400 * turn, 71, 0); }

    private void order() {
        String names = String.join("+", crew.stream().map(Agent::alias).toList());
        LOG.info("LAB_START case={} again={} {}", scene(), again, manager.hallCrew(names, corner().offset(AWAY + WIDE / 2, 1, DEEP / 2)));
        build = manager.schematicBuild();
    }

    /** Pieces for the house in the boxes, or in the furnaces beside them. */
    private int lies(MinecraftServer server) {
        if (forgot()) return inside(server, Items.STONE) + inside(server, Items.GLASS);
        var house = home();
        return (row() ? tasks.claims().loads.holding(Hearth.of(house)) : tasks.homes.lots(corner(), Map.of("oak_log", 999, "cobblestone", 999, "glass", 999), 0).stream()
                .filter(lot -> lot.house().equals(house)).findFirst().map(HomeStores.Lot::goods).orElse(Map.of())).values().stream().mapToInt(Integer::intValue).sum();
    }

    private HomeStores.Building home() { return tasks.homes.buildings().stream().filter(home -> home.covers(corner())).findFirst().orElseThrow(); }

    /** Pieces that really lie in the row. */
    private int inside(MinecraftServer server, Item item) {
        int n = 0;
        for (int i = 0; i < KILNS; i++) if (server.overworld().getBlockEntity(oven(i)) instanceof FurnaceBlockEntity oven) n += oven.countItem(item);
        return n;
    }

    private BlockPos oven(int i) { return corner().offset(16 + i, 1, 12); }

    /** On both sides of the way out of the storehouse. */
    private void home(MinecraftServer server, int i) { SiteStage.put(SiteStage.player(server, crew.get(i)), corner().offset(14 + 2 * (i / 2), 1, i % 2 == 0 ? 1 : 6)); }

    private void stage(MinecraftServer server, Consumer<String> command) {
        manager = manager();
        tasks = StockProbe.tasks();
        out = enough = -1;
        again = 0;
        stopped = false;
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(corner().offset(-16, -3, -24), corner().offset(AWAY + WIDE + 24, 0, 34))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (at.getY() < corner().getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        // Without a tree anywhere somebody scouts for timber till the end, with stones in the pack that the wall waits for.
        for (int i = 0; i < 6; i++) PlotProbe.oak(level, corner().offset(AWAY - 6 + 8 * i, 1, -14), 5);
        MegabaseProbe.depot(server, level, row() ? Map.of() : Map.of("oak_log", 128, "cobblestone", 192, "glass", 16), depth -> corner());
        if (forgot()) for (int i = 0; i <= KILNS; i++) HomeRowProbe.forgotten(level, oven(i), home(), i == 0 ? Items.GLASS : i < KILNS ? Items.STONE : Items.AIR, i == 0 ? 16 : 32);
        else if (row()) for (int i = 0; i < KILNS; i++) kiln(level, oven(i), i == 0 ? "glass" : "stone", i == 0 ? 16 : 32, server.getTickCount());
        for (int i = 0; i < CREW; i++) {
            command.accept("mode " + crew.get(i).alias() + " manual");
            var pack = new LinkedHashMap<>(Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "iron_shovel", 1, "dirt", 16));
            // Two have only logs, so nothing for the wall yet. Whoever has pieces for it brings those first.
            if (row()) pack.put(i < CREW - 2 ? "oak_planks" : "oak_log", i < CREW - 2 ? 48 : 24);
            SiteStage.kit(SiteStage.player(server, crew.get(i)), pack);
            home(server, i);
        }
        try {
            SchematicProbe.write(FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve(FILE + turn + ".schem"),
                    new SchematicProbe.Spec(FILE + turn, WIDE, 3 + turn, DEEP, house()));
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        manager.preview(FILE + turn + ".schem");
    }

    /** A furnace that somebody of the crew has filled for the next house, with its fire out. */
    private void kiln(ServerLevel level, BlockPos at, String product, int count, int now) {
        level.setBlock(at, Blocks.FURNACE.defaultBlockState(), Block.UPDATE_CLIENTS);
        var oven = (FurnaceBlockEntity) level.getBlockEntity(at);
        oven.setItem(2, new ItemStack(product.equals("glass") ? Items.GLASS : Items.STONE, count));
        // The mark of one that the crew has set down, as in FieldKilns. Nobody touches any other.
        ((StorageMark) oven).olympus$placed(Long.MIN_VALUE);
        // Its receipt for a load inside. After anybody else's hand in it the crew leaves it alone.
        FieldKilns.leave(level, at, true);
        var house = home();
        var loads = tasks.claims().loads;
        var stance = SiteKiln.cell(at.north());
        var kiln = loads.learn(SiteKiln.cell(at), Hearth.of(house), stance, false, now);
        loads.closed(kiln, product, count, 0, stance, now);
        loads.keep(kiln);
    }

    /** A floor of boards and two courses of bricks with eight panes in them, and a way in. One course of boards more for each case, so that each is a drawing of its own. */
    private Map<BlockPos, String> house() {
        var blocks = new HashMap<BlockPos, String>();
        int panes = 0;
        for (int y = 0; y < 3 + turn; y++) for (int z = 0; z < DEEP; z++) for (int x = 0; x < WIDE; x++) {
            boolean edge = x == 0 || x == WIDE - 1 || z == 0 || z == DEEP - 1;
            if (y > 0 && (!edge || x == 0 && z == DEEP / 2 && y < 3)) continue;
            boolean pane = y == 2 && z == 0 && x > 2 && panes < PANES;
            if (pane) panes++;
            blocks.put(new BlockPos(x, y, z), "minecraft:" + (pane ? "glass" : y == 0 || y > 2 ? "oak_planks" : "stone_bricks"));
        }
        return blocks;
    }

    private static AgentManager manager() {
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            return (AgentManager) field.get(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
