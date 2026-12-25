package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Sand to glass and cobblestone to stone bricks for one small house: a floor of 130 stone bricks under 82 panes of glass.
 * The crew carries the raw material and the coal, so whatever it stands around for is the furnace. Every raw piece is
 * followed from the pack through the furnace into the wall and none may appear or vanish on the way.
 * {@code -PlabCrew=5} sets the hands, {@code -PlabTicks=20000} the time and {@code -PlabReport=true} only measures.
 */
public final class KilnProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** The grass is at -52, so the floor lies on it. */
    private static final BlockPos ORIGIN = new BlockPos(120, -51, 40);
    private static final int WIDTH = 13, LENGTH = 10, HANDS = Integer.getInteger("olympus.test.labCrew", 5),
            BUDGET = Integer.getInteger("olympus.test.labTicks", 20_000);
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> NAMES = List.of("Atlas", "Hermes", "Athena", "Ares", "Apollo", "Iris", "Hades", "Demeter", "Orion");
    private static final List<String> SAND = List.of("sand", "glass"), STONE = List.of("cobblestone", "stone", "stone_bricks");

    /** One stay at an open furnace. */
    private static final class Visit { int ticks, taken; }

    private final List<Agent> crew = NAMES.subList(0, HANDS).stream().map(name -> new Agent(name, name)).toList();
    private final Map<Agent, Visit> open = new HashMap<>();
    private final List<Visit> visits = new ArrayList<>();
    private final Set<BlockPos> ovens = new LinkedHashSet<>();
    private final Map<Agent, Integer> again = new HashMap<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, standing, cooling, peak, failures;
    private int sand, rock, coal;

    @Override public int limit() { return BUDGET + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        // The residents join one after the other.
        if (crew.stream().anyMatch(agent -> player(server, agent) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        if (ticks == 60) {
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                p.getInventory().clearContent();
                give(p, "sand", 32);
                give(p, "cobblestone", 64);
                give(p, "coal", 12);
                give(p, "dirt", 16);
                // There is no wood on the flat world, and a furnace is made at a table.
                give(p, "crafting_table", 1);
                give(p, "iron_pickaxe", 1);
                give(p, "iron_shovel", 1);
                put(p, ORIGIN.offset(1 + 2 * i, 0, -7));
            }
            return false;
        }
        if (ticks < 80) return false;
        if (build == null) {
            var stock = new Stock(level);
            sand = stock.family(SAND);
            rock = stock.rock();
            coal = stock.count("coal");
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(analyze(recipes), ORIGIN, crew, tasks, new SchematicArchive(Path.of("kiln-lab.json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            crew.forEach(agent -> start(server, agent));
        }
        age++;
        observe(server);
        boolean over = build.built() || age >= BUDGET;
        if (age % 100 == 0 || over) {
            var stock = new Stock(level);
            // Glass breaks without a drop and stone comes out of the ground, so both are counted where they happen.
            int lostGlass = stat(server, "glass"), dug = stat(server, "stone");
            check(stock.family(SAND) + lostGlass == sand, "sand and glass " + sand + " became " + stock.family(SAND) + " after " + age);
            check(stock.rock() == rock + dug, "cobblestone and bricks " + rock + "+" + dug + " became " + stock.rock() + " after " + age);
        }
        if (age % 1000 == 0) LOG.info("LAB_PROGRESS age={} done={}/{} standing={} cooling={} visits={} ovens={} {}", age, build.verified(),
                build.total(), standing, cooling, visits.size(), ovens.size(), crew.stream().map(tasks::state).toList());
        if (!over) return false;
        report(level);
        check(REPORT || build.built(), "The house has " + build.verified() + " of " + build.total() + " blocks. Open: " + build.open(12));
        return true;
    }

    private void observe(MinecraftServer server) {
        int now = 0;
        for (var agent : crew) {
            var p = player(server, agent);
            check(p != null && p.isAlive(), "Lost " + agent.alias());
            p.getFoodData().setFoodLevel(20);
            if (tasks.state(agent).contains("furnace to cool")) cooling++;
            if (p.containerMenu instanceof FurnaceMenu menu) {
                now++;
                standing++;
                var visit = open.get(agent);
                if (visit == null) {
                    open.put(agent, visit = new Visit());
                    visits.add(visit);
                }
                visit.ticks++;
                visit.taken = menu.getSlot(AbstractFurnaceMenu.RESULT_SLOT).getItem().getCount();
                if (menu.getSlot(AbstractFurnaceMenu.INGREDIENT_SLOT).container instanceof FurnaceBlockEntity oven) ovens.add(oven.getBlockPos());
            } else open.remove(agent);
            if (again.getOrDefault(agent, -1) == age) {
                build.transfer(agent, agent);
                start(server, agent);
            }
        }
        peak = Math.max(peak, now);
    }

    private void start(MinecraftServer server, Agent agent) {
        tasks.start(agent, player(server, agent), UUID.randomUUID(), build.member(agent), result -> {
            build.finished(result);
            if (result.status().equals("succeeded") || build.built() || !build.active()) return;
            failures++;
            again.put(agent, age + 60);
        });
    }

    private void report(ServerLevel level) {
        var stock = new Stock(level);
        int glass = stock.count("glass"), stone = stock.count("stone") + stock.count("stone_bricks"), burned = coal - stock.count("coal");
        var stats = build.stats();
        var fetch = stats.spent(SiteStats.Use.FETCH);
        int all = 0;
        for (var use : SiteStats.Use.values()) all += stats.spent(use);
        LOG.info("LAB_RESULT case=flow crew={} built={} age={} done={}/{} standing={} cooling={} fetch={} of={} visits={} longestVisit={} "
                        + "ovens={} peak={} glassMade={} stoneMade={} coal={} spareHeat={} longestGap={} restarts={}", crew.size(), build.built(), age,
                build.verified(), build.total(), standing, cooling, fetch, all, visits.size(),
                visits.stream().mapToInt(v -> v.ticks).max().orElse(0), ovens.size(), peak, glass, stone, burned,
                burned * 8 - glass - stone, stats.longestGap(), failures);
        LOG.info("LAB_STATS {}", stats.line(ORIGIN));
        LOG.info("LAB_VISITS {}", visits.stream().map(v -> v.taken + "/" + v.ticks).toList());
    }

    /** Everything of the scene that is in a pack, on a crafting grid, in a furnace, on the ground or in the wall. */
    private final class Stock {
        private final Map<String, Integer> items = new HashMap<>();

        Stock(ServerLevel level) {
            for (var agent : crew) {
                var p = player(level.getServer(), agent);
                for (var stack : p.getInventory()) add(stack);
                // Half a recipe on the table, and the piece in the hand.
                for (var slot : p.containerMenu.slots) if (slot.container instanceof CraftingContainer) add(slot.getItem());
                add(p.containerMenu.getCarried());
            }
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-24, -4, -24), ORIGIN.offset(WIDTH + 24, 10, LENGTH + 24))) {
                var state = level.getBlockState(pos);
                if (state.is(Blocks.GLASS)) items.merge("glass", 1, Integer::sum);
                if (state.is(Blocks.STONE_BRICKS)) items.merge("stone_bricks", 1, Integer::sum);
                if (state.is(Blocks.COBBLESTONE)) items.merge("cobblestone", 1, Integer::sum);
                if (!state.is(Blocks.FURNACE)) continue;
                items.merge("furnace", 1, Integer::sum);
                var oven = (FurnaceBlockEntity) level.getBlockEntity(pos);
                for (int i = 0; i < oven.getContainerSize(); i++) add(oven.getItem(i));
            }
            for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(ORIGIN).inflate(48))) add(drop.getItem());
        }

        private void add(ItemStack stack) {
            if (!stack.isEmpty()) items.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
        }
        int count(String id) { return items.getOrDefault(id, 0); }
        int family(List<String> ids) { return ids.stream().mapToInt(this::count).sum(); }
        int rock() { return family(STONE) + 8 * count("furnace"); }
    }

    private int stat(MinecraftServer server, String block) {
        var type = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(block));
        return crew.stream().mapToInt(agent -> player(server, agent).getStats().getValue(Stats.BLOCK_MINED, type)).sum();
    }

    /** A floor of 130 stone bricks and two rows of glass around it with a doorway. */
    private static SchematicPlan analyze(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * LENGTH * 3];
        int blocks = 0;
        for (int y = 0; y < 3; y++) for (int z = 0; z < LENGTH; z++) for (int x = 0; x < WIDTH; x++) {
            boolean rim = x == 0 || z == 0 || x == WIDTH - 1 || z == LENGTH - 1;
            if (y > 0 && (!rim || x == 6 && z == 0)) continue;
            cells[(y * LENGTH + z) * WIDTH + x] = (short) (y == 0 ? 1 : 2);
            blocks++;
        }
        check(blocks == 212, "Wrong plan " + blocks);
        var model = new SchematicFile.Model("schem", WIDTH, 3, LENGTH, List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:glass"),
                cells, blocks, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("kiln-lab", model, recipes, Map.of());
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
        check(p.getInventory().add(new ItemStack(item, count)), "Cannot carry " + id);
    }

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Kiln " + message); }
}
