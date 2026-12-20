package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** A supplied crew builds an imported Sponge v3 gable, using the same preview path as a local owner. */
final class ImportHouseProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private static final Map<String, Integer> EXPECTED = Map.of(
            "spruce_log", 12, "stone_bricks", 11, "birch_planks", 7, "glass_pane", 4,
            "oak_planks", 12, "dark_oak_planks", 14, "spruce_stairs", 10,
            "spruce_slab", 5, "spruce_door", 1);
    private int next;
    private int ticks;
    private boolean started;
    private boolean shortage;
    private final boolean terrace = Boolean.getBoolean("olympus.test.importTerrace");

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        var players = server.getPlayerList();
        if (next < CREW.size()) {
            if (next != players.getPlayerCount()) return false;
            if (next == 0) command.accept("preview specimen.schem");
            int x = next == 0 ? 0 : next == 1 ? -8 : 8;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(x, -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(next++));
            return false;
        }
        if (players.getPlayerCount() != 3 || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(75);
            for (var p : players.getPlayers()) {
                var inv = p.getInventory();
                check(inv.isEmpty(), "Unexpected initial stock");
                for (var item : List.of(Items.OAK_FENCE, Items.OAK_LOG, Items.OAK_PLANKS, Items.BIRCH_PLANKS,
                        Items.DARK_OAK_PLANKS, Items.SPRUCE_LOG, Items.STONE_BRICKS, Items.SPRUCE_SLAB))
                    inv.add(new ItemStack(item, 32));
                if (p != players.getPlayerByName("AI.Hermes")) {
                    inv.add(new ItemStack(Items.GLASS_PANE, 32));
                    inv.add(new ItemStack(Items.SPRUCE_STAIRS, 32));
                }
                inv.add(new ItemStack(Items.SPRUCE_DOOR));
            }
        }
        if (ticks % 40 != 0) return false;
        var frame = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
        if (!frame.has("project")) {
            check(ticks < 400, "Imported preview did not load");
            return false;
        }
        var project = frame.getAsJsonObject("project");
        var status = project.get("status").getAsString();
        if (status.startsWith("halted")) {
            if (!started) return false;
            check(!shortage && status.contains("glass") && project.getAsJsonArray("placedIndices").isEmpty(), status);
            var hermes = players.getPlayerByName("AI.Hermes");
            check(hermes.getInventory().countItem(Items.SPRUCE_LOG) == 32, "Spent posts on a short kit");
            hermes.getInventory().add(new ItemStack(Items.GLASS, 6));
            if (terrace) {
                // The second attempt has one 5×5 site and a stepped rear bank. The three
                // exposed tiers intersect precisely 22/76 placements, the largest legal count.
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 6; z++) {
                    boolean perimeter = Math.abs(x) == 3 || z == -3 || z == 6;
                    int rise = perimeter ? 3 : z == 2 && x == 2 ? 1 : Math.max(0, z - 2);
                    for (int h = 0; h < rise; h++) level.setBlockAndUpdate(new BlockPos(x, -60 + h, z),
                            (perimeter ? Blocks.STONE : h == rise - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                }
                int i = 0;
                for (var start : List.of(new BlockPos(0, -58, 4), new BlockPos(-2, -60, -1), new BlockPos(2, -60, -1))) {
                    var worker = players.getPlayerByName("AI." + CREW.get(i++));
                    worker.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(start), 0, 0);
                    worker.connection.resetPosition();
                }
                level.setBlockAndUpdate(hermes.blockPosition().west().above(), Blocks.CRAFTING_TABLE.defaultBlockState());
            } else level.setBlockAndUpdate(hermes.blockPosition().west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            shortage = true;
            started = false;
            command.accept("preview specimen.schem");
            return false;
        }
        if (!started) {
            check(status.startsWith("preview ready") && project.get("total").getAsInt() == 76, "Expected buildable import");
            command.accept("build Atlas Hermes Athena");
            started = true;
            return false;
        }
        if (!status.startsWith("built ")) return false;
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        check(project.getAsJsonArray("placedIndices").size() == 76, "Expected receipts for every cell");
        if (terrace) {
            var site = project.getAsJsonObject("site");
            check(origin.equals(new BlockPos(-2, -60, 1)) && site.get("overlap").getAsInt() == 22
                    && site.get("planned").getAsInt() == 76 && site.getAsJsonObject("choice").get("cuts").getAsInt() == 31,
                    "Wrong earthwork on an exact import");
            for (int x = -2; x <= 2; x++) {
                check(level.getBlockState(new BlockPos(x, -60, 6)).is(Blocks.STONE), "Damaged the boundary");
                for (int z = 2; z <= 5; z++) {
                    var support = new BlockPos(x, -61, z);
                    check(level.getBlockState(support).isCollisionShapeFullBlock(level, support), "Missing support");
                }
            }
            LoggerFactory.getLogger("olympus-test").info("IMPORT_TERRACE cuts=31 overlap=22 planned=76");
        }
        var results = new TreeMap<String, Integer>();
        for (var cell : project.getAsJsonArray("blocks")) {
            var b = cell.getAsJsonObject();
            var pos = origin.offset(b.get("x").getAsInt(), b.get("y").getAsInt(), b.get("z").getAsInt());
            var state = level.getBlockState(pos);
            var key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            check(key.equals(b.get("item").getAsString()), "Receipt mismatch at " + pos);
            results.merge(key, 1, Integer::sum);
            if (state.is(Blocks.SPRUCE_LOG))
                check(state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y, "Sideways post");
            if (state.is(Blocks.SPRUCE_STAIRS)) {
                var inward = pos.getX() < origin.getX() + 2 ? Direction.EAST : Direction.WEST;
                check(state.getValue(BlockStateProperties.HORIZONTAL_FACING) == inward
                        && state.getValue(BlockStateProperties.HALF) == Half.BOTTOM, "Wrong slope");
            }
            if (state.is(Blocks.SPRUCE_SLAB))
                check(state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM, "Wrong cap");
        }
        check(results.equals(EXPECTED), "Wrong palette " + results);
        var stock = players.getPlayerByName("AI.Hermes").getInventory();
        check(shortage && stock.countItem(Items.SPRUCE_STAIRS) == 3 && stock.countItem(Items.GLASS_PANE) == 14
                && stock.countItem(Items.GLASS) == 0 && stock.countItem(Items.SPRUCE_LOG) == 23,
                "Missing panel cuts, pane batch or exact post stock");
        var door = origin.east(2);
        check(level.getBlockState(door.above()).is(Blocks.SPRUCE_DOOR) && !level.getBlockState(door).getValue(DoorBlock.OPEN),
                "Door test failed");
        for (var p : players.getPlayers()) {
            check(p.getInventory().countItem(Items.OAK_LOG) == 32 && p.getInventory().countItem(Items.OAK_FENCE) == 32,
                    "Spent substitute stock");
        }
        LoggerFactory.getLogger("olympus-test").info(
                "IMPORT_HOUSE ticks={} shortageHeld=true craftedStairs=8 craftedPanes=16 placements=76 palette={}", ticks, results);
        return true;
    }
}
