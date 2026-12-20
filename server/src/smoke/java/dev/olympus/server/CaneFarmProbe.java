package dev.olympus.server;

import dev.olympus.server.TechBuild.CaneFarm;
import dev.olympus.server.TechBuild.Facing;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Phase 162. A fixture-placed (test only) observer cane farm beside Atlas. Random ticks are raised
 * to 300 for this disposable world only, a hundred times vanilla, so growth fits the test.
 */
public final class CaneFarmProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int SPEED = 300;
    private static final int MEASURE = 6000;
    private enum Stage { BUILD, WATER, CROPS, MEASURE }
    private Stage stage = Stage.BUILD;
    private int elapsed;
    private TechPlan plan;
    private BlockPos origin;
    private BlockPos chest;
    private int harvests;
    private boolean extended;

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
                if (elapsed == 1) server.tickRateManager().setTickRate(70);
                if (elapsed < 10) return false;
                plan = TechDesigns.plan(new CaneFarm(7, Facing.EAST));
                var c = plan.mark("chest");
                // The chest sits one below the grass, so the cane soil is level with the field.
                origin = atlas.blockPosition().offset(6, -2 - c.y(), 4);
                chest = origin.offset(c.x(), c.y(), c.z());
                // TEST ONLY: place every block but the cane directly. Cane needs its water first.
                TechFixture.place(level, origin, plan, cell -> !"crop".equals(cell.role()));
                next(Stage.WATER);
            }
            case WATER -> {
                if (elapsed < 80) return false;
                var wrong = TechFixture.fluidMismatches(level, origin, plan);
                check(wrong.isEmpty(), "Channel did not settle as planned: " + wrong);
                TechFixture.place(level, origin, plan, cell -> "crop".equals(cell.role()));
                next(Stage.CROPS);
            }
            case CROPS -> {
                if (elapsed < 5) return false;
                for (var cell : plan.cells())
                    if ("crop".equals(cell.role()))
                        check(level.getBlockState(origin.offset(cell.x(), cell.y(), cell.z())).is(Blocks.SUGAR_CANE), "Cane did not survive");
                level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, SPEED, server);
                next(Stage.MEASURE);
            }
            case MEASURE -> {
                boolean any = false;
                for (var cell : plan.cells()) {
                    if (!cell.state().startsWith("minecraft:piston[")) continue;
                    var state = level.getBlockState(origin.offset(cell.x(), cell.y(), cell.z()));
                    any |= state.is(Blocks.PISTON) && state.getValue(PistonBaseBlock.EXTENDED);
                }
                if (any && !extended) harvests++;
                extended = any;
                if (elapsed < MEASURE) return false;
                level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 3, server);
                int cane = count(level, chest);
                var loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(origin).expandTowards(plan.width(), plan.height(), plan.depth())
                        .inflate(2), item -> item.getItem().is(Items.SUGAR_CANE));
                int stray = loose.stream().mapToInt(item -> item.getItem().getCount()).sum();
                double hours = MEASURE / 1000.0;
                LOG.info("CANEFARM length=7 randomTickSpeed={} ticks={} harvests={} cane={} perHour={} vanillaPerHour={} loose={}",
                        SPEED, MEASURE, harvests, cane, String.format(java.util.Locale.ROOT, "%.1f", cane / hours),
                        String.format(java.util.Locale.ROOT, "%.2f", cane / hours * 3 / SPEED), stray);
                check(harvests >= 3 && cane >= 20, "Too few harvests: " + harvests + " cane " + cane);
                check(stray <= Math.max(2, cane / 10), "Drops escaped the collection: " + stray);
                return true;
            }
        }
        return false;
    }

    private void next(Stage stage) {
        this.stage = stage;
        elapsed = 0;
    }

    private static int count(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof Container box)) return 0;
        int total = 0;
        for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).is(Items.SUGAR_CANE)) total += box.getItem(i).getCount();
        return total;
    }
}
