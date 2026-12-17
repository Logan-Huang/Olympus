package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** The fixture supplies one plot, two seeds and an adult cow. All interactions use ordinary inputs. */
final class FarmProbe {
    private enum Stage { NO_SEED, IMMATURE, STOP, HARVEST, FEED }
    private Stage stage = Stage.NO_SEED;
    private BlockPos plot;
    private Cow cow;
    private int ticks;
    private int elapsed;
    private int tickSpeed;
    private int picked;
    private boolean harvested;
    private boolean planted;
    private Vec3 start;
    private Vec3 previous;

    boolean tick(ServerPlayer demeter, Consumer<String> command) {
        if (demeter == null) return false;
        ticks++;
        check(++elapsed < 180 && demeter.isAlive(), "Farm stalled in " + stage + " at " + demeter.position());
        if (previous != null) check(demeter.position().distanceTo(previous) < 0.55, "Non-physical farm movement");
        previous = demeter.position();
        var level = demeter.level();
        var inventory = demeter.getInventory();
        var rules = level.getGameRules();
        var wheat = (CropBlock) Blocks.WHEAT;
        var mature = wheat.getStateForAge(wheat.getMaxAge());
        switch (stage) {
            case NO_SEED -> {
                if (!demeter.onGround()) return false;
                if (plot == null) {
                    check(inventory.countItem(Items.WHEAT_SEEDS) == 0 && inventory.countItem(Items.WHEAT) == 0,
                            "Expected an empty starting farm inventory");
                    start = demeter.position();
                    plot = clearLane(demeter, 6);
                    tickSpeed = rules.get(GameRules.RANDOM_TICK_SPEED);
                    rules.set(GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
                    level.setBlockAndUpdate(plot.below(), Blocks.FARMLAND.defaultBlockState()
                            .setValue(FarmlandBlock.MOISTURE, FarmlandBlock.MAX_MOISTURE));
                    level.setBlockAndUpdate(plot, mature);
                    command.accept("farm Demeter " + xyz(plot));
                    return false;
                }
                if (elapsed < 12) return false;
                check(level.getBlockState(plot) == mature && demeter.position().distanceTo(start) < 0.1,
                        "Started a harvest without a seed");
                inventory.setItem(20, new ItemStack(Items.WHEAT_SEEDS, 2));
                level.setBlockAndUpdate(plot, wheat.getStateForAge(1));
                command.accept("farm Demeter " + xyz(plot));
                stage = Stage.IMMATURE;
            }
            case IMMATURE -> {
                if (elapsed < 12) return false;
                check(level.getBlockState(plot) == wheat.getStateForAge(1) && demeter.position().distanceTo(start) < 0.1,
                        "Targeted an immature crop");
                level.setBlockAndUpdate(plot, mature);
                command.accept("farm Demeter " + xyz(plot));
                stage = Stage.STOP;
            }
            case STOP -> {
                if (elapsed == 8) {
                    check(demeter.position().distanceTo(start) > 0.5, "No approach before stop");
                    command.accept("stop Demeter");
                }
                if (elapsed < 30) return false;
                check(level.getBlockState(plot) == mature && inventory.countItem(Items.WHEAT_SEEDS) == 2,
                        "Stopped task consumed crop or seed");
                command.accept("farm Demeter " + xyz(plot));
                stage = Stage.HARVEST;
            }
            case HARVEST -> {
                var crop = level.getBlockState(plot);
                if (crop.isAir()) harvested = true;
                if (harvested && !planted && crop == wheat.getStateForAge(0)) {
                    check(inventory.countItem(Items.WHEAT_SEEDS) == 1, "Wrong replanting cost");
                    planted = true;
                }
                if (!planted || inventory.countItem(Items.WHEAT) != 1 || ++picked < 3) return false;
                check(level.getBlockState(plot.below()).is(Blocks.FARMLAND), "Trampled soil");
                var pen = clearLane(demeter, 5);
                cow = EntityTypes.COW.create(level, EntitySpawnReason.EVENT);
                check(cow != null, "Cow unavailable");
                cow.setNoAi(true);
                cow.snapTo(Vec3.atBottomCenterOf(pen), 0, 0);
                check(level.addFreshEntity(cow), "Cow not loaded");
                command.accept("feed Demeter " + xyz(pen));
                stage = Stage.FEED;
            }
            case FEED -> {
                if (!cow.isInLove()) return false;
                check(cow.getLoveCause() == demeter && inventory.countItem(Items.WHEAT) == 0, "Unconfirmed feeding");
                check(level.getBlockState(plot) == wheat.getStateForAge(0), "Replanted crop missing");
                rules.set(GameRules.RANDOM_TICK_SPEED, tickSpeed, level.getServer());
                cow.discard();
                LoggerFactory.getLogger("olympus-test").info(
                        "FARM seedRequired=true matureOnly=true stop=true replanted=true fed=true ticks={}", ticks);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }

    // Leave the other smoke fixtures intact even if the spawn is close to one of them.
    private static BlockPos clearLane(ServerPlayer demeter, int distance) {
        var level = demeter.level();
        for (var direction : List.of(Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH)) {
            var pos = demeter.blockPosition();
            for (int step = 1; step <= distance; step++) {
                pos = pos.relative(direction);
                if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                        || !level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) break;
                if (step == distance) return pos;
            }
        }
        throw new AssertionError("Farm fixture needs a clear lane");
    }

    private static String xyz(BlockPos point) {
        return point.getX() + " " + point.getY() + " " + point.getZ();
    }
}
