package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** A bounded view from the eyes. Up to 34 unobstructed rays per tick, no camera input. */
final class Survey {
    private static final int[] PITCHES = {70, 50, 30, 17, 9, 4, 0, -5, -10, -15, -20, -27, -38, -55, -68, -80, -89};
    private final Set<BlockPos> logs = new HashSet<>();
    private final Set<BlockPos> leaves = new HashSet<>();
    private final Set<BlockPos> tables = new HashSet<>();
    /** Logs that lie sideways. Only a large oak and its like have them. */
    private final Set<BlockPos> limbs = new HashSet<>();
    // Steering evidence belongs to one sweep. Older foliage can still identify
    // a crown we walked under, but must never pull us back to yesterday's stump.
    private final LinkedHashMap<BlockPos, Boolean> leads = new LinkedHashMap<>();
    /** A room is rarely higher than this many logs. */
    private static final int POST = 6;
    private int yaw;
    private static final int[] HORIZON = {-24, -12, -6, -3, 0, 4, 8, 13, 19, 31};
    private int glimpse;
    private boolean covered;
    private boolean full;
    private BlockPos nearest;
    private String wood;

    Survey ofWood(String species) { wood = species; return this; }

    private boolean foliage(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && (wood == null || net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock()).getPath().equals(wood + "_leaves"));
    }

    private boolean wanted(net.minecraft.world.level.block.state.BlockState state) {
        return wood == null || net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock()).getPath().equals(StudioTimber.log(wood));
    }

    // Take observations on the way to the waypoint. Keep the most recent sweep.
    // A near tree upgrades to a detailed view, with a fresh line-of-sight check before committing.
    void travelling(EntityPlayerMPFake player) {
        if (!full && glimpse >= 360) {
            glimpse = 0;
            if (nearest != null && player.distanceToSqr(Vec3.atCenterOf(nearest)) > Sight.VIEW * Sight.VIEW) nearest = null;
        }
        covered |= horizon(player);
    }

    boolean covered() { return covered && !full; }

    // Interleave trunk-only sight lines with ordinary foliage samples. Do not
    // double the scan budget or treat a spotted block as a clear swing.
    private static BlockPos sample(EntityPlayerMPFake player, Vec3 end, boolean lookThroughLeaves) {
        var hit = lookThroughLeaves ? Sight.throughLeaves(player, end) : Sight.ray(player, end, Sight.VIEW);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || lookThroughLeaves && hit.isInside()) return null;
        var pos = hit.getBlockPos().immutable();
        var state = player.level().getBlockState(pos);
        return !lookThroughLeaves || trunk(state) || limb(state) ? pos : null;
    }

    /** Quick horizon check during open-country travel. Inspect the entire tree before harvesting. */
    boolean horizon(EntityPlayerMPFake player) {
        if (full) return timberSweep(player);
        var eye = player.getEyePosition();
        for (int i = 0; i < 3 && glimpse < 360; i++, glimpse += 6) {
            for (int pitch : HORIZON) {
                var end = eye.add(Vec3.directionFromRotation(pitch, glimpse).normalize().scale(Sight.VIEW));
                var pos = sample(player, end, pitch == 0 || pitch == 8 || pitch == -6);
                if (pos == null) continue;
                var block = player.level().getBlockState(pos);
                if (limb(block) && wanted(block) && limbs.size() < 256) limbs.add(pos);
                boolean trunk = trunk(block) && wanted(block);
                if (!trunk && !foliage(block)) continue;
                if (!Protection.permits(player, pos)) continue;
                witness(pos, trunk);
                if (trunk) logs.add(pos.immutable());
                else leaves.add(pos.immutable());
                double distance = player.distanceToSqr(Vec3.atCenterOf(pos));
                if (nearest == null || distance < player.distanceToSqr(Vec3.atCenterOf(nearest))) nearest = pos.immutable();
                if (distance <= 18 * 18) {
                    full = true;
                    return false;
                }
            }
        }
        return glimpse >= 360;
    }

    BlockPos horizonTree() { return nearest; }

    boolean directTrunk(BlockPos pos) { return pos != null && Boolean.TRUE.equals(leads.get(pos)); }

    static boolean trunk(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
                && state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == net.minecraft.core.Direction.Axis.Y;
    }

    private static boolean limb(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(BlockTags.OVERWORLD_NATURAL_LOGS) && !trunk(state);
    }

    /** Whether somebody who only needs a tree sees at this one that it is a large one. Goes by what this look round has shown. */
    boolean large(BlockPos foot) {
        return limbs.stream().anyMatch(pos -> SmallOrder.limb(pos.getX() - foot.getX(), pos.getY() - foot.getY(), pos.getZ() - foot.getZ()));
    }

    private void witness(BlockPos pos, boolean trunk) {
        leads.putLast(pos.immutable(), trunk);
        if (leads.size() > 768) leads.pollFirstEntry();
    }

    record TimberHint(BlockPos pos, boolean namedCrown) {}

    /** Recheck the species at the visible hit. The remembered block may have changed. */
    TimberHint timberHint(BlockPos pos, boolean log, BlockState state) {
        if (log ? !trunk(state) || !wanted(state) : !foliage(state)) return null;
        return new TimberHint(pos, !log && wood != null && CanopyStep.natural(state));
    }

    /** A distant trunk is a better bearing than stray leaves beside a finished harvest. */
    TimberHint timber(EntityPlayerMPFake player, Claims claims, java.util.function.Predicate<BlockPos> tried) {
        claims.vision.contribute(player, leads, wood);
        var eye = player.getEyePosition();
        // Revisit at most one candidate per sector. A clump of stale foliage
        // should not spend the entire visibility budget on the same tree.
        var choices = new BlockPos[12];
        double[] scores = new double[choices.length];
        java.util.Arrays.fill(scores, Double.POSITIVE_INFINITY);
        for (var entry : leads.entrySet()) {
            var pos = entry.getKey();
            var delta = Vec3.atCenterOf(pos).subtract(eye);
            double distance = delta.lengthSqr();
            boolean log = entry.getValue();
            if (distance > Sight.VIEW * Sight.VIEW || delta.horizontalDistanceSqr() < 25 || tried.test(pos)) continue;
            int sector = Math.floorMod((int) Math.round(Math.atan2(delta.z, delta.x) * 6 / Math.PI), 12);
            double score = distance + (log ? 0 : 4200);
            if (score >= scores[sector] || claims.inYard(pos) || claims.building(pos)
                    || !Protection.permits(player, pos)) continue;
            choices[sector] = pos;
            scores[sector] = score;
        }
        double best = Double.POSITIVE_INFINITY;
        TimberHint target = null;
        for (int i = 0; i < choices.length; i++) {
            var pos = choices[i];
            if (pos == null || scores[i] >= best || !(leads.get(pos) ? Sight.spots(player, pos) : Sight.sees(player, pos))) continue;
            var hint = timberHint(pos, leads.get(pos), player.level().getBlockState(pos));
            if (hint == null) continue;
            target = hint;
            best = scores[i];
        }
        return target;
    }

    boolean tick(EntityPlayerMPFake player) { return sweep(player, false); }

    boolean timberSweep(EntityPlayerMPFake player) { return sweep(player, true); }

    /** Degrees of the look round that are what somebody has right in front. */
    private static final int FRONT = 120;
    private float first;

    /** The detailed look round begins with what this one faces. Only before it has begun. */
    void facing(EntityPlayerMPFake player) { if (yaw == 0) first = player.getYRot() - FRONT / 2f; }

    /** Exactly once in each look round: everything in front has been seen, and nothing of the rest. */
    boolean front() { return full && yaw == FRONT; }

    private boolean sweep(EntityPlayerMPFake player, boolean timber) {
        var eye = player.getEyePosition();
        for (int i = 0; i < 2 && yaw < 360; i++, yaw += 3) {
            for (int pitch : PITCHES) {
                int range = Sight.VIEW;
                var end = eye.add(Vec3.directionFromRotation(pitch, first + yaw).normalize().scale(range));
                var pos = sample(player, end, timber && (pitch == 0 || pitch == -10 || pitch == 9 || pitch == 30
                        || pitch == -20 || pitch == -38 || pitch == -68 || pitch == -89));
                if (pos == null) continue;
                var state = player.level().getBlockState(pos);
                if (trunk(state) && wanted(state)) {
                    witness(pos, true);
                    if (player.distanceToSqr(Vec3.atCenterOf(pos)) <= Sight.RANGE * Sight.RANGE) logs.add(pos);
                    else if (nearest == null || player.distanceToSqr(Vec3.atCenterOf(pos)) < player.distanceToSqr(Vec3.atCenterOf(nearest))) nearest = pos;
                } else if (limb(state) && wanted(state)) {
                    if (limbs.size() < 256) limbs.add(pos);
                } else if (foliage(state)) {
                    leaves.add(pos);
                    witness(pos, false);
                } else if (state.is(Blocks.CRAFTING_TABLE)) {
                    if (player.distanceToSqr(Vec3.atCenterOf(pos)) <= Sight.RANGE * Sight.RANGE) tables.add(pos);
                }
            }
        }
        return yaw >= 360;
    }

    BlockPos nearestFoliage(EntityPlayerMPFake player) {
        return leaves.stream().filter(pos -> player.distanceToSqr(Vec3.atCenterOf(pos)) > 16)
                .min(Comparator.comparingDouble(pos -> player.distanceToSqr(Vec3.atCenterOf(pos)))).orElse(null);
    }

    void recallFoliage(Survey earlier) {
        if (earlier.leaves.size() + leaves.size() <= 1024) leaves.addAll(earlier.leaves);
    }

    void lookAgain() {
        yaw = glimpse = 0;
        covered = full = false;
        nearest = null;
        leads.clear();
        logs.clear();
        limbs.clear();
        // A nearby branch can hide the crown once we walk underneath. Retain witnessed foliage only.
        if (leaves.size() > 1024) leaves.clear();
    }

    boolean tall(BlockPos root) {
        // The crown need not be visible from underneath. Use only witnessed cells.
        return logs.contains(root.above(6)) || logs.contains(root.above(7))
                || leaves.stream().anyMatch(p -> p.getY() >= root.getY() + 6 && p.getY() <= root.getY() + 10
                    && Math.abs(p.getX() - root.getX()) <= 1 && Math.abs(p.getZ() - root.getZ()) <= 1);
    }

    /** A witnessed gap immediately below a hanging log lets us finish it before felling another tree. */
    private static double score(EntityPlayerMPFake player, BlockPos pos) {
        double distance = player.position().distanceToSqr(Vec3.atCenterOf(pos));
        if (pos.getY() < player.getBlockY() + 3 || pos.getY() > player.getBlockY() + 6 || distance > 12 * 12)
            return distance;
        var gap = pos.below();
        var hit = Sight.ray(player, Vec3.atCenterOf(gap));
        return hit != null && hit.getType() == HitResult.Type.MISS && player.level().getBlockState(gap).isAir()
                ? distance - 12 * 12 : distance;
    }

    /** Even a small glimpse of a trunk is useful. Check the crown from this stance
     * before committing a swing, including the underside of a suspended log. */
    private boolean crown(EntityPlayerMPFake player, BlockPos pos) {
        if (leaves.stream().anyMatch(leaf -> leaf.getY() >= pos.getY() && leaf.getY() <= pos.getY() + 9
                && Math.abs(leaf.getX() - pos.getX()) <= 2 && Math.abs(leaf.getZ() - pos.getZ()) <= 2)) return true;
        var top = pos.above(7);
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var hit = Sight.ray(player, Vec3.atCenterOf(top.relative(side)));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().getY() < pos.getY()
                    || Math.abs(hit.getBlockPos().getX()-pos.getX()) > 2 || Math.abs(hit.getBlockPos().getZ()-pos.getZ()) > 2)
                continue;
            var state = player.level().getBlockState(hit.getBlockPos());
            if (state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)) {
                leaves.add(hit.getBlockPos().immutable());
                return true;
            }
        }
        return false;
    }

    /** A post on a deck or tied into a visible frame is not a wild tree, even next to natural leaves. */
    static boolean joinery(EntityPlayerMPFake player, BlockPos root) { return joinery(player, root, pos -> false); }

    /** @param own a cell of the house or the scaffold that the one who asks has put up. It says nothing about a log beside it. */
    static boolean joinery(EntityPlayerMPFake player, BlockPos root, java.util.function.Predicate<BlockPos> own) {
        if (!own.test(root.below()) && made(player, root.below()) || !own.test(root.above()) && roof(player, root.above())) return true;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var adjacent = root.relative(dir);
            if (!own.test(adjacent) && made(player, adjacent) || !own.test(adjacent.above(2)) && made(player, adjacent.above(2))) return true;
        }
        return false;
    }

    /** The posts of a village house stand on bare ground like a trunk. What they carry gives them away. */
    boolean post(EntityPlayerMPFake player, BlockPos root) {
        if (joinery(player, root)) return true;
        // Something in front may hide a piece of the trunk. The highest log in view counts.
        var top = root.above();
        for (int i = 1; i <= POST; i++) {
            var pos = root.above(i);
            if (!seen(player, pos)) continue;
            if (!trunk(player.level().getBlockState(pos))) break;
            top = pos.above();
        }
        if (roof(player, top)) return true;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) if (made(player, top.relative(dir))) return true;
        // Eaves hide what lies on the post itself. Then they are what the eyes meet right in front of it. A trunk that
        // bends away and goes on above them only stands behind some boards.
        var hit = Sight.throughLeaves(player, Vec3.atCenterOf(top));
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().getY() < top.getY()
                || hit.getBlockPos().distManhattan(top) > 3) return false;
        var front = player.level().getBlockState(hit.getBlockPos());
        if (!joined(front) && !beam(front)) return false;
        for (var pos : BlockPos.betweenClosed(top.offset(-1, 0, -1), top.offset(1, 1, 1)))
            if (trunk(player.level().getBlockState(pos)) && seen(player, pos)) return false;
        return true;
    }

    private static boolean seen(EntityPlayerMPFake player, BlockPos pos) { return Sight.sees(player, pos) || Sight.spots(player, pos); }

    private static boolean made(EntityPlayerMPFake player, BlockPos pos) {
        return seen(player, pos) && joined(player.level().getBlockState(pos));
    }

    private static boolean roof(EntityPlayerMPFake player, BlockPos pos) {
        if (!seen(player, pos)) return false;
        var state = player.level().getBlockState(pos);
        return carried(state) || beam(state);
    }

    /** These trees grow every log upright. One that lies across the top was laid there. */
    private static boolean beam(net.minecraft.world.level.block.state.BlockState state) {
        return (state.is(Blocks.SPRUCE_LOG) || state.is(Blocks.BIRCH_LOG) || state.is(Blocks.JUNGLE_LOG) || state.is(Blocks.ACACIA_LOG)
                || state.is(Blocks.DARK_OAK_LOG) || state.is(Blocks.PALE_OAK_LOG)) && !trunk(state);
    }

    /** Somebody put this here, whatever it stands beside. */
    static boolean joined(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(BlockTags.PLANKS) || state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.STAIRS)
                || state.is(BlockTags.SLABS) || state.is(BlockTags.WALLS) || state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS)
                || state.is(BlockTags.BEDS) || state.is(BlockTags.BANNERS) || state.is(BlockTags.IMPERMEABLE)
                || state.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock || state.is(Blocks.CHEST)
                || state.is(BlockTags.LEAVES) && state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false);
    }

    /**
     * No tree grows with a block of stone or clay on its head. Soil, snow and a bee nest can end up there. So can the
     * rubble a climbing worker stood on.
     */
    static boolean carried(net.minecraft.world.level.block.state.BlockState state) {
        return joined(state) || state.canOcclude() && !state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.DIRT)
                && !state.is(BlockTags.SNOW) && !state.is(BlockTags.BEEHIVES) && !state.is(BlockTags.WART_BLOCKS)
                && !state.is(Blocks.MOSS_BLOCK) && !state.is(Blocks.PALE_MOSS_BLOCK) && !state.is(Blocks.CREAKING_HEART)
                && !state.is(Blocks.COBBLESTONE) && !state.is(Blocks.COBBLED_DEEPSLATE)
                && !state.canBeReplaced();
    }

    List<BlockPos> trees(EntityPlayerMPFake player, Claims claims) {
        claims.vision.contribute(player, leads, wood);
        for (var entry : leads.entrySet()) {
            if (entry.getValue()) logs.add(entry.getKey());
            else leaves.add(entry.getKey());
        }
        return logs.stream().filter(pos -> player.distanceToSqr(Vec3.atCenterOf(pos)) <= Sight.RANGE * Sight.RANGE
                        && !claims.building(pos) && Protection.permits(player, pos))
                .sorted(Comparator.comparingDouble(pos -> player.distanceToSqr(Vec3.atCenterOf(pos))))
                .limit(32)
                .filter(pos -> Sight.spots(player, pos) || Sight.hits(Sight.ray(player,Vec3.atBottomCenterOf(pos).add(0,.012,0)),pos))
                .filter(pos -> trunk(player.level().getBlockState(pos)) && wanted(player.level().getBlockState(pos)))
                .filter(pos -> !logs.contains(pos.below()) || !Sight.spots(player, pos.below())
                        || !trunk(player.level().getBlockState(pos.below())))
                .limit(6)
                .filter(pos -> crown(player,pos))
                .map(pos -> java.util.Map.entry(pos, score(player, pos)))
                .sorted(java.util.Map.Entry.comparingByValue())
                .map(java.util.Map.Entry::getKey)
                .toList();
    }

    List<BlockPos> tables(EntityPlayerMPFake player) {
        return tables.stream().filter(pos -> Protection.permits(player, pos) && Sight.sees(player, pos))
                .sorted(Comparator.comparingDouble(pos -> player.position().distanceToSqr(Vec3.atCenterOf(pos))))
                .toList();
    }
}
