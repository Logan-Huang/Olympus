package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Phase 62 only. The fixture supplies sapling drops, never planted blocks or the observed log pickups. */
final class ReplantProbe {
    private enum Stage { HARVEST, PATH, PROTECTED, DEPLETED }
    private Stage stage = Stage.HARVEST;
    private int ticks;
    private int afterHarvest;
    private BlockPos root;
    private boolean dropped;

    boolean tick(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        var inv = p.getInventory();
        check(++ticks <= 950 && p.isAlive(), "Failed planting in " + stage + " at " + p.blockPosition()
                + " logs=" + inv.countItem(Items.OAK_LOG) + " saplings=" + inv.countItem(Items.OAK_SAPLING));
        if (ticks == 1) {
            command.accept("stop Hermes");
            inv.clearContent();
            root = new BlockPos(30 - 18 * stage.ordinal(), stage == Stage.PROTECTED ? -54 : -60, 40);
            if (stage == Stage.HARVEST) {
                for (int i = 0; i < 4; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
                // A different leaf type keeps random decays separate from the counted oak drops.
                level.setBlockAndUpdate(root.above(4), Blocks.BIRCH_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            } else {
                for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                    // Keep two tempting grass cells. Every other tile in the PATH arena is a path.
                    boolean path = stage == Stage.PATH && !(dz == 0 && (dx == 0 || dx == 1));
                    level.setBlockAndUpdate(root.offset(dx, -1, dz),
                            (path ? Blocks.DIRT_PATH : Blocks.GRASS_BLOCK).defaultBlockState());
                }
            }
            var start = Vec3.atBottomCenterOf(stage == Stage.HARVEST ? root.south(4) : root);
            p.snapTo(start);
            p.connection.resetPosition();
            if (stage != Stage.HARVEST) drop(p, start);
            return false;
        }
        if (ticks == 14) {
            check(inv.countItem(Items.OAK_SAPLING) == (stage == Stage.HARVEST ? 0 : 2), "Wrong starting saplings");
            command.accept("resume Hermes");
            command.accept("gather Hermes 1");
        }
        if (ticks < 15) return false;
        if (stage == Stage.HARVEST && !dropped && inv.countItem(Items.OAK_LOG) == 3) {
            // Put the witnessed drop off to one side before the last log falls.
            drop(p, Vec3.atBottomCenterOf(p.getX() <= root.getX() + 0.5 ? root.east(2) : root.west(2)));
        }
        if (stage == Stage.HARVEST) {
            if (inv.countItem(Items.OAK_LOG) < 4) return false;
            check(++afterHarvest < 120, "Worker did not finish the sapling pickup and planting");
        } else check(inv.countItem(Items.OAK_LOG) == 0, "Credited a sapling as timber");
        int planted = 0;
        for (var pos : BlockPos.betweenClosed(root.offset(-3, 0, -3), root.offset(3, 0, 3)))
            if (level.getBlockState(pos).is(Blocks.OAK_SAPLING)) planted++;
        if (stage != Stage.HARVEST) {
            check(planted == 0 && inv.countItem(Items.OAK_SAPLING) == 2, "Spent a sapling in " + stage);
            if (ticks < 110) return false;
            if (stage == Stage.PATH) check(level.getBlockState(root.east(2).below()).is(Blocks.DIRT_PATH),
                    "Modified the path");
        } else {
            if (planted == 0) return false;
            check(planted == 1 && dropped && inv.countItem(Items.OAK_SAPLING) == 1, "Incorrect sapling cost");
        }
        LoggerFactory.getLogger("olympus-test").info("REPLANT stage={} planted={} remaining={} ticks={}",
                stage, planted, inv.countItem(Items.OAK_SAPLING), ticks);
        if (stage == Stage.DEPLETED) return true;
        stage = Stage.values()[stage.ordinal() + 1];
        ticks = 0;
        dropped = false;
        return false;
    }

    private void drop(ServerPlayer p, Vec3 at) {
        var item = new ItemEntity(p.level(), at.x, at.y, at.z, new ItemStack(Items.OAK_SAPLING, 2), 0, 0, 0);
        check(p.level().addFreshEntity(item), "Cannot set up sapling drop");
        dropped = true;
    }
}
