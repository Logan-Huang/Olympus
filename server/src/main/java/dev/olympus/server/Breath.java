package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * For whoever has the head under water. Up is where the air is, unless there is a roof over the water: a body that only holds the jump key
 * stays under it until it drowns. So look up. Where the water ends at rock, go beside it if an opening can be seen, or back to where the head
 * was in the air last, or stand on a block of one's own and cut through the roof, whatever is soonest. One block out of the roof is air enough.
 * With only a shoulder under a block the way up is free for the eyes and not for the body: into the middle of the own column, and up.
 */
final class Breath {
    enum Way { UP, ASIDE, BACK, CUT }

    /** Ticks between two looks, and how many places a swimmer remembers on the way in. */
    private static final int LOOK = 10, MOST = 96;
    /** So far up a swimmer looks for the end of the water. */
    private static final int HIGH = 40;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int FAR = 6;
    /** So long somebody tries one way without getting on. */
    private static final int STUCK = 40;
    /** So long somebody holds the jump key and comes no higher before anything else is tried, and feels along the roof to one side after the other. */
    static final int NO_HIGHER = 20, SIDE = 20;

    /** Where the head was in the air last, and every place since. */
    private final List<BlockPos> way = new ArrayList<>();
    private final Set<BlockPos> refused = new HashSet<>();
    private Way choice = Way.UP;
    private BlockPos roof, opening;
    private int looked, still, footing, slips, asked;
    private boolean shut;
    private double best;
    private boolean lost;
    /** The block over a shoulder, and since when the eyes have come no higher. */
    private BlockPos edge;
    private int rising;
    private double highest;
    private Skill work;

    /** Only under a roof somebody looks round for an opening, and not again while one is known. That look is the dear one, up to 56 rays. */
    static BlockPos beside(BlockPos roof, BlockPos known, UnaryOperator<BlockPos> look) { return roof == null ? null : known != null ? known : look.apply(roof); }

    /** The soonest way to air. Ticks below zero are no way. */
    static Way choose(int aside, int back, int cut) {
        int[] ticks = {aside, back, cut};
        var ways = new Way[]{Way.ASIDE, Way.BACK, Way.CUT};
        int best = -1;
        for (int i = 0; i < 3; i++) if (ticks[i] >= 0 && (best < 0 || ticks[i] < ticks[best])) best = i;
        return best < 0 ? Way.UP : ways[best];
    }

    /** With half the air gone nothing comes before the next breath: no stone against a leak, no way out of a hole, no bank. */
    static boolean first(boolean underWater, int air, int most) { return underWater && air < most / 2; }
    static boolean first(EntityPlayerMPFake p) { return first(p.isUnderWater(), p.getAirSupply(), p.getMaxAirSupply()); }

    /**
     * Whether there is time for a stone against a leak. Not with the water up to a roof over the head: somebody who was cutting through it lost their last
     * two blocks of earth to a leak, had nothing left to stand on, needed 387 ticks for the roof instead of 87, and came up with seven health.
     */
    static boolean spares(boolean underWater, boolean roof, int air, int most) { return !underWater || !roof && !first(true, air, most); }
    boolean spares(EntityPlayerMPFake p) { return spares(p.isUnderWater(), shut(p), p.getAirSupply(), p.getMaxAirSupply()); }

    /** Whether the water over the head ends at a roof. One ray every ten ticks, and only with the head under. */
    private boolean shut(EntityPlayerMPFake p) {
        if (!p.isUnderWater()) return false;
        if (asked == 0 || p.tickCount - asked >= LOOK) {
            asked = p.tickCount;
            shut = over(p) != null;
        }
        return shut;
    }

    private static BlockPos over(EntityPlayerMPFake p) {
        var up = Sight.solid(p, p.getEyePosition().add(0, HIGH, 0), HIGH);
        return up == null || up.getType() != HitResult.Type.BLOCK || !water(p, up.getBlockPos().below()) ? null : up.getBlockPos().immutable();
    }

