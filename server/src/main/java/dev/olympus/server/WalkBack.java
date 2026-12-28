package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Walk back over one's own steps, digging out what has fallen in the way since and laying floor that has gone. */
final class WalkBack implements Skill {
    private static final int STRIDE = 4, SKIP = 10;
    private final Claims claims;
    private final List<BlockPos> route;
    private final int length;
    private final Navigator walker = new Navigator().detour().lavaMargin();
    private final Navigator close = new Navigator().detour();
    /** A mine's stairs have room for the body and no more. One tread at a time, as they were cut. */
    private final Navigator treads = new Navigator(true).detour();
    private BlockCut cut;
    private FacePlace floor;
    private BlockPos gap, aside;
    private int at, stride = STRIDE, ticks, stuck, cuts, laid;
    private boolean near;
    private String detail;

    /** @param length stop after this many steps, so that the job can look around */
    WalkBack(Claims claims, List<BlockPos> route, int length) {
        this.claims = claims;
        this.route = List.copyOf(route);
        this.length = Math.min(length, route.size());
        detail = "walking back the way it came";
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || ++ticks > 40 * length + 400) return fail("lost the way back");
        if (cut != null) {
            var result = cut.tick(p);
            if (result == Outcome.RUNNING) return result;
            cut.stop(p);
            cut = null;
            return result == Outcome.FAILED && ++stuck > 4 ? fail("the way back is blocked") : Outcome.RUNNING;
        }
        if (floor != null) {
            var result = floor.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (result == Outcome.SUCCESS) TrailWalk.stone(p, floor.target());
            floor = null;
            return Outcome.RUNNING;
        }
        var feet = p.blockPosition();
        if (gap != null) {
            // Standing where the tread was. Step off, then put it back.
            if (feet.equals(gap)) {
                var step = treads.tick(p, Vec3.atBottomCenterOf(aside), 0.25);
                if (step == Navigator.Result.WALKING || step == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                treads.stop(p);
                gap = null;
                return ++stuck > 4 ? fail("the way back is broken at " + feet.toShortString()) : Outcome.RUNNING;
            }
            if (!p.onGround()) return Outcome.RUNNING;
            treads.stop(p);
            floor = FacePlace.against(p, gap);
            gap = null;
            laid++;
            return Outcome.RUNNING;
        }
        for (int i = Math.min(route.size() - 1, at + SKIP); i >= at; i--) if (route.get(i).equals(feet)) {
            at = i + 1;
            stride = STRIDE;
            stuck = 0;
            near = false;
            break;
        }
        if (at >= length) return done(p);
        int aim = Math.min(length - 1, at + stride - 1);
        boolean stairs = false;
        for (int i = at; i <= aim; i++) stairs |= route.get(i).getY() != feet.getY();
        if (stairs) aim = at;
        var way = near ? close : stairs ? treads : walker;
        var result = way.tick(p, Vec3.atBottomCenterOf(route.get(aim)), 0.35);
        if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
        way.stop(p);
        if (result == Navigator.Result.ARRIVED) {
            at = aim + 1;
            return at >= length ? done(p) : Outcome.RUNNING;
        }
        if (!p.onGround()) return Outcome.RUNNING;
        // One step at a time, then dig, then past whatever it is, then closer to the edge of lava than anyone likes.
        if (stride > 1 && !stairs) {
            stride = 1;
            return Outcome.RUNNING;
        }
        if (cuts < 40) for (var pos : new BlockPos[]{route.get(at).above(), route.get(at), feet.above(2)}) {
            var state = p.level().getBlockState(pos);
            var face = EndCut.face(pos, p.getEyePosition());
            if (state.getCollisionShape(p.level(), pos).isEmpty() || p.getEyePosition().distanceTo(face) > 4.4
                    || !Sight.hits(Sight.ray(p, face), pos) || !BlockCut.cuttable(p, pos, state) || !BlockCut.hasTool(p, state)
                    || claims.inYard(pos) || claims.building(pos)) continue;
            cuts++;
            detail = "clearing the way back";
            cut = new BlockCut(pos, face);
            return Outcome.RUNNING;
        }
        // The obsidian it stood on was mined since. Put a stone there instead of walking around over lava.
        var under = route.get(at).below();
        if (laid < 12 && under.equals(feet)) for (var side : Direction.Plane.HORIZONTAL) {
            var cell = feet.relative(side);
            if (!hollow(p, cell) || !hollow(p, cell.above()) || hollow(p, cell.below())) continue;
            gap = under.immutable();
            aside = cell;
            detail = "putting a step back";
            return Outcome.RUNNING;
        }
        if (laid < 12 && p.level().getBlockState(under).getCollisionShape(p.level(), under).isEmpty()
                && !claims.inYard(under) && !claims.building(under) && (floor = FacePlace.against(p, under)) != null) {
            laid++;
            detail = "laying the way back";
            return Outcome.RUNNING;
        }
        if (!near) {
            near = true;
            return Outcome.RUNNING;
        }
        if (++stuck > 4) return fail("the way back is blocked at " + route.get(at).toShortString());
        near = false;
        at = Math.min(length - 1, at + 2);
        return Outcome.RUNNING;
    }

    private static boolean hollow(EntityPlayerMPFake p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        return state.getCollisionShape(p.level(), pos).isEmpty() && state.getFluidState().isEmpty();
    }

    private Outcome done(EntityPlayerMPFake p) {
        stop(p);
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { stop(p); return true; }
    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        floor = null;
        gap = null;
        walker.stop(p);
        close.stop(p);
        treads.stop(p);
    }
}
