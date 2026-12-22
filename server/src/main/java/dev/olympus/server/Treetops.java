package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Trees that were begun and still stand, for the whole crew. A page tells where a worker saw logs,
 * never that one may still be broken. Whoever goes there has to see them again. */
final class Treetops {
    /** Blocks between a worker and a tree. The one who began it walks further for it. */
    private static final int OWN = 96, HELP = 64;
    /** A tree in work is written down as unfinished again if its job ends without a word. */
    private static final int LEASE = 9000;
    /** The worker who left a tree gets this long to come back before somebody else goes. */
    private static final int GRACE = 300;
    private static final int REST = 1200;
    /** A crown without a trunk has to hang there this long. Someone may be cutting it right now. */
    private static final int SETTLE = 1000;
    /** A closer look at one crown happens once a day at most, from this far away. */
    private static final int VISIT = 24_000, CLOSE = 12;
    private static final int CHECKED = 2400, AGAIN = 400, GLANCES = 2048, LOOKS = 420;

    private final List<Tree> pending = new ArrayList<>();
    private final Map<Skill, Tree> working = new IdentityHashMap<>();
    private final Set<Skill> helpers = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<UUID, Long> rest = new HashMap<>();
    /** Parts of crowns somebody looked at lately, and when to look again. */
    private final LinkedHashMap<BlockPos, Long> checked = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Long> hanging = new LinkedHashMap<>();
    /** Logs that seem to hang above ground nobody could see, and when somebody may go for a closer look. */
    private final LinkedHashMap<BlockPos, Long> doubtful = new LinkedHashMap<>();
    private long glance;
    private TreeBook book;

    /** Read the trees left standing in this world, and keep them there from now on. */
    void open(TreeBook saved) {
        book = saved;
        for (var page : saved.pages()) {
            var tree = Tree.of(page);
            if (tree != null) pending.add(tree);
        }
        if (!pending.isEmpty()) Olympus.LOG.info("event=trees_restored count={}", pending.size());
    }

    void close() {
        if (book == null) return;
        publish();
        book.close();
    }

    private void publish() {
        if (book == null) return;
        var all = new ArrayList<>(pending);
        all.addAll(working.values());
        book.write(all.stream().limit(TreeBook.LIMIT).map(Tree::page).toList());
    }

    void remember(EntityPlayerMPFake p, Tree tree) {
        if (tree == null || p.level() != p.level().getServer().overworld()
                || tree.base == null && tree.steps.isEmpty() && tree.seen.isEmpty()) return;
        if (pending.contains(tree)) return;
        working.values().remove(tree);
        // Two workers can have come at the same crown from different sides.
        pending.removeIf(other -> other.wood == tree.wood && tree.seen.keySet().stream().anyMatch(other.seen::containsKey));
        long now = p.level().getGameTime();
        if (tree.cut.size() > tree.before) tree.tries = 0;
        if (tree.tries == 0) tree.expires = now + TreeBook.KEPT;
        tree.retry = now + TreeBook.pause(tree.tries);
        tree.left = now;
        tree.worker = p.getUUID();
        add(tree);
        publish();
    }

    private void add(Tree tree) {
        if (pending.size() >= TreeBook.LIMIT)
            pending.remove(Collections.max(pending, Comparator.comparingInt((Tree t) -> t.tries).thenComparingLong(t -> -t.left)));
        pending.add(tree);
    }

    /** The job is over. A tree it did not hand back is down. */
    void release(Skill task) {
        helpers.remove(task);
        if (working.remove(task) != null) publish();
    }

    /** The worker's own unfinished tree. */
    Gather resume(EntityPlayerMPFake p, Claims claims) {
        if (!fit(p) || p.getFoodData().getFoodLevel() < 7 || p.getHealth() <= 10) return null;
        return go(p, claims, choose(p, claims, p.blockPosition(), OWN, null, tree -> p.getUUID().equals(tree.worker)));
    }

    /** A tree somebody else left, or a crown nobody remembers, for a worker with nothing better to do. */
    Skill help(EntityPlayerMPFake p, Claims claims) {
        long now = p.level().getGameTime();
        if (!fit(p) || p.getFoodData().getFoodLevel() < 12 || p.getHealth() < 14
                || helpers.size() >= TreeBook.helpers(p.level().getServer().getPlayerCount())
                || rest.getOrDefault(p.getUUID(), 0L) > now || p.getInventory().getFreeSlot() < 0
                || MobDrops.night(p.level().getOverworldClockTime())) return null;
        Skill job = go(p, claims, choose(p, claims, p.blockPosition(), HELP, null, tree -> now >= tree.left + GRACE));
        if (job == null) job = approach(p, claims, now);
        if (job == null) return null;
        rest.put(p.getUUID(), now + REST);
        helpers.add(job);
        return job;
    }

