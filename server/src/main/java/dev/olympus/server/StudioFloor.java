package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Work from the back of the enclosed room towards the door, before the walls close. */
final class StudioFloor extends JobSteps {
    private final Claims claims;
    private final Interior room;
    private final String boards;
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
    }

    private static Direction direction(BlockPos from, BlockPos to) {
        return Direction.getApproximateNearest(to.getX() - from.getX(), 0, to.getZ() - from.getZ());
    }

    int size() { return room.pieces().size(); }
    boolean owns(Interior.Piece tile) {
        return next < size() && room.pieces().get(next).equals(tile) && claims.activeFloor(tile.at());
    }
    @Override String name() { return "laying the floor " + next + "/" + size(); }

    @Override Skill next(EntityPlayerMPFake p) {
        if (next == size()) {
            Olympus.LOG.info("event=studio_floor agent={} paid={} retained={}", p.getScoreboardName(), paid, next - paid);
            return null;
        }
        var tile = room.pieces().get(next);
        if (!p.onGround()) return new BuildRow.Settle();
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
            // Retain natural stone, already laid planks and protected or occupied surfaces.
            next++;
            trims = 0;
            return new BuildRow.Settle();
        }
        return new Floorboard(claims, room, tile, boards, this);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Floorboard) {
            paid++;
            next++;
            trims = 0;
        }
    }
}
