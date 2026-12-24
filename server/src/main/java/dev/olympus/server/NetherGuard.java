package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.monster.Ghast;

import java.util.function.BooleanSupplier;

/**
 * What somebody at work in the Nether does about monsters: answer what is close, takes aim or has a shot on its way, and go on
 * working otherwise. The ordinary reflexes keep out of these jobs, because they do not mind lava.
 */
final class NetherGuard {
    private static final double CLOSE = 9;
    /** Something across a chasm can neither be reached nor reach anybody: so many ticks of it, then so many of work. */
    private static final int PATIENCE = 400, TRUCE = 200;
    private final NetherFight fight = new NetherFight();
    private int ticks, fights, truce;

    /**
     * @param release lets go of the work when a fight begins. Work that cannot be let go of now says no and goes on.
     * @return true while the fight has the controls
     */
    boolean tick(EntityPlayerMPFake p, BooleanSupplier release) {
        if (++ticks < truce) return false;
        boolean busy = fights > 0;
        if (!busy && ticks % 4 != 0) return false;
        boolean threat = NetherFight.incoming(p) != null || NetherFight.hostiles(p, NetherFight.SIGHT).stream()
                .anyMatch(mob -> mob.distanceToSqr(p) < CLOSE * CLOSE || mob instanceof Ghast ghast && ghast.isCharging());
        if (!threat || !busy && !release.getAsBoolean() || !fight.tick(p, false)) {
            if (busy) fight.stand(p);
            fights = 0;
            return false;
        }
        if (++fights > PATIENCE) {
            fight.stand(p);
            fights = 0;
            truce = ticks + TRUCE;
        }
        return true;
    }

    /** The shield is up or the bow drawn. Hands in use are no reason to call the work off. */
    boolean busy() { return fights > 0; }

    String detail() { return fight.detail(); }

    void stop(EntityPlayerMPFake p) {
        fight.stand(p);
        fights = 0;
    }
}