    private Walk approach(EntityPlayerMPFake p, Claims claims, long now) {
        var log = doubtful.entrySet().stream().filter(entry -> now >= entry.getValue()).map(Map.Entry::getKey)
                .filter(pos -> pos.distSqr(p.blockPosition()) <= HELP * HELP && !claims.inYard(pos) && Protection.permits(p, pos))
                .min(Comparator.comparingDouble(pos -> pos.distSqr(p.blockPosition()))).orElse(null);
        if (log == null) return null;
        doubtful.put(log, now + VISIT);
        changed(log);
        Olympus.LOG.info("event=crown_visit agent={} log={}", p.getScoreboardName(), log.toShortString());
        return new Walk(log, CLOSE).timberTrip(p.blockPosition(), claims);
    }

    /** Whoever needs this wood anyway finishes a tree close by before starting a new one. */
    Tree adopt(EntityPlayerMPFake p, Claims claims, Skill task, String species, BlockPos from, int range) {
        if (!fit(p)) return null;
        var tree = choose(p, claims, from, range, species, found -> climb(p, found) == 0);
        if (tree != null) take(p, tree, task);
        return tree;
    }

    private static boolean fit(EntityPlayerMPFake p) {
        return p.onGround() && p.level() == p.level().getServer().overworld() && Farm.ready(p);
    }

    private Tree choose(EntityPlayerMPFake p, Claims claims, BlockPos from, int range, String species, Predicate<Tree> wanted) {
        long now = p.level().getGameTime();
        for (var it = working.entrySet().iterator(); it.hasNext();) {
            var job = it.next();
            if (now < job.getValue().left + LEASE) continue;
            helpers.remove(job.getKey());
            it.remove();
            add(job.getValue());
        }
        pending.removeIf(tree -> tree.expires < now || claims.building(tree.root));
        return pending.stream().filter(tree -> now >= tree.retry && tree.root.distSqr(from) <= (double) range * range
                        && (species == null || species.equals(tree.species())) && wanted.test(tree)
                        && !claims.inYard(tree.root) && Protection.permits(p, tree.root) && !claims.harvesting(p, tree.root)
                        && TimberDrops.room(p, tree.wood.asItem()))
                .min(Comparator.comparingDouble(tree -> tree.root.distSqr(from))).orElse(null);
    }

    private static int climb(EntityPlayerMPFake p, Tree tree) {
        if (!tree.steps.isEmpty() || tree.base != null || tree.seen.isEmpty()) return 0;
        int lowest = tree.seen.keySet().stream().mapToInt(BlockPos::getY).min().orElseThrow();
        return Math.max(0, TreeBook.lifts(tree.root.getY(), lowest) - p.getInventory().countItem(tree.wood.asItem()));
    }

    private Gather go(EntityPlayerMPFake p, Claims claims, Tree tree) {
        if (tree == null) return null;
        int missing = climb(p, tree);
        if (missing > 0) {
            // The rest hangs too high to touch. Only logs of the same tree can carry the worker up there.
            tree.tries++;
            tree.retry = p.level().getGameTime() + TreeBook.pause(tree.tries);
            tree.worker = p.getUUID();
            publish();
            return new Gather(claims, missing, null, 48).ofWood(tree.species());
        }
        var job = new Gather(claims, 1, null).resume(tree);
        take(p, tree, job);
        return job;
    }

    private void take(EntityPlayerMPFake p, Tree tree, Skill task) {
        pending.remove(tree);
        working.put(task, tree);
        tree.tries++;
        tree.before = tree.cut.size();
        tree.left = p.level().getGameTime();
        Olympus.LOG.info("event=tree_taken agent={} root={} logs={} tries={}", p.getScoreboardName(),
                tree.root.toShortString(), tree.seen.size(), tree.tries);
        publish();
    }

    /** A passer-by notices a crown that hangs in the air, and crosses out logs that are plainly gone. */
    void look(EntityPlayerMPFake p, Claims claims) {
        long now = p.level().getGameTime();
        long turn = (now + p.getId()) % 20;
        if (turn >= 4 || p.level() != p.level().getServer().overworld() || turn == 0 && recheck(p)) return;
        // One crown at a time for the whole crew, a few times a second.
        if (now < glance + 4) return;
        for (var cell : claims.vision.crowns(p, 48)) {
            if (checked.getOrDefault(part(cell), 0L) > now) continue;
            glance = now;
            inspect(p, claims, cell, now);
            return;
        }
    }

