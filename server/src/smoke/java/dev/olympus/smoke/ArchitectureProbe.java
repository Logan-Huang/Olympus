package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** The fixture supplies terrain and trees. All timber, crafting, roof access and grading are survival actions. */
final class ArchitectureProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private record Profile(String style, int side, int placements, int windows, int posts, int upper,
                           int stairs, int caps) {
        static Profile selected() {
            String style = Boolean.getBoolean("olympus.test.watchtower")
                    ? "watchtower" : System.getProperty("olympus.test.houseStyle", "medieval");
            // The property can select a fixture. Keep the command text restricted to known literals.
            return switch (style) {
                case "medieval" -> new Profile("medieval", 5, 77, 4, 20, 20, 10, 5);
                case "nordic" -> new Profile("nordic", 7, 182, 11, 31, 110, 28, 19);
                case "rustic" -> new Profile("rustic", 7, 182, 11, 23, 110, 28, 19);
                case "japanese" -> new Profile("japanese", 7, 182, 11, 31, 110, 24, 23);
                case "modern" -> new Profile("modern", 7, 107, 12, 24, 35, 0, 0);
                case "greek" -> new Profile("greek", 7, 182, 11, 33, 110, 18, 29);
                case "gothic" -> new Profile("gothic", 7, 182, 11, 31, 110, 28, 19);
                case "fantasy" -> new Profile("fantasy", 7, 182, 13, 27, 110, 28, 19);
                case "watchtower" -> new Profile("watchtower", 7, 119, 10, 24, 20, 0, 0);
                default -> throw new IllegalArgumentException("Unknown test house");
            };
        }
    }

    private final int[] starts = {0, -8, 8};
    private final Profile profile = Profile.selected();
    private final boolean tower = profile.style().equals("watchtower");
    private final boolean woodTrim = Boolean.getBoolean("olympus.test.woodTrim") && profile.side() == 5;
    private final boolean blockedYard = Boolean.getBoolean("olympus.test.blockedYard") && profile.side() == 5;
    private boolean climbed;
    private int doorTicks;
    private boolean resumed;
    private int next;
    private int ticks;
    private BlockPos pit;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        var players = server.getPlayerList();
        if (next < CREW.size()) {
            if (next != players.getPlayerCount()) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(starts[next], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(next++));
            return false;
        }
        if (players.getPlayerCount() != 3 || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        if (++ticks == 1) {
            if (Boolean.getBoolean("olympus.test.fastProbe")) server.tickRateManager().setTickRate(100);
            if (profile.style().equals("japanese"))
                dev.olympus.server.SiteNotesProbe.checkMarker(players.getPlayerByName("AI.Atlas"));
            for (var name : CREW) {
                var player = players.getPlayerByName("AI." + name);
                check(player.getInventory().isEmpty(), "Expected an empty builder");
                forest(level, player.blockPosition());
            }
            pit = players.getPlayerByName("AI.Atlas").blockPosition().south().below();
            level.setBlockAndUpdate(pit, Blocks.AIR.defaultBlockState());
            if (blockedYard) {
                level.setBlockAndUpdate(pit.east(), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(pit.west(), Blocks.AIR.defaultBlockState());
            } else if (profile.side() == 5) {
                // A direct click into the side of either tuft would turn the structural post sideways.
                level.setBlockAndUpdate(pit.above().east(), Blocks.SHORT_GRASS.defaultBlockState());
                level.setBlockAndUpdate(pit.above().west(), Blocks.LEAF_LITTER.defaultBlockState());
            }
            if (Boolean.getBoolean("olympus.test.settlement") && profile.side() == 5) {
                command.accept("expand 1");
                command.accept("group mode civilization");
            } else {
                command.accept("house " + profile.style() + " " + profile.side() + " " + profile.side()
                        + " local -1");
                command.accept("project");
                command.accept("build Atlas Hermes Athena");
            }
        }
        if (tower) {
            var roofer = players.getPlayerByName("AI.Athena");
            if (roofer.onClimbable() && roofer.getY() > pit.getY() + 2) climbed = true;
        }
        if (blockedYard && ticks == 300) {
            // Block the preferred approach after the survey, while all three are out collecting wood.
            var barrier = pit.above().north(3);
            check(players.getPlayers().stream().noneMatch(p -> p.getBoundingBox().intersects(
                    new net.minecraft.world.phys.AABB(barrier).expandTowards(0, 1, 0))), "Builder in aisle");
            level.setBlockAndUpdate(barrier, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(barrier.above(), Blocks.STONE.defaultBlockState());
        }
        if (Boolean.getBoolean("olympus.test.entranceReturn")) {
            check(profile.style().equals("rustic"), "Return needs the compact rustic house");
            if (level.getBlockState(pit.above()).is(net.minecraft.tags.BlockTags.DOORS)) {
                if (++doorTicks == 6) command.accept("stop Hermes");
                if (doorTicks == 36) {
                    command.accept("resume Hermes");
                    // The server checks the five verified cells. The snapshot may still be in flight.
                    command.accept("gallery Atlas 5");
                    resumed = true;
                }
                if (doorTicks < 65) return false;
            }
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
        check(!Boolean.getBoolean("olympus.test.entranceReturn") || resumed, "Door return was not exercised");
        check(frame.get("expansion").getAsInt() == 0 && frame.getAsJsonArray("buildings").size() == 1,
                "Lost settlement receipt or repeated job");
        check(project.getAsJsonArray("placedIndices").size() == project.get("total").getAsInt(), "Missing receipts");
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        int windows = 0, posts = 0, roof = 0, foundations = 0, placements = 0, stairs = 0, caps = 0, rungs = 0;
        int accents = 0;
        for (var cell : project.getAsJsonArray("blocks")) {
            var b = cell.getAsJsonObject();
            var pos = origin.offset(b.get("x").getAsInt(), b.get("y").getAsInt(), b.get("z").getAsInt());
            var state = level.getBlockState(pos);
            var actual = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            check(actual.equals(b.get("item").getAsString()), "Wrong block at " + pos);
            String role = b.get("role").getAsString();
            if (actual.endsWith("_fence") && role.equals("window")) windows++;
            if (woodTrim && b.get("x").getAsInt() < 2) {
                if (role.equals("trim") && state.is(Blocks.BIRCH_PLANKS)) accents++;
                if (role.equals("wall")) check(state.is(Blocks.OAK_PLANKS), "Broke a continuous oak panel");
            }
            if (state.is(Blocks.LADDER)) {
                check(state.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.SOUTH, "Unbacked ladder");
                rungs++;
            }
            if (state.is(Blocks.OAK_LOG) || state.is(Blocks.BIRCH_LOG)) {
                check(state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y, "Post should be vertical");
                posts++;
            }
            if (state.is(Blocks.OAK_STAIRS) || state.is(Blocks.BIRCH_STAIRS)) {
                var inward = pos.getX() < pit.getX() ? Direction.EAST : Direction.WEST;
                check(state.getValue(BlockStateProperties.HORIZONTAL_FACING) == inward
                        && state.getValue(BlockStateProperties.HALF) == Half.BOTTOM, "Reversed pitch");
                stairs++;
            }
            if (state.is(Blocks.OAK_SLAB) || state.is(Blocks.BIRCH_SLAB)) {
                check(state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM, "Wrong ridge height");
                caps++;
            }
            if (pos.getY() > origin.getY() + 2) roof++;
            if (pos.getY() == pit.getY() && state.is(Blocks.OAK_PLANKS)) foundations++;
            placements++;
        }
        int extra = blockedYard ? 2 : 0;
        check(placements == profile.placements() + extra && windows == profile.windows() && posts == profile.posts()
                && roof == profile.upper() && foundations == 1 + extra && stairs == profile.stairs() && caps == profile.caps(),
                "Incomplete " + profile.style() + " features");
        check(level.getBlockState(pit).is(Blocks.OAK_PLANKS), "Missing entrance support");
        if (blockedYard) {
            check(level.getBlockState(pit.east()).is(Blocks.OAK_PLANKS)
                    && level.getBlockState(pit.west()).is(Blocks.OAK_PLANKS), "Unfilled entry trench");
            check(level.getBlockState(pit.above().north(3)).is(Blocks.STONE)
                    && level.getBlockState(pit.above(2).north(3)).is(Blocks.STONE), "Workyard obstruction damaged");
        }
        if (tower) {
            check(rungs == 3 && climbed, "Incomplete tower or ladder climb");
            check(level.getBlockState(origin.offset(3, 3, 3)).isAir()
                    && level.getBlockState(origin.offset(3, 4, 3)).isAir()
                    && level.getBlockState(origin.offset(3, 5, 3)).is(Blocks.OAK_PLANKS), "Blocked lookout");
        }
        if (!tower && profile.side() == 7) {
            for (int x = 1; x <= 5; x++) for (int z = 1; z <= 5; z++) {
                var deck = origin.offset(x, 3, z);
                check(level.getBlockState(deck.below()).isAir() && level.getBlockState(deck).isCollisionShapeFullBlock(level, deck),
                        "Low or missing ceiling at " + deck);
            }
        }
        if (woodTrim) check(accents == 5, "Expected a continuous birch fascia on the left wing");
        var door = origin.east(profile.side() / 2);
        check(level.getBlockState(door.north(3).west(2)).is(Blocks.CRAFTING_TABLE), "Missing workbench");
        check(level.getBlockState(door).is(Blocks.OAK_DOOR) && level.getBlockState(door.above()).is(Blocks.OAK_DOOR)
                && !level.getBlockState(door).getValue(DoorBlock.OPEN), "Expected closed two-block door");
        for (var worker : players.getPlayers()) {
            check(worker.onGround() && worker.getY() == origin.getY() && worker.getHealth() == worker.getMaxHealth(),
                    "Builder did not return safely from the roof");
        }
        LoggerFactory.getLogger("olympus-test").info(
                "HOUSE emptyStart=true ticks={} placements={} foundations={} windows={} posts={} raisedRoof={} stairs={} caps={} ladder={} climbed={} accents={} style={} origin={}",
                ticks, placements, foundations, windows, posts, roof, stairs, caps, rungs, climbed, accents, profile.style(), origin);
        return true;
    }

    private void forest(ServerLevel level, BlockPos pos) {
        for (int i = 0; i < (profile.side() == 7 ? 10 : 7); ++i) {
            var base = pos.offset(i % 2 == 0 ? 0 : 3, 0, -5 - 3 * i);
            boolean orchard = woodTrim && pos.getX() == starts[1];
            boolean birch = orchard && i >= 2;
            int height = orchard && i < 2 ? 3 : 4;
            for (int y = 0; y < height; y++) {
                level.setBlockAndUpdate(base.above(y), (birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG).defaultBlockState());
            }
            level.setBlockAndUpdate(base.above(height), (birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES).defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1));
        }
    }
}
