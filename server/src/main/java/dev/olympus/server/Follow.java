package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * Follow the observed player only while they remain visible in the same world. {@link Tasks#follow} handles portals.
 * The one exception is a hole: the rim hides everybody from whoever stands in it. That one is taken out first
 * ({@link HoleWatch}) and may then go to where the player was last seen, for three seconds.
 */
final class Follow {
    enum Result { WALKING, NEARBY, LOST, UNSAFE, STUCK, TIMEOUT, UNREACHABLE }

    private final UUID target;
    private final String name;
    private final Navigator navigation = new Navigator();
    private int ticks;
    /** Where they were last in view, and for how long they have not been. */
    private net.minecraft.world.phys.Vec3 seen;
    private int hidden;
    /** It was a hole that hid them. */
    private boolean sunken;
    private static final int PATIENCE = 60, LANDING = 15;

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
        boolean visible = visible(walker, goal);
        if (visible) {
            seen = goal.position();
            hidden = 0;
            sunken = false;
        }
        if (++ticks > 20 * 60 * 5 || !visible && (seen == null || goal == null || !goal.isAlive() || goal.level() != walker.level()
                || !waits(walker))) {
            navigation.stop(walker);
            return ticks > 20 * 60 * 5 ? Result.TIMEOUT : Result.LOST;
        }
        if (!visible) {
            if (!sunken) {
                navigation.stop(walker);
                return Result.WALKING;
            }
            // Out of the hole by now. Go to where they were last seen.
            var way = navigation.tick(walker, seen, 1.5);
            if (way == Navigator.Result.ARRIVED) hidden = PATIENCE;
            return Result.WALKING;
        }
        return switch (navigation.tick(walker, goal.position(), 2.5)) {
            case WALKING -> Result.WALKING;
            case ARRIVED -> Result.NEARBY;
            case UNSAFE -> Result.UNSAFE;
            case STUCK -> Result.STUCK;
            case UNREACHABLE -> Result.UNREACHABLE;
        };
    }

    /** Out of sight: only because of a hole, or still in the air and about to find that out. */
    private boolean waits(EntityPlayerMPFake walker) {
        hidden++;
        if (sunken) return hidden <= PATIENCE || HoleWatch.holds(walker, seen);
        if (!walker.onGround()) return hidden <= LANDING;
        if (!HoleWatch.holds(walker, seen)) return false;
        hidden = 0;
        return sunken = true;
    }

    /** The followed player went through a Nether portal and is alive on the other side. */
    static boolean changedWorld(EntityPlayerMPFake walker, ServerPlayer goal) {
        var from = walker.level().dimension();
        var to = goal.level().dimension();
        return goal.isAlive() && !goal.isSpectator() && (from == Level.OVERWORLD && to == Level.NETHER
                || from == Level.NETHER && to == Level.OVERWORLD);
    }

    static boolean visible(EntityPlayerMPFake walker, ServerPlayer goal) {
        return goal != null && goal != walker && goal.isAlive() && !goal.isSpectator()
                && !goal.isInvisibleTo(walker) && goal.level() == walker.level()
                && walker.distanceToSqr(goal) <= 32 * 32
                && NavigationTerrain.loaded(walker.level(), walker.blockPosition(), goal.blockPosition())
                && walker.hasLineOfSight(goal);
    }
}
