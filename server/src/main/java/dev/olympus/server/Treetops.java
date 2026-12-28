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
        var tree = choose(p, claims, from, range, species, found -> TreeBook.onTheWay(found.tries) && climb(p, found) == 0);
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
                        && !claims.inYard(tree.root) && !tree.waiting(claims) && Protection.permits(p, tree.root) && !claims.harvesting(p, tree.root)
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
        /** Where the lift stands: in the trunk at first, later under a limb the trunk cannot reach. */
        private BlockPos pole;
        private final Set<BlockPos> poles = new HashSet<>();
        private final Set<BlockPos> views = new HashSet<>();
        private TreeShape shape;
        private UUID worker;
        private int tries, before;
        private long retry, expires, left;

        Tree(BlockPos root, Block wood, BlockPos stump) {
            this.root = root;
            this.wood = wood;
            this.base = stump;
            this.pole = root;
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
                    .filter(pos -> TreeBook.near(pos.getX(), pos.getY(), pos.getZ())).limit(TreeShape.LIMIT)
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
            // The shape counted them as cut.
            shape = null;
        }

        /** Cross out noted logs that turned out to be somebody's woodwork. */
        void strike(Predicate<BlockPos> wrong) {
            for (var pos : List.copyOf(seen.keySet())) if (wrong.test(pos)) forget(pos);
        }

        private void forget(BlockPos pos) {
            seen.remove(pos);
            shape().gone(cell(pos));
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
                else forget(pos);
            }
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

        /** The same from a pole in the trunk. All others hang on a limb that takes a pole of its own. */
        boolean near(BlockPos log) { return spans(root, log); }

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
