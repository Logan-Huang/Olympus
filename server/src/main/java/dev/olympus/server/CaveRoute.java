package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.ToIntFunction;

/** One reversible step into a witnessed opening. No heightmaps, cave locations or chunk queries. */
final class CaveRoute {
    record Choice(BlockPos feet, Direction heading, int score, boolean ore, boolean chamber) {}

    private CaveRoute() {}

    static boolean ravine(EntityPlayerMPFake p, Claims claims, BlockPos lip, Direction dir) {
        // A grassy bank often hides the rock straight ahead while leaving a side
        // wall plainly visible across the cut. Keep the fan within sight range.
        for (int side : new int[]{0, -7, 7}) for (int down : new int[]{7, 12}) {
            var end = Vec3.atCenterOf(lip.relative(dir, 11).relative(dir.getClockWise(), side).below(down));
            var hit = Sight.soil(p, end);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var face = hit.getBlockPos();
            if (face.getY() <= lip.getY() - 4 && !claims.inYard(face) && !claims.building(face) && !Craters.homeGround(p.level(), face)
                    && Protection.permits(p, face) && natural(p.level().getBlockState(face))) return true;
        }
        return false;
    }

    /** A tunnel can open halfway up a cavern wall. See the gap and the lower
     * rock face again on each cut. Only suggest a tangent along the bank,
     * never walk into the gap or infer support behind a visible block. */
    static Direction bankStep(EntityPlayerMPFake p, MineTrail trail, Claims claims, Direction preferred) {
        var here = p.blockPosition();
        for (var out : new Direction[]{preferred, preferred.getClockWise(), preferred.getCounterClockWise(), preferred.getOpposite()}) {
            var lip = here.relative(out);
            var gap = Sight.soil(p, Vec3.atCenterOf(lip.below(2)).add(0, 0.45, 0));
            if (gap == null || gap.getType() != HitResult.Type.MISS) continue;
            var low = Sight.soil(p, Vec3.atCenterOf(here.relative(out, 6).below(12)));
            if (low == null || low.getType() != HitResult.Type.BLOCK || low.getBlockPos().getY() > here.getY() - 3
                    || !natural(p.level().getBlockState(low.getBlockPos()))) continue;
            var right = out.getClockWise();
            if (right.getOpposite() == preferred) right = preferred;
            for (var along : new Direction[]{right, right.getOpposite()}) {
                var bank = here.relative(along);
                if (trail.avoidReturn(here, along) || trail.tread(bank.below()) || trail.tread(bank)
                        || trail.tread(bank.below(2)) || claims.inYard(bank) || claims.building(bank) || Craters.homeGround(p.level(), bank)
                        || !Protection.permits(p, bank)) continue;
                // Each call only needs evidence of the next visible cut.
                for (int dy = 1; dy >= -1; dy--) {
                    var pos = bank.above(dy);
                    var hit = Sight.soil(p, Vec3.atCenterOf(pos).add(0, dy < 0 ? 0.43 : 0, 0));
                    if (hit == null) break;
                    if (hit.getType() == HitResult.Type.MISS) continue;
                    if (Sight.hits(hit, pos) && natural(p.level().getBlockState(pos))
                            && LavaWatch.visible(p, bank.below(), 2) == null) return along;
                    break;
                }
            }
        }
        return null;
    }

