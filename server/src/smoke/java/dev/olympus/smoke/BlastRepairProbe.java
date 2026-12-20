package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable, previously constructed and paid shelter. A real explosion leaves one
 * damaged cell to repair and one player alteration that must be left alone. */
final class BlastRepairProbe {
    private final Map<BlockPos, BlockState> before = new HashMap<>();
    private BlockPos target;
    private Creeper creeper;
    private int ticks, finished;

    boolean tick(ServerPlayer p, Consumer<String> command) throws IOException {
        var level = p.level();
        var server = level.getServer();
        if (ticks == 0 && !p.onGround()) return false;
        check(++ticks < 640, "Paid blast repair stalled at " + p.position());
        if (ticks == 1) {
            var path = server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json");
            var entry = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            check(entry.get("state").getAsString().equals("built") && entry.getAsJsonArray("verified").size() == 32,
                    "Lost completed project");
            target = new BlockPos(entry.get("x").getAsInt(), entry.get("y").getAsInt(), entry.get("z").getAsInt());
            check(level.getBlockState(target).is(Blocks.OAK_PLANKS)
                    && level.getBlockState(target.above()).is(Blocks.OAK_PLANKS), "No paid corner");
            p.snapTo(Vec3.atBottomCenterOf(target.west(9)), -90, 0);
            p.connection.resetPosition();
            for (var pos : BlockPos.betweenClosed(target.offset(-4, -1, -4), target.offset(4, 4, 4))) {
                if (pos.getY() < target.getY()) level.setBlockAndUpdate(pos, Blocks.OBSIDIAN.defaultBlockState());
                else if (!level.getBlockState(pos).isAir()) before.put(pos.immutable(), level.getBlockState(pos));
            }
            creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
            check(creeper != null, "No creeper");
            creeper.snapTo(Vec3.atBottomCenterOf(target.west()).add(.16, 0, 0));
            creeper.setNoAi(true);
            creeper.ignite();
            check(level.addFreshEntity(creeper), "Failed to prime test blast");
            server.tickRateManager().setTickRate(80);
            return false;
        }
        if (creeper != null) {
            if (creeper.isAlive()) return false;
            creeper = null;
            check(level.getBlockState(target).isAir() && level.getBlockState(target.above()).isAir(),
                    "Creeper did not destroy the two paid wall blocks");
            // Simulate a human repairing everything else and then making one intentional opening.
            before.forEach((pos, state) -> { if (!pos.equals(target)) level.setBlockAndUpdate(pos, state); });
            level.setBlockAndUpdate(target.above(), Blocks.AIR.defaultBlockState());
            for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(10))) drop.discard();
            p.getInventory().clearContent();
            p.getInventory().setItem(0, new ItemStack(Items.OAK_LOG));
            command.accept("mode Atlas civilization");
            return false;
        }
        check(level.getBlockState(target.above()).isAir(), "Rebuilt a player's intentional opening");
        if (!level.getBlockState(target).is(Blocks.OAK_PLANKS)) return false;
        if (finished == 0) {
            check(p.getInventory().countItem(Items.OAK_LOG) == 0 && p.getInventory().countItem(Items.OAK_PLANKS) == 3,
                    "Repair not paid from exact timber");
            finished = ticks;
        }
        if (ticks < finished + 60) return false;
        command.accept("mode Atlas manual");
        LoggerFactory.getLogger("olympus-test").info(
                "BLAST_REPAIR_OK realCreeper=true paid=1 milled=4 restored=1 playerOpeningPreserved=true ticks={}", finished);
        command.accept("remove Atlas");
        return true;
    }
}
