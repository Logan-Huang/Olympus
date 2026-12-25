package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A stair in the air that needs a column of supports, and the climbing pillar of a teammate in the place of that column. The
 * crew takes the pillar for its supports. Once the pillar is gone the column has to be laid from the ground again.
 */
public final class PropGoneProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos ORIGIN = new BlockPos(120, -51, 80);
    private static final int WIDTH = 4, LENGTH = 4, TOP = 4, PILLAR = 3, BUDGET = 2400;

    private final Agent mason = new Agent("Atlas", "Atlas");
    private SchematicBuild build;
    private Tasks tasks;
    private int ticks, age, goneAt = -1;
    private boolean ended;

    @Override public int limit() { return BUDGET + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn " + mason.alias());
        }
        var p = player(server, mason);
        if (p == null) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) command.accept("mode " + mason.alias() + " manual");
        if (ticks < 60) return false;
        if (ticks == 60) {
            p.getInventory().clearContent();
            give(p, "stone_bricks", WIDTH * LENGTH);
            give(p, "spruce_stairs", 1);
            give(p, "dirt", 32);
            give(p, "iron_shovel", 1);
            put(p, ORIGIN.offset(1, 0, -3));
            return false;
        }
        if (ticks < 80) return false;
        if (build == null) {
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(corner(recipes), ORIGIN, List.of(mason), tasks, new SchematicArchive(Path.of("prop-gone.json")), recipes, null);
            Collection<BlockPos> scaffold = TwinSitesProbe.field(SchematicBuild.class, build, "scaffold");
            for (int y = 0; y < PILLAR; y++) {
                level.setBlockAndUpdate(ORIGIN.above(y), Blocks.DIRT.defaultBlockState());
                scaffold.add(ORIGIN.above(y));
            }
            tasks.claims().reserveYard(build, build.area());
            tasks.start(mason, p, UUID.randomUUID(), build.member(mason), result -> { build.finished(result); ended = true; });
        }
        age++;
        p.getFoodData().setFoodLevel(20);
        BitSet laid = TwinSitesProbe.field(SchematicBuild.class, build, "tempPlaced");
        if (goneAt < 0 && laid.cardinality() >= PILLAR) {
            // The teammate climbs down and takes the pillar along.
            Collection<BlockPos> scaffold = TwinSitesProbe.field(SchematicBuild.class, build, "scaffold");
            for (int y = 0; y < PILLAR; y++) {
                level.setBlockAndUpdate(ORIGIN.above(y), Blocks.AIR.defaultBlockState());
                scaffold.remove(ORIGIN.above(y));
            }
            goneAt = age;
        }
        if (age % 200 == 0) LOG.info("LAB_PROGRESS age={} done={}/{} gone={} {}", age, build.verified(), build.total(), goneAt, tasks.state(mason));
        boolean over = build.built() && ended;
        if (!over && age < BUDGET) return false;
        boolean clean = true;
        for (int y = 0; y < TOP; y++) clean &= level.getBlockState(ORIGIN.above(y)).isAir();
        LOG.info("LAB_RESULT prop-gone age={} built={} done={}/{} gone={} clean={}", age, build.built(), build.verified(), build.total(), goneAt, clean);
        check(goneAt >= 0, "the pillar was never taken for a support");
        check(over && clean, "after " + age + " ticks: built=" + build.built() + " done=" + build.verified() + "/" + build.total() + " clean=" + clean);
        return true;
    }

    /** A floor without its corner, and a stair four blocks above the missing corner. */
    private static SchematicPlan corner(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[WIDTH * LENGTH * (TOP + 1)];
        for (int i = 1; i < WIDTH * LENGTH; i++) cells[i] = 1;
        cells[TOP * WIDTH * LENGTH] = 2;
        var model = new SchematicFile.Model("schem", WIDTH, TOP + 1, LENGTH, List.of("minecraft:air", "minecraft:stone_bricks",
                "minecraft:spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]"),
                cells, WIDTH * LENGTH, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("prop-gone", model, recipes, Map.of());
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

    private static void check(boolean valid, String message) { if (!valid) throw new AssertionError("Prop gone " + message); }
}
