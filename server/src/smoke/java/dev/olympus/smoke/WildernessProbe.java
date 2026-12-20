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
    private final boolean lodge = Boolean.getBoolean("olympus.test.wildernessLodge");
    private final boolean house = lodge || Boolean.getBoolean("olympus.test.wildernessHouse");

    int limit() { return lodge ? 56500 : 11950; }
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var players = server.getPlayerList();
        if (players.getPlayerCount() != 3 || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        if (++ticks == 1) {
            if (Boolean.getBoolean("olympus.test.fastProbe")) {
                LoggerFactory.getLogger("olympus-test").info("Wilderness accelerated test at target 100 TPS");
                server.tickRateManager().setTickRate(100.0f);
            }
            check(players.getPlayers().stream().allMatch(p -> p.getInventory().isEmpty()), "Must start empty");
            if (house) {
                command.accept(lodge ? "house lodge 15 9 local -1" : "house medieval 5 5 local -1");
                command.accept("build Atlas Hermes Athena");
            } else command.accept("ask Atlas Build us a starter base before nightfall.");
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
        SurfaceProbe.verify(frame);
        if (!lodge) check(status.endsWith("before nightfall"), "Missed daylight deadline");
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        var level = server.overworld();
        if (!lodge) check(level.getOverworldClockTime() < 12000, "First night has fallen");
        boolean lit = status.startsWith("built with a torch");
        int lights = 0;
        int foundations = 0;
        for (var cell : project.getAsJsonArray("blocks")) {
            var role = cell.getAsJsonObject().get("role").getAsString();
            if (role.equals("foundation")) foundations++;
            if (role.equals("light")) lights++;
        }
        int expected = lodge ? 495 + lights + foundations : house ? 76 + foundations : lit ? 32 : 31;
        check(project.get("completed").getAsInt() == expected && project.getAsJsonArray("blocks").size() == expected,
                "Missing placement receipts");
        if (!house) check(level.getBlockState(origin.offset(-1, 0, -3)).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE),
                "Missing field workbench");
        if (lit && !house) check(level.getBlockState(origin.offset(3, 0, -3)).is(net.minecraft.world.level.block.Blocks.FURNACE),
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
                if (house) {
                    var front = pos.getZ() == origin.getZ() ? net.minecraft.core.Direction.NORTH
                            : pos.getX() == origin.getX() + (lodge ? 8 : 4) ? net.minecraft.core.Direction.EAST
                            : pos.getZ() == origin.getZ() + (lodge ? 8 : 4) ? net.minecraft.core.Direction.SOUTH
                            : net.minecraft.core.Direction.WEST;
                    var table = pos.relative(front, 3).relative(front.getCounterClockWise(), 2);
                    check(level.getBlockState(table).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE),
                            "Missing workbench in rotated yard");
                }
            }
        }
        // Preserve the exact verified input to the desktop viewer before shutdown writes the offline frame.
        Files.writeString(Path.of("wilderness-completed.json"), frame.toString());
        LoggerFactory.getLogger("olympus-test").info("WILDERNESS ticks={} origin={} status={}", ticks, origin, status);
        return true;
    }
}
