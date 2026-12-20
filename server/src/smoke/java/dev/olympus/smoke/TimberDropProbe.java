package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable setup only. Cancel one real break at pickup, then lose inventory space during a second. */
final class TimberDropProbe {
    private BlockPos oak;
    private BlockPos spruce;
    private ItemEntity decoy;
    private ItemEntity fallen;
    private int ticks;
    private int cancelled;
    private int received;
    private int full;
    private int complete;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        var pack = p.getInventory();
        if (++ticks == 1) {
            check(pack.isEmpty(), "Expected an empty pack");
            server.tickRateManager().setTickRate(75);
            var start = p.blockPosition();
            oak = start.east(4);
            for (int i = 0; i < 4; i++) level.setBlockAndUpdate(oak.above(i), Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(oak.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
            var pos = Vec3.atBottomCenterOf(start.west(2));
            decoy = new ItemEntity(level, pos.x, pos.y, pos.z, new ItemStack(Items.OAK_LOG), 0, 0, 0);
            check(level.addFreshEntity(decoy), "Missing older nearby log");
            // With a full stock of boards, autonomous mode has no reason to cut another tree.
            for (int i = 0; i < 35; i++) pack.setItem(i, new ItemStack(Items.OAK_PLANKS, 64));
            command.accept("gather Atlas 1");
        }
        check(ticks < 1100, "Interrupted harvest stalled at " + p.blockPosition());
        check(decoy.isAlive(), "Took an older log from another source");
        if (ticks % 200 == 0) command.accept("inspect Atlas");
        if (ticks % 30 == 0 && fallen != null && fallen.isAlive())
            LoggerFactory.getLogger("olympus-test").info("LUMBER actor={} stack={} count={} age={} seen={} range={}",
                    p.position(), fallen.position(), fallen.getItem().getCount(), fallen.getAge(), p.hasLineOfSight(fallen),
                    p.getBoundingBox().inflate(1, .5, 1).intersects(fallen.getBoundingBox()));
        if (cancelled == 0) {
            if (!level.getBlockState(oak).isAir()) return false;
            fallen = level.getEntitiesOfClass(ItemEntity.class, new net.minecraft.world.phys.AABB(oak).inflate(0.5),
                    e -> e != decoy && e.getItem().is(Items.OAK_LOG)).getFirst();
            cancelled = ticks;
            command.accept("cancel Atlas");
            pack.setItem(35, new ItemStack(Items.OAK_PLANKS, 64));
            command.accept("mode Atlas autonomous");
        }
        for (int i = 1; i < 4; i++) check(level.getBlockState(oak.above(i)).is(Blocks.OAK_LOG), "Ignored cancellation");
        if (ticks < cancelled + 70) {
            check(pack.countItem(Items.OAK_LOG) == 0 && p.blockPosition().distSqr(oak) > 4,
                    "Moved to pick up logs with a full inventory");
            return false;
        }
        if (ticks == cancelled + 70) {
            pack.setItem(35, ItemStack.EMPTY);
            command.accept("priority Atlas balanced");
        }
        if (pack.countItem(Items.OAK_LOG) != 1) return false;
        if (received == 0) {
            received = ticks;
            // Drops bounce away from their original block, sometimes across a diagonal.
            check(!fallen.isAlive() && p.position().distanceToSqr(fallen.position()) < 5,
                    "Never returned to the observed oak drop");
        }
        if (ticks < received + 8) return false;
        if (spruce == null) {
            command.accept("mode Atlas manual");
            // The interrupted oak still has a trunk. Bouncing drops can leave the
            // worker on either side of it, so put the second order away from it.
            spruce = p.getBlockZ() >= oak.getZ() ? p.blockPosition().south(4) : p.blockPosition().north(4);
            level.setBlockAndUpdate(spruce, Blocks.SPRUCE_LOG.defaultBlockState());
            pack.setItem(34, ItemStack.EMPTY);
            command.accept("mine Atlas " + spruce.getX() + " " + spruce.getY() + " " + spruce.getZ());
        }
        if (full == 0) {
            if (!level.getBlockState(spruce).isAir()) return false;
            fallen = level.getEntitiesOfClass(ItemEntity.class, new net.minecraft.world.phys.AABB(spruce).inflate(0.5),
                    e -> e.getItem().is(Items.SPRUCE_LOG)).getFirst();
            full = ticks;
            pack.setItem(34, new ItemStack(Items.OAK_PLANKS, 64));
        }
        if (ticks == full + 30) {
            check(pack.countItem(Items.SPRUCE_LOG) == 0 && p.blockPosition().distSqr(spruce) > 4,
                    "Took timber with no inventory space");
            pack.setItem(34, ItemStack.EMPTY);
            command.accept("mode Atlas autonomous");
        }
        if (pack.countItem(Items.SPRUCE_LOG) != 1) return false;
        if (++complete == 1) check(!fallen.isAlive() && p.position().distanceToSqr(fallen.position()) < 5,
                "Never returned to the observed spruce drop");
        if (complete < 4) return false;
        check(pack.countItem(Items.OAK_PLANKS) == 34 * 64,
                "Recovery cost or movement mismatch");
        LoggerFactory.getLogger("olympus-test").info(
                "TIMBER_DROPS cancelled=1 full=1 oak=1 spruce=1 decoyUntouched=true ticks={}", ticks);
        return true;
    }
}
