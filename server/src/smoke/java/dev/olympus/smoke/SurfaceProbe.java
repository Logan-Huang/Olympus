package dev.olympus.smoke;

import com.google.gson.JsonObject;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.LoggerFactory;

import java.util.Base64;
import java.util.HashSet;

import static dev.olympus.smoke.ServerScenario.check;

/** Confirm the generated overworld reached the desktop as whole surface tiles. */
final class SurfaceProbe {
    private SurfaceProbe() {}

    static void verify(JsonObject frame) {
        var surface = frame.getAsJsonObject("surface");
        check(surface.getAsJsonArray("colors").size() == 64, "Missing map palette");
        var tiles = surface.getAsJsonArray("tiles");
        var coords = new HashSet<Long>();
        for (var entry : tiles) {
            var tile = entry.getAsJsonObject();
            int x = tile.get("x").getAsInt(), z = tile.get("z").getAsInt();
            check(coords.add(ChunkPos.pack(x, z)), "Duplicate map chunk");
            var pixels = Base64.getDecoder().decode(tile.get("pixels").getAsString());
            check(pixels.length == 512, "Partial map chunk");
            for (int i = 0; i < pixels.length; i += 2) {
                int value = (pixels[i] & 255) << 8 | (pixels[i + 1] & 255);
                check((value & 511) != 0 && (value >> 9) <= 65, "Missing map column in generated terrain");
            }
        }
        var member = frame.getAsJsonArray("agents").asList().stream().map(e -> e.getAsJsonObject())
                .filter(a -> a.get("online").getAsBoolean()).findFirst().orElseThrow();
        int x = (int) Math.floor(member.get("x").getAsDouble()) >> 4;
        int z = (int) Math.floor(member.get("z").getAsDouble()) >> 4;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            check(coords.contains(ChunkPos.pack(x + dx, z + dz)), "Incomplete player map neighbourhood");
        }
        LoggerFactory.getLogger("olympus-test").info("SURFACE chunks={} columns={} sight={}", tiles.size(),
                tiles.size() * 256, frame.getAsJsonArray("terrain").size());
    }
}
