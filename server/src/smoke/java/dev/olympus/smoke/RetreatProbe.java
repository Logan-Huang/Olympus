package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Flat disposable arenas only. Verify a real uphill escape, a blocked retreat and a new warning. */
final class RetreatProbe {
    private BlockPos origin;
    private Mob husk;
    private int ticks;
    private boolean climbed;
    private int enclosed;
    private int resumed;
    private boolean shield;

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        var level = atlas.level();
        check(++ticks < 650 && atlas.isAlive(), "Retreat stalled at " + atlas.position()
                + " climbed=" + climbed + " enclosed=" + enclosed + " resumed=" + resumed + " shield=" + shield);
        if (ticks == 1) {
            level.getServer().tickRateManager().setTickRate(60);
            origin = atlas.blockPosition();
            // North is blocked. The only safe alternative is a step up to the east.
            for (int x = -2; x <= 8; x++) for (int y = 0; y < 3; y++)
                level.setBlockAndUpdate(origin.offset(x, y, -1), Blocks.STONE.defaultBlockState());
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(origin.west().above(y), Blocks.STONE.defaultBlockState());
            for (int x = 1; x <= 8; x++) level.setBlockAndUpdate(origin.east(x), Blocks.STONE.defaultBlockState());
            husk = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            check(husk != null, "No husk");
            husk.setNoAi(true);
            husk.snapTo(Vec3.atBottomCenterOf(origin.south(4)), 180, 0);
            check(level.addFreshEntity(husk) && atlas.hasLineOfSight(husk), "No visible threat");
            return false;
        }
        if (enclosed == 0) {
            if (atlas.onGround() && atlas.getY() == origin.getY() + 1) climbed = true;
            if (!climbed || atlas.distanceTo(husk) < 5.5 || !atlas.onGround()) return false;
            command.accept("stop");
            enclosed = ticks;
            // A second arena. The distant opponent cannot approach, and the worker cannot leave.
            origin = origin.east(18);
            atlas.snapTo(Vec3.atBottomCenterOf(origin));
            atlas.connection.resetPosition();
            for (var direction : Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(origin.relative(direction), Blocks.OAK_FENCE.defaultBlockState());
            var inventory = atlas.getInventory();
            inventory.setItem(Inventory.SLOT_OFFHAND, new ItemStack(Items.SHIELD));
            inventory.setItem(0, new ItemStack(Items.BIRCH_LOG, 4));
            husk.snapTo(Vec3.atBottomCenterOf(origin.south(4)), 180, 0);
            check(atlas.hasLineOfSight(husk), "Husk hidden in second arena");
            command.accept("resume");
            command.accept("mode Atlas civilization");
            command.accept("priority Atlas tools");
            return false;
        }
        if (resumed == 0) {
            shield |= atlas.isBlocking();
            if (atlas.getInventory().countItem(Items.BIRCH_PLANKS) == 0) return false;
            check(ticks - enclosed >= 120 && shield && atlas.hasLineOfSight(husk), "Did not guard before resuming");
            resumed = ticks;
            // A fresh approach must instantly preempt work again.
            husk.snapTo(Vec3.atBottomCenterOf(origin.south(2)), 180, 0);
            return false;
        }
        check(ticks - resumed < 40, "Did not react to a renewed threat");
        if (!atlas.isBlocking()) return false;
        check(atlas.getHealth() == atlas.getMaxHealth() && husk.getHealth() == husk.getMaxHealth(),
                "Unnecessary damage");
        LoggerFactory.getLogger("olympus-test").info("RETREAT uphill={} blocked={} renewed={} fullHealth=true",
                enclosed, resumed - enclosed, ticks - resumed);
        husk.discard();
        return true;
    }
}
