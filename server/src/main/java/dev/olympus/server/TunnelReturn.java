package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * The way back down to where a miner died. The miner walked every one of these steps in the life before and knows
 * where the entrance is. Nothing is dug and nothing is guessed: a step that is gone ends the trip.
 */
final class TunnelReturn implements Skill {
    private final List<BlockPos> steps;
    private final TunnelSteps way;
    private int at = -1;
    private Walk walk;
    private String reason = "";

    private TunnelReturn(List<BlockPos> steps, TunnelSteps way) {
        this.steps = List.copyOf(steps);
        this.way = way;
    }

    static TunnelReturn to(List<BlockPos> steps, BlockPos site) {
        var way = new TunnelSteps(steps.stream().map(TunnelReturn::point).toList());
        return way.leads(point(site)) ? new TunnelReturn(steps, way) : null;
    }

    private static FieldNotes.Point point(BlockPos pos) { return new FieldNotes.Point(pos.getX(), pos.getY(), pos.getZ()); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (walk == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            at = way.resume(point(p.blockPosition()));
            if (at >= 0 && steps.get(at).equals(p.blockPosition())) at++;
            if (at >= steps.size()) return Outcome.SUCCESS;
            walk = at < 0 ? new Walk(steps.getFirst(), 1).surfaceTrip(p.blockPosition()) : new Walk(steps.get(at), 0.41, true);
        }
        var result = walk.tick(p);
        if (result == Outcome.RUNNING) return result;
        reason = walk.detail();
        walk.stop(p);
        walk = null;
        return result == Outcome.FAILED ? result : Outcome.RUNNING;
    }

    @Override public String detail() { return "back into the mine, step " + Math.max(0, at) + "/" + steps.size() + (reason.isEmpty() ? "" : " · " + reason); }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        walk = null;
    }
}
