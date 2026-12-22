package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Reuse the real district crew. The isolated fixture contributes only loose stone and torches for the edging. */
final class CourtyardProbe {
    private final BaseProbe district = new BaseProbe(46);
    private String supplied;
    private int ticks;
    private int start;
    private String foreman;
    private final java.util.Set<BlockPos> walked = new java.util.HashSet<>();
    private int frontage;
    private int x;
    private int z;
    private final BlockPos starter = new BlockPos(0, -60, 4);

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        ticks++;
        var players = server.getPlayerList();
        var level = server.overworld();
        if (supplied == null && ticks > 40) {
            // At the start of the road shift, the foreman may already be
            // surveying before the next live snapshot reaches disk.
            supplied = dev.olympus.server.StockProbe.roadWorker();
            if (supplied != null) {
                var bag = players.getPlayerByName("AI." + supplied).getInventory();
                check(bag.add(new ItemStack(Items.COBBLESTONE, 12)) && bag.add(new ItemStack(Items.TORCH, 2)),
                        "No room for surplus stone");
            }
        }
        if (start == 0) {
            district.tick(server, command);
            var file = Path.of("olympus-live.json");
            if (ticks % 40 != 0 || !Files.isRegularFile(file)) return false;
            var frame = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (!frame.has("project")) return false;
            var plan = frame.getAsJsonObject("project");
            if (!plan.get("name").getAsString().equals("Medieval house")) return false;
            if (!plan.get("status").getAsString().startsWith("built ")) return false;
            check(plan.get("completed").getAsInt() == plan.get("total").getAsInt()
                    && frame.getAsJsonArray("buildings").size() == 2, "Need two verified homes");
            for (var cell : plan.getAsJsonArray("blocks")) {
                var b = cell.getAsJsonObject();
                if (!b.get("role").getAsString().equals("door")) continue;
                x = plan.get("x").getAsInt() + b.get("x").getAsInt();
                z = plan.get("z").getAsInt() + b.get("z").getAsInt();
            }
            frontage = starter.getZ() - z - 1;
            check(frontage >= 6 && frontage <= 9 && Math.abs(x) <= 2, "Unexpected door spacing " + x + " " + z);
            // Start the stocked road test at the handoff. Off-shift builders can
            // spend early supplies on a pick and shovel while the roof is going up.
            foreman = plan.getAsJsonArray("workers").get(0).getAsString();
            for (String worker : java.util.List.of("Hermes", "Athena", "Atlas")) {
                if (worker.equals(foreman)) continue;
                command.accept("mode " + worker + " manual");
                var helper = players.getPlayerByName("AI." + worker);
                if (Math.abs(helper.getX()) < 3 && helper.getZ() > z && helper.getZ() < starter.getZ())
                    command.accept("travel " + worker + (helper.getX() < 0 ? " -8" : " 8") + " -60 1");
            }
            start = ticks;
            return false;
        }
        check(ticks - start < 1800, "Court never finished");
        var worker = players.getPlayerByName("AI." + foreman);
        var below = BlockPos.containing(worker.position().add(0, -0.01, 0));
        if (worker.onGround() && level.getBlockState(below).is(Blocks.DIRT_PATH)) walked.add(below);
        if (ticks % 20 != 0) return false;
        var path = new java.util.HashSet<BlockPos>();
        int edges = 0;
        int lamps = 0;
        int wear = 0;
        int stone = 0;
        for (var player : players.getPlayers()) {
            for (var stack : player.getInventory().getNonEquipmentItems()) {
                if (stack.is(Items.WOODEN_SHOVEL)) wear += stack.getDamageValue();
                if (stack.is(Items.COBBLESTONE)) stone += stack.getCount();
            }
        }
        for (var floor : BlockPos.betweenClosed(starter.offset(-8, -1, -frontage), starter.offset(8, -1, -1))) {
            if (level.getBlockState(floor).is(Blocks.DIRT_PATH)) {
                check(level.getBlockState(floor.above()).isAir() && level.getBlockState(floor.above(2)).isAir(),
                        "Path is obstructed");
                path.add(floor.immutable());
            }
            if (level.getBlockState(floor.above()).is(Blocks.COBBLESTONE)) edges++;
            if (level.getBlockState(floor.above(2)).is(Blocks.TORCH)) lamps++;
        }
        if (lamps < 2 || edges < 4) return false;
        check(foreman.equals(supplied), "The foreman must have received the road supplies");
        check(level.getBlockState(starter).is(Blocks.OAK_DOOR) && level.getBlockState(new BlockPos(x, -60, z)).is(Blocks.OAK_DOOR),
                "Courtyard damaged a door");
        int tiles = path.size();
        check(tiles == frontage + Math.abs(x) && wear == tiles, "Dirt paths must consume real shovel durability");
        check(walked.size() >= 2, "No observed walk on the new path");
        var next = new java.util.ArrayDeque<BlockPos>();
        next.add(starter.below().north());
        check(path.contains(next.getFirst()) && path.contains(new BlockPos(x, -61, z + 1)), "Missing threshold");
        while (!next.isEmpty()) {
            var tile = next.removeFirst();
            if (path.remove(tile)) next.addAll(java.util.List.of(tile.north(), tile.south(), tile.east(), tile.west()));
        }
        check(path.isEmpty(), "Disconnected path");
        check(stone + edges == 12, "Stone debit mismatch");
        LoggerFactory.getLogger("olympus-test").info("COURTYARD gap={} jog={} path={} wear={} edges={} lights={} walked={}",
                frontage, Math.abs(x), tiles, wear, edges, lamps, walked.size());
        return true;
    }
}
