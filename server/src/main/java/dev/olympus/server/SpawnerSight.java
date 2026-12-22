package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static dev.olympus.server.SpawnerSweep.RANGE;

/** Eye rays only. Neither a cluster of mobs nor sounds beyond a wall identify a cage's coordinates. */
final class SpawnerSight {
    private SpawnerSight() {}

    /** Compare feet to the base of the cage so a level cage exactly 32 blocks away is in range. */
    static boolean nearby(Vec3 feet, BlockPos pos) {
        return SpawnerSweep.withinRange(pos.getX() + .5 - feet.x, pos.getY() - feet.y, pos.getZ() + .5 - feet.z);
    }

    static void observe(ServerPlayer player) {
        if (player.isSleeping() || player.isSpectator()) return;
        int turn = player.level().getServer().getTickCount() + player.getId();
        look(player, player.getEyePosition().add(player.getViewVector(1).scale(RANGE)));
        for (var ray : SpawnerSweep.at(turn))
            look(player, player.position().add(ray.x(), SpawnerSweep.HEIGHT, ray.z()));
        var known = KnownSpawners.of(player.level().getServer());
        var prior = known.revisit(turn);
        if (prior == null || !prior.dimension().equals(player.level().dimension().identifier().toString())) return;
        var pos = prior.pos();
        if (!nearby(player.position(), pos) || !Protection.permits(player, pos)) return;
        var hit = Sight.ray(player, Vec3.atCenterOf(pos), RANGE, ClipContext.Fluid.ANY);
        // A wall or an unloaded ray tells us nothing. Only forget a pin after seeing the empty
        // cell or the block that replaced the cage.
        if (hit != null && !hit.isInside() && hit.getType() == HitResult.Type.MISS)
            known.forget(prior.dimension(), pos);
        else if (Sight.hits(hit, pos)) KnownSpawners.seen(player, pos, player.level().getBlockState(pos));
    }

    private static void look(ServerPlayer player, Vec3 end) {
        var hit = Sight.ray(player, end, RANGE, ClipContext.Fluid.ANY);
        if (hit == null || hit.isInside() || hit.getType() != HitResult.Type.BLOCK) return;
        var pos = hit.getBlockPos();
        if (!nearby(player.position(), pos) || !Protection.permits(player, pos)) return;
        var state = player.level().getBlockState(pos);
        if (KnownSpawners.cage(state)) KnownSpawners.seen(player, pos, state);
    }
}
