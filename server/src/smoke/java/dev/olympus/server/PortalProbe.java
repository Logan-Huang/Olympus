package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/** Fixture positions Atlas in front of a prepared pair, then observes two ordinary portal crossings. */
public final class PortalProbe {
    private static final BlockPos HOME = new BlockPos(40, -60, 40);
    private static final BlockPos AWAY = new BlockPos(5, 15, 5);
    private int ticks, outbound, inbound, startReturn;
    private boolean entered, reentered;
    private Object connection;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (p == null || !p.isAlive() || ++ticks > 900 || ticks > 300 && outbound == 0)
            throw new AssertionError("Portal trip stalled");
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            connection = p.connection;
            gate(server.overworld(), HOME);
            gate(server.getLevel(Level.NETHER), AWAY);
            p.snapTo(Vec3.atBottomCenterOf(HOME.north(5)), 0, 0);
            p.connection.resetPosition();
            return false;
        }
        if (p.connection != connection) throw new AssertionError("Connection changed");
        if (ticks == 25) command.accept("work Atlas nether");
        boolean nether = p.level().dimension() == Level.NETHER;
        boolean contact = p.getInBlockState().is(Blocks.NETHER_PORTAL);
        if (ticks % 90 == 0) LoggerFactory.getLogger("olympus-test").info(
                "PORTAL ticks={} at={} nether={} cooldown={} contact={}",
                ticks, p.position(), nether, p.getPortalCooldown(), contact);
        if (!nether && outbound == 0) entered |= contact;
        if (nether && outbound == 0) {
            if (!entered || p.blockPosition().distSqr(AWAY) > 9) throw new AssertionError("No outbound contact");
            outbound = ticks;
        }
        if (nether && startReturn == 0 && ticks > outbound + 25 && p.onGround() && !contact && !p.isOnPortalCooldown()) {
            command.accept("work Atlas overworld");
            startReturn = ticks;
        }
        if (nether && startReturn > 0) reentered |= contact;
        if (!nether && outbound > 0 && inbound == 0) {
            if (!reentered || p.blockPosition().distSqr(HOME) > 9) throw new AssertionError("No return contact");
            inbound = ticks;
        }
        if (inbound == 0 || contact || !p.onGround() || ticks <= inbound + 15) return false;
        LoggerFactory.getLogger("olympus-test").info("PORTAL outbound={} returnStarted={} inbound={} exits=true",
                outbound, startReturn, inbound);
        return true;
    }

    private static void gate(ServerLevel level, BlockPos foot) {
        if (level == null) throw new AssertionError("Missing dimension");
        level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
        for (int z = -5; z <= 4; z++) for (int x = -3; x <= 4; x++) for (int y = -1; y <= 4; y++) {
            var pos = foot.offset(x, y, z);
            var wall = level.dimension() == Level.NETHER && (y == 4 || x == -3 || x == 4 || z == -5 || z == 4);
            var state = y < 0 || wall
                    ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
            if (z == 0 && x >= -1 && x <= 2 && y <= 3) {
                state = x == -1 || x == 2 || y == -1 || y == 3 ? Blocks.OBSIDIAN.defaultBlockState()
                        : Blocks.AIR.defaultBlockState();
            }
            level.setBlock(pos, state, 2);
        }
        level.setBlockAndUpdate(foot, Blocks.FIRE.defaultBlockState());
        if (!level.getBlockState(foot).is(Blocks.NETHER_PORTAL)) throw new AssertionError("Portal did not ignite");
    }
}
