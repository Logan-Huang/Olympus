package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Load the isolated geometry world in a fresh server. Damage and one spare board are test-only. */
final class RepairProbe {
    private final BlastRepairProbe blast = Boolean.getBoolean("olympus.test.blastRepair")
            ? new BlastRepairProbe() : null;
    private BlockPos target;
    private int ticks;
    private boolean automatic;

    boolean tick(MinecraftServer server, Consumer<String> command, Consumer<String> refused) throws IOException {
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (blast != null) return atlas != null && blast.tick(atlas, command);
        if (atlas == null || !atlas.onGround()) return false;
        check(++ticks < 350, "Repair did not finish");
        if (ticks == 1) {
            var path = server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json");
            var entry = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            check(entry.get("state").getAsString().equals("built") && entry.getAsJsonArray("verified").size() == 32,
                    "Lost completed project on restart");
            target = new BlockPos(entry.get("x").getAsInt(), entry.get("y").getAsInt(), entry.get("z").getAsInt());
            command.accept("project");
            refused.accept("repair Atlas " + coords(target.north()));
            check(server.overworld().getBlockState(target).is(Blocks.OAK_PLANKS), "Missing original wall");
            server.overworld().setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
            atlas.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS));
            command.accept("repair Atlas " + coords(target));
        }
        if (ticks < 8 || !server.overworld().getBlockState(target).is(Blocks.OAK_PLANKS)) return false;
        check(atlas.getInventory().countItem(Items.OAK_PLANKS) == 0, "Repair didn't consume a board");
        if (!automatic) {
            automatic = true;
            server.overworld().setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
            atlas.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS));
            command.accept("maintain Atlas true");
            command.accept("mode Atlas civilization");
            return false;
        }
        command.accept("mode Atlas manual");
        LoggerFactory.getLogger("olympus-test").info("REPAIR restored=true unverifiedRefused=true manual=1 automatic=1");
        command.accept("remove Atlas");
        return true;
    }

    private static String coords(BlockPos pos) { return pos.getX() + " " + pos.getY() + " " + pos.getZ(); }
}
