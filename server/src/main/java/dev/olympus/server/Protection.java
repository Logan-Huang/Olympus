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
        if (areas.isEmpty()) return false;
        String dimension = level.dimension().identifier().toString();
        for (var area : areas) {
            if (area.contains(dimension, pos.getX(), pos.getY(), pos.getZ())) return true;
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
}
