package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A few steps to ground where a furnace or table may stand, when every cell beside the worker belongs to a building
 * site. Only ground in plain sight counts. The installer checks everything again on arrival and does the placing.
 */
final class StationTrip implements Skill {
    /** Columns and rays of one tick, rays of the whole search, and walks tried. */
    static final int COLUMNS = 200, RAYS = 16, LOOKS = 640, WALKS = 3;
    private static final int[] HEIGHTS = {0, -1, 1, -2, 2, -3};

    private final Claims claims;
    private final String item, refusal;
    private final WorkshopPause.Key key;
    private BlockPos from;
    private int next, looks, walks;
    private Walk walk;
    private SchematicBreak dig;
    private boolean dug;
    private String detail;

    StationTrip(Claims claims, String item, String refusal, WorkshopPause.Key key) {
        this.claims = claims;
        this.item = item;
        this.refusal = refusal;
        this.key = key;
        detail = "looking for a place for a " + item;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (walk != null) {
            var result = walk.tick(p);
            if (result == Outcome.RUNNING) return result;
            end(p);
            if (result == Outcome.SUCCESS && !claims.inYard(p.blockPosition())) return Outcome.SUCCESS;
            return walks < WALKS ? Outcome.RUNNING : none(p);
        }
        if (dig != null) {
            if (dig.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            end(p);
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (from == null) from = p.blockPosition();
        // No walk starts in a drift. The worker clears the snow it stands in, once and never on somebody else's site.
        if (!dug) {
            dug = true;
            var here = p.level().getBlockState(from);
            if (here.is(Blocks.SNOW) && here.getValue(BlockStateProperties.LAYERS) > 1 && !claims.foreignYard(from, p.getUUID())) {
                dig = new SchematicBreak(claims, from).snowOnly();
                return Outcome.RUNNING;
            }
        }
        var spot = look(p);
        if (spot == null) return next < StationSearch.COLUMNS.size() && looks < LOOKS ? Outcome.RUNNING : none(p);
        // One place for one worker, so that a crew does not queue up on the same cell.
        if (!claims.acquire(p, spot, this)) return Outcome.RUNNING;
        walks++;
        walk = new Walk(spot, 0.6).surfaceTrip(p.blockPosition());
        detail = "taking a " + item + " to " + spot.toShortString() + ", off the building sites";
        Olympus.LOG.info("event=workshop_trip agent={} item={} from={} to={} cells=\"{}\"", p.getScoreboardName(), item,
                p.blockPosition().toShortString(), spot.toShortString(), refusal);
        return Outcome.RUNNING;
    }

    /** The next place in sight, or null when this tick's share of the search found none. */
    private BlockPos look(EntityPlayerMPFake p) {
        int stop = Math.min(LOOKS, looks + RAYS);
        for (int i = 0; i < COLUMNS && next < StationSearch.COLUMNS.size() && looks < stop; i++) {
            var offset = StationSearch.COLUMNS.get(next++);
            var column = from.offset(offset[0], 0, offset[1]);
            if (!open(p, column)) continue;
            var feet = footing(p, column);
            if (feet != null && open(p, feet)) return feet;
        }
        return null;
    }

    /** Nobody's ground here and on two sides at least. Coordinates and records only, no terrain. */
    private boolean open(EntityPlayerMPFake p, BlockPos feet) {
        if (!free(p, feet)) return false;
        int sides = 0;
        for (var side : Direction.Plane.HORIZONTAL) if (free(p, feet.relative(side))) sides++;
        return sides >= 2;
    }

    private boolean free(EntityPlayerMPFake p, BlockPos pos) {
        return !claims.inYard(pos) && !claims.building(pos) && Protection.permits(p, pos);
    }

    /** Dry footing in this column that the worker can see from here, with room for a body, or null. At most three rays a height. */
    private BlockPos footing(EntityPlayerMPFake p, BlockPos column) {
        for (int dy : HEIGHTS) {
            var feet = column.above(dy);
            looks++;
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(feet).add(0, 0.06, 0), StationSearch.REACH + 2);
            if (hit == null) return null;
            if (Sight.hits(hit, feet)) {
                // One layer of snow is walked on and built over like bare ground.
                var state = p.level().getBlockState(feet);
                if (!state.is(Blocks.SNOW) || state.getValue(BlockStateProperties.LAYERS) != 1) continue;
            } else {
                // Something well in front hides the whole column.
                if (hit.getType() == HitResult.Type.BLOCK) {
                    var at = hit.getBlockPos();
                    if (Math.max(Math.abs(at.getX() - feet.getX()), Math.abs(at.getZ() - feet.getZ())) > 2) return null;
                    continue;
                }
                looks++;
                var ground = Sight.ray(p, Vec3.atBottomCenterOf(feet).add(0, -0.02, 0), StationSearch.REACH + 2);
                if (!Sight.hits(ground, feet.below()) || ground.getDirection() != Direction.UP
                        || !p.level().getBlockState(feet.below()).isFaceSturdy(p.level(), feet.below(), Direction.UP)) continue;
            }
            looks++;
            var head = Sight.ray(p, Vec3.atBottomCenterOf(feet).add(0, 1.6, 0), StationSearch.REACH + 2);
            return head != null && head.getType() == HitResult.Type.MISS ? feet : null;
        }
        return null;
    }

    private Outcome none(EntityPlayerMPFake p) {
        int pause = Workshop.PAUSE.refused(key, p.level().getServer().getTickCount(), p.getBlockX(), p.getBlockZ());
        detail = "no legal place for a " + item + ": " + refusal + "; none in sight within " + StationSearch.REACH + " blocks";
        Olympus.LOG.info("event=workshop_no_place agent={} item={} at={} cells=\"{}\" walks={} pause={}", p.getScoreboardName(), item,
                p.blockPosition().toShortString(), refusal, walks, pause);
        return Outcome.FAILED;
    }

    private void end(EntityPlayerMPFake p) {
        if (walk != null) walk.stop(p);
        if (dig != null) dig.stop(p);
        walk = null;
        dig = null;
        claims.release(this);
    }

    @Override public String skillName() { return "workshop"; }
    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return dig == null && (walk == null || walk.yieldForRetreat(p)); }
    @Override public void stop(EntityPlayerMPFake p) { end(p); }
}
