package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.FieldNotes.Point;
import dev.olympus.server.LandmarkBook.Kind;
import dev.olympus.server.LandmarkBook.Report;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One observer, one tick. All block classifications follow an eye ray to that exact block. */
final class LandmarkSight {
    private final EntityPlayerMPFake player;
    private final Claims claims;
    private final NavigationTerrain terrain;

    LandmarkSight(EntityPlayerMPFake player, Claims claims) {
        this.player = player;
        this.claims = claims;
        terrain = new NavigationTerrain(player, false, true);
    }

    static Point point(BlockPos p) { return new Point(p.getX(), p.getY(), p.getZ()); }
    static BlockPos block(Point p) { return new BlockPos(p.x(), p.y(), p.z()); }

    private boolean permitted(BlockPos pos) {
        return !claims.building(pos) && !claims.inYard(pos) && Protection.permits(player, pos);
    }

    private boolean clear(BlockPos pos) {
        if (!permitted(pos)) return false;
        var result = Sight.ray(player, Vec3.atCenterOf(pos), Sight.RANGE, ClipContext.Fluid.ANY);
        return result != null && result.getType() == HitResult.Type.MISS;
    }

    private BlockPos standing(BlockPos column) {
        var floor = terrain.at(new NavigationRoute.Cell(column.getX(), column.getZ()));
        if (!floor.usable() || floor.y() != Math.rint(floor.y())) return null;
        var feet = column.atY((int) floor.y());
        if (!permitted(feet) || !permitted(feet.above()) || !permitted(feet.below())
                || terrain.leaves(new NavigationRoute.Cell(feet.getX(), feet.getZ()))) return null;
        return feet;
    }

    private Report report(Kind kind, BlockPos target, BlockPos approach) {
        return new Report(kind, point(target), point(approach), player.getUUID(), player.level().getGameTime());
    }

    // A sight line down the centre of a hand-cut stair also ends at deep rock.
    // Look for space beside the descent, below the height of the original bank.
    private boolean widens(BlockPos from, Direction direction) {
        for (int distance : new int[]{2, 4}) {
            var lower = from.relative(direction, distance).below();
            if (clear(lower.relative(direction.getClockWise())) || clear(lower.relative(direction.getCounterClockWise())))
                return true;
        }
        return false;
    }

    // A roofed cave needs a visible continuation. An open ravine instead needs a
    // deep first-hit rock face beyond a walkable lip, never a blind step off a cliff.
    Report mouth(BlockPos outside, Direction direction) {
        var from = standing(outside);
        if (from == null || !clear(from.above(4))) return null;
        var feet = standing(from.relative(direction));
        if (feet == null || feet.getY() < Prospect.DIAMOND_LEVEL || feet.getY() > from.getY() || feet.getY() < from.getY() - 1)
            return null;
        var support = feet.below();
        var hit = Sight.soil(player, Vec3.atBottomCenterOf(feet).add(0, -0.01, 0));
        if (!Sight.hits(hit, support) || hit.getDirection() != Direction.UP) return null;
        var block = player.level().getBlockState(support);
        if (!CaveRoute.natural(block) && !Excavate.soil(block)) return null;
        if (CaveRoute.ravine(player, claims, feet, direction))
            return widens(from, direction) ? report(Kind.CAVE, feet, from) : null;
        if (!CaveRoute.natural(block)) return null;
        var landing = standing(feet.relative(direction));
        if (landing == null || landing.getY() > feet.getY() || feet.getY() - landing.getY() > 1
                || !clear(feet.relative(direction, 2).above())) return null;
        if (landing.getY() < from.getY() && !widens(from, direction)) return null;
        var roof = Sight.ray(player, Vec3.atCenterOf(feet.relative(direction, 2).above(5)),
                Sight.RANGE, ClipContext.Fluid.ANY);
        if (roof == null || roof.getType() != HitResult.Type.BLOCK || roof.getBlockPos().getY() < feet.getY() + 2
                || !permitted(roof.getBlockPos()) || !Excavate.stairRock(player.level().getBlockState(roof.getBlockPos())))
            return null;
        return report(Kind.CAVE, feet, from);
    }

    private static Kind kind(BlockState state) {
        if (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)) return Kind.IRON;
        if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) return Kind.DIAMOND;
        if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) return Kind.COAL;
        if (state.is(Blocks.CRAFTING_TABLE)) return Kind.BENCH;
        if (state.is(Blocks.FURNACE)) return Kind.FURNACE;
        if (state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE)) return Kind.ROCK;
        return null;
    }

    Report face(float yaw, float pitch) {
        var end = player.getEyePosition().add(Vec3.directionFromRotation(pitch, yaw).scale(16));
        var hit = Sight.ray(player, end, Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() == Direction.DOWN)
            return null;
        var pos = hit.getBlockPos();
        if (!permitted(pos)) return null;
        var type = kind(player.level().getBlockState(pos));
        if (type == null) return null;
        if (hit.getDirection() == Direction.UP) {
            if (type != Kind.ROCK && type != Kind.IRON && type != Kind.COAL) return null;
            // Looking down from above a ledge can hide its vertical face. Require
            // a visible lower tread from which that same side can be checked again.
            for (var side : Direction.Plane.HORIZONTAL) {
                var from = standing(pos.relative(side));
                if (from != null && from.getY() == pos.getY()) return report(type, pos, from);
            }
            return null;
        }
        var from = standing(pos.relative(hit.getDirection()));
        if (from == null || pos.getY() < from.getY() || pos.getY() > from.getY() + 1) return null;
        return report(type, pos, from);
    }

    static Direction heading(Report report) {
        int dx = report.target().x() - report.approach().x();
        if (dx != 0) return dx > 0 ? Direction.EAST : Direction.WEST;
        return report.target().z() > report.approach().z() ? Direction.SOUTH : Direction.NORTH;
    }

    boolean confirms(Report report) {
        var target = block(report.target());
        var approach = block(report.approach());
        if (!player.blockPosition().equals(approach) || !approach.equals(standing(approach))
                || !permitted(target)) return false;
        if (report.kind() == Kind.CAVE) {
            var fresh = mouth(approach, heading(report));
            return fresh != null && fresh.target().equals(report.target());
        }
        if (report.kind() == Kind.STAIR) {
            if (!target.equals(standing(target)) || !clear(target.above(2))) return false;
            var hit = Sight.soil(player, Vec3.atBottomCenterOf(target).add(0, -0.01, 0));
            if (!Sight.hits(hit, target.below()) || hit.getDirection() != Direction.UP) return false;
            var floor = player.level().getBlockState(target.below());
            return CaveRoute.natural(floor) || Excavate.soil(floor);
        }
        var hit = Sight.ray(player, Prospect.nearFace(target, heading(report)), Sight.RANGE, ClipContext.Fluid.ANY);
        return Sight.hits(hit, target) && kind(player.level().getBlockState(target)) == report.kind();
    }
}
