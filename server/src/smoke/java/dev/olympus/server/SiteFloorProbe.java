package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Phase 79. A loaded scout resumes the same walk after yielding well outside local navigation range. */
final class SiteFloorProbe {
    private static final BlockPos YARD = new BlockPos(24, 95, 74);
    private static final BlockPos FLOOR = YARD.north(60).above(12);
    private static final BlockPos WALL = YARD.north(20);
    private static final int LOGS = 56;
    private List<ProtectedArea> original;
    private Walk walk;
    private int pauses, pausedAt;
    private boolean detoured;

    boolean tick(MinecraftServer server, EntityPlayerMPFake p, Consumer<String> command, int ticks) {
        if (ticks == 1) command.accept("mode Ares manual");
        var level = server.overworld();
        var claims = StockProbe.tasks().claims();
        if (ticks == 20) {
            server.tickRateManager().setTickRate(90);
            strip(level, true);
            claims.reserveYard(new AABB(FLOOR).inflate(4, 0, 4));
            original = Protection.areas();
            var areas = new ArrayList<>(original);
            areas.add(new ProtectedArea(level.dimension().identifier().toString(), WALL.getX() - 1, WALL.getY(),
                    WALL.getZ(), WALL.getX() + 1, WALL.getY() + 2, WALL.getZ()));
            Protection.configure(areas);
            p.snapTo(Vec3.atBottomCenterOf(YARD));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.SPRUCE_LOG, LOGS));
        }
        if (ticks < 60) return false;
        var feet = p.blockPosition();
        var goal = FLOOR.above();
        if (walk == null) {
            if (!p.onGround() || !feet.equals(YARD) || !FLOOR.equals(claims.meetingPoint()))
                throw new AssertionError("Bad site floor start " + feet);
            walk = new Walk(goal, 4).timberReturn(feet, claims);
        }
        var pick = p.getInventory().getItem(0);
        if (p.getHealth() < 20 || p.isInLiquid() || feet.getY() < YARD.getY() || Protection.blocked(level, feet)
                || p.getInventory().countItem(Items.SPRUCE_LOG) != LOGS
                || !pick.is(Items.STONE_PICKAXE) || pick.getDamageValue() != 0)
            throw new AssertionError("Unsafe haul or changed supplies at " + feet);
        // Three interruptions would exhaust both local replans if the walk lost
        // its long-distance planner every time it gave up the movement keys.
        if (pauses < 3 && p.onGround() && feet.getZ() <= YARD.getZ() - 5 * (pauses + 1)) {
            if (feet.getZ() - goal.getZ() <= 32 || !walk.yieldForRetreat(p))
                throw new AssertionError("Did not interrupt the distant approach at " + feet);
            pauses++;
            pausedAt = ticks;
        }
        if (pauses > 0 && ticks - pausedAt < 10) return false;
        if (feet.getZ() == WALL.getZ() && Math.abs(feet.getX() - WALL.getX()) >= 2) detoured = true;
        var result = Solo.tick(walk, p);
        if (result == Skill.Outcome.RUNNING && ticks < 2500) return false;
        walk.stop(p);
        Protection.configure(original);
        claims.releaseYard();
        if (result != Skill.Outcome.SUCCESS || pauses != 3 || !detoured || !p.onGround()
                || feet.getY() != goal.getY() || p.position().distanceToSqr(Vec3.atBottomCenterOf(goal)) > 16
                || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS) != 0
                || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.OAK_PLANKS) != 0)
            throw new AssertionError("Site return " + result + " at " + feet + " pauses=" + pauses
                    + " detoured=" + detoured + " " + walk.detail());
        strip(level, false);
        Olympus.LOG.info("SITE_FLOOR tick={} pauses={} at={} logs={} hp={}", ticks, pauses, feet,
                p.getInventory().countItem(Items.SPRUCE_LOG), p.getHealth());
        return true;
    }

    /** Isolate the lane from the generated hillside. After the walk every tread and wall must still match. */
    private static void strip(ServerLevel level, boolean setup) {
        for (int d = -4; d <= 64; d++) {
            int rise = Math.clamp((d - 26) / 2, 0, 13);
            for (int x = -5; x <= 5; x++) for (int y = -1; y <= 5; y++) {
                var at = YARD.offset(x, rise + y, -d);
                var block = y == -1 || Math.abs(x) == 5 || d == -4 || d == 64 ? Blocks.STONE_BRICKS
                        : y == 5 ? Blocks.SEA_LANTERN
                        : at.getZ() == WALL.getZ() && Math.abs(x) <= 1 && y <= 2 ? Blocks.OAK_PLANKS : Blocks.AIR;
                if (setup) level.setBlock(at, block.defaultBlockState(), 2);
                else if (!level.getBlockState(at).is(block)) throw new AssertionError("Changed return lane at " + at);
            }
        }
    }
}
