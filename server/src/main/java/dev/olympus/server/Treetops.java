package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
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
            if (now < tree.retry || claims.inYard(tree.root) || tree.waiting(claims) || !Protection.permits(p, tree.root)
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
        /** Where the lift stands: in the trunk at first, later under a limb the trunk cannot reach. */
        private BlockPos pole;
        private final Set<BlockPos> poles = new HashSet<>();
        private final Set<BlockPos> views = new HashSet<>();
        private TreeShape shape;
        private int tries;
        private long retry, expires;

        Tree(BlockPos root, Block wood, BlockPos stump) {
            this.root = root;
            this.wood = wood;
            this.base = stump;
            this.pole = root;
        }

        boolean trunk(BlockPos pos) { return pole.getX() == pos.getX() && pole.getZ() == pos.getZ(); }

        /** A tree restored from its records still has the paid steps, and they show where the lift stood. */
        BlockPos pole() {
            var step = steps.peekFirst();
            if (step != null && !trunk(step)) pole = step;
            return pole;
        }

        /** All that is left hangs over a building site. Trying before the site is released only uses up the tries. */
        boolean waiting(Claims claims) {
            return base == null && steps.isEmpty() && !seen.isEmpty() && seen.keySet().stream().allMatch(claims::inYard);
        }

        /** The lift has left the trunk for another spot under or beside a remaining log. */
        boolean moved() { return !pole.equals(root); }

        /** Rebuilt from the plain records when an interrupted tree is resumed. */
        private TreeShape shape() {
            if (shape == null) {
                shape = new TreeShape(cell(root), giant(wood), limbed(wood));
                var known = new java.util.ArrayList<>(cut);
                if (base != null) known.add(base);
                shape.recall(known.stream().map(Tree::cell).toList(), seen.keySet().stream().map(Tree::cell).toList());
            }
            return shape;
        }

        private static TreeShape.Cell cell(BlockPos pos) { return new TreeShape.Cell(pos.getX(), pos.getY(), pos.getZ()); }

        private static BlockPos pos(TreeShape.Cell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }

        private static boolean giant(Block wood) {
            return wood == Blocks.DARK_OAK_LOG || wood == Blocks.PALE_OAK_LOG || wood == Blocks.SPRUCE_LOG || wood == Blocks.JUNGLE_LOG;
        }

        /** Large oaks, cherries and poplars. Every other species only grows upright logs. */
        private static boolean limbed(Block wood) {
            return wood == Blocks.OAK_LOG || wood == Blocks.CHERRY_LOG || wood == Blocks.POPLAR_LOG;
        }

        /** Record a confirmed cut, then every connected log that has come into view. */
        void opened(EntityPlayerMPFake p, Claims claims, Survey survey, BlockPos pos) {
            shape().cut(cell(pos));
            cut.add(pos);
            seen.remove(pos);
            if (pos.equals(base)) base = null;
            look(p, claims, survey, 96);
        }

        /** Look the tree over from here. True once everything connected and visible is recorded. */
        boolean look(EntityPlayerMPFake p, Claims claims, Survey survey, int budget) {
            shape().lookAgain();
            boolean settled = shape.look(new Eyes(p, claims, survey, wood, steps), budget);
            var standing = shape.standing();
            seen.keySet().removeIf(pos -> !standing.contains(cell(pos)));
            for (var cell : standing) {
                var pos = pos(cell);
                if (!seen.containsKey(pos) && !pos.equals(base)) seen.put(pos, p.level().getBlockState(pos));
            }
            return settled;
        }

        /** Close enough to cut from the lift, once it is raised to the height of this log. */
        boolean spans(BlockPos log) { return spans(pole, log); }

        private static boolean spans(BlockPos pole, BlockPos log) {
            double dx = Math.max(0, Math.abs(pole.getX() - log.getX()) - .46);
            double dz = Math.max(0, Math.abs(pole.getZ() - log.getZ()) - .46);
            return dx * dx + dz * dz <= 3.9 * 3.9;
        }

        /**
         * A long limb is out of reach from the trunk at any height. Like a person, walk under it and
         * climb there on the same few logs. Only visible, free ground near the foot of the tree, and
         * never the same spot twice.
         */
        boolean movePole(EntityPlayerMPFake p, Claims claims, BlockPos log) {
            if (!steps.isEmpty() || poles.size() >= 12) return false;
            var best = spotBeside(p, claims, log, spot -> poles.contains(spot) || pole.equals(spot));
            if (best == null) return false;
            poles.add(best);
            pole = best;
            return true;
        }

        /** The nearest visible, free ground under or beside a log, not above it. */
        static BlockPos spotBeside(EntityPlayerMPFake p, Claims claims, BlockPos log, java.util.function.Predicate<BlockPos> tried) {
            var terrain = new NavigationTerrain(p, true);
            BlockPos best = null;
            int nearest = Integer.MAX_VALUE;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                int away = dx * dx + dz * dz;
                if (away >= nearest) continue;
                var floor = terrain.at(new NavigationRoute.Cell(log.getX() + dx, log.getZ() + dz));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 3) continue;
                var feet = BlockPos.containing(log.getX() + dx + .5, floor.y() + .01, log.getZ() + dz + .5);
                if (feet.getY() > log.getY() || tried.test(feet) || claims.inYard(feet)
                        || claims.building(feet) || !Protection.permits(p, feet)) continue;
                best = feet;
                nearest = away;
            }
            return best;
        }

        /**
         * Wood or a wall can hide the next log from where the last one fell. Before calling the tree
         * done, look from the far side as well: at most three spots, well apart. Null when nothing is in doubt.
         */
        BlockPos viewpoint(EntityPlayerMPFake p, Claims claims) {
            views.add(p.blockPosition().immutable());
            if (views.size() > 3 || !steps.isEmpty() || !shape().unsettled()) return null;
            var terrain = new NavigationTerrain(p, true);
            BlockPos best = null;
            double farthest = 2.5 * 2.5;
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) < 2) continue;
                var floor = terrain.at(new NavigationRoute.Cell(root.getX() + dx, root.getZ() + dz));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 2) continue;
                var feet = BlockPos.containing(root.getX() + dx + .5, floor.y() + .01, root.getZ() + dz + .5);
                double away = views.stream().mapToDouble(view -> view.distSqr(feet)).min().orElse(0);
                if (away <= farthest || claims.inYard(feet) || claims.building(feet) || !Protection.permits(p, feet)) continue;
                best = feet;
                farthest = away;
            }
            return best;
        }

        /** The cell of a recorded log is in plain view and empty. Somebody else cut it. */
        boolean vanished(EntityPlayerMPFake p, BlockPos pos) {
            var hit = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
            if (hit == null || hit.getType() != HitResult.Type.MISS) return false;
            shape().gone(cell(pos));
            return true;
        }

        /** Where the tree of a visible log stands. Not {@code sure} while something hides the wood that holds it up. */
        record Foot(BlockPos pos, boolean sure) {}

        static Foot foot(EntityPlayerMPFake p, Claims claims, Survey survey, BlockPos log) {
            var wood = p.level().getBlockState(log).getBlock();
            var foot = TreeShape.foot(cell(log), limbed(wood), new Eyes(p, claims, survey, wood, java.util.List.of()), 160);
            return new Foot(pos(foot.cell()), foot.sure());
        }

        /**
         * Every answer comes from a sight line that reaches the cell from the worker's own eyes.
         * Lives for one look, so a cell that several rules ask about costs its sight lines once.
         */
        private record Eyes(EntityPlayerMPFake p, Claims claims, Survey survey, Block wood, java.util.Collection<BlockPos> steps,
                            Map<TreeShape.Cell, TreeShape.Look> answers) implements TreeShape.View {
            Eyes(EntityPlayerMPFake p, Claims claims, Survey survey, Block wood, java.util.Collection<BlockPos> steps) {
                this(p, claims, survey, wood, steps, new HashMap<>());
            }

            @Override public TreeShape.Look at(TreeShape.Cell cell) {
                var known = answers.get(cell);
                if (known == null) answers.put(cell, known = study(cell));
                return known;
            }

            private TreeShape.Look study(TreeShape.Cell cell) {
                var pos = pos(cell);
                // Our own paid lift is not a limb.
                if (steps.contains(pos)) return TreeShape.Look.OPEN;
                // A limb over somebody's building site is noted like any other. Nobody cuts it before the site is released.
                if (!Protection.permits(p, pos) || claims.building(pos)) return TreeShape.Look.SOLID;
                var hit = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
                if (hit == null) return TreeShape.Look.HIDDEN;
                if (hit.getType() == HitResult.Type.MISS) {
                    var state = p.level().getBlockState(pos);
                    return state.is(BlockTags.LEAVES) && state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                            ? TreeShape.Look.SOLID : TreeShape.Look.OPEN;
                }
                if (!Sight.hits(hit, pos) && !visible(p, pos)) return TreeShape.Look.HIDDEN;
                var state = p.level().getBlockState(pos);
                if (!state.is(wood) || !state.is(BlockTags.OVERWORLD_NATURAL_LOGS))
                    return state.canBeReplaced() ? TreeShape.Look.OPEN : TreeShape.Look.SOLID;
                if (survey.joinery(p, pos)) return TreeShape.Look.JOINED;
                return state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y
                        ? TreeShape.Look.LOG : TreeShape.Look.BEAM;
            }

            @Override public boolean ground(TreeShape.Cell cell) {
                for (var side : Direction.Plane.HORIZONTAL) {
                    var beside = pos(cell).relative(side);
                    if (!Sight.hits(Sight.soil(p, Vec3.atBottomCenterOf(beside).add(0, .99, 0)), beside)) continue;
                    var state = p.level().getBlockState(beside);
                    if (!state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES)) return true;
                }
                return false;
            }

            @Override public int crowned(TreeShape.Cell cell) {
                int leaves = 0;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (leaf(cell.offset(dx, 1, dz))) leaves++;
                return leaves;
            }

            @Override public int wrapped(TreeShape.Cell cell) {
                int leaves = 0;
                for (var side : Direction.Plane.HORIZONTAL) if (leaf(cell.offset(side.getStepX(), 0, side.getStepZ()))) leaves++;
                return leaves;
            }

            private boolean leaf(TreeShape.Cell cell) {
                var pos = pos(cell);
                var hit = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
                return hit != null && hit.getType() == HitResult.Type.MISS && LeafShake.natural(p.level().getBlockState(pos));
            }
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
                    || Sight.hits(Sight.throughLeaves(p, nearFace(p, pos)), pos)
                    || openFace(p, pos, point -> Sight.throughLeaves(p, point)) != null;
        }

        /** Something beside a log can cover its middle and its near corner while a whole side lies open. */
        static Vec3 openFace(EntityPlayerMPFake p, BlockPos pos, java.util.function.Function<Vec3, net.minecraft.world.phys.BlockHitResult> look) {
            var eye = p.getEyePosition();
            for (var side : Direction.values()) {
                var out = side.getUnitVec3();
                var face = Vec3.atCenterOf(pos).add(out.scale(.49));
                if (eye.subtract(Vec3.atCenterOf(pos)).dot(out) > .5 && Sight.hits(look.apply(face), pos)) return face;
            }
            return null;
        }
    }
}
