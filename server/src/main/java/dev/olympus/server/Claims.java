package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;

/** Server-thread leases shared by all agents. The task, not the player, owns the claim. */
final class Claims {
    private final Map<GlobalPos, Skill> holders = new HashMap<>();

    boolean acquire(ServerPlayer player, BlockPos pos, Skill task) {
        var key = GlobalPos.of(player.level().dimension(), pos.immutable());
        var existing = holders.putIfAbsent(key, task);
        return existing == null || existing == task;
    }

    void release(Skill task) {
        holders.values().removeIf(holder -> holder == task);
    }
}
