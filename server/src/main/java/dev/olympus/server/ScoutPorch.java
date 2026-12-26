package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiFunction;

/** One chance to notice a porch after leaving a room. The ordinary exit walk still checks the whole lane and descent. */
final class ScoutPorch {
    enum Floor { PLANK, TREAD, GAP, UNKNOWN }

    private final EnumMap<Direction, Set<BlockPos>> checked = new EnumMap<>(Direction.class);
    private boolean offered;
    private BlockPos turn;

    /** Center on this adjacent plank before attempting the straight exit. Never aim diagonally across a gap. */
    BlockPos turn() { return turn; }

    Direction look(EntityPlayerMPFake p, SchematicBuild site, Claims claims) {
        if (offered || !ready(p, site)) return null;
        return row(p.blockPosition(), site.rally(), view(p, site, claims));
    }

    /** The first walk has settled. Recheck this lane only, including any new claims. */
    boolean atTurn(EntityPlayerMPFake p, SchematicBuild site, Claims claims, Direction out) {
        return turn != null && out != null && ready(p, site)
                && intact(p.blockPosition(), out, view(p, site, claims));
    }

    boolean intact(BlockPos feet, Direction out, BiFunction<BlockPos, Direction, Floor> observe) {
        return feet.equals(turn) && beside(feet, out, observe) != null;
    }

    private static boolean ready(EntityPlayerMPFake p, SchematicBuild site) {
        return site.active() && site.atSiteFloor(p.blockPosition()) && p.onGround() && !p.isInLiquid()
                && p.getY() == p.getBlockY() && p.hurtTime <= 0 && Farm.ready(p);
    }

    private static BiFunction<BlockPos, Direction, Floor> view(EntityPlayerMPFake p, SchematicBuild site, Claims claims) {
        return (at, out) -> {
            var support = at.below();
            if (!Protection.canWalk(p, support) || !Protection.canWalk(p, at) || !Protection.canWalk(p, at.above())
                    || claims.inYard(at, site)) return Floor.UNKNOWN;
            // Aim into the high half of a possible stair. A lower floor or intervening lip ends the look.
            var top = Vec3.atBottomCenterOf(at).subtract(out.getUnitVec3().scale(.25)).add(0, -.005, 0);
            var hit = Sight.soil(p, top);
            // A clear ray through the expected top tells us not to step there. It says nothing about the bottom.
            if (hit != null && hit.getType() == HitResult.Type.MISS) return Floor.GAP;
            if (!Sight.hits(hit, support) || hit.getDirection() != Direction.UP
                    || Math.abs(hit.getLocation().y - at.getY()) > .01) return Floor.UNKNOWN;
            var state = p.level().getBlockState(support);
            if (!state.getFluidState().isEmpty()) return Floor.UNKNOWN;
            if (state.is(BlockTags.PLANKS)) return Floor.PLANK;
            return state.is(BlockTags.STAIRS) && state.getValue(StairBlock.FACING) == out.getOpposite()
                    ? Floor.TREAD : Floor.UNKNOWN;
        };
    }

    /** A long detour along one wall must leave looks for the eventual opening on another side. */
    Direction row(BlockPos feet, BlockPos rally, BiFunction<BlockPos, Direction, Floor> observe) {
        int x = feet.getX() - rally.getX(), z = feet.getZ() - rally.getZ();
        if (offered || Math.abs(x) == Math.abs(z) || Math.max(Math.abs(x), Math.abs(z)) < 3) return null;
        var out = Math.abs(x) > Math.abs(z) ? x < 0 ? Direction.WEST : Direction.EAST
                : z < 0 ? Direction.NORTH : Direction.SOUTH;
        var starts = checked.computeIfAbsent(out, key -> new HashSet<>());
        if (starts.size() >= 8 || !starts.add(feet.immutable()) || observe.apply(feet, out) != Floor.PLANK) return null;
        var first = observe.apply(feet.relative(out), out);
        if (first == Floor.GAP) {
            turn = beside(feet.relative(out.getClockWise()), out, observe);
            if (turn == null) turn = beside(feet.relative(out.getCounterClockWise()), out, observe);
            if (turn == null) return null;
        } else if (!tread(feet, out, first, observe)) return null;
        offered = true;
        return out;
    }

    private static BlockPos beside(BlockPos side, Direction out, BiFunction<BlockPos, Direction, Floor> observe) {
        return observe.apply(side, out) == Floor.PLANK
                && tread(side, out, observe.apply(side.relative(out), out), observe) ? side : null;
    }

    private static boolean tread(BlockPos start, Direction out, Floor floor, BiFunction<BlockPos, Direction, Floor> observe) {
        for (int i = 2; i <= 4 && floor == Floor.PLANK; i++) {
            floor = observe.apply(start.relative(out, i), out);
        }
        return floor == Floor.TREAD;
    }
}
