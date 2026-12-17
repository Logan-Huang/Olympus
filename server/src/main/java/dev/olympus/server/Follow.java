package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/** Follow the observed player only while they remain visible in the same world. */
final class Follow {
    enum Result { WALKING, NEARBY, LOST, UNSAFE, STUCK, TIMEOUT, UNREACHABLE }

    private final UUID target;
    private final String name;
    private final Navigator navigation = new Navigator();
    private int ticks;

    Follow(EntityPlayerMPFake walker, ServerPlayer target) {
        if (!visible(walker, target)) {
            throw new IllegalStateException("Choose another visible player within 32 blocks");
        }
        this.target = target.getUUID();
        this.name = target.getGameProfile().name();
    }

    String name() {
        return name;
    }

    Result tick(EntityPlayerMPFake walker) {
        var goal = walker.level().getServer().getPlayerList().getPlayer(target);
        if (++ticks > 20 * 60 * 5 || !visible(walker, goal)) {
            navigation.stop(walker);
            return ticks > 20 * 60 * 5 ? Result.TIMEOUT : Result.LOST;
        }
        return switch (navigation.tick(walker, goal.position(), 2.5)) {
            case WALKING -> Result.WALKING;
            case ARRIVED -> Result.NEARBY;
            case UNSAFE -> Result.UNSAFE;
            case STUCK -> Result.STUCK;
            case UNREACHABLE -> Result.UNREACHABLE;
        };
    }

    static boolean visible(EntityPlayerMPFake walker, ServerPlayer goal) {
        return goal != null && goal != walker && goal.isAlive() && !goal.isSpectator()
                && !goal.isInvisibleTo(walker) && goal.level() == walker.level()
                && walker.distanceToSqr(goal) <= 32 * 32
                && NavigationTerrain.loaded(walker.level(), walker.blockPosition(), goal.blockPosition())
                && walker.hasLineOfSight(goal);
    }
}
