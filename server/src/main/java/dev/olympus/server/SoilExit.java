package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A stranded scout may cut a single tread in an exposed dirt bank, never its own floor. */
final class SoilExit extends JobSteps {
    private final Claims claims;
    private final BlockPos from;
    private final Direction side;
    private int cuts;
    private boolean climbed;

    private SoilExit(Claims claims, BlockPos from, Direction side) {
        this.claims = claims;
        this.from = from;
        this.side = side;
    }

    BlockPos start() { return from; }

    static SoilExit find(EntityPlayerMPFake p, Claims claims, NavigationTerrain terrain, BlockPos previous) {
        var from = p.blockPosition().immutable();
        if (p.level() != p.level().getServer().overworld() || claims.inYard(from) || claims.building(from)
                || !p.onGround() || p.isInLiquid() || p.isOnFire() || !Protection.permits(p, from)) return null;
        var here = terrain.at(new NavigationRoute.Cell(from.getX(), from.getZ()));
        if (!here.usable() || !here.jumpClear() || here.y() != from.getY()) return null;
        boolean climbing = previous != null && previous.getY() == from.getY() - 1 && from.below().distManhattan(previous) == 1;
        SoilExit best = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var neighbor = from.relative(side);
            var surface = terrain.at(new NavigationRoute.Cell(neighbor.getX(), neighbor.getZ()));
            // One tread above a dead end, neither returning to the shelf
            // nor dropping two or three blocks down the cliff is an exit.
            // Other reachable steps take priority over cutting another.
            if (surface.reachableFrom(here, surface.y())) {
                if (climbing && (surface.y() < here.y() - 1 || neighbor.below().equals(previous)
                        && surface.level(previous.getY()))) continue;
                return null;
            }
            var trial = new SoilExit(claims, from, side);
            if (!trial.soil(p, 0) || !trial.soil(p, 1) || !trial.clear(p, 3)) continue;
            if (trial.clear(p, 2)) best = trial;
            else if (best == null && trial.soil(p, 2)) best = trial;
        }
        return best;
    }

    private BlockPos cell(int height) { return from.relative(side).above(height); }

    private Vec3 lip(int height) {
        return Vec3.atCenterOf(cell(height)).subtract(side.getUnitVec3().scale(0.45));
    }

    private boolean permitted(EntityPlayerMPFake p, BlockPos pos) {
        return !claims.inYard(pos) && !claims.building(pos) && Protection.permits(p, pos);
    }

    private boolean soil(EntityPlayerMPFake p, int height) {
        var pos = cell(height);
        if (!permitted(p, pos) || !Sight.hits(Sight.ray(p, lip(height), Sight.RANGE, ClipContext.Fluid.ANY), pos))
            return false;
        var block = p.level().getBlockState(pos);
        return block.is(Blocks.DIRT) || block.is(Blocks.GRASS_BLOCK);
    }

    private boolean clear(EntityPlayerMPFake p, int height) {
        var pos = cell(height);
        if (!permitted(p, pos)) return false;
        var hit = Sight.ray(p, lip(height), Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.MISS && !Sight.hits(hit, pos)) return false;
        var block = p.level().getBlockState(pos);
        return hit.getType() == HitResult.Type.MISS && block.isAir() || NavigationTerrain.cover(block);
    }

    @Override String name() { return "cutting a step out of a dirt bank"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (climbed) return null;
        if (!from.equals(p.blockPosition()) || !soil(p, 0) || !clear(p, 3)) return fail("bank changed");
        for (int height = 2; height >= 1; height--) {
            if (clear(p, height)) continue;
            if (cuts++ >= 2 || !soil(p, height)) return fail("bank obstructed");
            var pos = cell(height);
            return new Excavate(claims, pos, p.level().getBlockState(pos), lip(height));
        }
        climbed = true;
        return new Walk(cell(1), 0.28);
    }
}
