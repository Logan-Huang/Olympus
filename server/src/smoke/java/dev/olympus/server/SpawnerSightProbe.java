package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Isolated phase 161 variant. No calls to the production observer from this fixture. */
final class SpawnerSightProbe {
    private static final BlockPos BASE = new BlockPos(24, -30, 24);
    private static final BlockPos EDGE = BASE.east(32);
    private static final BlockPos FAR = BASE.west(33).above();
    private static final BlockPos ANGLED = BASE.offset(9, 0, 5);
    private static final BlockPos TRIAL = BASE.south(16);
    private static final BlockPos HIDDEN = BASE.north(8);
    private static final String DIMENSION = "minecraft:overworld";
    private int ticks;
    private int opened;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var player = server.getPlayerList().getPlayerByName("AI.Atlas");
        check(player != null && player.isAlive(), "Atlas unavailable");
        var level = server.overworld();
        var known = KnownSpawners.of(server);
        if (++ticks == 1) {
            command.accept("stop Atlas");
            server.tickRateManager().setTickRate(60);
            level.getGameRules().set(GameRules.SPAWNER_BLOCKS_WORK, false, server);
        }
        if (ticks == 10) {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                level.setBlock(BASE.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            player.snapTo(Vec3.atBottomCenterOf(BASE), 90, 0);
            player.connection.resetPosition();
            for (var pos : new BlockPos[]{EDGE, FAR, ANGLED, HIDDEN}) {
                level.setBlock(pos, Blocks.SPAWNER.defaultBlockState(), Block.UPDATE_ALL);
                ((SpawnerBlockEntity) level.getBlockEntity(pos)).setEntityId(EntityTypes.SKELETON, RandomSource.create(7));
            }
            level.setBlock(TRIAL, Blocks.TRIAL_SPAWNER.defaultBlockState(), Block.UPDATE_ALL);
            wall(level, Blocks.STONE);
        }
        if (ticks <= 90) {
            check(known.all().isEmpty(), "Paused observer discovered a cage");
            if (ticks == 90) command.accept("resume Atlas");
            return false;
        }
        check(known.at(DIMENSION, FAR) == null, "Marked out-of-range spawner");
        if (opened == 0) {
            check(known.at(DIMENSION, HIDDEN) == null, "Marked spawner through a wall");
            if (ticks < 180) return false;
            for (var pos : new BlockPos[]{EDGE, ANGLED, TRIAL}) {
                var sight = known.at(DIMENSION, pos);
                check(sight != null && sight.witness().equals("Atlas")
                        && sight.mob().equals(pos.equals(TRIAL) ? "trial" : "skeleton"), "Missing sighting at " + pos);
            }
            check(known.all().size() == 3, "Duplicate pin");
            var live = Path.of("olympus-live.json");
            check(ticks < 600, "No map frame with trial and ordinary spawners");
            if (!Files.isRegularFile(live)) return false;
            String frame = Files.readString(live);
            if (!frame.contains("\"mob\":\"trial\"") || !frame.contains("\"mob\":\"skeleton\"")) return false;
            Files.writeString(Path.of("spawner-live.json"), frame);
            wall(level, Blocks.AIR);
            level.setBlock(ANGLED, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            opened = ticks;
            return false;
        }
        if (ticks - opened < 80) return false;
        check(known.at(DIMENSION, HIDDEN) != null, "Missed cage after the wall opened");
        check(known.at(DIMENSION, ANGLED) == null && known.all().size() == 3, "Did not forget visibly broken cage");
        Olympus.LOG.info("SPAWNER SIGHT paused=clear range=32 far=absent occlusion=passed broken=forgotten markers={}", known.all());
        return true;
    }

    private static void wall(ServerLevel level, Block block) {
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 2; y++)
            level.setBlock(BASE.offset(x, y, -4), block.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
