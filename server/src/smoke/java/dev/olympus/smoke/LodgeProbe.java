package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolate lodge geometry from gathering. The disposable fixture supplies all stock before the order. */
final class LodgeProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private final int[] starts = {0, -10, 10};
    private final boolean gather = Boolean.getBoolean("olympus.test.lodgeGather");
    private final boolean stone = Boolean.getBoolean("olympus.test.lodgeStone");
    private final boolean terrain = Boolean.getBoolean("olympus.test.lodgeTerrain");
    private int joined;
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        var players = server.getPlayerList();
        if (joined < CREW.size()) {
            if (players.getPlayerCount() != joined) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), terrain ? new BlockPos(0, -60, starts[joined]) : new BlockPos(starts[joined], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(joined++));
            return false;
        }
        if (players.getPlayerCount() != 3 || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) {
            return false;
        }
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100.0f);
            for (var worker : players.getPlayers()) {
                if (!gather) {
                    supply(worker);
                    continue;
                }
                check(worker.getInventory().isEmpty(), "Expected an empty builder");
                var pos = worker.blockPosition();
                for (int i = 0; i < 26; ++i) {
                    var root = pos.offset(i % 2 == 0 ? 0 : 3, 0, -5 - 3 * i);
                    for (int y = 0; y < 4; ++y) level.setBlockAndUpdate(root.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
                    level.setBlockAndUpdate(root.above(4), Blocks.SPRUCE_LEAVES.defaultBlockState()
                            .setValue(BlockStateProperties.DISTANCE, 1));
                }
            }
            if (stone && gather) {
                var start = players.getPlayerByName("AI.Atlas").blockPosition();
                for (int dx = -4; dx < 4; dx++) level.setBlockAndUpdate(start.north(10).east(dx), Blocks.STONE.defaultBlockState());
            }
            if (terrain) {
                check(!gather, "Use either the terrain or gathering fixture");
                var low = players.getPlayerByName("AI.Atlas").blockPosition().west().below();
                for (int z = -1; z <= 1; z++) level.setBlockAndUpdate(low.south(z), Blocks.AIR.defaultBlockState());
            }
            command.accept("house lodge 15 9 " + (gather ? "local " : "spruce ") + (terrain ? -1 : 0));
            command.accept("project");
            command.accept("build Atlas Hermes Athena");
        }
        if (ticks % 100 != 0) return false;
        command.accept("project");
        for (var name : CREW) command.accept("inspect " + name);
        var file = Path.of("olympus-live.json");
        if (!Files.exists(file)) return false;
        var frame = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if (!frame.has("project")) {
            check(ticks < 600, "Lodge order missing");
            return false;
        }
        var project = frame.getAsJsonObject("project");
        var status = project.get("status").getAsString();
        check(!status.startsWith("halted"), status);
        if (!status.startsWith("built ")) return false;
        check(project.get("name").getAsString().toLowerCase(Locale.ROOT).contains("lodge"), "Wrong project");
        int total = project.get("total").getAsInt();
        var blocks = project.getAsJsonArray("blocks");
        var receipts = new HashSet<Integer>();
        for (var index : project.getAsJsonArray("placedIndices")) {
            int i = index.getAsInt();
            check(i >= 0 && i < total && receipts.add(i), "Duplicate or invalid receipt");
        }
        check(total == blocks.size() && total == project.get("completed").getAsInt()
                && receipts.size() == total, "Incomplete placement evidence");
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        var positions = new HashSet<BlockPos>();
        int feet = 0, posts = 0, doors = 0, stairs = 0, slabs = 0, windows = 0, torches = 0;
        int minX = 15, maxX = -1, minZ = 9, maxZ = -1;
        for (var cell : blocks) {
            var b = cell.getAsJsonObject();
            int x = b.get("x").getAsInt(), z = b.get("z").getAsInt();
            var pos = origin.offset(x, b.get("y").getAsInt(), z);
            if (terrain) {
                int prior = x;
                x = z;
                z = 8 - prior;
            }
            if (b.get("role").getAsString().equals("foundation")) {
                check(pos.getY() == origin.getY() - 1 && z == 0 && Math.abs(x - 7) <= 1, "Unexpected footing");
                ++feet;
            }
            check(positions.add(pos), "Duplicate position " + pos);
            minX = Math.min(minX, x);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxZ = Math.max(maxZ, z);
            var state = level.getBlockState(pos);
            var actual = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            check(actual.equals(b.get("item").getAsString()), "Lodge mismatch at " + pos + " found " + actual);
            if (b.get("role").getAsString().equals("post")) {
                check(state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y, "Sideways post at " + pos);
                posts++;
            }
            if (state.getBlock() instanceof DoorBlock) {
                check(pos.equals(terrain ? origin.offset(8, 0, 7) : origin.east(7)) && level.getBlockState(pos.above()).is(state.getBlock())
                        && !state.getValue(DoorBlock.OPEN),
                        "Incomplete entrance at " + pos);
                doors++;
            }
            if (actual.endsWith("_stairs")) {
                var inward = x < 7 ? Direction.EAST : Direction.WEST;
                if (terrain) inward = inward.getClockWise();
                check(state.getValue(BlockStateProperties.HORIZONTAL_FACING) == inward
                        && state.getValue(BlockStateProperties.HALF) == Half.BOTTOM, "Reversed pitch at " + pos);
                stairs++;
            }
            if (actual.endsWith("_slab")) {
                check(state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM, "Wrong cap at " + pos);
                slabs++;
            }
            if (b.get("role").getAsString().equals("window")) windows++;
            if (actual.equals("torch")) torches++;
        }
        check(feet == (terrain ? 3 : 0), "Survey missed visible low ground or chose the wrong orientation");
        check(minX == 0 && maxX == 14 && minZ == 0 && maxZ == 8 && doors == 1 && posts > 0
                        && stairs == 54 && slabs == 41 && windows > 0 && torches == (gather && !stone ? 0 : 5),
                "Wrong lodge extent or missing structural features");
        for (int x : new int[]{2, 7, 12}) {
            var crest = terrain ? origin.offset(8, x == 7 ? 7 : 5, x) : origin.offset(x, x == 7 ? 7 : 5, 0);
            check(level.getBlockState(crest).is(net.minecraft.tags.BlockTags.WOODEN_FENCES), "Missing ridge at " + crest);
        }
        for (var worker : players.getPlayers()) {
            check(worker.onGround() && worker.isAlive() && worker.getHealth() == worker.getMaxHealth(),
                    "Builder did not return safely");
        }
        if (!terrain && !gather) dev.olympus.server.StudioShellProbe.checkTimber(level,origin,"lodge",15,"spruce",false,false,false);
        Files.writeString(Path.of("lodge-completed.json"), frame.toString());
        LoggerFactory.getLogger("olympus-test").info(
                "LODGE supplied={} targetTps=100 ticks={} placements={} posts={} windows={} stairs={} slabs={} doors={} torches={} origin={}",
                !gather, ticks, total, posts, windows, stairs, slabs, doors, torches, origin);
        return true;
    }

    private static void supply(ServerPlayer worker) {
        var inventory = worker.getInventory();
        check(inventory.isEmpty(), "Expected a fresh fixture");
        int slot = 0;
        for (var item : List.of(Items.SPRUCE_LOG, Items.OAK_LOG, Items.SPRUCE_PLANKS, Items.OAK_PLANKS,
                Items.SPRUCE_FENCE, Items.OAK_FENCE, Items.SPRUCE_STAIRS, Items.OAK_STAIRS,
                Items.SPRUCE_SLAB, Items.OAK_SLAB)) {
            for (int i = 0; i < 3; i++) inventory.setItem(slot++, new ItemStack(item, 64));
        }
        inventory.setItem(slot++, new ItemStack(Items.SPRUCE_DOOR, 64));
        inventory.setItem(slot++, new ItemStack(Items.OAK_DOOR, 64));
        inventory.setItem(slot++, new ItemStack(Items.CRAFTING_TABLE, 64));
        inventory.setItem(slot++, new ItemStack(Items.TORCH, 64));
        inventory.setItem(slot, new ItemStack(Items.LADDER, 12));
    }
}
