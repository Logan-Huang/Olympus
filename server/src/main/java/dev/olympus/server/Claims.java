package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;

/** Server-thread leases shared by all agents. The task, not the player, owns the claim. */
final class Claims {
    private final Map<GlobalPos, Skill> holders = new HashMap<>();
    private final ProjectJournal buildings;
    private final GroveMemory groves = new GroveMemory();

    void timberPickup(ServerPlayer player) {
        if (player.level() != player.level().getServer().overworld()) return;
        groves.remember(new GroveMemory.Visit(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount()));
    }

    GroveMemory.Visit timberTip(ServerPlayer player) {
        return groves.nearby(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount());
    }

    Claims(ProjectJournal buildings) { this.buildings = buildings; }

    boolean acquire(ServerPlayer player, BlockPos pos, Skill task) {
        var key = GlobalPos.of(player.level().dimension(), pos.immutable());
        var existing = holders.putIfAbsent(key, task);
        return existing == null || existing == task;
    }

    /** Avoid having two lumberjacks stand under the same suspended trunk. Uses no block reads. */
    boolean tree(ServerPlayer player, BlockPos pos, Skill task) {
        var dimension = player.level().dimension();
        // A house post beside foliage also looks like a trunk. Do not dismantle a recorded structure.
        if (player.level() == player.level().getServer().overworld()
                && buildings.reserved(pos.getX(), pos.getY(), pos.getZ())) return false;
        for (var entry : holders.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue() != task && key.dimension() == dimension && key.pos().getX() == pos.getX()
                    && key.pos().getZ() == pos.getZ() && Math.abs(key.pos().getY() - pos.getY()) <= 8) return false;
        }
        return acquire(player, pos, task);
    }

    void release(Skill task) {
        holders.values().removeIf(holder -> holder == task);
    }
}