    private static BlockPos part(BlockPos cell) { return new BlockPos(cell.getX() >> 2, cell.getY() >> 2, cell.getZ() >> 2); }

    /** Someone just worked on this log. What was seen of the crown around it no longer counts. */
    void changed(BlockPos log) {
        var middle = part(log);
        for (var part : BlockPos.betweenClosed(middle.offset(-1, -1, -1), middle.offset(1, 1, 1))) checked.remove(part);
    }

    private void checked(BlockPos cell, long until) {
        checked.putLast(part(cell), until);
        if (checked.size() > GLANCES) checked.pollFirstEntry();
    }

    private boolean recheck(EntityPlayerMPFake p) {
        for (var tree : pending) {
            if (!tree.steps.isEmpty() || tree.base != null || tree.root.distSqr(p.blockPosition()) > 16 * 16) continue;
            int before = tree.seen.size();
            tree.lookAgain(p, 12);
            if (tree.seen.size() == before) continue;
            if (tree.seen.isEmpty()) pending.remove(tree);
            publish();
            return true;
        }
        return false;
    }

    private void inspect(EntityPlayerMPFake p, Claims claims, BlockPos cell, long now) {
        checked(cell, now + CHECKED);
        BlockPos log = null;
        for (var pos : BlockPos.withinBoxByManhattanDistance(cell, 3, 2, 3)) {
            if (!Sight.hits(Sight.throughLeaves(p, Vec3.atCenterOf(pos)), pos)
                    || !p.level().getBlockState(pos).is(BlockTags.OVERWORLD_NATURAL_LOGS)) continue;
            log = pos.immutable();
            break;
        }
        if (log == null) return;
        // The other side of a crown somebody just looked at.
        if (!part(log).equals(part(cell)) && checked.getOrDefault(part(log), 0L) > now) return;
        var wood = p.level().getBlockState(log).getBlock();
        var crown = Crown.study(new Crown.Cell(log.getX(), log.getY(), log.getZ()), LOOKS,
                seen -> sighting(p, at(seen), wood));
        // Another place may give a better view of it.
        checked(log, now + (crown.verdict() == Crown.Verdict.UNSURE ? AGAIN : CHECKED));
        boolean doubt = crown.verdict() == Crown.Verdict.DOUBTFUL;
        if (crown.verdict() != Crown.Verdict.HANGING && !doubt) return;
        var logs = crown.logs().stream().map(Treetops::at).toList();
        for (var pos : logs)
            if (claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos) || claims.harvesting(p, pos)
                    || known(pos)) return;
        var foot = at(crown.foot());
        var lowest = foot.above(crown.gap().size());
        var since = hanging.putIfAbsent(lowest, now);
        if (hanging.size() > 256) hanging.pollFirstEntry();
        if (doubt) {
            // Soon again. Whoever walks closer sees more with every step.
            checked(cell, now + AGAIN / 4);
            checked(log, now + AGAIN / 4);
            if (since != null && now >= since + SETTLE) doubtful.putIfAbsent(lowest, now);
            if (doubtful.size() > TreeBook.LIMIT) doubtful.pollFirstEntry();
            return;
        }
        if (since == null || now < since + SETTLE) {
            checked(cell, now + AGAIN);
            checked(log, now + AGAIN);
            return;
        }
        hanging.remove(lowest);
        doubtful.remove(lowest);
        var tree = new Tree(foot, wood, null);
        for (var gap : crown.gap()) tree.cut.add(at(gap));
        for (var pos : logs) tree.seen.put(pos, p.level().getBlockState(pos));
        tree.stance = foot;
        tree.expires = now + TreeBook.KEPT;
        add(tree);
        publish();
        Olympus.LOG.info("event=crown_found agent={} root={} logs={}", p.getScoreboardName(),
                tree.root.toShortString(), tree.seen.size());
    }

    private static BlockPos at(Crown.Cell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }

    private boolean known(BlockPos log) {
        return pending.stream().anyMatch(tree -> tree.seen.containsKey(log))
                || working.values().stream().anyMatch(tree -> tree.seen.containsKey(log));
    }

    private static boolean clear(EntityPlayerMPFake p, BlockPos pos, Vec3 point) {
        var hit = Sight.throughLeaves(p, point);
        return hit != null && (hit.getType() == HitResult.Type.MISS || Sight.hits(hit, pos));
    }

    /** What one glance through the leaves shows at {@code pos}. The world is read only where the view is clear. */
    private static Crown.Sighting sighting(EntityPlayerMPFake p, BlockPos pos, Block wood) {
        // Its middle, its near side, its underside, and its top, which is all that shows of level ground further off.
        if (!clear(p, pos, Vec3.atCenterOf(pos)) && !clear(p, pos, Tree.nearFace(p, pos))
                && !clear(p, pos, Vec3.atBottomCenterOf(pos).add(0, .012, 0))
                && !clear(p, pos, Vec3.atBottomCenterOf(pos).add(0, .99, 0))) return Crown.Sighting.HIDDEN;
        var state = p.level().getBlockState(pos);
        if (state.is(wood)) return Crown.Sighting.LOG;
        if (LeafShake.natural(state)) return Crown.Sighting.LEAF;
        if (state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty()) return Crown.Sighting.OPEN;
        return state.is(BlockTags.OVERWORLD_NATURAL_LOGS) || !state.getFluidState().isEmpty() || state.is(Blocks.BEE_NEST)
                || CraterMaterials.natural(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath())
                ? Crown.Sighting.GROUND : Crown.Sighting.MADE;
    }

    static final class Tree {
        final BlockPos root;
        final Block wood;
        final Set<BlockPos> cut = new HashSet<>();
        final Map<BlockPos, BlockState> seen = new LinkedHashMap<>();
        final ArrayDeque<BlockPos> steps = new ArrayDeque<>();
        BlockPos base, stance;
        private UUID worker;
        private int tries, before;
        private long retry, expires, left;

        Tree(BlockPos root, Block wood, BlockPos stump) {
            this.root = root;
            this.wood = wood;
            this.base = stump;
        }

        private String species() {
            return StudioTimber.species(BuiltInRegistries.BLOCK.getKey(wood).getPath());
        }

        private TreeBook.Page page() {
            return new TreeBook.Page(BuiltInRegistries.BLOCK.getKey(wood).toString(),
                    new FieldNotes.Point(root.getX(), root.getY(), root.getZ()), offsets(cut), offsets(seen.keySet()),
                    offsets(steps), base == null ? null : offsets(List.of(base)),
                    stance == null || stance.distManhattan(root) > 12 ? null : offsets(List.of(stance)), worker, tries, retry, expires);
        }

        private int[] offsets(Collection<BlockPos> cells) {
            return cells.stream().map(pos -> pos.subtract(root))
                    .filter(pos -> TreeBook.near(pos.getX(), pos.getY(), pos.getZ())).limit(TimberCut.TREE_LIMIT)
                    .flatMapToInt(pos -> java.util.stream.IntStream.of(pos.getX(), pos.getY(), pos.getZ())).toArray();
        }

        private static Tree of(TreeBook.Page page) {
            var block = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(page.wood())).orElse(null);
            if (block == null || !block.defaultBlockState().is(BlockTags.OVERWORLD_NATURAL_LOGS)) return null;
            var tree = new Tree(new BlockPos(page.root().x(), page.root().y(), page.root().z()), block, null);
            tree.cut.addAll(tree.cells(page.cut()));
            for (var pos : tree.cells(page.seen())) tree.seen.put(pos, block.defaultBlockState());
            tree.steps.addAll(tree.cells(page.steps()));
            if (page.base() != null) tree.base = tree.cells(page.base()).getFirst();
            if (page.stance() != null) tree.stance = tree.cells(page.stance()).getFirst();
            tree.worker = page.worker();
            tree.tries = page.misses();
            tree.retry = page.retry();
            tree.expires = page.expires();
            return tree;
        }

        private List<BlockPos> cells(int[] offsets) {
            var cells = new ArrayList<BlockPos>();
            for (int i = 0; i < offsets.length; i += 3) cells.add(root.offset(offsets[i], offsets[i + 1], offsets[i + 2]));
            return cells;
        }

        /** Nobody stands on the paid logs any more. They and the kept stump are ordinary logs of this tree now. */
        void abandonSteps() {
            if (base != null) steps.addFirst(base);
            for (var pos : steps) {
                cut.remove(pos);
                seen.putIfAbsent(pos, wood.defaultBlockState());
            }
            before = Math.min(before, cut.size());
            steps.clear();
            base = null;
        }

        /** Compare the notes with what stands there now, where the view is clear. */
        void lookAgain(EntityPlayerMPFake p, int limit) {
            for (var pos : List.copyOf(seen.keySet())) {
                if (limit-- == 0) return;
                var hit = Sight.throughLeaves(p, Vec3.atCenterOf(pos));
                boolean clear = hit != null && hit.getType() == HitResult.Type.MISS;
                if (!clear && !visible(p, pos)) continue;
                var state = p.level().getBlockState(pos);
                if (state.is(wood)) seen.put(pos, state);
                else seen.remove(pos);
            }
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
