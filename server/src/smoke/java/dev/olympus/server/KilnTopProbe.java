package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The last furnace of a small site with a builder waiting on top of it. Nobody digs away what a mate stands on, so the one
 * on top has to step down before the other can pack it. Without that the crew waited out its time and left the furnace.
 */
public final class KilnTopProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos ORIGIN = new BlockPos(120, -51, 40), OVEN = ORIGIN.offset(-3, 0, 1);
    private static final int WIDTH = 4, LENGTH = 4, BUDGET = 1200;

    private final Agent mason = new Agent("Atlas", "Atlas"), idler = new Agent("Hermes", "Hermes");
    private final List<Agent> crew = List.of(mason, idler);
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, onTop, ended;

    @Override public int limit() { return BUDGET + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (crew.stream().anyMatch(agent -> player(server, agent) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        if (ticks == 60) {
            crew.forEach(agent -> player(server, agent).getInventory().clearContent());
            give(player(server, mason), "stone_bricks", WIDTH * LENGTH);
            give(player(server, mason), "iron_pickaxe", 1);
            put(player(server, mason), ORIGIN.offset(1, 0, -3));
            level.setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
            tasks.claims().kilns.placed(player(server, mason), OVEN);
            var archive = KilnArchive.of(level);
            archive.remove(OVEN);
            archive.add(OVEN, ORIGIN, OVEN.north());
            put(player(server, idler), OVEN.above());
            return false;
        }
        if (ticks < 80) return false;
        if (build == null) {
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(floor(recipes), ORIGIN, crew, tasks, new SchematicArchive(Path.of("kiln-top.json")), recipes, null);
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) tasks.start(agent, player(server, agent), UUID.randomUUID(), build.member(agent), result -> { build.finished(result); ended++; });
        }
        age++;
        for (var agent : crew) player(server, agent).getFoodData().setFoodLevel(20);
        if (player(server, idler).blockPosition().equals(OVEN.above())) onTop++;
        if (age % 200 == 0) LOG.info("LAB_PROGRESS age={} done={}/{} onTop={} {}", age, build.verified(), build.total(), onTop, crew.stream().map(tasks::state).toList());
        boolean over = build.built() && ended == crew.size();
        if (!over && age < BUDGET) return false;
        boolean stands = level.getBlockState(OVEN).is(Blocks.FURNACE);
        int packed = crew.stream().mapToInt(agent -> player(server, agent).getInventory().countItem(Items.FURNACE)).sum();
        LOG.info("LAB_RESULT kiln-top age={} built={} onTop={} stands={} packed={}", age, build.built(), onTop, stands, packed);
        check(over && !stands && packed == 1, "furnace after " + age + " ticks: built=" + build.built() + " stands=" + stands + " packed=" + packed + ", " + onTop + " ticks with somebody on top");
        return true;
    }

    private static SchematicPlan floor(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * LENGTH];
        Arrays.fill(cells, (short) 1);
        var model = new SchematicFile.Model("schem", WIDTH, 1, LENGTH, List.of("minecraft:air", "minecraft:stone_bricks"),
                cells, cells.length, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("kiln-top", model, recipes, Map.of());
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
        check(p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count)), "cannot carry " + id);
    }

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Kiln top " + message); }
}
