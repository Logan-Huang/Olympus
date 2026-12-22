package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.EnumMap;
import java.util.HashSet;

/** Keep the lava sighting while fetching water. A report is only a waypoint:
 * the portal job surveys the shore again before taking any action there. */
final class PortalSurvey implements Skill {
    enum Need { POOL, WATER, GRAVEL }
    private static final float[] PITCH = {3, 5, 9, 15, 28, 50, 2, 2.5f, 3.5f, 4, 6, 7, 12, 20, 36, -3};
    private static final int SWEEP = PITCH.length * 120;
    private final Claims claims;
    private final EnumMap<Need,BlockPos> seen = new EnumMap<>(Need.class);
    private final HashSet<BlockPos> missed = new HashSet<>();
    private Need need;
    private BlockPos target, start;
    private Direction bearing;
    private Walk walk;
    private int rays, ticks, legs, stalls;
    private String detail;

    PortalSurvey(Claims claims) { this.claims = claims; }

    void remember(Need kind, BlockPos pos) {
        if (!missed.contains(pos)) seen.putIfAbsent(kind, pos.immutable());
    }

    PortalSurvey seek(Need kind) {
        // The preceding visit did not satisfy the request. A different
        // shore may still work, but never chase the same cell in a loop.
        if (kind == need && target != null) missed.add(target);
        need = kind;
        target = null;
        rays = 0;
        detail = switch (kind) {
            case POOL -> "scouting for obsidian or lava";
            case WATER -> "finding a shoreline to fill the bucket";
            case GRAVEL -> "looking for gravel for flint";
        };
        return this;
    }

    private void sweep(EntityPlayerMPFake p, int budget) {
        var eye = p.getEyePosition();
        for (int n = 0; n < budget; n++) {
            int index = rays++ % SWEEP;
            var ray = Vec3.directionFromRotation(PITCH[index / 120], (index % 120) * 3f);
            var hit = Sight.ray(p, eye.add(ray.scale(Sight.VIEW)), Sight.VIEW, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) continue;
            var pos = hit.getBlockPos();
            if (missed.contains(pos) || !Protection.permits(p,pos) || claims.inYard(pos) || claims.building(pos)) continue;
            var state = p.level().getBlockState(pos);
            if (state.is(Blocks.OBSIDIAN) || state.is(Blocks.LAVA) && state.getFluidState().isSource())
                remember(Need.POOL,pos);
            else if (state.is(Blocks.WATER) && state.getFluidState().isSource()) remember(Need.WATER,pos);
            else if (state.is(Blocks.GRAVEL)) remember(Need.GRAVEL,pos);
        }
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 6800 || p.getHealth() <= 10 || p.getFoodData().getFoodLevel() < 5
                || legs > 36 || stalls > 7) return Outcome.FAILED;
        if (bearing == null) bearing = Direction.from2DDataValue(p.getUUID().hashCode() & 3);
        var feet = p.blockPosition();
        if (target == null && !seen.containsKey(need)) sweep(p, walk == null ? 32 : 8);
        if (walk != null) {
            boolean redirect = target == null && seen.containsKey(need) && p.onGround();
            var result = redirect ? Outcome.SUCCESS : walk.tick(p);
            if (result == Outcome.RUNNING) return result;
            walk.stop(p);
            walk = null;
            if (target != null && result == Outcome.SUCCESS) {
                Olympus.LOG.info("event=portal_shore agent={} need={} at={} seen={}",p.getScoreboardName(),
                        need,feet.toShortString(),target.toShortString());
                return Outcome.SUCCESS;
            }
            if (target != null) {
                missed.add(target);
                target = null;
            }
            if (!redirect && (result == Outcome.FAILED || feet.distSqr(start) < 16)) {
                bearing = bearing.getClockWise();
                stalls++;
            }
            rays = 0;
            return Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        start = feet.immutable();
        target = seen.remove(need);
        if (target != null) {
            if (missed.contains(target)) {
                target = null;
                return Outcome.RUNNING;
            }
            walk = new Walk(target.above(), 4.5).timberReturn(feet,claims);
        } else if (rays >= SWEEP) {
            legs++;
            var next = feet.relative(bearing, 28);
            if (!p.level().getWorldBorder().isWithinBounds(next)) return Outcome.FAILED;
            walk = new Walk(next, 3).timberTrip(feet,claims);
        }
        return Outcome.RUNNING;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return walk == null || walk.yieldForRetreat(p); }
    @Override public String detail() { return walk == null ? detail : detail + " · " + walk.detail(); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
    }
}