    static Choice next(EntityPlayerMPFake p, MineTrail trail, Claims claims, Direction preferred, ToIntFunction<Item> priority) {
        var here = p.blockPosition();
        var terrain = new NavigationTerrain(p, false, true);
        var floor = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!floor.usable()) return null;
        Choice best = null;
        for (var dir : new Direction[]{preferred, preferred.getClockWise(), preferred.getCounterClockWise(), preferred.getOpposite()}) {
            var end = here.relative(dir);
            if (trail.avoidReturn(here, dir) || claims.inYard(end) || claims.building(end) || Craters.homeGround(p.level(), end)) continue;
            var surface = terrain.at(new NavigationRoute.Cell(end.getX(), end.getZ()));
            if (!surface.reachableFrom(floor, surface.y()) || surface.y() != Math.rint(surface.y())
                    || Math.abs(here.getY() - surface.y()) > 1 || surface.y() < Prospect.DIAMOND_LEVEL) continue;
            var feet = end.atY((int) surface.y());
            if (trail.tread(feet.below()) || !Protection.permits(p, feet) || claims.building(feet.below())) continue;
            var support = feet.below();
            if (!Sight.hits(Sight.ray(p, Vec3.atCenterOf(support).add(0, 0.49, 0)), support)) continue;
            var rock = p.level().getBlockState(support);
            boolean rockFloor = natural(rock);
            if (!rockFloor && !Excavate.soil(rock)) continue;
            // Never step beside visible lava. Poseidon died after a cave step left lava one block ahead.
            if (LavaWatch.visible(p, feet, 2) != null) continue;

            // Sight lines end at the first solid face. A visible vein takes priority over digging.
            int ore = 0;
            for (int side : new int[]{0, -3, 3}) for (int pitch : new int[]{-8, -4, -1, 1, 3}) {
                var hit = Sight.soil(p, Vec3.atCenterOf(here.relative(dir, 10)
                        .relative(dir.getClockWise(), side)).add(0, pitch, 0));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos();
                if (claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) continue;
                var state = p.level().getBlockState(pos);
                if (!Excavate.ore(state) || Excavate.pick(p, state) < 0) continue;
                ore = Math.max(ore, priority.applyAsInt(ExposedOre.product(state)));
            }
            // A rocky slope into a chamber beats a level tunnel. Do not follow every flat stone shelf.
            var arch = Sight.ray(p, Vec3.atCenterOf(feet.relative(dir, 3).above(5)));
            boolean roof = arch != null && arch.getType() == HitResult.Type.BLOCK
                    && arch.getBlockPos().getY() >= feet.getY() + 2 && natural(p.level().getBlockState(arch.getBlockPos()));
            var open = Sight.ray(p, Vec3.atCenterOf(feet.relative(dir, 2).above()));
            boolean clear = open != null && open.getType() == HitResult.Type.MISS;
            int delta = feet.getY() - here.getY();
            // The terrain check above verified jump clearance. Only climb a
            // shelf toward a visible seam, never onto a half-cut wall by default.
            if (delta > 0 && ore == 0) continue;
            // A high chamber can have a perfectly level stone floor and
            // no roof within the short arch check. Require open headroom
            // plus a witnessed high stone ceiling to distinguish it from a hillside.
            boolean chamber = false;
            if (rockFloor && clear && !roof && delta == 0 && here.getY() < 48) {
                var ceiling = Sight.ray(p, Vec3.atCenterOf(feet.relative(dir, 3).above(24)));
                chamber = ceiling != null && ceiling.getType() == HitResult.Type.BLOCK
                        && ceiling.getBlockPos().getY() >= feet.getY() + 5
                        && natural(p.level().getBlockState(ceiling.getBlockPos()));
            }
            boolean gorge = !roof && !chamber && ravine(p, claims, feet, dir);
            if (ore == 0 && !chamber && !gorge && !(delta < 0 && trail.length() > 1)
                    && (!rockFloor || !clear || !roof && delta == 0)) continue;
            int score = ore * 30 + (chamber ? 12 : roof || gorge ? 5 : 0) - delta * 9 + (preferred == dir ? 2 : 0);
            if (best == null || score > best.score()) best = new Choice(feet, dir, score, ore > 0, chamber);
        }
        return best;
    }

    static boolean natural(BlockState state) {
        return Excavate.stairRock(state) || state.is(Blocks.DRIPSTONE_BLOCK) || Excavate.ore(state);
    }
}
