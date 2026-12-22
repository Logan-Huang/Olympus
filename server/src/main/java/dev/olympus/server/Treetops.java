package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Private observations of the worker's own interrupted cuts. They are destinations,
 * never permission to break something that has since changed. */
final class Treetops {
    private final Map<UUID, ArrayDeque<Tree>> pending = new HashMap<>();

    void remember(EntityPlayerMPFake p, Tree tree) {
        if (tree == null || tree.cut.isEmpty() || p.level() != p.level().getServer().overworld()
                || tree.base == null && tree.steps.isEmpty() && tree.seen.isEmpty()) return;
        var orders = pending.computeIfAbsent(p.getUUID(), ignored -> new ArrayDeque<>());
        if (orders.contains(tree)) return;
        if (orders.size() >= 6) orders.removeFirst();
        long now = p.level().getGameTime();
        tree.retry = now + (tree.tries == 0 ? 0 : 200L * Math.min(6, tree.tries));
        tree.expires = now + 24000;
        orders.addLast(tree);
    }

    Gather resume(EntityPlayerMPFake p, Claims claims) {
        var queue = pending.get(p.getUUID());
        if (queue == null || queue.isEmpty() || !p.onGround() || p.level() != p.level().getServer().overworld()
                || !Farm.ready(p) || p.getFoodData().getFoodLevel() < 7 || p.getHealth() <= 10) return null;
        long now = p.level().getGameTime();
        queue.removeIf(t -> t.expires < now || t.tries >= 5 || claims.building(t.root));
        for (var it = queue.iterator(); it.hasNext();) {
            var tree = it.next();
            if (now < tree.retry || claims.inYard(tree.root) || !Protection.permits(p, tree.root)
                    || !TimberDrops.room(p, tree.wood.asItem()) || tree.root.distSqr(p.blockPosition()) > 96 * 96) continue;
            it.remove();
            tree.tries++;
            return new Gather(claims, 1, null).resume(tree);
        }
        return null;
    }

    static final class Tree {
        final BlockPos root;
        final Block wood;
        final Set<BlockPos> cut = new HashSet<>();
        final Map<BlockPos, BlockState> seen = new LinkedHashMap<>();
        final ArrayDeque<BlockPos> steps = new ArrayDeque<>();
        BlockPos base, stance;
        private int tries;
        private long retry, expires;

        Tree(BlockPos root, Block wood, BlockPos stump) {
            this.root = root;
            this.wood = wood;
            this.base = stump;
        }

        boolean trunk(BlockPos pos) { return root.getX() == pos.getX() && root.getZ() == pos.getZ(); }

        // Side limbs need a chain back to an observed upper trunk. Never cross
        // a gap, chase a neighboring trunk down, or take an ornamental low beam.
        void opened(EntityPlayerMPFake p, Claims claims, Survey survey, BlockPos pos) {
            cut.add(pos);
            seen.remove(pos);
            if (pos.equals(base)) base = null;
            if (cut.size() >= TimberCut.TREE_LIMIT) return;
            observe(p, claims, survey, pos.above());
            if (trunk(pos)) observe(p, claims, survey, pos.below());
            if (pos.getY() < root.getY() + 2) return;
            for (var side : Direction.Plane.HORIZONTAL) {
                observe(p, claims, survey, pos.relative(side));
                observe(p, claims, survey, pos.relative(side).above());
                var corner = pos.relative(side).relative(side.getClockWise());
                observe(p, claims, survey, corner);
                observe(p, claims, survey, corner.above());
            }
        }

        void observe(EntityPlayerMPFake p, Claims claims, Survey survey, BlockPos next) {
            // A hillside or low canopy can hide the foot until an upper log
            // comes down. Follow only the newly exposed, connected column.
            boolean belowRoot = next.getY() < root.getY();
            if (belowRoot && (!trunk(next) || !cut.contains(next.above()))) return;
            if (cut.size() + seen.size() >= TimberCut.TREE_LIMIT || next.equals(base) || steps.contains(next) || cut.contains(next) || seen.containsKey(next)
                    || next.getY() > root.getY() + 34 || Math.abs(root.getX() - next.getX()) > 4
                    || Math.abs(root.getZ() - next.getZ()) > 4 || claims.inYard(next) || claims.building(next)
                    || !Protection.permits(p, next) || !visible(p, next)) return;
            var state = p.level().getBlockState(next);
            if (!state.is(wood) || !state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) return;
            if (belowRoot && (state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) != Direction.Axis.Y
                    || survey.joinery(p, next))) return;
            if (!trunk(next)) {
                var below = next.below();
                if (next.getY() < root.getY() + 3 || survey.joinery(p, next)) return;
                if (!cut.contains(below) && !seen.containsKey(below)) {
                    // An adjacent standing tree may share leaves with this one.
                    // Demand visible separation under a new upright offshoot.
                    if (!Protection.permits(p, below)) return;
                    // A leaf curtain can hide the *gap* under a visible fork too.
                    // Never infer that gap across another trunk or a masonry wall.
                    var hit = Sight.throughLeaves(p, Vec3.atCenterOf(below));
                    if (hit == null || !Sight.hits(hit, below) && hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) return;
                    var lower = p.level().getBlockState(below);
                    if (!lower.isAir() && (!lower.is(BlockTags.LEAVES)
                            || lower.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true))) return;
                }
            }
            seen.put(next, state);
        }

        // The centre can be out of reach from the trunk while the near corner
        // is reachable. Aim just inside the block, never at a shared edge.
        static Vec3 nearFace(EntityPlayerMPFake p, BlockPos pos) {
            var c = Vec3.atCenterOf(pos);
            var e = p.getEyePosition();
            return new Vec3(Math.clamp(e.x, c.x - .46, c.x + .46),
                    Math.clamp(e.y, c.y - .46, c.y + .46), Math.clamp(e.z, c.z - .46, c.z + .46));
        }

        /** Seen the way a player sees a trunk: through the leaves of its crown, never through wood or stone. */
        static boolean visible(EntityPlayerMPFake p, BlockPos pos) {
            return Sight.spots(p, pos) || Sight.hits(Sight.throughLeaves(p, Vec3.atBottomCenterOf(pos).add(0,.012,0)), pos)
                    || Sight.hits(Sight.throughLeaves(p, nearFace(p, pos)), pos);
        }
    }
}
