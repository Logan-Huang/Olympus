package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Why a builder who wants earth walks on instead of digging. Asks the conditions of SchematicSupply.dig one by one for every
 * earth block in reach, at the moment that search has found nothing. It reads the real blocks and changes nothing.
 */
final class DirtTrouble {
    /** Earth blocks looked at, those each condition refuses, and those that only this one refuses. */
    private int walks, earth, bare;
    private final Map<String, Integer> refused = new HashMap<>(), alone = new HashMap<>();
    /** Walks that would not have been needed without this one condition. */
    private final Map<String, Integer> saved = new HashMap<>();
    private final Map<Integer, Integer> starts = new HashMap<>();

    /** At most 98 blocks, once for each walk. */
    void look(EntityPlayerMPFake p, SchematicBuild build, BlockPos from, BlockPos to, int away) {
        walks++;
        starts.merge(away / 4 * 4, 1, Integer::sum);
        var claims = StockProbe.tasks().claims();
        var level = p.level();
        var feet = p.blockPosition();
        var enough = new TreeSet<String>();
        boolean any = false;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -1; dy <= 0; dy++) {
            if (Math.abs(dx) + Math.abs(dz) < 2) continue;
            var at = feet.offset(dx, dy, dz);
            var state = level.getBlockState(at);
            var top = new Vec3(at.getX() + 0.5, at.getY() + 0.98, at.getZ() + 0.5);
            if (!state.is(Blocks.DIRT) && !state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.COARSE_DIRT)
                    || p.getEyePosition().distanceTo(top) > 4.3) continue;
            any = true;
            earth++;
            var above = level.getBlockState(at.above());
            var why = new TreeSet<String>();
            if (SchematicSupply.near(at, from, to, 3) || claims.inYard(at) && !claims.inYard(at, build)) why.add("own yard");
            if (claims.inYard(at, build)) why.add("other yard");
            if (claims.building(at)) why.add("plan of a house");
            var hit = Sight.ray(p, top);
            if (!Sight.hits(hit, at)) why.add(hit != null && hit.getType() == HitResult.Type.BLOCK && level.getBlockState(hit.getBlockPos()).is(Blocks.SNOW)
                    ? hit.getBlockPos().equals(at.above()) ? "snow on it" : "snow before it" : "hidden");
            if (!above.isAir() && !above.canBeReplaced() || !above.getFluidState().isEmpty()) why.add("covered");
            if (CaveLid.hollow(p, at)) why.add("hollow");
            if (CaveLid.taken(p, at)) why.add("dug before");
            if (!Protection.permits(p, at)) why.add("protected");
            if (Place.occupied(p, at.above())) why.add("somebody on it");
            if (!ShallowCut.leavesAWayOut(new SchematicRoute.Cell(at.getX(), at.getY(), at.getZ()), cell -> {
                var pos = new BlockPos(cell.x(), cell.y(), cell.z());
                return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
            }, cell -> Sight.hits(Sight.ray(p, new Vec3(cell.x() + 0.5, cell.y() + 0.98, cell.z() + 0.5)), new BlockPos(cell.x(), cell.y(), cell.z()))))
                why.add("no way out seen");
            why.forEach(w -> refused.merge(w, 1, Integer::sum));
            if (why.size() == 1) { alone.merge(why.first(), 1, Integer::sum); enough.add(why.first()); }
            // The way out is judged by the same look, so snow answers both questions at once.
            if (why.equals(java.util.Set.of("no way out seen", "snow on it"))) enough.add("snow on it and around it");
            if (why.isEmpty()) bare++;
        }
        if (!any) enough.add("no earth in reach");
        else if (enough.isEmpty()) enough.add("several at once");
        enough.forEach(w -> saved.merge(w, 1, Integer::sum));
    }

    @Override public String toString() {
        return "walks=" + walks + " startedAt(blocks from the plot)=" + new java.util.TreeMap<>(starts) + " earthLookedAt=" + earth + " refusedBy=" + refused
                + " refusedByThisAlone=" + alone + " free=" + bare + " walksSavedWithout=" + saved;
    }
}
