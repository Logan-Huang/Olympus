package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Short-lived, server-thread-only cause of loss. Never an authority to build or inspect unseen cells. */
public final class BlastDamage {
    private static final int LIFETIME = 12_000;
    private static final int LIMIT = 1024;
    private static final Map<ServerLevel, ProjectJournal> HOMES = new WeakHashMap<>();
    private static final Map<ServerLevel, LinkedHashMap<BlockPos, Loss>> EVENTS = new WeakHashMap<>();
    private record Loss(int tick, BlockState before) {}

    private BlastDamage() {}

    static void track(ServerLevel level, ProjectJournal journal) {
        HOMES.put(level, journal);
        EVENTS.remove(level);
    }

    /** Only the explosion callback may report damage. Neighbour updates and manual breaks do not. */
    public static void lost(ServerLevel level, BlockPos pos, BlockState before) {
        if (!level.getServer().isSameThread() || before.isAir()) return;
        var homes = HOMES.get(level);
        if (homes == null || !homes.reserved(pos.getX(), pos.getY(), pos.getZ())
                || !level.getBlockState(pos).isAir()) return;
        var events = EVENTS.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        events.putLast(pos.immutable(), new Loss(level.getServer().getTickCount(), before));
        if (events.size() > LIMIT) events.pollFirstEntry();
    }

    /** A creeper blast. Natural ground near home is also remembered as a crater to refill. */
    public static void lost(ServerLevel level, BlockPos pos, BlockState before, Vec3 center) {
        lost(level, pos, before);
        if (level.getServer().isSameThread() && !before.isAir() && level.getBlockState(pos).isAir())
            Craters.lost(level, pos, before, center);
    }

    /** A solid replacement retires a crater cell. Water, lava or fire flowing in does not. */
    public static void refilled(ServerLevel level, BlockPos pos, BlockState now) {
        if (!(now.getBlock() instanceof LiquidBlock) && !(now.getBlock() instanceof BaseFireBlock))
            Craters.repaired(level, pos);
    }

    /** Any replacement retires the record, including a player's deliberate alteration. */
    public static void repaired(ServerLevel level, BlockPos pos) {
        var events = EVENTS.get(level);
        if (events != null) events.remove(pos);
    }

    static boolean hit(ServerLevel level, BlockPos pos) {
        return before(level, pos) != null;
    }

    /** An in-progress wing has paid cells before it joins the completed settlement. */
    static ProjectJournal.Entry unfinished(ServerLevel level) {
        var homes = HOMES.get(level);
        var entry = homes == null ? null : homes.latest();
        return entry != null && !entry.state().equals("built") ? entry : null;
    }

    static BlockState before(ServerLevel level, BlockPos pos) {
        var events = EVENTS.get(level);
        if (events == null) return null;
        var lost = events.get(pos);
        if (lost == null) return null;
        if (level.getServer().getTickCount() - lost.tick() < LIFETIME) return lost.before();
        events.remove(pos);
        return null;
    }

    static boolean matches(ServerLevel level, BlockPos pos, String item) {
        var state = before(level, pos);
        return state != null && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(item);
    }

    static List<BlockPos> nearby(ServerLevel level, BlockPos here) {
        var events = EVENTS.get(level);
        if (events == null) return List.of();
        int now = level.getServer().getTickCount();
        while (!events.isEmpty() && now - events.firstEntry().getValue().tick() >= LIFETIME) events.pollFirstEntry();
        return events.keySet().stream().filter(pos -> pos.closerThan(here, 20)).toList();
    }
}
