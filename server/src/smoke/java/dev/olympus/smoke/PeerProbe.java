package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated flat world. Only the fixture supplies the chest, test positions and twelve logs. */
final class PeerProbe {
    private enum Stage { SETUP, READY, SHARE, REPLACE, APPROVE, OFFER, VERIFY }
    private Stage stage = Stage.SETUP;
    private int elapsed;
    private BlockPos chest;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var list = server.getPlayerList();
        var atlas = list.getPlayerByName("AI.Atlas");
        var hermes = list.getPlayerByName("AI.Hermes");
        check(++elapsed < 600, "Peer test timed out at " + stage);
        switch (stage) {
            case SETUP -> {
                if (atlas == null || hermes == null || !atlas.onGround() || !hermes.onGround()) return false;
                check(atlas.getInventory().isEmpty() && hermes.getInventory().isEmpty(), "Expected empty inventory");
                chest = atlas.blockPosition().east(3);
                atlas.level().setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                atlas.getInventory().setItem(4, new ItemStack(Items.OAK_LOG, 12));
                hermes.snapTo(Vec3.atBottomCenterOf(chest.east(3)), 0, 0);
                hermes.connection.resetPosition();
                stage = Stage.READY;
            }
            case READY -> {
                if (elapsed < 20 || !hermes.onGround()) return false;
                command.accept("mode Atlas civilization");
                command.accept("mode Hermes civilization");
                command.accept("profile balanced");
                stage = Stage.SHARE;
            }
            case SHARE -> {
                if (elapsed < 100 || server.getTickCount() % 20 != 1) return false;
                check(logs(atlas) == 12 && logs(hermes) == 0, "Used an unapproved chest");
                command.accept("share Atlas Hermes oak_log 1 " + chest.getX() + " " + chest.getY() + " " + chest.getZ());
                stage = Stage.REPLACE;
            }
            case REPLACE -> {
                if (logs(hermes) != 1 || atlas.containerMenu != atlas.inventoryMenu
                        || hermes.containerMenu != hermes.inventoryMenu) return false;
                // Let both members observe the terminal result before replacing the empty chest in place.
                if (elapsed < 12) return false;
                atlas.level().setBlockAndUpdate(chest, Blocks.AIR.defaultBlockState());
                atlas.level().setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                stage = Stage.APPROVE;
            }
            case APPROVE -> {
                if (elapsed < 100) return false;
                check(logs(atlas) == 11 && logs(hermes) == 1, "Used a different chest at a remembered position");
                command.accept("share Atlas Hermes oak_log 1 " + chest.getX() + " " + chest.getY() + " " + chest.getZ());
                stage = Stage.OFFER;
            }
            case OFFER -> {
                if (logs(hermes) < 3 || atlas.containerMenu != atlas.inventoryMenu
                        || hermes.containerMenu != hermes.inventoryMenu) return false;
                check(logs(atlas) == 9 && logs(hermes) == 3, "Expected two owner and one peer transaction");
                stage = Stage.VERIFY;
            }
            case VERIFY -> {
                if (elapsed < 100) return false;
                check(logs(atlas) == 9 && logs(hermes) == 3, "Repeated peer transaction");
                var frame = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
                int lines = 0;
                for (var element : frame.getAsJsonArray("events")) {
                    var event = element.getAsJsonObject();
                    if (event.get("status").getAsString().equals("peer")) lines++;
                }
                check(lines == 2, "Expected one bounded peer exchange");
                var known = frame.getAsJsonArray("storage");
                check(known.size() == 1 && known.get(0).getAsJsonObject().getAsJsonObject("items").size() == 0,
                        "Unverified stock after handoff");
                org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                        "PEERS donor=9 recipient=3 chest=0 approved=true replacementDenied=true messages={} cooldown=true", lines);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }

    private static int logs(ServerPlayer player) { return player.getInventory().countItem(Items.OAK_LOG); }
}
