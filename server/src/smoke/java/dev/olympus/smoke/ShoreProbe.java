package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** A small island with one diagonal, raised piece of dry ground. No movement assistance. */
final class ShoreProbe {
    private final boolean steep = Boolean.getBoolean("olympus.test.steepBank");
    private int ticks;
    private boolean second;
    private int settle;
    private BlockPos start;
    private double peak;

    boolean tick(ServerPlayer atlas, Consumer<String> command) {
        var level = atlas.level();
        if (++ticks == 1) {
            level.getServer().tickRateManager().setTickRate(55);
            start = atlas.blockPosition();
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                if (x == 0 && z == 0) continue;
                level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.WATER.defaultBlockState());
            }
            level.setBlockAndUpdate(start.offset(-1, -1, 1), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(start.offset(-1, 0, 1), Blocks.GRASS_BLOCK.defaultBlockState());
            if (steep) for (int y = -1; y <= 3; y++)
                level.setBlockAndUpdate(start.offset(-1, y, 0), Blocks.DIRT.defaultBlockState());
            command.accept("gather Atlas 1");
        }
        if (settle > 0 && --settle == 0) command.accept("gather Atlas 1");
        check(ticks < (second ? 330 : 160) && !atlas.isInLiquid() && atlas.getHealth() == atlas.getMaxHealth(),
                "Stranded or hurt at " + atlas.position() + " after " + ticks);
        peak = Math.max(peak, atlas.getY() - start.getY());
        var goal = start.offset(-1, 1, 1);
        if (!atlas.onGround() || !atlas.blockPosition().equals(goal)
                || atlas.position().distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(goal)) > 0.16)
            return false;
        check(peak > 1.1, "Missing jump arc");
        int sources = 0;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++)
            if (level.getFluidState(start.offset(x, -1, z)).isSource()) sources++;
        check(sources == (second ? 45 : steep ? 46 : 47), "Water cells changed");
        LoggerFactory.getLogger("olympus-test").info("SHORE peak={} sources={} ticks={} stepped={}", peak, sources, ticks, second);
        if (!steep || second) return true;
        // Separate launch on the same disposable island, beside a two-high bank and a north bluff.
        command.accept("mode Atlas manual");
        for (int y = 2; y <= 3; y++) level.setBlockAndUpdate(start.offset(-1, y, 0), Blocks.AIR.defaultBlockState());
        for (int y = -1; y <= 3; y++) level.setBlockAndUpdate(start.offset(0, y, -1), Blocks.STONE.defaultBlockState());
        atlas.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(start).add(0.045, 0, 0.088));
        atlas.connection.resetPosition();
        second = true;
        peak = 0;
        settle = 12;
        return false;
    }
}