    /** Which of the eight sides to feel along when up leads nowhere and nothing better is known. Below zero while there is no need. */
    static int feel(int noHigher) { return noHigher < NO_HIGHER ? -1 : (noHigher - NO_HIGHER) / SIDE % SIDES.length; }

    /** Each tick, wherever the body is. */
    void observe(EntityPlayerMPFake p) {
        var feet = p.blockPosition();
        if (!p.isUnderWater()) {
            if (work != null) end(p);
            way.clear();
            way.add(feet.immutable());
            refused.clear();
            choice = Way.UP;
            roof = opening = null;
            looked = still = footing = slips = rising = asked = 0;
            highest = Double.NEGATIVE_INFINITY;
            edge = null;
            lost = false;
            return;
        }
        if (lost || !way.isEmpty() && way.getLast().equals(feet)) return;
        int before = way.lastIndexOf(feet);
        if (before >= 0) way.subList(before + 1, way.size()).clear();
        // Carried off, or too far for one breath anyway.
        else if (way.isEmpty() || way.size() >= MOST || way.getLast().distChessboard(feet) > 1) {
            lost = true;
            way.clear();
        } else way.add(feet.immutable());
    }

    /** One tick under water. The jump key is held already. */
    void seek(EntityPlayerMPFake p, Claims claims) {
        if (work != null) {
            cut(p, claims);
            return;
        }
        if (looked == 0 || p.tickCount - looked >= LOOK) look(p, claims);
        switch (choice) {
            case UP -> up(p);
            case ASIDE -> aside(p);
            case BACK -> back(p);
            case CUT -> cut(p, claims);
        }
    }

    /** One ray up while the head is under water, every ten ticks. Under a roof up to 56 to the sides. */
    private void look(EntityPlayerMPFake p, Claims claims) {
        looked = p.tickCount;
        var eye = p.getEyePosition();
        var before = choice;
        var over = over(p);
        if (over == null || !over.equals(roof)) opening = null;
        roof = over;
        edge = roof == null ? shoulder(p, eye) : null;
        opening = beside(roof, opening, at -> opening(p, eye));
        if (roof == null) {
            choice = Way.UP;
            return;
        }
        double rise = Math.max(0, roof.getY() - eye.y);
        int aside = opening == null ? -1 : (int) Math.ceil(Math.max(rise / SwimPlan.RISE_SPEED,
                Vec3.atCenterOf(opening).subtract(p.position()).horizontalDistance() / SwimPlan.SURFACE_SPEED));
        int back = way.size() < 2 ? -1 : (int) Math.ceil((way.size() - 1) / SwimPlan.DIVE_SPEED);
        int cut = slips > 2 ? -1 : ticks(p, claims, roof);
        if (cut >= 0) cut += (int) Math.ceil(rise / SwimPlan.RISE_SPEED) + 10;
        // Whichever way it goes, that way gets shorter and the others longer.
        choice = choose(aside, back, cut);
        if (choice == before) return;
        still = 0;
        best = Double.POSITIVE_INFINITY;
        Olympus.LOG.info("event=water_roof agent={} at={} roof={} way={} aside={} back={} cut={} air={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                roof.toShortString(), choice, aside, back, cut, p.getAirSupply());
    }

    /**
     * What the head would bump against with a shoulder, although the view up is free. Four rays, a little outside the body: a hundredth of a block under the
     * edge holds it as well as half a block does.
     */
    private static BlockPos shoulder(EntityPlayerMPFake p, Vec3 eye) {
        double top = p.getBoundingBox().maxY + 0.3, half = p.getBbWidth() / 2 + 0.01;
        for (int x = -1; x <= 1; x += 2) for (int z = -1; z <= 1; z += 2) {
            var hit = Sight.solid(p, new Vec3(eye.x + x * half, top, eye.z + z * half), 3);
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().getY() > eye.y) return hit.getBlockPos().immutable();
        }
        return null;
    }

