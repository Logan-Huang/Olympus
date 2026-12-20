package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Work from the back of the enclosed room towards the door, before the walls close. */
final class StudioFloor extends JobSteps {
    // A tile that is briefly occupied, out of sight or out of reach goes to the back of the queue
    // this many times before it is retained as natural ground. A blocked stance tries the other
    // sides of the tile first. One person standing on the floor must not halt the house.
    static final int DEFERRALS = 2;
    static final int STANCES = 3;

    private final Claims claims;
    private final Interior room;
    private final String boards;
    private final List<Interior.Piece> tiles;
    private final Map<BlockPos, Integer> deferred = new HashMap<>();
    private final Set<BlockPos> tried = new HashSet<>();
    private int next;
    private int paid;
    private int trims;

    StudioFloor(Claims claims, BuildLayout layout, BlockPos origin, String name) {
        this.claims = claims;
        var entrance = layout.plan().door();
        var door = origin.offset(entrance.x(), 0, entrance.z());
        boards = entrance.item().replace("_door", "_planks");
        var inward = direction(door, SiteSurvey.at(origin, layout, layout.center(), 0, 1));
        var pieces = new ArrayList<Interior.Piece>();
        BlockPos previous = null;
        var targets = StudioFittings.parts(name, layout.local().width());
        for (var point : BuildLayout.studioFloor(layout.local(), targets)) {
            var top = SiteSurvey.at(origin, layout, point.x(), 0, point.z());
            var stance = previous != null && previous.distManhattan(top) == 1
                    ? previous : top.relative(inward.getOpposite());
            pieces.add(new Interior.Piece(Interior.Kind.FLOOR, top.below(), stance, direction(stance, top)));
            previous = top;
        }
        room = new Interior(door, inward, entrance.item(), List.copyOf(pieces));
        tiles = new ArrayList<>(pieces);
    }

    private static Direction direction(BlockPos from, BlockPos to) {
        return Direction.getApproximateNearest(to.getX() - from.getX(), 0, to.getZ() - from.getZ());
    }

    int size() { return tiles.size(); }
    boolean owns(Interior.Piece tile) {
        return next < size() && tiles.get(next).equals(tile) && claims.activeFloor(tile.at());
    }
    @Override String name() { return "laying the floor " + next + "/" + size(); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (next == size()) {
            Olympus.LOG.info("event=studio_floor agent={} paid={} retained={}", p.getScoreboardName(), paid, next - paid);
            return null;
        }
        var tile = tiles.get(next);
        if (!p.onGround()) return new BuildRow.Settle();
        // The planned stance can be an unfloored or reshaped neighbor. Stand on another side instead.
        if (!standable(p, tile.stance())) {
            var other = alternate(p, tile);
            if (other != null) tiles.set(next, tile = other);
        }
        if (!p.blockPosition().equals(tile.stance()) || p.position().distanceToSqr(Vec3.atBottomCenterOf(tile.stance())) > 0.10)
            return new Walk(tile.stance(), 0.20);
        var at = tile.at();
        if (!owns(tile)) return fail("floor site changed");
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(at.above()).add(0, -0.01, 0));
        if (hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                && hit.getBlockPos().equals(at.above()) && Protection.permits(p, at.above()) && trims++ < 2) {
            var cover = p.level().getBlockState(at.above());
            var point = hit.getLocation().subtract(hit.getDirection().getUnitVec3().scale(0.001));
            if (NavigationTerrain.cover(cover) && BlockPos.containing(point).equals(at.above()))
                return new Excavate(claims, at.above(), cover, point).forPlacement();
        }
        if (!Floorboard.space(p, claims, tile, this)) {
            // Natural stone, laid planks and protected surfaces stay. Someone standing there,
            // or a missed angle, only postpones the tile.
            var surface = p.level().getBlockState(at);
            boolean soil = surface.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK)
                    || surface.is(net.minecraft.world.level.block.Blocks.DIRT);
            if (soil && Protection.permits(p, at) && defer(p, "not clear")) return new Pause(40);
            advance();
            return new BuildRow.Settle();
        }
        return new Floorboard(claims, room, tile, boards, this);
    }

    private void advance() {
        next++;
        trims = 0;
        tried.clear();
    }

    /** Move the current tile to the back of the queue. False when it has waited enough. */
    private boolean defer(EntityPlayerMPFake p, String reason) {
        var tile = tiles.get(next);
        int count = deferred.merge(tile.at(), 1, Integer::sum);
        if (count > DEFERRALS) return false;
        tiles.remove(next);
        tiles.add(tile);
        trims = 0;
        tried.clear();
        Olympus.LOG.info("event=floor_deferred agent={} at={} attempt={} reason={}", p.getScoreboardName(),
                tile.at().toShortString(), count, reason);
        return true;
    }

    private static boolean standable(EntityPlayerMPFake p, BlockPos stance) {
        var surface = new NavigationTerrain(p).at(new NavigationRoute.Cell(stance.getX(), stance.getZ()));
        return surface.level(stance.getY()) && Protection.permits(p, stance);
    }

    private Interior.Piece alternate(EntityPlayerMPFake p, Interior.Piece tile) {
        var top = tile.at().above();
        Interior.Piece best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var side : Direction.Plane.HORIZONTAL) {
            var stance = top.relative(side);
            if (stance.equals(tile.stance()) || tried.contains(stance) || !standable(p, stance)) continue;
            double cost = p.position().distanceToSqr(Vec3.atBottomCenterOf(stance));
            if (cost < distance) {
                distance = cost;
                best = new Interior.Piece(Interior.Kind.FLOOR, tile.at(), stance, direction(stance, top));
            }
        }
        return best;
    }

    // A blocked approach is reversible: try another side, then postpone, then keep the ground.
    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
        if (next >= size() || failed.detail().contains("UNSAFE") || !p.onGround()) return false;
        var tile = tiles.get(next);
        tried.add(tile.stance());
        if (tried.size() <= STANCES) {
            var other = alternate(p, tile);
            if (other != null) {
                Olympus.LOG.info("event=floor_stance agent={} at={} from={} to={}", p.getScoreboardName(),
                        tile.at().toShortString(), tile.stance().toShortString(), other.stance().toShortString());
                tiles.set(next, other);
                return true;
            }
        }
        if (defer(p, "unreachable")) return true;
        Olympus.LOG.info("event=floor_retained agent={} at={} reason=unreachable", p.getScoreboardName(), tile.at().toShortString());
        advance();
        return true;
    }

    /** Give an occupant a moment to step off before trying the next tile. */
    static final class Pause implements Skill {
        private int ticks;
        Pause(int ticks) { this.ticks = ticks; }
        @Override public Outcome tick(EntityPlayerMPFake player) { return --ticks <= 0 ? Outcome.SUCCESS : Outcome.RUNNING; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake player) { return true; }
        @Override public void stop(EntityPlayerMPFake player) {}
        @Override public String detail() { return "waiting for the floor to clear"; }
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Floorboard) {
            paid++;
            advance();
        }
    }
}
