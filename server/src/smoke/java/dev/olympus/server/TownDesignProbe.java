package dev.olympus.server;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Disposable flat world. No design, build or expand command. Inspect both houses against server blocks. */
public final class TownDesignProbe {
    private static final List<String> CREW = List.of("Atlas", "Athena", "Apollo", "Demeter", "Persephone", "Hermes");
    private static final int[] START = {0, -8, 8, -12, 12, 16};
    private int joins, ticks;
    private final boolean desert = "desert".equals(System.getProperty("olympus.test.galleryStyle"));
    private int peak;
    private ProjectJournal.Entry first;

    // Both ServerScenario and ClearingProbe construct a gallery probe. Register the world fixture once.
    static {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            var id = server.getWorldPath(LevelResource.ROOT).resolve("olympus-world-id");
            try {
                Files.writeString(id, new UUID(0, 3).toString(), StandardOpenOption.CREATE_NEW);
            } catch (IOException ex) {
                throw new AssertionError("Expected a fresh test world", ex);
            }
        });
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var players = server.getPlayerList();
        var level = server.overworld();
        if (joins < CREW.size()) {
            if (players.getPlayerCount() != joins) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(START[joins], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(joins++));
            return false;
        }
        if (players.getPlayerCount() != CREW.size() || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround()))
            return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            if (desert) {
                for (int x = -48; x <= 48; x++) for (int z = -48; z <= 48; z++)
                    level.setBlockAndUpdate(new BlockPos(x, -61, z), Blocks.SAND.defaultBlockState());
                for (int z : new int[]{-40, 40}) for (int x = -16; x <= 16; x += 8) {
                    var base = new BlockPos(x, -60, z);
                    for (int y = 0; y < 5; y++) level.setBlockAndUpdate(base.above(y), Blocks.BIRCH_LOG.defaultBlockState());
                    level.setBlockAndUpdate(base.above(5), Blocks.BIRCH_LEAVES.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1));
                }
                if (players.getPlayers().stream().anyMatch(p -> !p.getInventory().isEmpty())) throw new AssertionError("Expected empty packs");
                command.accept("group mode civilization");
                return false;
            }
            SiteNotesProbe.checkMarker(players.getPlayerByName("AI.Atlas"));
            for (var player : players.getPlayers()) {
                var bag = player.getInventory();
                if (!bag.isEmpty() || !bag.add(new ItemStack(Items.OAK_LOG, 64))
                        || !bag.add(new ItemStack(Items.OAK_LOG, 64)) || !bag.add(new ItemStack(Items.TORCH, 6))
                        || !bag.add(new ItemStack(Items.COOKED_BEEF, 16))) throw new AssertionError("Fixture stock");
            }
            command.accept("group mode civilization");
        }
        var built = StockProbe.tasks().settlement.completed();
        if (desert) {
            var tasks = StockProbe.tasks();
            var jobs = CREW.stream().map(n -> tasks.state(new Agent(n, n))).toList();
            int scouts = (int) jobs.stream().filter(s -> s.contains("scouting for house timber")).count();
            peak = Math.max(peak, scouts);
            if (ticks % 400 == 0) Olympus.LOG.info("DESERT_WORK tick={} jobs={}", ticks, jobs);
            if (peak > 2 || ticks > 16000) throw new AssertionError("Desert jobs " + jobs);
            if (built.isEmpty()) return false;
            var home = built.getFirst();
            long shell = home.cells().stream().filter(b -> b.item().equals("sandstone")).count();
            if (peak != 2 || shell != 95 || home.cells().size() != 96 || home.verified().size() != 96
                    || !home.state().equals("built")) throw new AssertionError("Shell " + shell + " peak " + peak);
            for (var b : home.cells()) {
                var at = new BlockPos(home.x()+b.x(), home.y()+b.y(), home.z()+b.z());
                if (!level.getBlockState(at).is(b.role() == Blueprint.Role.DOOR ? Blocks.BIRCH_DOOR : Blocks.SANDSTONE))
                    throw new AssertionError("Unpaid or wrong block " + at);
            }
            Olympus.LOG.info("DESERT_HOUSE ticks={} sandstone={} peakScouts={} receipts={}", ticks, shell, peak, home.verified().size());
            return true;
        }
        if (built.isEmpty()) return false;
        if (first == null) {
            first = built.getFirst();
            verify(server, first, 11);
            Olympus.LOG.info("TOWN_FIRST ticks={} receipts={}", ticks, first.verified().size());
        }
        if (built.size() < 2) return false;
        if (built.size() != 2 || !built.getLast().equals(first)) throw new AssertionError("Lost founding house");
        var marker = SiteNotesProbe.MARKER;
        if (!level.getBlockState(marker).is(Blocks.TORCH)
                || built.getFirst().covers(marker.getX(), marker.getY(), marker.getZ()))
            throw new AssertionError("House must leave the existing marker clear");
        verify(server, first, 11);
        verify(server, built.getFirst(), 7);
        Olympus.LOG.info("TOWN_PAIR ticks={} first={} second={}", ticks, first.verified().size(), built.getFirst().verified().size());
        return true;
    }

    private static void verify(MinecraftServer server, ProjectJournal.Entry e, int width) {
        if (!e.state().equals("built") || !e.name().equals("Japanese house") || e.cells().size() != e.verified().size()
                || Math.max(e.width(), e.depth()) != width || Math.min(e.width(), e.depth()) != 7)
            throw new AssertionError("Wrong commission " + e.name() + " " + e.width() + "x" + e.depth());
        var origin = new BlockPos(e.x(), e.y(), e.z());
        for (var b : e.cells()) {
            var at = origin.offset(b.x(), b.y(), b.z());
            var state = server.overworld().getBlockState(at);
            if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(b.item()))
                throw new AssertionError("Receipt mismatch at " + at);
        }
    }
}
