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
 * site or lies on a slope. Only ground in plain sight counts. The installer checks everything again on arrival and does the placing.
 */
final class StationTrip implements Skill {
    /** Columns and rays of one tick, rays of the whole search, and walks tried. */
    static final int COLUMNS = 200, RAYS = 16, LOOKS = 640, WALKS = 3;
    /** Ticks without coming nearer after which a place is given up, and blocks round it that are no better. The way to seven blocks across the water took 360. */
    private static final int PATIENCE = 60, SAME = 3;
    private static final int[] HEIGHTS = {0, -1, 1, -2, 2, -3};

    private final Claims claims;
    private final String item, refusal;
    private final WorkshopPause.Key key;
    private BlockPos from;
    private int next, looks, walks;
    /** Others of the crew look in this tick. The same column comes again in the next one. */
    private boolean again;
    private Walk walk;
    private BlockPos vain;
    private SchematicBreak dig;
    private boolean dug;
    private String detail;
    /** Only places on the outermost path of the crew's own yard, for a furnace outside of it. */
    private boolean rim;
    /** The places along the row where the others stand. Null without a row, and none counts then. */
    private java.util.Set<SchematicRoute.Cell> row;

    StationTrip(Claims claims, String item, String refusal, WorkshopPause.Key key, boolean rim) {
        this.rim = rim;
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
            if (result == Outcome.SUCCESS && (rim ? claims.lane(p.blockPosition(), p.getUUID()) : !claims.inYard(p.blockPosition()))) return Outcome.SUCCESS;
            // Two places in vain are enough. The others of the site stand on better ground.
            if (result == Outcome.FAILED) {
                from = null;
                walks++;
            }
            return walks < WALKS ? Outcome.RUNNING : none(p);
        }
        if (dig != null) {
            if (dig.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            end(p);
        }
        if (!p.onGround()) return Outcome.RUNNING;
        if (from == null) {
            if (rim) row = claims.kilnRow(p.getUUID());
            from = p.blockPosition();
            next = looks = 0;
        }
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
        vain = spot;
        walk = new Walk(spot, 0.6).nearing(PATIENCE).surfaceTrip(p.blockPosition());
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
            if (vain != null && Math.max(Math.abs(column.getX() - vain.getX()), Math.abs(column.getZ() - vain.getZ())) < SAME
                    || !(rim ? claims.lane(column, p.getUUID()) && room(p, column) : open(p, column))) continue;
            var feet = footing(p, column);
            again = false;
            if (feet != null && (rim ? claims.lane(feet, p.getUUID()) && (row == null || row.contains(SiteKiln.cell(feet))) : open(p, feet)) && (!item.equals("furnace") || level(p, feet))) {
                if (!again) return feet;
                looks -= RAYS;
                next--;
                return null;
            }
        }
        return null;
    }

    /** Beside this place there is ground of the same height in plain sight, free for the furnace. At most eight rays. */
    private boolean level(EntityPlayerMPFake p, BlockPos feet) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var spot = feet.relative(side);
            if (!free(p, spot) || rim && !claims.rim(spot)) continue;
            // On top of one that stands beside it there is room for one more, and the arm gets there from here. Not where somebody has stood at their furnaces: that
            // place is refused on arrival. In a scene of the 26th one went to and fro between two such places five times and set nothing down.
            if (rim) for (var end : new BlockPos[] {spot.relative(side.getClockWise()), spot.relative(side.getCounterClockWise())})
                if (claims.loads.known(SiteKiln.cell(end)) && !claims.loads.known(SiteKiln.cell(end.above())) && !claims.loads.shuts(SiteKiln.cell(end.above()))
                        && claims.rim(end.above()) && clear(p, end.above())) return true;
            if (claims.loads.shuts(SiteKiln.cell(spot)) || claims.misplaced(p, spot) != null) continue;
            looks += 2;
            var air = Sight.throughGrass(p, Vec3.atBottomCenterOf(spot).add(0, 0.06, 0), StationSearch.REACH + 2);
            if (air == null || air.getType() == HitResult.Type.BLOCK) continue;
            var ground = Sight.throughGrass(p, Vec3.atBottomCenterOf(spot).add(0, -0.02, 0), StationSearch.REACH + 2);
            if (!Sight.hits(ground, spot.below()) || ground.getDirection() != Direction.UP
                    || !p.level().getBlockState(spot.below()).isFaceSturdy(p.level(), spot.below(), Direction.UP)) continue;
            // It takes as long as the rays of a whole tick, so there is one of these a tick.
            looks += RAYS;
            var pens = claims.pens(p, spot, feet, true);
            if (pens == null) return again = true;
            if (!pens) return true;
        }
        return false;
    }

    /** Nobody's ground here and on two sides at least. Coordinates and records only, no terrain. */
    private boolean open(EntityPlayerMPFake p, BlockPos feet) {
        if (!free(p, feet)) return false;
        int sides = 0;
        for (var side : Direction.Plane.HORIZONTAL) if (free(p, feet.relative(side))) sides++;
        return sides >= 2 && room(p, feet);
    }

    /** From here a furnace goes beside the others of the crew, and not into the way behind them. Records only. */
    private boolean room(EntityPlayerMPFake p, BlockPos feet) {
        if (!item.equals("furnace")) return true;
        for (var side : Direction.Plane.HORIZONTAL) if ((rim ? claims.rim(feet.relative(side)) : free(p, feet.relative(side))) && claims.misplaced(p, feet.relative(side)) == null) return true;
        return false;
    }

    private boolean free(EntityPlayerMPFake p, BlockPos pos) {
        return !claims.inYard(pos) && !claims.building(pos) && Protection.permits(p, pos);
    }

    /** Dry footing in this column that the worker can see from here, with room for a body, or null. At most three rays a height. */
    private BlockPos footing(EntityPlayerMPFake p, BlockPos column) {
        for (int dy : HEIGHTS) {
            var feet = column.above(dy);
            looks++;
            var hit = Sight.throughGrass(p, Vec3.atBottomCenterOf(feet).add(0, 0.06, 0), StationSearch.REACH + 2);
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
                var ground = Sight.throughGrass(p, Vec3.atBottomCenterOf(feet).add(0, -0.02, 0), StationSearch.REACH + 2);
                if (!Sight.hits(ground, feet.below()) || ground.getDirection() != Direction.UP
                        || !p.level().getBlockState(feet.below()).isFaceSturdy(p.level(), feet.below(), Direction.UP)) continue;
            }
            looks++;
            var head = Sight.throughGrass(p, Vec3.atBottomCenterOf(feet).add(0, 1.6, 0), StationSearch.REACH + 2);
            // With the eyes in tall grass nobody sees where the furnace goes.
            return head != null && head.getType() == HitResult.Type.MISS && !NavigationTerrain.cover(p.level().getBlockState(feet.above())) ? feet : null;
        }
        return null;
    }

    private boolean clear(EntityPlayerMPFake p, BlockPos cell) {
        looks++;
        var hit = Sight.throughGrass(p, Vec3.atCenterOf(cell), StationSearch.REACH + 2);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    private Outcome none(EntityPlayerMPFake p) {
        if (rim) {
            // Water or a slope all along the yard, as far as it is in sight. Then any ground will do.
            Workshop.PAUSE.bare(key.worker(), p.level().getServer().getTickCount());
            Olympus.LOG.info("event=workshop_no_rim agent={} at={} looks={} walks={}", p.getScoreboardName(), p.blockPosition().toShortString(), looks, walks);
            rim = false;
            next = looks = walks = 0;
            return Outcome.RUNNING;
        }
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
