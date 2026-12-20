package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/** The chart shows timber due north. The only exit from the northbound mine climbs south. */
public final class WoodStairsProbe {
    private int tick, lowest = 0;
    private BlockPos start;
    private LiveSurface map;
    private Gather order;

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    public boolean tick(ServerPlayer player) {
        var p = (EntityPlayerMPFake) player;
        var level = p.level();
        check(++tick < 2000 && p.isAlive(), "Timber return from stair failed at " + p.position());
        if (tick == 1) {
            map = new LiveSurface(Path.of("."));
            var journal = new ProjectJournal(Path.of("stair", "project.json"));
            order = new Gather(new Claims(journal, map.groves), 1, null).forCrew();
            level.getServer().tickRateManager().setTickRate(70);
            start = p.blockPosition().above(16);
            for (int z = -12; z <= 6; z++) {
                var feet = start.offset(0, z, z);
                for (int y = -2; y <= 4; ++y) for (int x = -1; x <= 1; ++x) {
                    if (y < 0 || y == 4 || x != 0)
                        level.setBlock(feet.offset(x, y, 0), Blocks.STONE.defaultBlockState(), 2);
                }
            }
            for (var b : BlockPos.betweenClosed(start.offset(-6, 5, -22), start.offset(6, 5, 12))) {
                if (Math.abs(b.getX() - start.getX()) <= 1 && b.getZ() >= start.getZ() + 1
                        && b.getZ() <= start.getZ() + 6) continue;
                level.setBlock(b, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            }
            var root = start.offset(0, 6, -17);
            for (int i = 0; i < 4; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                level.setBlockAndUpdate(root.offset(dx, 4, dz), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            p.snapTo(Vec3.atBottomCenterOf(start), 180, 0);
            p.connection.resetPosition();
        }
        map.sample(level, new EntityPlayerMPFake[]{p}, level.getServer().getTickCount(), 2);
        if (tick < 110) return false;
        var outcome = order.tick(p);
        lowest = Math.min(lowest, p.getBlockY() - start.getY());
        check(lowest >= -2, "Searched down a mine for timber at " + p.position());
        check(outcome != Skill.Outcome.FAILED, "Crew order failed " + order.detail() + " at " + p.position());
        if (outcome != Skill.Outcome.SUCCESS) return false;
        order.stop(p);
        check(p.getInventory().countItem(Items.OAK_LOG) >= 1, "No log collected");
        check(p.getHealth() == 20 && p.getY() >= start.getY() + 6, "Didn't reach the grove safely");
        LoggerFactory.getLogger("olympus-test").info("WOOD_STAIRS lowest={} rise={} tick={}", lowest, p.getY() - start.getY(), tick);
        return true;
    }
}
