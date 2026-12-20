package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Jump from a dry island to a dry bank only when normal steps are exhausted. */
final class ShoreHop implements Skill {
    private final BlockPos start;
    private final BlockPos bank;
    private final Direction launch;
    private int ticks;
    private int takeoff;
    private boolean airborne;

    private ShoreHop(BlockPos start, BlockPos bank, Direction launch) {
        this.launch = launch;
        this.start = start;
        this.bank = bank;
    }

    static ShoreHop find(EntityPlayerMPFake p, NavigationTerrain terrain) {
        if (!p.onGround() || p.isInLiquid() || p.isOnFire() || p.isPassenger() || p.getFoodData().getFoodLevel() < 7
                || p.getHealth() <= 10 || p.getDeltaMovement().horizontalDistance() > 0.04) return null;
        var pos = p.blockPosition();
        if (p.position().distanceToSqr(Vec3.atBottomCenterOf(pos)) > 0.16 || !Protection.permits(p, pos)) return null;
        var floor = terrain.at(new Cell(pos.getX(), pos.getZ()));
        if (!floor.usable() || !floor.jumpClear() || floor.y() != pos.getY()) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var adjacent = pos.relative(side);
            var next = terrain.at(new Cell(adjacent.getX(), adjacent.getZ()));
            if (next.reachableFrom(floor, next.y())) return null;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            var water = pos.relative(side);
            if (!openWater(p, terrain, water)) continue;
            for (var turn : new Direction[]{side.getClockWise(), side.getCounterClockWise(), side}) {
                var land = water.relative(turn);
                var landing = terrain.at(new Cell(land.getX(), land.getZ()));
                boolean seen = landing.usable() && landing.jumpClear() && (landing.y() == pos.getY()
                        || side != turn && landing.y() == pos.getY() + 1);
                boolean corner = turn != side && !openWater(p, terrain, pos.relative(turn));
                if (corner && !naturalWall(p, pos.relative(turn), turn)) continue;
                // The center ray can graze the side wall exactly at its corner. Confirm the
                // exposed lip first. The whole landing is rechecked from the launch position.
                if (!seen && (!corner || !lip(p, terrain, land, side, turn))) continue;
                var goal = new BlockPos(land.getX(), seen ? (int)landing.y() : pos.getY() + 1, land.getZ());
                if (!Protection.permits(p, goal) || !Protection.permits(p, goal.below())) continue;
                return new ShoreHop(pos.immutable(), goal, corner ? side : null);
            }
        }
        return null;
    }

    private static boolean lip(EntityPlayerMPFake p, NavigationTerrain terrain, BlockPos block, Direction side, Direction turn) {
        var edge = Vec3.atCenterOf(block).add(side.getUnitVec3().scale(0.31))
                .subtract(turn.getUnitVec3().scale(0.29)).add(0, 0.49, 0);
        var hit = Sight.ray(p, edge, Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, block) || hit.getDirection() != Direction.UP || !Protection.permits(p, block)) return false;
        var state = p.level().getBlockState(block);
        if (!state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.DIRT) && !state.is(Blocks.STONE)) return false;
        for (double height : new double[]{0.2, 1.1, 1.85, 2.1, 3.1})
            if (!terrain.clear(edge.x, block.getY() + 1 + height, edge.z)) return false;
        return true;
    }

    // A natural bank can end below the peak of the jump. Check the exposed side of each
    // layer, including clear air above its top. Reject gaps, overhangs, plants and liquids.
    private static boolean naturalWall(EntityPlayerMPFake p, BlockPos base, Direction side) {
        boolean aboveBank = false;
        for (int height = 0; height <= 3; height++) {
            var pos = base.above(height);
            var face = Vec3.atCenterOf(pos).subtract(side.getUnitVec3().scale(0.47));
            if (!Protection.permits(p, pos)) return false;
            var ray = Sight.ray(p, face, Sight.RANGE, ClipContext.Fluid.ANY);
            if (ray == null) return false;
            if (height >= 2 && ray.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                    && p.level().getBlockState(pos).isAir()) {
                aboveBank = true;
                continue;
            }
            if (aboveBank || !Sight.hits(ray, pos)) return false;
            var state = p.level().getBlockState(pos);
            if (!state.is(Blocks.DIRT) && !state.is(Blocks.STONE) && !state.is(Blocks.GRASS_BLOCK)
                    && !state.is(Blocks.ANDESITE) && !state.is(Blocks.GRAVEL)) return false;
        }
        return true;
    }

    private static boolean openWater(EntityPlayerMPFake p, NavigationTerrain terrain, BlockPos feet) {
        var water = feet.below();
        if (!Protection.permits(p, water) || !Protection.permits(p, feet)
                || !NavigationTerrain.loaded(p.level(), p.blockPosition(), water)) return false;
        var hit = Sight.ray(p, Vec3.atCenterOf(water), Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, water) || hit.getDirection() != Direction.UP || !p.level().getBlockState(water).is(Blocks.WATER)
                || !p.level().getFluidState(water).isSource()) return false;
        var center = Vec3.atBottomCenterOf(feet);
        for (double dy : new double[]{0.1, 1.1, 2.1, 3.1})
            if (!terrain.clear(center.x, center.y + dy, center.z)) return false;
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 22 || p.isInLiquid() || p.isOnFire() || p.hurtTime > 0 || !Protection.permits(p, bank))
            return Outcome.FAILED;
        if (!p.onGround()) airborne = true;
        var delta = Vec3.atBottomCenterOf(bank).subtract(p.position());
        if (airborne && p.onGround()) {
            // The front of the hitbox lands a tick or two before its center clears the lip.
            if (Math.abs(delta.y) > 0.01 || delta.horizontalDistance() > 0.82) return Outcome.FAILED;
            if (p.blockPosition().equals(bank) && delta.horizontalDistance() < 0.39) return Outcome.SUCCESS;
        }
        if (!airborne) {
            if (!p.blockPosition().equals(start)) return Outcome.FAILED;
            if (launch != null && p.position().subtract(Vec3.atBottomCenterOf(start)).dot(launch.getUnitVec3()) < 0.19 && ticks <= 3) {
                Navigator.steer(p, launch.getUnitVec3(), true);
                return Outcome.RUNNING;
            }
        }
        var observed = new NavigationTerrain(p, false).at(new Cell(bank.getX(), bank.getZ()));
        if (!observed.usable() || observed.y() != bank.getY() || !airborne && !observed.jumpClear()) return Outcome.FAILED;
        if (!airborne) {
            if (++takeoff > 3) return Outcome.FAILED;
            Survival.inputs(p).start(ActionType.JUMP, Action.once());
        }
        Navigator.steer(p, delta, delta.horizontalDistance() > p.getDeltaMovement().horizontalDistance() * 3 + 0.09);
        return Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement().start(ActionType.JUMP, null);
    }
    @Override public String detail() { return "jumping to a visible dry bank"; }
}
