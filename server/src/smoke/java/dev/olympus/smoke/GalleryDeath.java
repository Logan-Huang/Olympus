package dev.olympus.smoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static dev.olympus.smoke.ServerScenario.check;

/** A fatal interruption during a freshly restored automatic supply shift, only in the disposable world. */
final class GalleryDeath {
    private ServerPlayer original;
    private int deathTick;
    private int itemCount;
    private boolean recovered;
    private boolean resumed;

    void tick(MinecraftServer server, int ticks) throws IOException {
        if (resumed) return;
        var worker = server.getPlayerList().getPlayerByName("AI.Hermes");
        if (worker == null) return;
        if (original == null) {
            check(ticks < 160, "No automatic gallery order before death");
            if (!log().contains("event=gallery_rejoined receipts=")) return;
            original = worker;
            itemCount = worker.getInventory().countItem(Items.BIRCH_LOG);
            check(itemCount > 0 && worker.hurtServer(worker.level(), worker.damageSources().genericKill(), 1000),
                    "Could not exercise inventory recovery");
            deathTick = ticks;
            return;
        }
        check(ticks - deathTick < 2600, "No automatic return to supplies after death");
        if (worker == original || !worker.isAlive()) return;
        check(worker.getUUID().equals(original.getUUID()), "Respawn identity changed");
        if (worker.getInventory().countItem(Items.BIRCH_LOG) == itemCount) recovered = true;
        if (ticks % 10 != 0) return;
        var events = log();
        String marker = "event=gallery_rejoined receipts=";
        int first = events.indexOf(marker);
        int second = events.lastIndexOf(marker);
        if (second <= first) return;
        int interrupted = events.indexOf("event=gallery_interrupted worker=Hermes receipts=");
        check(first < interrupted && interrupted < second && recovered && ticks - deathTick >= 120,
                "Rejoined before documented interruption, cooldown or recovery");
        resumed = true;
        LoggerFactory.getLogger("olympus-test").info("GALLERY_DEATH recoveredLogs={} rejoinedAfter={}", itemCount, ticks - deathTick);
    }

    private static String log() throws IOException { return Files.readString(Path.of("logs/latest.log")); }

    void verify() { check(recovered && resumed, "Expected recovered inventory and a restart without a new order"); }
}
