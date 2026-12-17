package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable flat world. The fixture provides a single chest and five logs. */
final class HandoffProbe {
    private enum Stage { SPAWN, SETUP, READY, PARTIAL, CANCELLED, SHORT, SEND, RECEIVE, STOCK, RELEASE }
    private Stage stage = Stage.SPAWN;
    private BlockPos chest;
    private int ticks;
    private int elapsed;
    private long since;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList();
        var atlas = players.getPlayerByName("AI.Atlas");
        var hermes = players.getPlayerByName("AI.Hermes");
        var athena = players.getPlayerByName("AI.Athena");
        ticks++;
        check(++elapsed < 160, "Handoff timed out at " + stage);
        switch (stage) {
            case SPAWN -> {
                command.accept("spawn Atlas");
                command.accept("spawn Hermes");
                command.accept("spawn Athena");
                stage = Stage.SETUP;
            }
            case SETUP -> {
                if (atlas == null || hermes == null || athena == null
                        || !atlas.onGround() || !hermes.onGround() || !athena.onGround()) return false;
                check(atlas.getInventory().isEmpty() && hermes.getInventory().isEmpty()
                        && athena.getInventory().isEmpty(), "Unexpected starting inventory");
                chest = atlas.blockPosition().east(3);
                atlas.level().setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                atlas.getInventory().setItem(4, new ItemStack(Items.OAK_LOG, 5));
                hermes.snapTo(Vec3.atBottomCenterOf(chest.east(9)), 0, 0);
                hermes.connection.resetPosition();
                athena.snapTo(Vec3.atBottomCenterOf(chest.north(3)), 0, 0);
                athena.connection.resetPosition();
                stage = Stage.READY;
            }
            case READY -> {
                if (elapsed < 30 || !hermes.onGround() || !athena.onGround()) return false;
                command.accept("stock");
                check(snapshot().isEmpty(), "Learned stock before opening a chest");
                command.accept("share Atlas Hermes oak_log 2 " + xyz());
                stage = Stage.PARTIAL;
            }
            case PARTIAL -> {
                if (logs(atlas) != 4) return false;
                check(atlas.containerMenu != atlas.inventoryMenu, "No active deposit");
                command.accept("stop Hermes");
                check(atlas.containerMenu == atlas.inventoryMenu, "Peer cancellation left donor menu open");
                stage = Stage.CANCELLED;
            }
            case CANCELLED -> {
                if (elapsed < 10) return false;
                check(logs(atlas) == 4 && logs(hermes) == 0, "Cancelled share kept moving items");
                command.accept("resume Hermes");
                command.accept("share Atlas Hermes oak_log 5 " + xyz());
                stage = Stage.SHORT;
            }
            case SHORT -> {
                if (elapsed < 10) return false;
                check(logs(atlas) == 4 && logs(hermes) == 0, "Insufficient donor stock was transferred");
                since = System.currentTimeMillis();
                command.accept("share Atlas Hermes oak_log 2 " + xyz());
                stage = Stage.SEND;
            }
            case SEND -> {
                if (logs(atlas) != 2 || atlas.containerMenu != atlas.inventoryMenu) return false;
                check(logs(hermes) == 0, "Credited a distant recipient");
                // The donor has closed the menu. Its claim must survive the recipient's walk.
                command.accept("withdraw Athena oak_log 1 " + xyz());
                stage = Stage.RECEIVE;
            }
            case RECEIVE -> {
                check(logs(athena) == 0, "A third agent obtained the reserved chest");
                if (logs(hermes) != 2 || hermes.containerMenu != hermes.inventoryMenu) return false;
                check(logs(atlas) == 2 && hermes.position().distanceTo(Vec3.atCenterOf(chest)) < 4.5,
                        "Handoff counts or reach failed");
                command.accept("stock");
                stage = Stage.STOCK;
            }
            case STOCK -> {
                if (elapsed < 30 || !observed(1)) return false;
                since = System.currentTimeMillis();
                command.accept("withdraw Athena oak_log 1 " + xyz());
                stage = Stage.RELEASE;
            }
            case RELEASE -> {
                if (elapsed < 30 || logs(athena) != 1 || athena.containerMenu != athena.inventoryMenu
                        || !observed(0)) return false;
                check(logs(atlas) == 2 && logs(hermes) == 2, "Lost or duplicated logs");
                command.accept("stock");
                LoggerFactory.getLogger("olympus-test").info(
                        "HANDOFF donor=2 recipient=2 other=1 chest=0 reserved=true cancellation=true ledger=true ticks={}", ticks);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }

    private static int logs(ServerPlayer player) { return player.getInventory().countItem(Items.OAK_LOG); }
    private String xyz() { return chest.getX() + " " + chest.getY() + " " + chest.getZ(); }

    private static com.google.gson.JsonArray snapshot() throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject()
                .getAsJsonArray("storage");
    }

    private boolean observed(int expected) throws IOException {
        var ledger = snapshot();
        if (ledger.size() != 1) return false;
        var entry = ledger.get(0).getAsJsonObject();
        if (entry.get("observedAt").getAsLong() < since) return false;
        check(entry.get("dimension").getAsString().equals("minecraft:overworld")
                && entry.get("x").getAsInt() == chest.getX() && entry.get("y").getAsInt() == chest.getY()
                && entry.get("z").getAsInt() == chest.getZ(), "Wrong observed chest");
        var items = entry.getAsJsonObject("items");
        return expected == 0 ? items.isEmpty() : items.size() == 1 && items.get("oak_log").getAsInt() == expected;
    }
}
