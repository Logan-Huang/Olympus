package dev.olympus.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A task's choice of one observed hostile for its own player to fight. {@link Combat} still applies every
 * refusal, leash and safety rule, chooses every input and never treats a neutral, protected or explosive
 * mob as a target because of this. Server thread only. An intent expires by itself.
 */
final class HuntIntent {
    private record Mark(int mob, long until) {}

    /** Engagement range for a chosen quarry. Inside {@link CombatPlan#leashed} so a fight never starts off its leash. */
    static final double MELEE = 12;
    static final double RANGED = 16;
    private static final Map<UUID, Mark> MARKS = new HashMap<>();

    private HuntIntent() {}

    static void mark(ServerPlayer player, Mob mob, int ticks) {
        MARKS.put(player.getUUID(), new Mark(mob.getId(), player.level().getGameTime() + Math.clamp(ticks, 1, 400)));
    }

    static void clear(ServerPlayer player) { MARKS.remove(player.getUUID()); }

    static boolean wants(ServerPlayer player, Mob mob) {
        var mark = MARKS.get(player.getUUID());
        if (mark == null) return false;
        if (mark.until() < player.level().getGameTime()) {
            MARKS.remove(player.getUUID());
            return false;
        }
        return mark.mob() == mob.getId();
    }

    static double radius(boolean ranged) { return ranged ? RANGED : MELEE; }
}