    /** The jump key is held. Somebody who gets no higher for a second moves out from under whatever holds them. */
    private void up(EntityPlayerMPFake p) {
        if (p.getEyeY() > highest + 0.05 || p.getEyeY() < highest - 1) {
            highest = p.getEyeY();
            rising = 0;
        } else rising++;
        if (edge != null && rising < NO_HIGHER) {
            var middle = Vec3.atBottomCenterOf(p.blockPosition()).subtract(p.position()).horizontal();
            if (middle.length() > 0.05) Navigator.steer(p, middle, true);
            return;
        }
        int side = feel(rising);
        if (side < 0) return;
        if (rising == NO_HIGHER) Olympus.LOG.info("event=water_held agent={} at={} feet={} roof={} edge={} air={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()), roof == null ? "-" : roof.toShortString(), edge == null ? "-" : edge.toShortString(), p.getAirSupply());
        Navigator.steer(p, new Vec3(SIDES[side][0], 0, SIDES[side][1]), true);
    }

    /** The nearest place beside the roof where the view goes on above it, or where air stands under it. */
    private BlockPos opening(EntityPlayerMPFake p, Vec3 eye) {
        BlockPos nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var side : SIDES) {
            // First how far the water goes to this side at all.
            var under = roof.below();
            var hit = Sight.solid(p, Vec3.atCenterOf(under).add(FAR * side[0], 0.3, FAR * side[1]), Sight.RANGE);
            double open = hit == null ? 0 : hit.getLocation().subtract(eye).horizontalDistance();
            for (int far = 1; far <= FAR; far++) {
                var cell = roof.offset(far * side[0], 0, far * side[1]);
                double away = Vec3.atCenterOf(cell).subtract(eye).horizontalDistance();
                if (away > open || away >= best) break;
                if (refused.contains(cell) || Protection.blocked(p.level(), cell)) continue;
                if (!p.level().getBlockState(cell.below()).is(Blocks.LAVA) && !water(p, cell.below()) || seen(p, eye, cell, side)) {
                    nearest = cell.immutable();
                    best = away;
                    break;
                }
            }
        }
        return nearest;
    }

    /** From right under the roof only the far edge of an opening shows past the near one. */
    private static boolean seen(EntityPlayerMPFake p, Vec3 eye, BlockPos cell, int[] side) {
        var hit = Sight.solid(p, Vec3.atBottomCenterOf(cell).add(0.45 * side[0], 0.05, 0.45 * side[1]), Sight.RANGE);
        return hit != null && hit.getType() == HitResult.Type.MISS && !p.level().getBlockState(cell).is(Blocks.LAVA);
    }

    private static boolean water(EntityPlayerMPFake p, BlockPos at) {
        // Weed stands in water, too.
        var state = p.level().getBlockState(at);
        return !state.getFluidState().isEmpty() && !state.is(Blocks.LAVA);
    }

