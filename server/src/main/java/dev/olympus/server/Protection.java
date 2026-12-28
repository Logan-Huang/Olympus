package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

final class Protection {
    private static List<ProtectedArea> areas = List.of();

    private Protection() {}

    static void configure(List<ProtectedArea> regions) {
        areas = List.copyOf(regions);
    }

    static List<ProtectedArea> areas() { return areas; }

    static boolean blocked(ServerLevel level, BlockPos pos) {
        // Asked for every cell of every way. The name of the world is put together anew each time, and hardly any cell is in one of the areas.
        for (var area : areas) {
            if (area.holds(pos.getX(), pos.getY(), pos.getZ()) && area.dimension().equals(level.dimension().identifier().toString())) return true;
        }
        return false;
    }

    // Loose items are picked up by walking over them. Vanilla spawn protection
    // restricts block interactions. Our own protected areas still forbid entry.
    static boolean canWalk(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.isLoaded(pos) && !blocked(level, pos);
    }

    static boolean permits(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        return canWalk(player, pos) && !level.getServer().isUnderSpawnProtection(level, pos, player)
                && level.mayInteract(player, pos) && player.mayInteract(level, pos)
                && !player.blockActionRestricted(level, pos, player.gameMode());
    }

    /** Reject a new commission before reserving the yard or interrupting anyone.
     * These bounds checks work for distant sites without reading or loading terrain. */
    static void requireSite(ServerLevel level, ServerPlayer builder, BlockPos origin, BlockPos far) {
        if (!level.isInWorldBounds(origin) || !level.isInWorldBounds(far)
                || !level.getWorldBorder().isWithinBounds(origin) || !level.getWorldBorder().isWithinBounds(far))
            throw new IllegalStateException("The build extends outside the world");
        var dimension = level.dimension().identifier().toString();
        for (var area : areas) {
            if (area.intersects(dimension, origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()))
                throw new IllegalStateException("The build overlaps a protected area. Choose another site.");
        }
        // The closest column to spawn is protected iff any column is protected.
        // Ask vanilla so the actual dimension, radius, operator and server rules apply.
        var spawn = level.getRespawnData().pos();
        var nearest = new BlockPos(Math.clamp(spawn.getX(), origin.getX(), far.getX()), origin.getY(),
                Math.clamp(spawn.getZ(), origin.getZ(), far.getZ()));
        if (level.getServer().isUnderSpawnProtection(level, nearest, builder))
            throw new IllegalStateException("The build overlaps spawn protection at " + nearest.toShortString()
                    + ". Choose another site.");
        for (var corner : List.of(origin, far))
            if (builder.level() == level && level.isLoaded(corner) && !permits(builder, corner))
                throw new IllegalStateException("The crew cannot build at " + corner.toShortString());
    }
}
