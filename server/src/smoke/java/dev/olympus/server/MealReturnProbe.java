package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** A low-health return on a disposable generated world. Only the recorded
 * destination is supplied. No preset route or changes to the hillside. */
public final class MealReturnProbe {
    private static final BlockPos HOME = new BlockPos(3, 104, -21);
    private final boolean grove = "grove".equals(System.getProperty("olympus.test.returnMeal"));
    private int arrival, hunger;
    private boolean collected;
    private int ticks;

    public boolean tick(ServerPlayer actor, Consumer<String> command) {
        var p = (EntityPlayerMPFake) actor;
        var level = p.level();
        var server = level.getServer();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            if (level.getSeed() != 7028296076307901882L || !p.getInventory().isEmpty())
                throw new AssertionError("Use -PridgeMeal=true on an empty crew");
            command.accept("mode Demeter civilization");
            command.accept("mode Hermes manual");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(180);
            var plan = Blueprint.cottage("hearth", 7, 7, "oak", 0);
            var home = new ProjectJournal.Entry(1, "Hearth house", "built", 0, 104, -20, 7, 7,
                    List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                    IntStream.range(0, plan.blocks().size()).boxed().toList());
            if (!Interior.from(home).outside().equals(HOME)) throw new AssertionError("Wrong entrance " + Interior.from(home));
            tasks.settlement.record(home);
            var start = grove ? new BlockPos(10, 106, 92) : new BlockPos(3, 114, 122);
            level.getChunkAt(start);
            // Crown height varies with neighboring chunk decoration. Keep the
            // reported X/Z and require a real exposed crown in the same grove.
            if (grove) {
                start = start.atY(level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                        start.getX(), start.getZ()));
                if (Math.abs(start.getY() - 106) > 4
                        || !level.getBlockState(start.below()).is(net.minecraft.tags.BlockTags.LEAVES))
                    throw new AssertionError("Missing treetop at " + start);
            }
            if (!level.getBlockState(start.below()).isCollisionShapeFullBlock(level, start.below())
                    || !level.getBlockState(start).getCollisionShape(level, start).isEmpty()
                    || !level.getBlockState(start.above()).isAir()) throw new AssertionError("Missing hillside at " + start);
            p.snapTo(Vec3.atBottomCenterOf(start), 180, 0);
            p.connection.resetPosition();
            p.setHealth(2.6333332F);
            p.getFoodData().setFoodLevel(grove ? 3 : 16);
            p.getFoodData().setSaturation(0);
            Olympus.LOG.info("MEAL_RETURN start={} home={}", start, HOME);
        }
        if (ticks < 10) return false;
        var pos = p.blockPosition();
        if (ticks % 200 == 0) Olympus.LOG.info("MEAL_RETURN ticks={} at={} food={}", ticks, pos, p.getFoodData().getFoodLevel());
        if (ticks > 7000 || p.getHealth() < 2.63F)
            throw new AssertionError("Failed food return at " + p.position());
        if (arrival == 0 && pos.distSqr(HOME) <= 25 && p.onGround()) {
            arrival = ticks;
            hunger = p.getFoodData().getFoodLevel();
            var bread = new ItemEntity(level, HOME.getX() + .5, HOME.getY() + .1, HOME.getZ() + .5, new ItemStack(Items.BREAD));
            bread.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(bread);
            Olympus.LOG.info("MEAL_RETURN arrived={} hp={} food={} ticks={}", pos, p.getHealth(), hunger, ticks);
        }
        if (arrival != 0) collected |= p.getInventory().countItem(Items.BREAD) == 1;
        if (collected && p.getInventory().countItem(Items.BREAD) == 0 && p.getFoodData().getFoodLevel() > hunger) {
            Olympus.LOG.info("MEAL_RETURN ate=true ticks={} food={}", ticks, p.getFoodData().getFoodLevel());
            return true;
        }
        return false;
    }
}
