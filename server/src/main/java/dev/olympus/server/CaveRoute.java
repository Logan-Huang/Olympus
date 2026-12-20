package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One reversible step into a witnessed opening. No heightmaps, cave locations or chunk queries. */
final class CaveRoute {
    record Choice(BlockPos feet, Direction heading, int score, boolean ore) {}

    private CaveRoute() {}

    static Choice next(EntityPlayerMPFake p, MineTrail trail, Claims claims, Direction preferred, boolean ironOnly) {
        var here = p.blockPosition();
        var terrain = new NavigationTerrain(p, false, true);
        var floor = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!floor.usable()) return null;
        Choice best = null;
        for (var dir : new Direction[]{preferred, preferred.getClockWise(), preferred.getCounterClockWise(), preferred.getOpposite()}) {
            var end = here.relative(dir);
            if (trail.avoidReturn(here, dir) || claims.inYard(end) || claims.building(end)) continue;
            var surface = terrain.at(new NavigationRoute.Cell(end.getX(), end.getZ()));
            if (!surface.reachableFrom(floor, surface.y()) || surface.y() != Math.rint(surface.y())
                    || Math.abs(here.getY() - surface.y()) > 1 || surface.y() < -53) continue;
            var feet = end.atY((int) surface.y());
            if (trail.tread(feet.below()) || !Protection.permits(p, feet) || claims.building(feet.below())) continue;
            var support = feet.below();
            if (!Sight.hits(Sight.ray(p, Vec3.atCenterOf(support).add(0, 0.49, 0)), support)) continue;
            var rock = p.level().getBlockState(support);
            if (!natural(rock)) continue;
            // Never step beside visible lava. Poseidon died after a cave step left lava one block ahead.
            if (LavaWatch.visible(p, feet, 2) != null) continue;

            // Sight lines end at the first solid face. A visible vein takes priority over digging.
            int ore = 0;
            for (int pitch : new int[]{-3, -1, 1, 3}) {
                var hit = Sight.ray(p, Vec3.atCenterOf(here.relative(dir, 9)).add(0, pitch, 0));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos();
                if (claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) continue;
                var state = p.level().getBlockState(pos);
                if (!Excavate.ore(state) || Excavate.pick(p, state) < 0) continue;
                int value = state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE) ? ironOnly ? 0 : 6
                        : state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE) ? 5
                        : state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE) ? 2 : ironOnly ? 0 : 1;
                ore = Math.max(ore, value);
            }
            // A rocky slope into a chamber beats a level tunnel. Do not follow every flat stone shelf.
            var arch = Sight.ray(p, Vec3.atCenterOf(feet.relative(dir, 3).above(5)));
            boolean roof = arch != null && arch.getType() == HitResult.Type.BLOCK
                    && arch.getBlockPos().getY() >= feet.getY() + 2 && natural(p.level().getBlockState(arch.getBlockPos()));
            var open = Sight.ray(p, Vec3.atCenterOf(feet.relative(dir, 2).above()));
            boolean clear = open != null && open.getType() == HitResult.Type.MISS;
            int delta = feet.getY() - here.getY();
            // Keep the return route at least two blocks high. A half-cut wall is not a cave entrance.
            if (delta > 0 || ore == 0 && (!clear || !roof && delta == 0)) continue;
            int score = ore * 30 + (roof ? 5 : 0) - delta * 9 + (preferred == dir ? 2 : 0);
            if (best == null || score > best.score()) best = new Choice(feet, dir, score, ore > 0);
        }
        return best;
    }

    static boolean natural(BlockState state) {
        return state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.TUFF)
                || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE)
                || state.is(Blocks.DRIPSTONE_BLOCK) || Excavate.ore(state);
    }
}
