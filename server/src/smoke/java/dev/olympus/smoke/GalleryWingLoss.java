package dev.olympus.smoke;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static dev.olympus.smoke.ServerScenario.check;

/** Lose a teammate after the roofer climbs. Require a finished slope and a fresh autonomous shift. */
final class GalleryWingLoss {
    private int deathAt;

    boolean tick(MinecraftServer server, int ticks, JsonObject project) throws IOException {
        int done = project.get("completed").getAsInt();
        check(ticks < 8800, "The roofer never got the crew back");
        var crew = server.getPlayerList();
        var roofer = crew.getPlayerByName("AI.Hermes");
        if (deathAt == 0) {
            if (done < 112 || roofer.getY() < -57) return false;
            var partner = crew.getPlayerByName("AI.Athena");
            check(done < 188 && partner.hurtServer(partner.level(), partner.damageSources().genericKill(), 1000),
                    "The roof must be in progress when the teammate dies");
            deathAt = ticks;
            return false;
        }
        if (done < 188 || ticks - deathAt < 120) return false;
        var events = Files.readString(Path.of("logs/latest.log"));
        int staged = events.indexOf("event=gallery_roofer_continues lost=Athena roofer=Hermes");
        int finished = events.indexOf("event=gallery_wing_retained side=1 receipts=188");
        if (finished < 0) return false;
        check(staged >= 0 && staged < finished && events.contains("event=gallery_rejoined receipts=188")
                && events.contains("event=respawned agent=Athena"), "Lost the active roofer or abandoned the crew");
        check(roofer.onGround() && roofer.getBlockY() == -60 && server.overworld()
                .getBlockState(new BlockPos(-4, -56, 1)).is(Blocks.BIRCH_SLAB), "No safe descent or paid slope");
        LoggerFactory.getLogger("olympus-test").info("WING_LOSS paid={} lostAt={} rejoinedAt={}", done, deathAt, ticks);
        return true;
    }
}
