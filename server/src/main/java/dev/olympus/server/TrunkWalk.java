package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/**
 * Goes up to a trunk while the arm is at one of its two lowest logs. A person holds both keys down. Whoever stood off for these two and
 * walked in after them took 17 to 22 ticks at every small oak before the third one, where the game itself asks for five.
 */
final class TrunkWalk {
    /** From the middle of the trunk to that of the body, along the longer axis: where the walk ends, just before both touch, and from where on it is worth it. */
    static final double BESIDE = 0.9, OFF = 1.2;
    /** How far a body still slides on ordinary ground, as a multiple of what is left of its speed. */
    static final double COAST = 2.2;
    /** Beside the body, so that it does not graze a hole. */
    private static final double MARGIN = 0.05;

    private boolean pressed;

    /** The way that is left, in x and z, or null for somebody who stands beside the trunk already. */
    static double[] way(double x, double z, int trunkX, int trunkZ) {
        double dx = trunkX + 0.5 - x, dz = trunkZ + 0.5 - z, off = Math.max(Math.abs(dx), Math.abs(dz));
        if (off <= BESIDE) return null;
        double part = 1 - BESIDE / off;
        return new double[] {dx * part, dz * part};
    }

    /** The eyes stay on the log, and the feet go on as long as every cell under the body is level and in sight. At most the cells that five blocks of way touch. */
    void tick(EntityPlayerMPFake p, BlockPos log) {
        var way = way(p.getX(), p.getZ(), log.getX(), log.getZ());
        double left = way == null ? 0 : Math.hypot(way[0], way[1]), slide = COAST * p.getDeltaMovement().horizontalDistance();
        if (!pressed && left < OFF - BESIDE || left <= slide || left > 5 || !level(p, way[0], way[1])) {
            rest(p);
            return;
        }
        float course = (float) Math.toDegrees(Math.atan2(-way[0], way[1]));
        var keys = new SideView.Keys(1, 0).seen(Heading.difference(course, p.getYRot()));
        Survival.inputs(p).setForward(keys.forward()).setStrafing(keys.strafe());
        pressed = true;
    }

    /** Lets go of the keys that this walk has pressed. */
    void rest(EntityPlayerMPFake p) {
        if (pressed) Survival.inputs(p).setForward(0).setStrafing(0);
        pressed = false;
    }

    /** Whether somebody who has just let go comes to rest on the ground that they are on. */
    static boolean slidesOut(EntityPlayerMPFake p) {
        var speed = p.getDeltaMovement();
        return level(p, speed.x * COAST, speed.z * COAST);
    }

    private static boolean level(EntityPlayerMPFake p, double dx, double dz) {
        var terrain = new NavigationTerrain(p, false);
        for (var cell : Sweep.cells(p.getX(), p.getZ(), dx, dz, p.getBbWidth() / 2 + MARGIN)) if (!terrain.at(cell).level(p.getY())) return false;
        return true;
    }
}
