package dev.olympus.server;

import dev.olympus.server.TechBuild.CobbleGenerator;
import dev.olympus.server.TechBuild.Facing;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Phase 163. A fixture-placed (test only) cobblestone generator. Atlas works the generator cell
 * from the stand with the shipped GeneratorShift skill: real pickaxe breaks and real pickups.
 */
public final class CobbleGeneratorProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int TARGET = 16;
    private enum Stage { BUILD, SETTLE, MINE }
    private Stage stage = Stage.BUILD;
    private int elapsed;
    private TechPlan plan;
    private BlockPos origin;
    private BlockPos generator;
    private BlockPos lava;
    private BlockPos chest;
    private boolean ordered;
    private int orderedAt;
    private int mined;
    private int orders;
    private int startCobble;
    private int regrowTicks;
    private int regrowStart = -1;
    private boolean wet;
    private int finished = -1;

    private static void check(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(atlas != null && atlas.isAlive(), "Atlas died in " + stage);
        var level = (ServerLevel) atlas.level();
        ++elapsed;
        switch (stage) {
            case BUILD -> {
                if (elapsed == 1) server.tickRateManager().setTickRate(40);
                if (elapsed < 10) return false;
                plan = TechDesigns.plan(new CobbleGenerator(Facing.WEST));
                var stand = plan.mark("stand");
                // The stand floor is local y 0, so the stand is level with the grass.
                origin = atlas.blockPosition().offset(5, -stand.y(), 5);
                var g = plan.mark("generator");
                var box = plan.mark("chest");
                chest = origin.offset(box.x(), box.y(), box.z());
                generator = origin.offset(g.x(), g.y(), g.z());
                for (var c : plan.cells()) if (c.state().equals(TechDesigns.lava(0))) lava = origin.offset(c.x(), c.y(), c.z());
                // TEST ONLY: place the machine's blocks directly. The crew builds it with real buckets.
                TechFixture.place(level, origin, plan, c -> true);
                atlas.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
                atlas.snapTo(Vec3.atBottomCenterOf(origin.offset(stand.x(), stand.y(), stand.z())), 0, 0);
                atlas.connection.resetPosition();
                stage = Stage.SETTLE;
                elapsed = 0;
            }
            case SETTLE -> {
                if (elapsed < 100) return false;
                check(level.getBlockState(generator).is(Blocks.COBBLESTONE), "No cobblestone formed: " + level.getBlockState(generator));
                var wrong = TechFixture.fluidMismatches(level, origin, plan);
                check(wrong.isEmpty(), "Fluids did not settle as planned: " + wrong);
                startCobble = atlas.getInventory().countItem(Items.COBBLESTONE);
                stage = Stage.MINE;
                elapsed = 0;
            }
            case MINE -> {
                check(elapsed < 4000, "Mined only " + mined + " in time");
                check(atlas.getHealth() >= 20 && !atlas.isOnFire(), "Atlas was burned at the generator");
                check(level.getBlockState(lava).is(Blocks.LAVA), "The lava source was lost");
                var here = level.getBlockState(generator);
                wet |= here.is(Blocks.WATER);
                if (here.is(Blocks.COBBLESTONE)) {
                    if (regrowStart >= 0) {
                        regrowTicks += elapsed - regrowStart;
                        regrowStart = -1;
                    }
                    if (!ordered) {
                        command.accept("technical generator Atlas " + generator.getX() + " " + generator.getY() + " "
                                + generator.getZ() + " " + TARGET);
                        ordered = true;
                        orderedAt = elapsed;
                        orders++;
                    }
                } else if (ordered && regrowStart < 0) {
                    mined++;
                    regrowStart = elapsed;
                }
                int carried = atlas.getInventory().countItem(Items.COBBLESTONE) - startCobble;
                int stored = stored(level, chest);
                int have = carried + stored;
                if (mined < TARGET) return false;
                if (finished < 0) finished = elapsed;
                if (elapsed - finished < 60) return false;
                double minutes = finished / 1200.0;
                var loose = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                        new net.minecraft.world.phys.AABB(generator).inflate(6), item -> item.getItem().is(Items.COBBLESTONE));
                int stray = loose.stream().mapToInt(item -> item.getItem().getCount()).sum();
                for (var item : loose) LOG.info("COBBLEGEN loose item at {} age {}", item.position(), item.getAge());
                LOG.info("COBBLEGEN mined={} collected={} chest={} carried={} loose={} orders={} ticks={} perMinute={} meanRegrowTicks={} waterInCell={}",
                        mined, have, stored, carried, stray, orders, finished, String.format(java.util.Locale.ROOT, "%.1f", have / minutes),
                        regrowTicks / Math.max(1, mined - 1), wet);
                check(!wet, "Water reached the generator cell");
                check(have >= TARGET - 1, "Collected only " + have + " of " + mined);
                return true;
            }
        }
        return false;
    }

    private static int stored(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof net.minecraft.world.Container box)) return 0;
        int total = 0;
        for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).is(Items.COBBLESTONE)) total += box.getItem(i).getCount();
        return total;
    }
}