    /** Ticks to cut this block from below while standing, or while treading water when nothing is there to stand on. Below zero when it may not be cut. */
    private static int ticks(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        var state = p.level().getBlockState(at);
        if (!allowed(p, claims, at, state)) return -1;
        boolean stands = p.onGround() || FacePlace.slot(p, FacePlace.FILLER) >= 0;
        int slot = HoleSight.best(p, state);
        return ticks(state.getDestroySpeed(p.level(), at), slot < 0 ? 1 : p.getInventory().getItem(slot).getDestroySpeed(state),
                slot >= 0 || !state.requiresCorrectToolForDrops(), p.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED), stands);
    }

    /** Vanilla's own sum: hardness, tool, water over the eyes, and a fifth of that for whoever does not stand. */
    static int ticks(double hardness, double speed, boolean fits, double submerged, boolean stands) {
        if (hardness < 0) return -1;
        double each = speed * submerged * (stands ? 1 : 0.2) / (fits ? 30 : 100);
        return hardness == 0 ? 1 : (int) Math.ceil(hardness / each);
    }

    private static boolean allowed(EntityPlayerMPFake p, Claims claims, BlockPos at, BlockState state) {
        // Sand and gravel would come down on the head.
        return Protection.permits(p, at) && !Excavate.loose(state) && HoleExit.ordinary(claims).mayCut(p, at, state);
    }

    private void aside(EntityPlayerMPFake p) {
        var delta = Vec3.atCenterOf(opening).subtract(p.position()).horizontal();
        if (stuck(delta.length())) {
            refused.add(opening);
            opening = null;
            choice = Way.UP;
            return;
        }
        if (delta.length() > 0.1) Navigator.steer(p, delta, true);
    }

    private void back(EntityPlayerMPFake p) {
        // The last place is the one the body is in, see observe.
        if (way.size() < 2 || stuck(way.size() + Vec3.atCenterOf(way.get(way.size() - 2)).distanceTo(p.position()) / 8)) {
            lost = true;
            way.clear();
            choice = Way.UP;
            return;
        }
        Swim.toward(p, Vec3.atCenterOf(way.get(way.size() - 2)));
    }

    /** No nearer for two seconds. */
    private boolean stuck(double away) {
        // Farther off than before, it has been carried away and begins anew.
        if (away < best - 0.05 || away > best + 1) {
            best = away;
            still = 0;
        }
        return ++still > STUCK;
    }

    /** Up to the roof, a block under the feet, and then the pickaxe. */
    private void cut(EntityPlayerMPFake p, Claims claims) {
        var input = Survival.inputs(p);
        if (work == null) {
            if (roof == null) return;
            if (p.getEyeY() < roof.getY() - 0.6) return; // The jump key takes it up.
            var under = BlockPos.containing(p.getX(), p.getY() - 0.01, p.getZ()).below(p.getY() - Math.floor(p.getY()) < 0.01 ? 0 : 1);
            var ground = !p.onGround() && footing < 2 && p.level().getBlockState(under).is(Blocks.WATER) && Protection.permits(p, under)
                    && HoleExit.ordinary(claims).mayPlace(p, under) ? FacePlace.into(p, under) : null;
            if (ground != null) {
                footing++;
                work = ground;
            } else {
                if (floor(p.onGround(), footing, p.level().getBlockState(under).isFaceSturdy(p.level(), under, net.minecraft.core.Direction.UP))) footing++;
                var state = p.level().getBlockState(roof);
                if (!allowed(p, claims, roof, state)) {
                    slips++;
                    choice = Way.UP;
                    looked = p.tickCount;
                    return;
                }
                work = BlockCut.bare(roof, Vec3.atCenterOf(roof).add(p.getX() - roof.getX() - 0.5, -0.499, p.getZ() - roof.getZ() - 0.5), (at, was) -> allowed(p, claims, at, was));
            }
        }
        // Whoever stands cuts five times as fast as whoever swims.
        if (work instanceof BlockCut && (footing > 0 || p.onGround())) input.start(ActionType.JUMP, null);
        var result = work.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        var done = work;
        String why = done.detail();
        end(p);
        if (done instanceof FacePlace) {
            if (result == Skill.Outcome.SUCCESS) HoleExit.ordinary(claims).placed(((FacePlace) done).target());
            return;
        }
        Olympus.LOG.info("event=water_roof_cut agent={} at={} roof={} cut={} air={} detail=\"{}\"", p.getScoreboardName(), p.blockPosition().toShortString(), roof.toShortString(),
                result == Skill.Outcome.SUCCESS, p.getAirSupply(), why);
        if (result == Skill.Outcome.FAILED) slips++;
        choice = Way.UP;
        footing = 0;
        looked = p.tickCount;
        input.start(ActionType.JUMP, Action.continuous());
    }

    /**
     * Whether to let go of the jump key and sink onto the ground right under the feet for the cut. Somebody floated a fifth of a block over firm earth with
     * four blocks in the pack, found no water there to set one into, and took 370 ticks for a roof instead of 81.
     */
    static boolean floor(boolean stands, int footing, boolean sturdy) { return !stands && footing == 0 && sturdy; }

    private void end(EntityPlayerMPFake p) {
        work.stop(p);
        work = null;
    }

    void release(EntityPlayerMPFake p) { if (work != null) end(p); }
}
