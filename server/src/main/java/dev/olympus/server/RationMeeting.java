package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Agree on a side of a visible gap. Both players check the actual footing on their own bank. */
final class RationMeeting {
    private static final int DETOUR_DISTANCE = 38;
    private BlockPos shoulder;
    private boolean attempted;
    private int catchUpUntil;

    // Only one player moves for the last step. A failed close approach can
    // leave the thrower below a ledge while the recipient waits just above.
    boolean offerCatchUp(int tick) {
        if (catchUpUntil != 0) return false;
        catchUpUntil = tick + 80;
        return true;
    }

    boolean catchingUp() { return catchUpUntil > 0; }

    boolean waitForCatch(int tick, boolean levelAndClose) {
        if (!catchingUp()) return false;
        if (!levelAndClose && tick < catchUpUntil) return true;
        catchUpUntil = -1;
        return false;
    }

    BlockPos detour(EntityPlayerMPFake walker, boolean close) {
        if (shoulder != null && (close || Vec3.atBottomCenterOf(shoulder)
                .subtract(walker.position()).horizontalDistance() <= 5)) cancelDetour();
        return shoulder;
    }

    void cancelDetour() { shoulder = null; }

    void survey(EntityPlayerMPFake donor, EntityPlayerMPFake patient) {
        if (attempted || !donor.onGround() || !patient.onGround()
                || donor.level() != donor.level().getServer().overworld()
                || !donor.hasLineOfSight(patient) || Math.abs(donor.getY() - patient.getY()) > 6) return;
        var delta = patient.position().subtract(donor.position()).horizontal();
        double span = delta.length();
        if (span < 5 || span > 18) return;
        // Both are in sight but the path drops more than five blocks between them.
        var floor = donor.getEyePosition().add(delta.normalize().scale(Math.min(4, span / 2))).add(0,-7,0);
        var hit = Sight.soil(donor, floor);
        if (hit == null || hit.getType() != HitResult.Type.MISS) return;
        attempted = true;
        var target = bearing(donor.position(), patient.position());
        if (!Protection.permits(donor, target)) return;
        shoulder = target;
        Olympus.LOG.info("event=ration_detour donor={} recipient={} via={}", donor.getScoreboardName(),
                patient.getScoreboardName(), target.toShortString());
    }

    private static BlockPos bearing(Vec3 donor, Vec3 patient) {
        var direction = donor.subtract(patient).horizontal().normalize();
        var middle = donor.lerp(patient, 0.5);
        return BlockPos.containing(middle.x - direction.z * DETOUR_DISTANCE, Math.min(donor.y, patient.y),
                middle.z + direction.x * DETOUR_DISTANCE);
    }
}
