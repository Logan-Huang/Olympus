package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

/** Use public chunk coordinates and witnessed shoreline, never a structure or block-entity scan. */
final class TreasureFinds {
    private record Sighting(BlockPos pos, int tick) {}
    private final LinkedHashMap<Long, Sighting> sand = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Sighting> water = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Integer> retry = new LinkedHashMap<>();
    private int nextCheck;

    private static <T> void put(LinkedHashMap<Long, T> chart, long key, T value) {
        chart.putLast(key, value);
        if (chart.size() > 128) chart.pollFirstEntry();
    }

    void seen(EntityPlayerMPFake p, BlockPos pos, BlockState state, int tick) {
        if (shore(state)) {
            int x = TreasureSite.column(pos.getX()), z = TreasureSite.column(pos.getZ());
            put(sand, BlockPos.asLong(x, 0, z), new Sighting(new BlockPos(x, pos.getY(), z), tick));
        } else if (state.is(Blocks.WATER) && state.getFluidState().isSource()) {
            put(water, BlockPos.asLong(pos.getX() >> 2, 0, pos.getZ() >> 2), new Sighting(pos.immutable(), tick));
        }
    }

    private boolean nearWater(BlockPos at, int now) {
        for (var sea : water.values())
            if (now - sea.tick <= 1200 && TreasureSite.coast(at.getY() - sea.pos.getY(), at.distSqr(sea.pos))) return true;
        return false;
    }

    // A ray at a block centre often hits the bank in front of a low water
    // surface. Use one extra eye ray per shoreline pass just below that surface.
    void lookForWater(EntityPlayerMPFake p, BlockPos sand, int turn, int now) {
        var column = new BlockPos(TreasureSite.column(sand.getX()), sand.getY(), TreasureSite.column(sand.getZ()));
        var sample = column.relative(Direction.from2DDataValue(turn & 3), Math.floorMod(turn / 4, 15));
        var hit = Sight.ray(p, Vec3.atCenterOf(sample).add(0, .35, 0), Sight.RANGE, ClipContext.Fluid.ANY);
        if (!Sight.hits(hit, sample) || !Protection.permits(p, sample)) return;
        var state = p.level().getBlockState(sample);
        if (state.is(Blocks.WATER)) seen(p, sample, state, now);
    }

    /** Only one survey attempt per team per second. A sighting suggests where to look, not what is there. */
    Skill plan(EntityPlayerMPFake p, Tasks tasks) {
        if (sand.isEmpty() || water.isEmpty() || !VillageFinds.ready(p, tasks)
                || p.getHealth() < 12 || p.getFoodData().getFoodLevel() < 8 || TreasureDig.stock(p) == 0) return null;
        int now = p.level().getServer().getTickCount();
        if (now < nextCheck) return null;
        var claims = tasks.claims();
        Map.Entry<Long, Sighting> nearby = null;
        double distance = 17 * 17;
        for (var entry : sand.entrySet()) {
            var sighting = entry.getValue();
            double d = p.blockPosition().distSqr(sighting.pos);
            if (d < distance && now - sighting.tick <= 1200 && now >= retry.getOrDefault(entry.getKey(), 0)) {
                distance = d;
                nearby = entry;
            }
        }
        if (nearby == null) return null;
        nextCheck = now + 20;
        var hint = nearby.getValue().pos;
        put(retry, nearby.getKey(), now + 120);
        if (!nearWater(hint, now) || claims.nearSettlement(hint)) return null;
        // A sighting anywhere in this chunk suggests a column. Aim at the
        // column itself since the beach often slopes down to the water.
        var target = surface(p, claims, hint);
        if (target == null || claims.nearSettlement(target)) return null;
        boolean wet = p.level().getBlockState(target).is(Blocks.WATER);
        BlockPos stand = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var ground = target.relative(side);
            if (VillageFinds.allowed(p, claims, ground) && bank(p, ground)
                    && (stand == null || p.blockPosition().distSqr(ground.above()) < p.blockPosition().distSqr(stand)))
                stand = ground.above();
        }
        if (stand == null) return null;
        var job = new TreasureDig(tasks, target, stand, wet);
        if (!claims.acquire(p, target, job)) return null;
        put(retry, nearby.getKey(), now + 12000);
        return job;
    }

    private static BlockPos surface(EntityPlayerMPFake p, Claims claims, BlockPos hint) {
        for (int offset : new int[]{0, -1, 1, -2, 2}) {
            var at = hint.above(offset);
            if (!VillageFinds.allowed(p, claims, at)) continue;
            var hit = Sight.ray(p, Vec3.atCenterOf(at).add(0, .35, 0), Sight.RANGE, ClipContext.Fluid.ANY);
            if (!Sight.hits(hit, at) || hit.getDirection() != Direction.UP) continue;
            var state = p.level().getBlockState(at);
            if (shore(state) || state.is(Blocks.WATER) && state.getFluidState().isSource()) return at;
        }
        return null;
    }

    static boolean shore(BlockState state) {
        return state.is(Blocks.SAND) || state.is(Blocks.GRAVEL);
    }

    static boolean bank(EntityPlayerMPFake p, BlockPos at) {
        var hit = Sight.soil(p, Vec3.atCenterOf(at).add(0, .49, 0));
        return Sight.hits(hit, at) && hit.getDirection() == Direction.UP && shore(p.level().getBlockState(at));
    }
}
