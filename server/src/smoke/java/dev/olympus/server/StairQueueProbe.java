package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** A three-player queue less than ten blocks below home, plus a blocked turn on a saved trip. */
final class StairQueueProbe {
    private static final BlockPos TURN = new BlockPos(38, 76, 67);
    private static final BlockPos SIDE = new BlockPos(39, 77, 67);
    private static final BlockPos LANDING = new BlockPos(39, 78, 66);
    private static final BlockPos GRAVEL = new BlockPos(46, 95, 42);
    private static final boolean CROWDED = Boolean.getBoolean("olympus.test.rushHour");
    private static final List<String> CREW = CROWDED
            ? List.of("Atlas", "Athena", "Apollo", "Hades", "Daedalus", "Artemis", "Hermes", "Hestia", "Poseidon")
            : List.of("Atlas", "Athena", "Apollo", "Hades", "Daedalus", "Artemis");
    private final int[] peak = CROWDED ? new int[]{86, 85, 84} : new int[]{92, 90, 89};
    private final java.util.Set<String> clearedLane = new java.util.HashSet<>();
    private int ticks;
    private boolean invited, deployed, bent, turned, cleared, released, delivered, minerOut;

    void prepare(MinecraftServer server) {
        var notes = new FieldNotes(1, List.of(new FieldNotes.Point(39, 78, 66), new FieldNotes.Point(38, 77, 66)),
                List.of(), 0, true, 0, null, 0, List.of());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-field-notes.json"),
                    new Gson().toJson(Map.of(new Agent("Hades", "Hades").id(), notes)), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void prepare(MinecraftServer server, List<ServerPlayer> players) {
        server.tickRateManager().setTickRate(80);
        var level = server.overworld();
        for (int x = -14; x <= 43; x++) for (int z = 12; z <= 70; z++)
            level.setBlock(new BlockPos(x, LoadedReturnProbe.surface(x) - 1, z), Blocks.STONE.defaultBlockState(), 2);
        var stairs = new ArrayList<BlockPos>();
        for (int y = 84; y <= 99; y++) stairs.add(new BlockPos(y - 61, y, 42));
        if (CROWDED) {
            for (int x = 26; x <= 38; x++) stairs.add(new BlockPos(x, x + 61, 43));
            for (int x = 39; x <= 42; x++) stairs.add(new BlockPos(x, 77, 68));
            stairs.add(new BlockPos(38, 76, 68));
        }
        stairs.addAll(List.of(TURN, SIDE, LANDING));
        for (int y = 79; y <= 99; y++) stairs.add(new BlockPos(39, y, 144 - y));
        for (int y = 95; y <= 99; y++) stairs.add(new BlockPos(y - 49, y, 42));
        LoadedReturnProbe.carve(level, stairs);
        level.setBlockAndUpdate(GRAVEL.above(2), Blocks.GRAVEL.defaultBlockState());
        if (CROWDED) {
            level.setBlock(new BlockPos(38, 75, 68), Blocks.COBBLESTONE.defaultBlockState(), 2);
            level.setBlock(new BlockPos(24, 88, 42), Blocks.COAL_ORE.defaultBlockState(), 2);
            level.setBlock(new BlockPos(25, 89, 42), Blocks.COBBLESTONE.defaultBlockState(), 2);
            // A lit passage should support normal climbs without removing torches.
            level.setBlock(SIDE.above(), Blocks.WALL_TORCH.defaultBlockState().setValue(
                    net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,
                    net.minecraft.core.Direction.WEST), 2);
        }
        for (int i = 0; i < players.size(); i++) {
            var player = players.get(i);
            player.snapTo(CROWDED ? switch (i) {
                case 0 -> new Vec3(25.35, 86, 42.5);
                case 1 -> new Vec3(24.38, 85, 42.5);
                case 2 -> new Vec3(23.44, 84, 42.5);
                case 3 -> new Vec3(38.5, 76, 67.49);
                case 4 -> new Vec3(38.93, 77, 68.5);
                case 6 -> new Vec3(30.38, 91, 42.5);
                case 7 -> new Vec3(30.5, 91, 43.56);
                case 8 -> new Vec3(39.51, 77, 67.65);
                default -> Vec3.atBottomCenterOf(GRAVEL);
            } : switch (i) {
                case 0 -> new Vec3(31.5, 92, 42.5);
                case 1 -> new Vec3(29.5, 90, 42.5);
                case 2 -> new Vec3(27.78, 89, 42.5); // heels on x28, centre over the lower tread
                case 3 -> Vec3.atBottomCenterOf(TURN);
                case 4 -> Vec3.atBottomCenterOf(SIDE);
                default -> Vec3.atBottomCenterOf(GRAVEL);
            });
            player.connection.resetPosition();
            if (i == 0) player.getInventory().setItem(0, new ItemStack(Items.OAK_LOG, 12));
            if (i == 3) player.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
        }
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            for (var alias : CREW.subList(1, CREW.size())) command.accept("spawn " + alias);
        }
        var players = CREW.stream().map(a -> server.getPlayerList().getPlayerByName("AI." + a)).toList();
        if (players.stream().anyMatch(java.util.Objects::isNull)) return false;
        if (++ticks == 1) prepare(server, players);
        if (ticks < 20) return false;
        if (!deployed) {
            // The far chunk can enter entity ticking later than the start
            // platform. Wait for the fall itself before releasing the crew.
            if (!server.overworld().getBlockState(GRAVEL).is(Blocks.GRAVEL) && ticks < 100) return false;
            for (var player : players.subList(0, 3)) {
                if (!CaveAscent.minePassage((EntityPlayerMPFake) player)) throw new AssertionError("Missing enclosed stair");
            }
            var lead = (EntityPlayerMPFake) players.get(CROWDED ? 6 : 0);
            var lower = new NavigationRoute.Cell(lead.getBlockX() - 1, 42);
            if (!new NavigationTerrain(lead, true).at(lower).level(lead.getY() - 1)
                    || new NavigationTerrain(lead, true).surfaceTrip().at(lower).usable())
                throw new AssertionError("Surface work can descend the mine");
            var buried = (EntityPlayerMPFake) players.get(5);
            if (!server.overworld().getBlockState(GRAVEL).is(Blocks.GRAVEL) || !buried.blockPosition().equals(GRAVEL)
                    || !CaveAscent.underBank(buried)) throw new AssertionError("Falling gravel failed to cover feet at "
                    + buried.blockPosition() + " block=" + server.overworld().getBlockState(GRAVEL));
            deployed = true;
            for (var alias : CREW) command.accept("mode " + alias + " civilization");
        }
        if (ticks > (CROWDED ? 1200 : 750))
            throw new AssertionError("Blocked staircase " + players.stream().map(ServerPlayer::blockPosition).toList());
        if (CROWDED) {
            for (int i = 6; i < CREW.size(); i++) {
                var agent = players.get(i);
                if (agent.onGround() && agent.getBlockY() >= 99) clearedLane.add(CREW.get(i));
            }
            if (ticks % 100 == 0)
                Olympus.LOG.info("STAIR_CROWD positions={}", players.stream().map(ServerPlayer::blockPosition).toList());
        }
        var buried = players.get(5);
        if (buried.onGround() && buried.getBlockY() >= 99 && !released) {
            if (!server.overworld().getBlockState(GRAVEL).isAir()
                    || !server.overworld().getBlockState(GRAVEL.below()).is(Blocks.STONE)
                    || buried.getInventory().countItem(Items.GRAVEL) + buried.getInventory().countItem(Items.FLINT) != 1)
                throw new AssertionError("Lost footing or the gravel drop, target=" + server.overworld().getBlockState(GRAVEL)
                        + " base=" + server.overworld().getBlockState(GRAVEL.below())
                        + " gravel=" + buried.getInventory().countItem(Items.GRAVEL)
                        + " flint=" + buried.getInventory().countItem(Items.FLINT));
            released = true;
            command.accept("mode Artemis manual");
        }
        var escort = players.get(4);
        if (escort.onGround() && escort.getBlockY() >= 99 && !cleared) {
            cleared = true;
            command.accept("mode Daedalus manual");
        }
        var miner = players.get(3);
        if (miner.onGround() && !turned) {
            bent |= miner.blockPosition().equals(SIDE);
            if (miner.blockPosition().equals(LANDING)) {
                if (!bent) throw new AssertionError("Skipped the observed alternative");
                turned = true;
                if (!CROWDED) command.accept("mode Hades manual");
            }
        }
        if (CROWDED) {
            // Let the miner clear the turn for the next arrival. Freeze the
            // inventory only once the owner reaches the surface, past the lip.
            if (turned && !minerOut && miner.onGround() && miner.getBlockY() >= 99) {
                minerOut = true;
                command.accept("mode Hades manual");
            }
            var carrier = players.getFirst();
            if (!delivered && peak[0] >= 99 && carrier.onGround() && carrier.getBlockX() < 30) {
                delivered = true;
                command.accept("mode Atlas manual");
            }
        }
        if (players.stream().anyMatch(p -> !p.isAlive() || p.getHealth() < 20)
                || players.getFirst().getInventory().countItem(Items.OAK_LOG) != 12
                || !miner.getInventory().getItem(0).is(Items.STONE_PICKAXE)
                || miner.getInventory().getItem(0).getDamageValue() != 0)
            throw new AssertionError("Damage or lost goods");
        for (int i = 0; i < 3; i++) {
            var p = players.get(i);
            if (!p.onGround() || peak[i] >= 99) continue;
            if (p.getBlockY() < peak[i]) throw new AssertionError("Backtracked into the mine at " + p.blockPosition());
            peak[i] = Math.max(peak[i], p.getBlockY());
        }
        if (!turned || !cleared || !released || peak[2] < 99 || peak[1] < 99 || peak[0] < 99) return false;
        if (CROWDED && (clearedLane.size() < 3 || !minerOut || !delivered)) return false;
        if (CROWDED && !server.overworld().getBlockState(SIDE.above()).is(Blocks.WALL_TORCH))
            throw new AssertionError("Damaged the stair light");
        Olympus.LOG.info("STAIR_QUEUE ticks={} surfaced={} savedTurn=true edgeRecovered=true gravelReleased=true loss=0",
                ticks, CROWDED ? 9 : 5);
        return true;
    }
}
