package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What is left of the growing trees that a job other than wood gathering cut into: a trunk somebody climbed down
 * through, a branch across the path, a tree on a building site. Only logs in view beside a cut are noted, and
 * only of a tree with its own leaves. Never a standing trunk next to it, a post or beam somebody built, or anything in
 * a building, another yard or protected ground.
 */
final class TreeRest {
    /** As for a lumberjack: a level log this close to the foot of a tree is a bench or a beam, not a limb. */
    private static final int LOW = 3;
    private static final int SPREAD = 5, RISE = 34;
    /** Cells beside the cuts of one tree to look at again, and how many of them somebody looks at in one go. */
    private static final int HIDDEN = 64, GLANCE = 8;

    /** Logs named in the log for good, with the reason why they stay. */
    private static final int TOLD = 64;

    private final Claims claims;
    private final ConstructionJob site;
    /** What the crew itself has put up here. A branch beside the new wall was taken for a beam of somebody's house, and stayed. */
    private final Predicate<BlockPos> own;
    private final Set<BlockPos> told = new HashSet<>();
    private final List<Tree> trees = new ArrayList<>();
    /** Level logs that turned out to carry boards. Not every place shows them. */
    private final Set<BlockPos> spared = new HashSet<>();
    private int turn, again;

    private static final class Tree {
        final Block wood;
        final Set<BlockPos> cut = new HashSet<>();
        final Map<BlockPos, BlockState> left = new LinkedHashMap<>();
        /** Beside a cut, but what is under them was out of view. A look from further down tells. */
        final Set<BlockPos> unsure = new LinkedHashSet<>();
        /** Beside a cut and out of view from where it was made. The next log of a limb is often behind the one before it. */
        final Set<BlockPos> hidden = new LinkedHashSet<>();
        BlockPos foot, stance;

        Tree(Block wood, BlockPos foot) {
            this.wood = wood;
            this.foot = foot;
        }

        boolean touches(BlockPos pos) {
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
                if (cut.contains(pos.offset(x, y, z))) return true;
            return false;
        }
    }

    /** For a worker who takes the rest down later. */
    TreeRest(Claims claims) { this(claims, null, pos -> false); }

    /** For a crew that takes the rest down itself, in its own yard. */
    TreeRest(Claims claims, ConstructionJob site, Predicate<BlockPos> own) {
        this.claims = claims;
        this.site = site;
        this.own = own;
    }

    static boolean wood(BlockState state) { return state.is(BlockTags.OVERWORLD_NATURAL_LOGS); }

