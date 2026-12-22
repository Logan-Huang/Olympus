package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.DoorBlock;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Test-only. Every stretch of more than twenty seconds that a player spent on the same six columns, with what it was doing
 * and how much ground can be reached from there on foot. It reads the true terrain, which the shipped skills never do.
 */
final class PatchWatch {
    static final int LONG = 400, COLUMNS = 6, OPEN = 60;

    private static final class Stay {
        final Set<Long> columns = new HashSet<>();
        final Map<String, Integer> jobs = new HashMap<>();
        BlockPos at;
        int since, reach = OPEN, last;
    }

    private final Map<String, Stay> stays = new HashMap<>();
    private int episodes, longTicks, pocketTicks;

    void tick(String name, ServerPlayer p, String job, int tick) {
        var stay = stays.get(name);
        long column = ((long) p.getBlockX() << 32) | (p.getBlockZ() & 0xffffffffL);
        if (stay == null || !stay.columns.contains(column) && stay.columns.size() >= COLUMNS) {
            close(name);
            stays.put(name, stay = new Stay());
            stay.since = tick;
        }
        stay.columns.add(column);
        stay.at = p.blockPosition().immutable();
        stay.last = tick;
        stay.jobs.merge(job.replaceAll("-?\\d+", "n"), 1, Integer::sum);
        if ((tick - stay.since) % 100 == 99 && p.onGround()) stay.reach = Math.min(stay.reach, reach(p.level(), p.blockPosition(), OPEN));
    }

    private void close(String name) {
        var stay = stays.remove(name);
        if (stay == null || stay.last - stay.since < LONG) return;
        int length = stay.last - stay.since;
        episodes++;
        longTicks += length;
        if (stay.reach < 12) pocketTicks += length;
        var jobs = new StringBuilder();
        stay.jobs.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3)
                .forEach(e -> jobs.append(e.getValue()).append(' ').append(e.getKey()).append(" | "));
        LoggerFactory.getLogger("olympus-test").info("PATCH agent={} from={} ticks={} at={} columns={} reach={} jobs={}", name, stay.since,
                length, stay.at.toShortString(), stay.columns.size(), stay.reach, jobs);
    }

    void report(int agents, int ticks) {
        for (var name : Set.copyOf(stays.keySet())) close(name);
        LoggerFactory.getLogger("olympus-test").info("PATCH_SUMMARY agents={} ticks={} episodes={} longTicks={} pocketTicks={}", agents, ticks, episodes, longTicks, pocketTicks);
    }

    /** Columns a player on foot can get to from here without breaking or placing anything, counted up to a limit. */
    static int reach(ServerLevel level, BlockPos from, int limit) {
        var seen = new HashSet<Long>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(from);
        seen.add(column(from));
        while (!queue.isEmpty() && seen.size() < limit) {
            var feet = queue.remove();
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = feet.relative(side);
                if (seen.contains(column(next))) continue;
                for (int dy : new int[]{0, 1, -1, -2, -3}) {
                    var to = next.above(dy);
                    if (!stands(level, to) || dy == 1 && !open(level, feet.above(2))) continue;
                    boolean clear = true;
                    for (int y = to.getY() + 2; y <= feet.getY() + 1; y++) clear &= open(level, to.atY(y));
                    if (!clear) continue;
                    seen.add(column(to));
                    queue.add(to);
                    break;
                }
            }
        }
        return seen.size();
    }

    private static long column(BlockPos pos) { return ((long) pos.getX() << 32) | (pos.getZ() & 0xffffffffL); }

    private static boolean stands(ServerLevel level, BlockPos feet) {
        var under = level.getBlockState(feet.below()).getCollisionShape(level, feet.below());
        return open(level, feet) && open(level, feet.above()) && !under.isEmpty() && under.max(Direction.Axis.Y) <= 1.01;
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() || state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.OPEN);
    }
}
