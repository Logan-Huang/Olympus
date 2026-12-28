package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Whoever digs soil sometimes takes the roof off a cave, and the next one falls in. Put a block of earth back into the gap
 * as soon as the bottom is seen to be missing. May follow a cut of its own: then it ends with that cut when all is well.
 */
final class CaveLid implements Skill {
    private static final int TRIES = 5, MOST = 200, COLUMNS = 4096;
    /** Thin ground the crew has already gone through once. Nobody digs there again. */
    private static final Set<GlobalPos> HOLLOW = new LinkedHashSet<>();
    /** Columns a block of soil came out of, and how high it lay. The oldest go first. */
    private static final Map<GlobalPos, Integer> TAKEN = new LinkedHashMap<>();
    private final Claims claims;
    private final BlockPos gap;
    private final Set<BlockPos> tried = new HashSet<>();
    private Skill child;
    private boolean cutting;
    private int tries;
    private String said = "closing a cave roof";
    private Outcome ended = Outcome.SUCCESS;

    /** @param cut takes the block in {@code gap} out first, or null when it is gone already */
    CaveLid(Claims claims, Skill cut, BlockPos gap) {
        this.claims = claims;
        this.gap = gap.immutable();
        child = cut;
        cutting = cut != null;
    }

    static boolean hollow(EntityPlayerMPFake p, BlockPos pos) { return HOLLOW.contains(GlobalPos.of(p.level().dimension(), pos)); }

    /**
     * Below a block that somebody has already dug out of this column. Earth comes from one layer only, or the ground beside
     * a site ends up full of pits. A column that is filled up again may give its top block once more.
     */
    static boolean taken(EntityPlayerMPFake p, BlockPos pos) {
        return TAKEN.getOrDefault(GlobalPos.of(p.level().dimension(), pos.atY(0)), Integer.MIN_VALUE) > pos.getY();
    }

    private static void take(EntityPlayerMPFake p, BlockPos pos) {
        var column = GlobalPos.of(p.level().dimension(), pos.atY(0));
        TAKEN.remove(column);
        TAKEN.put(column, pos.getY());
        if (TAKEN.size() > COLUMNS) TAKEN.remove(TAKEN.keySet().iterator().next());
    }

    /** An empty cell with nothing under it, seen from here. */
    static boolean open(EntityPlayerMPFake p, BlockPos gap) {
        var level = p.level();
        if (!level.getBlockState(gap).isAir()) return false;
        var under = Vec3.atBottomCenterOf(gap).add(0, -0.05, 0);
        var hit = Sight.throughGrass(p, under, Sight.VIEW, net.minecraft.world.level.ClipContext.Fluid.NONE);
        return (hit == null || hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(under) < 0.0004)
                && level.getBlockState(gap.below()).getCollisionShape(level, gap.below()).isEmpty();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (cutting) said = child.detail();
            // A cut that walks to its drop leaves the feet moving. The builder would run on into the next block to dig.
            child.stop(p);
            child = null;
            if (cutting) {
                cutting = false;
                if (p.level().getBlockState(gap).isAir()) take(p, gap);
                // The drop may be down there, too.
                if (!open(p, gap) || p.getInventory().countItem(Items.DIRT) == 0) return result;
                ended = result;
                said = "closing a cave roof";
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

    BlockPos gap() { return gap; }
    @Override public String detail() { return child != null && cutting ? child.detail() : said; }
    @Override public String skillName() { return cutting && child != null ? child.skillName() : "cave lid"; }
    @Override public boolean canResumeAway() { return child == null || child.canResumeAway(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return child == null || child.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
    }
}