    /** Wood, or a leaf that grew there. */
    static boolean grown(BlockState state) {
        return wood(state) || state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true);
    }

    /** Right after a log came out, from where its worker stands. Returns the logs of the same tree that came into view. */
    List<BlockPos> cut(EntityPlayerMPFake p, BlockPos at, BlockState was) {
        if (was == null || !wood(was) || p.level() != p.level().getServer().overworld()) return List.of();
        var pos = at.immutable();
        var tree = trees.stream().filter(t -> was.is(t.wood) && t.touches(pos)).findFirst().orElse(null);
        if (tree == null) {
            if (!growing(p, pos)) return List.of();
            trees.add(tree = new Tree(was.getBlock(), pos));
        }
        tree.cut.add(pos);
        tree.left.remove(pos);
        if (pos.getY() < tree.foot.getY()) tree.foot = pos;
        tree.stance = p.blockPosition().immutable();
        tree.unsure.remove(pos);
        tree.hidden.remove(pos);
        var found = new ArrayList<BlockPos>();
        // The trunk goes on below the cut, and everything else that hung on it is beside or above.
        var below = pos.below();
        if (open(p, tree, below)) {
            if (upright(p, below)) add(p, tree, below, found);
        } else hide(p, tree, below);
        for (int up = 1; up >= 0; up--) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var next = pos.offset(x, up, z);
            if (up == 0 && x == 0 && z == 0) continue;
            if (open(p, tree, next)) tree.unsure.add(next);
            else hide(p, tree, next);
        }
        look(p, tree, found, Integer.MAX_VALUE);
        return found;
    }

    /**
     * Somebody of a crew looks round again, from wherever the work has led. A few cells at a time. Returns the logs of the
     * same trees that have come into view.
     */
    List<BlockPos> glance(EntityPlayerMPFake p) {
        if (trees.isEmpty()) return List.of();
        var tree = trees.get(Math.floorMod(turn++, trees.size()));
        var found = new ArrayList<BlockPos>();
        uncover(p, tree, GLANCE);
        look(p, tree, found, GLANCE);
        return found;
    }

    /** Looks at one tree each in a round. */
    static final int TURNS = 4;

    /**
     * What the crew knows of these trees and nobody has on the list. The look round above goes by the eyes of one, and takes a branch only after the trunk is cut
     * {@link #LOW} lower and somebody sees the branch once more. Behind a wall that has gone up meanwhile nobody does: of one oak something was left at 7 of 25 lodges.
     * One tree at a time, see {@link NeighbourTree#rest}, and four in one round.
     * @param turn the how manieth of the round, from zero on. With fewer trees than that nobody looks at one twice
     */
    List<BlockPos> rest(net.minecraft.world.level.Level level, NeighbourTree.Wood wood, int turn) {
        var found = new ArrayList<BlockPos>();
        // What came into view through the leaves beside a cut, from one spot, is out of view again as soon as a wall stands.
        if (turn < Math.min(TURNS, trees.size())) {
            var tree = trees.get(Math.floorMod(again++, trees.size()));
            for (var part : NeighbourTree.rest(tree.cut, pos -> tree.unsure.contains(pos) && level.getBlockState(pos).is(tree.wood), wood)) for (var log : part.logs()) {
                if (tree.left.containsKey(log)) continue;
                var state = level.getBlockState(log);
                if (part.why() != null || !state.is(tree.wood) || spared.contains(log)) {
                    stays(tree, log, part.why() != null ? part.why() : spared.contains(log) ? "a beam" : "other wood");
                    continue;
                }
                tree.left.put(log, state);
                tree.unsure.remove(log);
                found.add(log);
            }
        }
        return found;
    }

    /** Whoever asks why a log still hangs finds it here. Once for each log. */
    private void stays(Tree tree, BlockPos log, String why) {
        if (told.size() < TOLD && told.add(log.immutable()))
            Olympus.LOG.info("event=tree_part_stays at={} foot={} cut={} why=\"{}\"", log.toShortString(), tree.foot.toShortString(), tree.cut.size(), why);
    }

    /** One line for each tree that somebody has cut into: what is known to be left of it, and how many logs or cells are not settled. For the log. */
    List<String> line() {
        return trees.stream().map(tree -> tree.foot.toShortString().replace(" ", "") + " cut=" + tree.cut.size() + " left=" + tree.left.size() + " unsure=" + tree.unsure.size()
                + " unseen=" + tree.hidden.size()).toList();
    }

    private void hide(EntityPlayerMPFake p, Tree tree, BlockPos cell) {
        if (tree.hidden.size() < HIDDEN && near(tree, cell) && !tree.cut.contains(cell) && !tree.left.containsKey(cell) && !known(p, cell))
            tree.hidden.add(cell.immutable());
    }

    private void uncover(EntityPlayerMPFake p, Tree tree, int most) {
        for (var cell : tree.hidden.stream().limit(most).toList()) {
            tree.hidden.remove(cell);
            if (open(p, tree, cell)) tree.unsure.add(cell);
            else if (!known(p, cell)) tree.hidden.add(cell);
        }
    }

    /** The eyes reach the middle of this cell, or the block in it. */
    private static boolean known(EntityPlayerMPFake p, BlockPos cell) {
        var hit = Sight.throughLeaves(p, Vec3.atCenterOf(cell));
        return hit != null && (hit.getType() == HitResult.Type.MISS || Sight.hits(hit, cell));
    }

    private static boolean near(Tree tree, BlockPos next) {
        return next.getY() <= tree.foot.getY() + RISE && Math.abs(next.getX() - tree.foot.getX()) <= SPREAD
                && Math.abs(next.getZ() - tree.foot.getZ()) <= SPREAD;
    }

    /** One more log of the same wood in view, near enough and nobody's work. */
    private boolean open(EntityPlayerMPFake p, Tree tree, BlockPos next) {
        if (tree.cut.contains(next) || tree.left.containsKey(next) || spared.contains(next) || !Treetops.Tree.visible(p, next) || !p.level().getBlockState(next).is(tree.wood)) return false;
        String why = tree.cut.size() + tree.left.size() + tree.unsure.size() >= TimberCut.TREE_LIMIT ? "too many logs" : !near(tree, next) ? "too far from the foot"
                : closed(p, next) ? "protected, or in another yard or a building" : Survey.joinery(p, next, own) ? "boards beside it" : null;
        if (why != null) stays(tree, next, why);
        return why == null;
    }

    /** Whether this log shows from here that somebody built with it. Then it is left alone for good. */
    boolean built(EntityPlayerMPFake p, BlockPos log) {
        if (!spared.contains(log) && !Survey.joinery(p, log, own)) return false;
        if (spared.add(log.immutable())) for (var tree : trees) if (tree.left.containsKey(log) || tree.unsure.contains(log)) stays(tree, log, "boards beside it");
        for (var tree : trees) {
            tree.left.remove(log);
            tree.unsure.remove(log);
        }
        return true;
    }

    private static void add(EntityPlayerMPFake p, Tree tree, BlockPos log, List<BlockPos> found) {
        tree.left.put(log, p.level().getBlockState(log));
        found.add(log);
    }

    private static boolean upright(EntityPlayerMPFake p, BlockPos log) {
        return p.level().getBlockState(log).getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y;
    }

    /** A log that hangs on nothing but this tree belongs to it. */
    private void look(EntityPlayerMPFake p, Tree tree, List<BlockPos> found, int most) {
        for (var log : tree.unsure.stream().limit(most).toList()) {
            // Whatever is not settled now goes to the end of the line.
            tree.unsure.remove(log);
            if (!Treetops.Tree.visible(p, log)) {
                tree.unsure.add(log);
                continue;
            }
            if (!p.level().getBlockState(log).is(tree.wood) || built(p, log)) continue;
            if (upright(p, log) ? !tree.cut.contains(log.above()) && !tree.cut.contains(log.below()) && !tree.left.containsKey(log.below()) && !hangs(p, log)
                    : log.getY() < tree.foot.getY() + LOW || site != null && !ends(p, tree, log)
                            || !tree.cut.contains(log.below()) && !tree.left.containsKey(log.below()) && !hangs(p, log)) {
                tree.unsure.add(log);
                continue;
            }
            add(p, tree, log, found);
        }
    }

    /**
     * What is at both ends of a level log. A beam carries its boards there, and a crew cuts at once what it takes for a limb.
     * With an end out of view it waits.
     */
    private static boolean ends(EntityPlayerMPFake p, Tree tree, BlockPos log) {
        var axis = p.level().getBlockState(log).getOptionalValue(BlockStateProperties.AXIS).orElse(null);
        if (axis == null) return true;
        for (var way : Direction.AxisDirection.values()) {
            var end = log.relative(Direction.fromAxisAndDirection(axis, way));
            if (!tree.cut.contains(end) && !tree.left.containsKey(end) && !known(p, end)) return false;
        }
        return true;
    }

    /** Nothing but air or grown leaves in view under it. A log that stands on something is a tree of its own. */
    private boolean hangs(EntityPlayerMPFake p, BlockPos log) {
        var below = log.below();
        var hit = Sight.throughLeaves(p, Vec3.atCenterOf(below));
        if (hit == null || !Sight.hits(hit, below) && hit.getType() != HitResult.Type.MISS) return false;
        var state = p.level().getBlockState(below);
        return state.isAir() || !wood(state) && grown(state);
    }

    boolean closed(EntityPlayerMPFake p, BlockPos pos) {
        return !Protection.permits(p, pos) || claims.building(pos) || (site == null ? claims.inYard(pos) : claims.inYard(pos, site));
    }

    /** Its own leaves in view beside or above the cut. A cabin wall has none. */
    private boolean growing(EntityPlayerMPFake p, BlockPos pos) {
        if (Survey.joinery(p, pos, own)) return false;
        for (int up = 0; up <= 8; up += 2) for (var side : Direction.Plane.HORIZONTAL) {
            var hit = Sight.ray(p, Vec3.atCenterOf(pos.above(up).relative(side, 2)));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var leaf = hit.getBlockPos();
            var state = p.level().getBlockState(leaf);
            if (leaf.getY() >= pos.getY() - 1 && Math.abs(leaf.getX() - pos.getX()) <= 3
                    && Math.abs(leaf.getZ() - pos.getZ()) <= 3 && !wood(state) && grown(state)) return true;
        }
        return false;
    }

    /** The job is over. What it left standing goes on the worker's own list of unfinished trees. */
    void handOn(EntityPlayerMPFake p) {
        for (var tree : trees) {
            uncover(p, tree, HIDDEN);
            look(p, tree, new ArrayList<>(), Integer.MAX_VALUE);
            // From down here a beam may show the boards it carries.
            tree.left.keySet().removeIf(log -> Survey.joinery(p, log, own));
            remember(p, tree, tree.left);
        }
        trees.clear();
    }

    /** The crew gives this log up for now. Whoever tried last comes back for it once the yard is free. */
    void leave(EntityPlayerMPFake p, BlockPos log) {
        for (var tree : trees) if (tree.left.get(log) instanceof BlockState state) remember(p, tree, Map.of(log, state));
    }

    private void remember(EntityPlayerMPFake p, Tree tree, Map<BlockPos, BlockState> logs) {
        if (logs.isEmpty()) return;
        var rest = new Treetops.Tree(tree.foot, tree.wood, null);
        rest.cut.addAll(tree.cut);
        rest.seen.putAll(logs);
        rest.stance = tree.stance;
        claims.treetops.remember(p, rest);
        Olympus.LOG.info("event=tree_rest agent={} foot={} cut={} left={}", p.getScoreboardName(),
                tree.foot.toShortString(), tree.cut.size(), logs.size());
    }
}
