package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Whoever digs soil sometimes takes the roof off a cave, and the next one falls in. Put a block of earth back into the gap
 * as soon as the bottom is seen to be missing. May follow a cut of its own: then it ends with that cut when all is well.
 */
final class CaveLid implements Skill {
    private static final int TRIES = 5, MOST = 200;
    /** Thin ground the crew has already gone through once. Nobody digs there again. */
    private static final Set<GlobalPos> HOLLOW = new LinkedHashSet<>();
    private final Claims claims;
    private final BlockPos gap;
    private final Set<BlockPos> tried = new HashSet<>();
    private Skill child;
    private boolean cutting;
    private int tries;
    private Outcome ended = Outcome.SUCCESS;

    /** @param cut takes the block in {@code gap} out first, or null when it is gone already */
    CaveLid(Claims claims, Skill cut, BlockPos gap) {
        this.claims = claims;
        this.gap = gap.immutable();
        child = cut;
        cutting = cut != null;
    }

    static boolean hollow(EntityPlayerMPFake p, BlockPos pos) { return HOLLOW.contains(GlobalPos.of(p.level().dimension(), pos)); }

    /** An empty cell with nothing under it, seen from here. */
    static boolean open(EntityPlayerMPFake p, BlockPos gap) {
        var level = p.level();
        if (!level.getBlockState(gap).isAir()) return false;
        var under = Vec3.atBottomCenterOf(gap).add(0, -0.05, 0);
        var hit = Sight.ray(p, under);
        return (hit == null || hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(under) < 0.0004)
                && level.getBlockState(gap.below()).getCollisionShape(level, gap.below()).isEmpty();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (!cutting) child.stop(p);
            child = null;
            if (cutting) {
                cutting = false;
                // The drop may be down there, too.
                if (!open(p, gap) || p.getInventory().countItem(Items.DIRT) == 0) return result;
                ended = result;
                HOLLOW.add(GlobalPos.of(p.level().dimension(), gap));
                if (HOLLOW.size() > MOST) HOLLOW.remove(HOLLOW.iterator().next());
                Olympus.LOG.info("event=cave_opened agent={} at={}", p.getScoreboardName(), gap.toShortString());
            }
            return Outcome.RUNNING;
        }
        if (!p.level().getBlockState(gap).isAir()) return ended;
        if (++tries > TRIES || p.getInventory().countItem(Items.DIRT) == 0) return Outcome.FAILED;
        if (Place.support(p, gap, false) != null) {
            child = new Place(claims, "dirt", gap);
            return Outcome.RUNNING;
        }
        // The far wall of the gap shows from beside it.
        var terrain = new NavigationTerrain(p);
        for (var side : Direction.Plane.HORIZONTAL) for (int up : new int[]{1, 0, 2}) {
            var at = gap.relative(side).above(up);
            if (tried.contains(at) || at.equals(p.blockPosition())
                    || !terrain.at(new NavigationRoute.Cell(at.getX(), at.getZ())).level(at.getY()) || !Protection.permits(p, at)) continue;
            tried.add(at);
            child = new Walk(at, 0.3);
            return Outcome.RUNNING;
        }
        return Outcome.FAILED;
    }

    @Override public String detail() { return child != null && cutting ? child.detail() : "closing a cave roof"; }
    @Override public String skillName() { return cutting && child != null ? child.skillName() : "cave lid"; }
    @Override public boolean canResumeAway() { return child == null || child.canResumeAway(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }
}
