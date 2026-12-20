package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Test the distinction between manual waiting, supporting tasks and independent work. */
final class InitiativeProbe {
    private enum Stage { SETUP, WAIT, TABLE, RETURN, INDEPENDENT, RESUME, VERIFY }
    private Stage step = Stage.SETUP;
    private BlockPos home;
    private int elapsed;
    private int total;
    private int observed;

    boolean tick(ServerPlayer actor, Consumer<String> command) {
        var inventory = actor.getInventory();
        total++;
        check(++elapsed < 880, "Autonomy timeout at " + step);
        switch (step) {
            case SETUP -> {
                home = actor.blockPosition().immutable();
                for (int i = 0; i < 4; ++i) {
                    actor.level().setBlockAndUpdate(home.east(6).above(i), Blocks.OAK_LOG.defaultBlockState());
                }
                actor.level().setBlockAndUpdate(home.east(6).above(4),
                        Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
                command.accept("sethome Atlas");
                step = Stage.WAIT;
            }
            case WAIT -> {
                if (elapsed < 80) return false;
                check(inventory.isEmpty() && home.equals(actor.blockPosition()), "Manual agent acted without an order");
                command.accept("mode Atlas assisted");
                command.accept("craft Atlas crafting_table");
                step = Stage.TABLE;
            }
            case TABLE -> {
                if (inventory.countItem(Items.CRAFTING_TABLE) != 1 || ++observed < 5) return false;
                check(actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 2, "No trip to the trunk");
                check(inventory.countItem(Items.OAK_LOG) == 3, "Assisted craft left its tree unfinished");
                for (int i = 0; i < 4; ++i) check(actor.level().getBlockState(home.east(6).above(i)).isAir(),
                        "Assisted craft left part of the tree standing");
                command.accept("home Atlas");
                step = Stage.RETURN;
            }
            case RETURN -> {
                if (actor.position().distanceTo(Vec3.atBottomCenterOf(home)) > 1.4 || ++observed < 14) return false;
                command.accept("priority Atlas balanced");
                command.accept("mode Atlas autonomous");
                command.accept("stop Atlas");
                step = Stage.INDEPENDENT;
            }
            case INDEPENDENT -> {
                if (elapsed < 100) return false;
                check(inventory.countItem(Items.OAK_LOG) == 3 && inventory.countItem(Items.OAK_PLANKS) == 0
                        && actor.position().distanceTo(Vec3.atBottomCenterOf(home)) < 1.6,
                        "A paused agent resumed on its own");
                command.accept("resume Atlas");
                step = Stage.RESUME;
            }
            case RESUME -> {
                if (inventory.countItem(Items.OAK_PLANKS) != 8) return false;
                check(inventory.countItem(Items.OAK_LOG) == 1, "Unexpected material budget");
                command.accept("mode Atlas manual");
                step = Stage.VERIFY;
            }
            case VERIFY -> {
                if (elapsed < 80) return false;
                check(inventory.countItem(Items.CRAFTING_TABLE) == 1 && inventory.countItem(Items.OAK_PLANKS) == 8,
                        "Manual mode consumed materials");
                LoggerFactory.getLogger("olympus-test").info("INITIATIVE assisted=true home=true paused=true autonomous=true ticks={}", total);
                return true;
            }
        }
        observed = 0;
        elapsed = 0;
        return false;
    }
}
