package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Unmodified generation. No spawn adjustment, terrain fixtures, items, player edits or rule changes. */
final class WildernessProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList();
        if (players.getPlayerCount() != 3 || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        if (++ticks == 1) {
            check(players.getPlayers().stream().allMatch(p -> p.getInventory().isEmpty()), "Must start empty");
            command.accept("ask Atlas Build us a starter base before nightfall.");
        }
        if (ticks % 100 != 0) return false;
        command.accept("project");
        for (var name : CREW) command.accept("inspect " + name);
        var frame = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
        if (!frame.has("project")) return false;
        var project = frame.getAsJsonObject("project");
        String status = project.get("status").getAsString();
        check(!status.startsWith("halted"), status);
        if (!status.startsWith("built ")) return false;
        check(status.endsWith("before nightfall"), "Missed daylight deadline");
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        var level = server.overworld();
        check(level.getOverworldClockTime() < 12000, "First night has fallen");
        boolean lit = status.startsWith("built with a torch");
        int expected = lit ? 32 : 31;
        check(project.get("completed").getAsInt() == expected && project.getAsJsonArray("blocks").size() == expected,
                "Missing receipts for the starter layout");
        check(level.getBlockState(origin.offset(-1, 0, -3)).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE),
                "Missing field workbench");
        if (lit) check(level.getBlockState(origin.offset(3, 0, -3)).is(net.minecraft.world.level.block.Blocks.FURNACE),
                "Missing survival furnace");
        for (var cell : project.getAsJsonArray("blocks")) {
            var b = cell.getAsJsonObject();
            var pos = origin.offset(b.get("x").getAsInt(), b.get("y").getAsInt(), b.get("z").getAsInt());
            var actual = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
            check(actual.equals(b.get("item").getAsString()), "Missing placement at " + pos);
            if (actual.endsWith("_door")) {
                var door = level.getBlockState(pos);
                check(level.getBlockState(pos.above()).is(door.getBlock())
                        && !door.getValue(net.minecraft.world.level.block.DoorBlock.OPEN), "Incomplete or open door");
            }
        }
        // Preserve the exact verified input to the desktop viewer before shutdown writes the offline frame.
        Files.writeString(Path.of("wilderness-completed.json"), frame.toString());
        LoggerFactory.getLogger("olympus-test").info("WILDERNESS ticks={} origin={} status={}", ticks, origin, status);
        return true;
    }
}
