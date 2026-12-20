package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Deliberately isolated. A stocked worker, then a dry one-cell ravine shelf with a five-high bank. */
final class LedgeProbe {
    private int ticks;
    private BlockPos perch;
    private boolean escaped;
    private int unpacked;
    private int settled;

    boolean tick(ServerPlayer actor, Consumer<String> command) {
        var level = actor.level();
        var pack = actor.getInventory();
        check(++ticks < 2000 && actor.isAlive(), "stuck at " + actor.blockPosition() + " escaped=" + escaped);
        if (ticks == 1) {
            level.getServer().tickRateManager().setTickRate(65);
            dev.olympus.server.VisibilityProbe.check(actor);
            pack.add(new ItemStack(Items.OAK_PLANKS, 7));
            pack.add(new ItemStack(Blocks.WOOL.white().asItem(), 2));
            command.accept("work Atlas bed");
        }
        if (ticks == 15) {
            check(pack.countItem(Items.OAK_PLANKS) == 7 && pack.countItem(Blocks.WOOL.white().asItem()) == 2
                    && pack.countItem(Blocks.BED.white().asItem()) == 0, "Spent on a short recipe");
            pack.add(new ItemStack(Items.STRING, 4));
            command.accept("work Atlas bed");
        }
        if (perch == null && ticks > 30 && pack.countItem(Blocks.BED.white().asItem()) == 1 && pack.countItem(Items.CRAFTING_TABLE) == 1) {
            if (++unpacked < 18) return false;
            check(pack.countItem(Items.STRING) == 0 && pack.countItem(Blocks.WOOL.white().asItem()) == 0
                    && pack.countItem(Items.OAK_PLANKS) == 0, "bed inputs mismatch");
            LoggerFactory.getLogger("olympus-test").info("BED_ORDER bed=1 table=1 ticks={}", ticks);
            perch = new BlockPos(72, 95, actor.getBlockZ());
            for (int x = 1; x <= 5; x++) for (int z = -3; z <= 3; z++)
                for (int y = -4; y <= 4; y++) level.setBlockAndUpdate(perch.offset(x, y, z), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(perch.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            pack.clearContent();
            pack.add(new ItemStack(Items.DIRT, 9));
            actor.snapTo(Vec3.atBottomCenterOf(perch), 0, 0);
            actor.connection.resetPosition();
            command.accept("mode Atlas civilization");
            return false;
        }
        if (perch == null || !actor.onGround() || actor.getBlockY() < 100 || actor.getBlockX() < 73) return false;
        if (++settled < 8) return false;
        escaped = true;
        int paid = 9 - pack.countItem(Items.DIRT);
        check(paid >= 4 && paid <= 5 && actor.getHealth() == 20, "unexpected climb " + paid);
        for (int i = 0; i < paid; i++) check(level.getBlockState(perch.above(i)).is(Blocks.DIRT), "missing post");
        check(level.getBlockState(perch.below()).is(Blocks.GRASS_BLOCK), "damaged footing");
        LoggerFactory.getLogger("olympus-test").info("LEDGE_EXIT paid={} height=5 health={} ticks={}", paid, actor.getHealth(), ticks);
        return true;
    }
}
