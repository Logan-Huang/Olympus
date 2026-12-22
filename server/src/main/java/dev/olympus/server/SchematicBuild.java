package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicPlan.Mode;
import dev.olympus.server.SchematicPlan.Target;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One to fifteen workers build an analysed schematic in survival. Targets open in dependency order
 * within a moving rank window. Each placement is predicted, clicked from the worker's own inventory
 * and verified against the target. Temporary pillars and supports are recorded and removed.
 */
final class SchematicBuild {
    static final int MAX_WORKERS = 15;
    private static final int SCAN_PER_TICK = 8192;
    private static final int RESCAN_PER_TICK = 1024;
    private static final int SEARCH_PER_TICK = 2400;
    private static final int SEARCH_PER_WORKER = 700;
    private static final int RECORD_EVERY = 64;
    /** Yard routes cross the claimed site and a margin around it. */
    private static final int MARGIN = 6, ROUTE_EXPANSIONS = 2500;
    /** Preferred first. A block the plan still needs is only used from surplus. */
    private static final List<String> SCAFFOLD = List.of("dirt", "netherrack", "cobbled_deepslate", "cobblestone");

    private final SchematicPlan plan;
    private final Tasks tasks;
    private final SchematicArchive archive;
    private final List<SchematicMaterials.Recipe> recipes;
    final BlockPos origin;
    private final List<String> workers;
    private final List<Worker> members = new ArrayList<>();
    private final Set<String> relieved = new HashSet<>();
    /** Raw materials a worker has searched for in vain, until this tick. One long search speaks for the crew. */
    private final Map<String, Integer> barren = new HashMap<>();
    /** Materials the crew has no way to make. Only somebody else can bring them. */
    private final Set<String> brought = new HashSet<>();
    /** Materials whose targets were parked because nobody could bring any. */
    private final Set<String> absent = new HashSet<>();
    private final int n;
    private final BitSet done, busy, parked, attempted;
    private final int[] missing, tries, parkedUntil, helpers;
    private final int[][] dependents;
    /** The unbuilt target directly below each target that must come first, or -1. A block never caps an open cell. */
    private final int[] beneath;
    private final int[] cellTarget;
    private final Map<String, Integer> remaining = new HashMap<>();
    private final Map<Integer, int[]> tempsFor = new HashMap<>();
    private final BitSet tempPlaced;
    /** Temporary blocks the crew placed that still stand. Keyed by world position. */
    private final LinkedHashSet<BlockPos> outstanding = new LinkedHashSet<>();
    /** Temporary faces and the target each one serves. A face comes down once its target is built. */
    private final Map<BlockPos, Integer> helperOf = new HashMap<>();
    private final Set<BlockPos> scaffold = new HashSet<>();
    private final ArrayDeque<BlockPos> obstructions = new ArrayDeque<>();
    private final ArrayDeque<BlockPos> fills = new ArrayDeque<>();
    private static final int FILL_TRIES = 4;
    private final Map<BlockPos, Integer> fillTries = new HashMap<>();
    /** Ticks without a placed block after which the crew stops and says why, however busy it is looking for materials. */
    private static final int STALLED = 7200;
    private final Set<BlockPos> claimedFix = new HashSet<>();
    /** Temporary blocks whose removal failed. Each waits before the crew tries again. Never forgotten. */
    private final Map<BlockPos, Integer> fixWait = new HashMap<>();
    /** Crafting tables the crew placed for its own recipes. Each is a temporary block until cleanup takes it down. */
    private final Set<BlockPos> benches = new HashSet<>();
    private int scanned, frontier, finished, confirmed, prefilled, placements, lastRecord, searchTick, searchLeft;
    /** Targets before doors and liquids. Doors close the way in and water spreads, so both wait for zero. */
    private int openWork;
    private final int window;
    private int startTick = -1, lastProgress;
    private String failure, lastFailure, blocker;
    /** The crew size this build was started with. */
    private final int shift;
    private boolean scannedAll, cleanup;
    private ServerLevel level;
    private SchematicSight sight;
    /** Site cells nobody had seen at the first pass. They are checked again as the crew looks around. */
    private final it.unimi.dsi.fastutil.ints.IntArrayList unseen = new it.unimi.dsi.fastutil.ints.IntArrayList();
    private int unseenCursor;
    private boolean reached;
    private final Set<String> failed = new HashSet<>();

    SchematicBuild(SchematicPlan plan, BlockPos origin, List<Agent> crew, Tasks tasks, SchematicArchive archive,
                   List<SchematicMaterials.Recipe> recipes, SchematicArchive.Site resume) {
        if (crew.isEmpty() || crew.size() > MAX_WORKERS) throw new IllegalArgumentException("Choose one to fifteen workers");
        this.plan = plan;
        this.tasks = tasks;
        this.archive = archive;
        this.recipes = SchematicPlan.executable(recipes);
        this.origin = origin.immutable();
        workers = new ArrayList<>(crew.stream().map(Agent::alias).toList());
        shift = crew.size();
        n = plan.targets.size();
        done = new BitSet(n);
        busy = new BitSet(n);
        parked = new BitSet(n);
        attempted = new BitSet(n);
        missing = new int[n];
        tries = new int[n];
        parkedUntil = new int[n];
        helpers = new int[n];
        for (int t = 0; t < n; t++) if (plan.stage[t] < SchematicOrder.CLOSING) openWork++;
        window = Math.max(384, 96 * crew.size());
        int[] counts = new int[n];
        for (int t = 0; t < n; t++) for (int d : plan.deps[t]) counts[d]++;
        dependents = new int[n][];
        for (int t = 0; t < n; t++) dependents[t] = new int[counts[t]];
        java.util.Arrays.fill(counts, 0);
        for (int t = 0; t < n; t++) {
            missing[t] = plan.deps[t].length;
            for (int d : plan.deps[t]) dependents[d][counts[d]++] = t;
        }
        cellTarget = new int[plan.model.cells().length];
        java.util.Arrays.fill(cellTarget, -1);
        for (int t = 0; t < n; t++) if (plan.targets.get(t).mode() != Mode.WATERLOG) cellTarget[plan.targets.get(t).cell()] = t;
        // Build each column from the bottom. A cap over an unbuilt cell can leave it with no open face, for
        // example a wall over a missing floor cell. Doors and liquids close last anyway, and a block hanging
        // from the one above, such as a lantern, must wait for its support instead.
        beneath = new int[n];
        int layer = plan.width() * plan.length();
        for (int t = 0; t < n; t++) {
            int cell = plan.targets.get(t).cell(), self = t;
            int b = cell >= layer ? cellTarget[cell - layer] : -1;
            beneath[t] = b >= 0 && b != t && plan.stage[b] < SchematicOrder.CLOSING
                    && java.util.Arrays.stream(plan.deps[b]).noneMatch(d -> d == self) ? b : -1;
        }
        for (var t : plan.targets) {
            remaining.merge(t.item(), t.units(), Integer::sum);
            if (t.mode() == Mode.POT) remaining.merge(plan.entry(t).extra(), 1, Integer::sum);
        }
        plan.report.materials().stream().filter(l -> l.tier().equals("supplied")).forEach(l -> brought.add(l.item()));
        var byTarget = new HashMap<Integer, List<Integer>>();
        for (int i = 0; i < plan.temps.size(); i++) {
            int order = plan.temps.get(i).forTarget();
            byTarget.computeIfAbsent(order, k -> new ArrayList<>()).add(i);
        }
        // Temps carry an index into the ordering's target list, which matches plan.targets.
        byTarget.forEach((t, list) -> tempsFor.put(t, list.stream().mapToInt(Integer::intValue).toArray()));
        tempPlaced = new BitSet(plan.temps.size());
        if (resume != null) {
            var bits = resume.done();
            for (int t = bits.nextSetBit(0); t >= 0 && t < n; t = bits.nextSetBit(t + 1)) attempted.set(t);
            for (var p : resume.temporary()) {
                var pos = new BlockPos(p.get(0), p.get(1), p.get(2));
                outstanding.add(pos);
                if (p.size() == 4) benches.add(pos);
            }
        }
    }

    // ---- Views ----

    boolean active() { return finished < workers.size(); }
    private String state() {
        if (active()) return blocker != null && idleAll() ? "waiting" : "build";
        return failure != null ? "stopped" : done.cardinality() == n && outstanding.isEmpty() ? "built" : "stopped";
    }
    boolean built() { return !active() && state().equals("built"); }
    private boolean idleAll() { return members.stream().allMatch(m -> m.job == null && m.child == null); }

    String status() {
        int left = n - done.cardinality();
        return plan.name + " " + plan.width() + "x" + plan.height() + "x" + plan.length() + " | " + state() + " | "
                + done.cardinality() + "/" + n + " placements" + (left > 0 && blocker != null ? " | " + blocker : "")
                + (failure == null ? "" : " | " + failure);
    }

    LiveSnapshot.Project snapshot() {
        var roster = new ArrayList<>(workers);
        roster.removeAll(relieved);
        var due = SchematicPlan.sorted(remaining);
        var top = new LinkedHashMap<String, Integer>();
        for (var e : due.entrySet()) {
            if (top.size() >= 48) break;
            top.put(e.getKey(), e.getValue());
        }
        return new LiveSnapshot.Project(StudioDesigns.title(plan.name), state(), roster, done.cardinality(), n, origin.getX(), origin.getY(),
                origin.getZ(), top, List.of(), List.of(), false, null, null, null, null, null, null, null, null,
                plan.report);
    }

    void teammateLost(Agent agent) {
        if (active() && workers.contains(agent.alias())) relieved.add(agent.alias());
    }

    Skill member(Agent agent) {
        var worker = new Worker(agent);
        members.add(worker);
        return worker;
    }

    /**
     * A free resident takes the place of a worker who had to leave, so the build does not shrink to nobody.
     * Null while the shift is full.
     */
    Skill join(Agent agent) {
        // Nobody follows until someone has found a way there, and nobody who failed to is sent again.
        String name = agent.alias();
        if (!active() || !reached || failed.contains(name) || workers.size() - finished >= shift) return null;
        if (!workers.contains(name)) workers.add(name);
        else if (relieved.remove(name)) finished--; // back again after leaving
        else return null;
        Olympus.LOG.info("event=schematic_joined name={} agent={} working={} shift={}", plan.name, name,
                workers.size() - finished, shift);
        return member(agent);
    }

    void finished(Tasks.Completion result) {
        // One worker who cannot go on, for example with no safe way back after a fight, leaves the shift.
        // The others keep building. Their receipts and claims are their own.
        if (!result.status().equals("succeeded")) {
            relieved.add(result.agent().alias());
            if (!result.status().equals("cancelled")) failed.add(result.agent().alias());
            if (!result.status().equals("cancelled")) lastFailure = result.agent().alias() + " " + result.detail();
        }
        if (++finished == workers.size()) {
            if (failure == null && done.cardinality() < n) failure = lastFailure;
            record(true);
            tasks.claims().releaseYard();
            Olympus.LOG.info("event=schematic_finished name={} placed={} total={} prefilled={} clicks={} ticks={} state={}",
                    plan.name, done.cardinality(), n, prefilled, placements, ticks(), state());
        }
    }

    BlockPos center() { return origin.offset(plan.width() / 2, 0, plan.length() / 2); }
    BlockPos corner() { return origin; }
    /** Someone on this crew has stood at the site. */
    boolean reached() { return reached; }
    /** Nobody got there and nothing was built, so the same design may start somewhere else. */
    boolean abandon() {
        if (active() || reached || placements > 0) return false;
        archive.forget(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ());
        return true;
    }

    private static String source(String item) { return SchematicMaterials.raw(item, SchematicPlan.SOURCES); }

    /** Items this design still needs that the crew cannot gather, smelt or craft, most first. Empty when none. */
    Map<String, Integer> handouts() {
        var open = new java.util.LinkedHashMap<String, Integer>();
        plan.report.materials().stream().filter(l -> l.tier().equals("supplied") && remaining.getOrDefault(l.item(), 0) > 0)
                .sorted(java.util.Comparator.comparingInt(l -> -remaining.get(l.item())))
                .forEach(l -> open.put(l.item(), remaining.get(l.item())));
        return open;
    }
    /** Raw materials the crew searched for far around and did not find, such as the logs of one tree. */
    List<String> scarce() { return barren.keySet().stream().sorted().toList(); }

    /** Progress in a player's words. Items the crew is still looking for are not a request to the owner yet. */
    String houseReport() {
        String tally = title() + " has " + done.cardinality() + " of " + n + " blocks at " + center().toShortString() + ". ";
        if (!active()) return tally + "Work stopped" + (reason().isEmpty() ? "." : ": " + reason() + ".");
        int working = workers.size() - finished;
        return tally + working + (working == 1 ? " builder is" : " builders are") + " on it."
                + (handouts().isEmpty() ? "" : " " + HouseDuty.shopping(handouts()))
                + (blocker == null || blocker.startsWith("needs supplied ") ? "" : " Right now: " + blocker + ".");
    }
    String title() { return StudioDesigns.title(plan.name); }
    String reason() { return failure != null ? failure : blocker == null ? "" : blocker; }
    int ticks() { return level == null || startTick < 0 ? 0 : level.getServer().getTickCount() - startTick; }
    int verified() { return done.cardinality(); }
    int total() { return n; }
    int clicks() { return placements; }
    int outstandingTemporary() { return outstanding.size(); }

    // ---- Geometry ----

    BlockPos at(Target t) { return origin.offset(t.x(), t.y(), t.z()); }
    private BlockPos lower() { return origin.offset(-1, -4, -1); }
    private BlockPos upper() { return origin.offset(plan.width(), plan.height() + 2, plan.length()); }
    private boolean inSite(BlockPos p) {
        return p.getX() >= origin.getX() - 8 && p.getX() < origin.getX() + plan.width() + 8
                && p.getZ() >= origin.getZ() - 8 && p.getZ() < origin.getZ() + plan.length() + 8
                && p.getY() >= origin.getY() - 8 && p.getY() < origin.getY() + plan.height() + 24;
    }
    /** The ground around the build. Its front door is the lowest door closest to an outer edge. */
    PortalCourt court() {
        var door = plan.targets.stream().filter(t -> t.item() != null && t.item().endsWith("_door"))
                .min(java.util.Comparator.comparingInt(Target::y).thenComparingInt(t -> Math.min(
                        Math.min(t.x(), plan.width() - 1 - t.x()), Math.min(t.z(), plan.length() - 1 - t.z())))).orElse(null);
        return new PortalCourt(origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.length(),
                door == null ? null : origin.getX() + door.x(), door == null ? null : origin.getZ() + door.z());
    }


    AABB area() {
        return new AABB(Vec3.atLowerCornerOf(origin), Vec3.atLowerCornerOf(origin.offset(plan.width(), plan.height(), plan.length())));
    }

    private BlockState want(Target t) {
        var state = plan.state(t);
        return switch (t.mode()) {
            case TILL, PATH, SPREAD -> Blocks.DIRT.defaultBlockState();
            case POT -> Blocks.FLOWER_POT.defaultBlockState();
            default -> state;
        };
    }

    /** The target is finished in the world, allowing neighbor-derived properties and growth. */
    private boolean complete(Target t, BlockState actual) {
        var target = plan.state(t);
        if (t.mode() == Mode.BUCKET) return actual.getFluidState().isSource() && actual.getFluidState().getType() == target.getFluidState().getType()
                && actual.getBlock() instanceof LiquidBlock;
        if (t.mode() == Mode.WATERLOG) return actual.hasProperty(BlockStateProperties.WATERLOGGED) && actual.getValue(BlockStateProperties.WATERLOGGED);
        if (t.mode() == Mode.SPREAD && (actual.is(Blocks.DIRT) || actual.is(Blocks.GRASS_BLOCK))) return true;
        var match = SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                SchematicRules.State.parse(BlockStateParser.serialize(actual)));
        if (match == SchematicRules.Match.WRONG) return false;
        var partner = SchematicPlan.partner(target, at(t));
        return partner == null || level.getBlockState(partner).is(actual.getBlock());
    }

    // ---- Shared per-tick work ----

    private void pump(EntityPlayerMPFake p) {
        if (level == null) {
            level = (ServerLevel) p.level();
            sight = new SchematicSight(origin.offset(-MARGIN - 2, -4, -MARGIN - 2),
                    origin.offset(plan.width() + MARGIN + 1, plan.height() + 2, plan.length() + MARGIN + 1));
            // The crew's own receipts are what it remembers of the site from before a restart.
            for (int t = attempted.nextSetBit(0); t >= 0 && t < n; t = attempted.nextSetBit(t + 1)) sight.learn(at(plan.targets.get(t)));
            outstanding.forEach(sight::learn);
            startTick = level.getServer().getTickCount();
            lastProgress = startTick;
        }
        int now = level.getServer().getTickCount();
        if (searchTick != now) {
            searchTick = now;
            searchLeft = SEARCH_PER_TICK;
            if (!scannedAll) scan();
            else rescan();
        }
        sight.look(p);
    }

    /** Bounded scan of the site: count cells already correct, queue obstructions and missing foundation. */
    private void scan() {
        int cells = plan.model.cells().length;
        int end = Math.min(cells, scanned + SCAN_PER_TICK);
        for (int i = scanned; i < end; i++) if (!examine(i)) unseen.add(i);
        scanned = end;
        if (scanned == cells) {
            scannedAll = true;
            for (int t = 0; t < n; t++) {
                var target = plan.targets.get(t);
                if (target.mode() == Mode.WATERLOG && !done.get(t) && sight.known(at(target))
                        && complete(target, level.getBlockState(at(target)))) {
                    markDone(t, false);
                    prefilled++;
                }
            }
            // Restored receipts whose cell no longer matches are simply rebuilt.
            attempted.clear();
            // Clear the highest obstructions first so nothing collapses onto a worker.
            var sorted = new ArrayList<>(obstructions);
            sorted.sort(Comparator.comparingInt((BlockPos b) -> b.getY()).reversed());
            obstructions.clear();
            obstructions.addAll(sorted);
            for (var temp : outstanding) if (!level.getBlockState(temp).isAir()) obstructions.add(temp);
            outstanding.clear();
            Olympus.LOG.info("event=schematic_scan name={} prefilled={} obstructions={} foundation={} targets={}",
                    plan.name, prefilled, obstructions.size(), fills.size(), n);
        }
    }

    /** Check one site cell against the plan, if the crew has seen it. Returns false for a cell nobody saw. */
    private boolean examine(int i) {
        int w = plan.width(), l = plan.length();
        int x = i % w, z = i / w % l, y = i / (w * l);
        var pos = origin.offset(x, y, z);
        int t = cellTarget[i];
        if (t >= 0 && done.get(t)) return true;
        if (!sight.known(pos)) return false;
        var actual = level.getBlockState(pos);
        if (t >= 0) {
            var target = plan.targets.get(t);
            if (!actual.isAir() && complete(target, actual)) {
                markDone(t, false);
                prefilled++;
                // A waterlogged twin is checked separately.
                return true;
            }
            // An empty footprint cell also needs its ground seen, to tell whether it needs a footing.
            if (y == 0 && target.mode() != Mode.BUCKET && !sight.known(pos.below())) return false;
            if (!actual.isAir() && !actual.canBeReplaced() && SchematicPlace.progress(want(target), actual)
                    == SchematicRules.Progress.NONE && actual.getFluidState().isEmpty()) obstructions.add(pos);
            if (y == 0 && target.mode() != Mode.BUCKET) foundation(pos);
            return true;
        }
        short e = plan.model.cells()[i];
        if (e < 0) return true;
        var mode = plan.entries[e].mode();
        boolean clear = mode == Mode.AIR || mode == Mode.SECONDARY;
        if (clear && !actual.isAir() && actual.getFluidState().isEmpty() && !actual.canBeReplaced()
                && !(mode == Mode.SECONDARY && actual.is(plan.entries[e].state().getBlock()))) obstructions.add(pos);
        return true;
    }

    private void rescan() {
        for (int k = 0; k < RESCAN_PER_TICK && !unseen.isEmpty(); k++) {
            if (unseenCursor >= unseen.size()) unseenCursor = 0;
            if (examine(unseen.getInt(unseenCursor))) {
                unseen.set(unseenCursor, unseen.getInt(unseen.size() - 1));
                unseen.removeInt(unseen.size() - 1);
            } else unseenCursor++;
        }
    }

    private void foundation(BlockPos pos) {
        for (int depth = 1; depth <= 3; depth++) {
            var below = pos.below(depth);
            // A hole deeper than the crew has seen is left for the cell above to reveal.
            if (!sight.known(below)) return;
            var s = level.getBlockState(below);
            if (s.isFaceSturdy(level, below, Direction.UP) || !s.canBeReplaced() && s.getFluidState().isEmpty()) return;
            fills.addFirst(below.immutable());
        }
    }

    private void markDone(int t, boolean paid) {
        if (done.get(t)) return;
        done.set(t);
        if (sight != null) sight.learn(at(plan.targets.get(t)));
        if (plan.stage[t] < SchematicOrder.CLOSING) openWork--;
        busy.clear(t);
        parked.clear(t);
        var target = plan.targets.get(t);
        remaining.merge(target.item(), -target.units(), Integer::sum);
        if (target.mode() == Mode.POT) remaining.merge(plan.entry(target).extra(), -1, Integer::sum);
        for (int d : dependents[t]) missing[d]--;
        if (paid) {
            confirmed++;
            lastProgress = level.getServer().getTickCount();
            blocker = null;
        }
        while (frontier < n && done.get(plan.order[frontier])) frontier++;
        if (paid && confirmed - lastRecord >= RECORD_EVERY) record(false);
    }

    private void record(boolean last) {
        lastRecord = confirmed;
        if (level == null) return;
        var temps = new ArrayList<List<Integer>>();
        for (var p : outstanding)
            temps.add(benches.contains(p) ? List.of(p.getX(), p.getY(), p.getZ(), 1) : List.of(p.getX(), p.getY(), p.getZ()));
        for (var p : scaffold) temps.add(List.of(p.getX(), p.getY(), p.getZ()));
        boolean complete = last && done.cardinality() == n && temps.isEmpty();
        try {
            archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name.length() > 64 ? plan.name.substring(0, 64)
                    : plan.name, origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length(), n,
                    SchematicArchive.encode(done), temps.size() > 8192 ? temps.subList(0, 8192) : temps, complete));
        } catch (RuntimeException full) {
            Olympus.LOG.warn("event=schematic_receipt_failed name={} reason={}", plan.name, full.getMessage());
        }
    }

    private boolean ready(int t, int now) {
        if (done.get(t) || busy.get(t) || missing[t] > 0) return false;
        if (plan.stage[t] >= SchematicOrder.CLOSING && openWork > 0) return false;
        // A cell below that keeps failing no longer holds its column, so one stuck block cannot stall the site.
        // Neither does one that waits for a material the crew cannot make. The gap is filled from the side later.
        int below = beneath[t];
        if (below >= 0 && !done.get(below) && tries[below] < 6
                && !(parked.get(below) && now < parkedUntil[below] && brought.contains(plan.targets.get(below).item()))) return false;
        if (parked.get(t)) {
            if (now < parkedUntil[t]) return false;
            parked.clear(t);
        }
        var target = plan.targets.get(t);
        var pos = at(target);
        if (scaffold.contains(pos) || claimedFix.contains(pos)) return false;
        var temps = tempsFor.get(t);
        if (temps != null) for (int k : temps) if (!tempPlaced.get(k)) return false;
        return true;
    }

    private void park(int t, int ticks, String reason) {
        busy.clear(t);
        parked.set(t);
        parkedUntil[t] = level.getServer().getTickCount() + ticks;
        if (reason != null) blocker = reason;
    }

    /** Park every open target that needs this material until someone brings it. */
    private void parkItem(String item, int ticks) {
        int now = level.getServer().getTickCount();
        int count = 0;
        for (int t = 0; t < n; t++) {
            var target = plan.targets.get(t);
            boolean uses = item.equals(target.item()) || target.mode() == Mode.POT && item.equals(plan.entry(target).extra());
            if (!uses || done.get(t) || busy.get(t)) continue;
            parked.set(t);
            parkedUntil[t] = now + ticks;
            count += target.units();
        }
        absent.add(item);
        var next = "needs supplied " + item + " x" + Math.max(count, remaining.getOrDefault(item, 0));
        if (!next.equals(blocker)) Olympus.LOG.info("event=schematic_blocked name={} reason=\"{}\"", plan.name, next);
        blocker = next;
    }

    /** Somebody carries a material that was missing. Its cells are open again at once. */
    private void arrived(Set<String> held) {
        if (absent.isEmpty() || !absent.removeIf(item -> held.contains(item) && reopen(item))) return;
        blocker = null;
    }

    private boolean reopen(String item) {
        for (int t = 0; t < n; t++) if (parked.get(t) && plan.targets.get(t).item().equals(item)) parked.clear(t);
        return true;
    }

    // ---- Jobs ----

    private enum Kind { PLACE, CLEAR, FILL, TEMP, REMOVE }
    private record Job(Kind kind, int target, int temp, BlockPos pos, BlockState want, String item) {}

    private Job select(Worker worker, EntityPlayerMPFake p) {
        if (!scannedAll) return null;
        int now = level.getServer().getTickCount();
        var here = p.blockPosition();
        // Clear the site top down, nearest first within the highest open layer.
        if (!obstructions.isEmpty()) {
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            int checked = 0;
            int top = obstructions.peekFirst().getY();
            for (var pos : obstructions) {
                if (pos.getY() < top - 1 || checked++ > 256) break;
                // One this worker could not reach, for example from inside before it has seen the yard, waits
                // for a teammate or for later. Plan work goes on meanwhile.
                if (claimedFix.contains(pos) || scaffold.contains(pos) || worker.avoid.getOrDefault(pos, 0) > now) continue;
                double s = pos.distSqr(here);
                if (s < score) { score = s; best = pos; }
            }
            if (best != null) {
                obstructions.remove(best);
                if (level.getBlockState(best).isAir()) return select(worker, p);
                claimedFix.add(best);
                return new Job(Kind.CLEAR, -1, -1, best, null, null);
            }
            if (obstructions.stream().allMatch(claimedFix::contains)) return null;
        }
        if (!fills.isEmpty()) {
            for (var pos : fills) if (!claimedFix.contains(pos) && worker.avoid.getOrDefault(pos, 0) <= now) {
                fills.remove(pos);
                claimedFix.add(pos);
                return new Job(Kind.FILL, -1, -1, pos, Blocks.DIRT.defaultBlockState(), "dirt");
            }
            // A teammate is closing a hole, or this one just failed at it. Somebody else gets a turn first.
            return null;
        }
        if (frontier >= n) {
            if (!cleanup && members.stream().allMatch(m -> m == worker || m.job == null)) cleanup = true;
            if (!cleanup) return null;
            for (var pos : outstanding) if (!claimedFix.contains(pos) && fixWait.getOrDefault(pos, 0) <= now
                    && worker.avoid.getOrDefault(pos, 0) <= now) {
                claimedFix.add(pos);
                return new Job(Kind.REMOVE, -1, -1, pos, null, null);
            }
            // Pillars a worker walked away from. A pillar someone still stands on comes down with them.
            BlockPos highest = null;
            for (var pos : scaffold) {
                if (claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoid.getOrDefault(pos, 0) > now
                        || members.stream().anyMatch(m -> m.pillarTop != null
                        && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ())) continue;
                if (highest == null || pos.getY() > highest.getY()) highest = pos;
            }
            if (highest != null) {
                claimedFix.add(highest);
                return new Job(Kind.REMOVE, -1, -1, highest, null, null);
            }
            return null;
        }
        // A temporary face whose target is built, then a pillar nobody stands on. Both block footing and walkways.
        for (var face : helperOf.entrySet()) {
            var pos = face.getKey();
            if (!done.get(face.getValue()) || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoid.getOrDefault(pos, 0) > now
                    || pos.distSqr(here) > 100) continue;
            claimedFix.add(pos);
            return new Job(Kind.REMOVE, -1, -1, pos, null, null);
        }
        BlockPos orphan = null;
        for (var pos : scaffold) {
            if (claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoid.getOrDefault(pos, 0) > now
                    || pos.distSqr(here) > 64 || members.stream().anyMatch(m ->
                    m.pillarTop != null && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ()
                    || m.pending != null && m.pending[0].getX() == pos.getX() && m.pending[0].getZ() == pos.getZ()
                    || m.body != null && m.body.getBlockX() == pos.getX() && m.body.getBlockZ() == pos.getZ())) continue;
            if (orphan == null || pos.getY() > orphan.getY()) orphan = pos;
        }
        if (orphan != null) {
            claimedFix.add(orphan);
            return new Job(Kind.REMOVE, -1, -1, orphan, null, null);
        }
        int best = -1;
        double score = Double.MAX_VALUE;
        int seen = 0;
        int strip = Math.max(1, Math.ceilDiv(plan.width(), workers.size()));
        int lane = members.indexOf(worker);
        var held = SchematicSupply.held(p);
        arrived(held.keySet());
        for (int k = frontier, open = 0; k < n && open < window && seen < 96; k++) {
            int t = plan.order[k];
            if (done.get(t) || parked.get(t) && now < parkedUntil[t]) continue;
            open++;
            if (!ready(t, now)) continue;
            seen++;
            var target = plan.targets.get(t);
            var pos = at(target);
            if (members.stream().anyMatch(m -> m != worker && m.job != null && m.job.pos().distManhattan(pos) <= 1)) continue;
            double s = Math.sqrt(pos.distSqr(here)) + (k - frontier) * 0.02;
            if (workers.size() > 1 && target.x() / strip != lane) s += 6;
            if (held.getOrDefault(target.item(), 0) == 0) {
                if (worker.shunned.getOrDefault(target.item(), 0) > now || barren.getOrDefault(source(target.item()), 0) > now) continue;
                // A teammate carrying the block places it. Only fetch what nobody on the crew holds.
                if (members.stream().anyMatch(m -> m != worker && m.body != null && !relieved.contains(m.agent.alias())
                        && m.body.isAlive() && holds(m.body, target.item()))) continue;
                s += 12;
            }
            if (tries[t] > 0) s += 4 * tries[t];
            if (s < score) { score = s; best = t; }
        }
        if (best < 0) {
            if (blocker == null && parked.cardinality() == 0 && members.stream().allMatch(m -> m == worker || m.job == null))
                blocker = "waiting for supports";
            return null;
        }
        var temps = tempsFor.get(best);
        if (temps != null) for (int k : temps) if (!tempPlaced.get(k)) {
            var temp = plan.temps.get(k);
            var pos = origin.offset(temp.x(), temp.y(), temp.z());
            if (claimedFix.contains(pos)) return null;
            claimedFix.add(pos);
            return new Job(Kind.TEMP, best, k, pos, Blocks.DIRT.defaultBlockState(), "dirt");
        }
        busy.set(best);
        var target = plan.targets.get(best);
        return new Job(Kind.PLACE, best, -1, at(target), want(target), target.item());
    }

    private void release(Job job) {
        if (job == null) return;
        if (job.target() >= 0 && job.kind() == Kind.PLACE) busy.clear(job.target());
        if (job.kind() != Kind.PLACE) claimedFix.remove(job.pos());
    }

    // ---- Standing places ----

    private boolean passable(BlockPos pos) {
        if (!sight.known(pos)) return false;
        var s = level.getBlockState(pos);
        return s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty();
    }

    private static SchematicRoute.Cell cell(BlockPos p) { return new SchematicRoute.Cell(p.getX(), p.getY(), p.getZ()); }

    private List<SchematicRoute.Step> route(BlockPos from, BlockPos to, int limit) {
        return route(from, Double.NaN, to, limit);
    }

    /** From the worker's own position, starting at the height where it actually stands. */
    private List<SchematicRoute.Step> route(EntityPlayerMPFake p, BlockPos to, int limit) {
        boolean standing = p.onGround() && sight.known(p.blockPosition()) && sight.known(p.blockPosition().above())
                && p.getY() - p.getBlockY() < 0.99 && p.getY() >= p.getBlockY() - 0.01;
        return route(p.blockPosition(), standing ? p.getY() : Double.NaN, to, limit);
    }

    private List<SchematicRoute.Step> route(BlockPos from, double standing, BlockPos to, int limit) {
        return SchematicRoute.find(ground(), cell(from), standing, cell(to), cell(origin.offset(-MARGIN, -3, -MARGIN)),
                cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)), limit);
    }

    /** Footing from collision shapes. Liquids, ice, fences, walls and other tall shapes are not footing. */
    private SchematicRoute.Ground ground() {
        return new SchematicRoute.Ground() {
            @Override public boolean clear(SchematicRoute.Cell c) {
                var pos = new BlockPos(c.x(), c.y(), c.z());
                if (!sight.known(pos)) return false;
                var state = level.getBlockState(pos);
                return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
            }

            @Override public double stand(SchematicRoute.Cell c) {
                var feet = new BlockPos(c.x(), c.y(), c.z());
                if (!sight.known(feet)) return Double.NaN;
                var state = level.getBlockState(feet);
                if (hazard(state)) return Double.NaN;
                var shape = state.getCollisionShape(level, feet);
                double base;
                if (shape.isEmpty()) {
                    var below = feet.below();
                    if (!sight.known(below)) return Double.NaN;
                    var under = level.getBlockState(below);
                    if (hazard(under)) return Double.NaN;
                    // A stair top carries a player at the top of its cell, like a full block.
                    if (!under.isFaceSturdy(level, below, Direction.UP) && !(top(under.getCollisionShape(level, below)) > 0.99))
                        return Double.NaN;
                    base = feet.getY();
                } else {
                    // Slabs, carpets, chests, farmland and paths are footing inside the feet cell. Stairs are
                    // footing from the cell above. Fences, walls, panes, bars, ladders and doors are too tall
                    // or too thin to stand on.
                    double top = top(shape);
                    if (!(top <= 0.55 || top >= 0.8 && top <= 0.99) || shape.min(Direction.Axis.Y) > 0.01) return Double.NaN;
                    base = feet.getY() + top;
                }
                if (!clear(c.offset(0, 1, 0))) return Double.NaN;
                if (base - feet.getY() > 0.2 && !clear(c.offset(0, 2, 0))) return Double.NaN;
                return base;
            }
        };
    }

    /** Height of a shape's broad top surface, or NaN if too little of the cell is covered to stand on. */
    private static double top(net.minecraft.world.phys.shapes.VoxelShape shape) {
        if (shape.isEmpty()) return Double.NaN;
        double top = shape.max(Direction.Axis.Y), area = 0;
        for (var box : shape.toAabbs()) if (box.maxY >= top - 0.01) area += box.getXsize() * box.getZsize();
        return area >= 0.45 ? top : Double.NaN;
    }

    /** The navigator's footing hazards: liquids, ice, slime, magma, powder snow, fire and damaging blocks. */
    private static boolean hazard(BlockState s) {
        return !s.getFluidState().isEmpty() || s.getBlock().getFriction() > 0.65F || s.is(Blocks.MAGMA_BLOCK)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.SLIME_BLOCK) || s.is(net.minecraft.tags.BlockTags.ICE)
                || s.is(net.minecraft.tags.BlockTags.CAMPFIRES)
                || net.minecraft.world.level.pathfinder.PathType.DAMAGING.isForState(s)
                || net.minecraft.world.level.pathfinder.PathType.FIRE.isForState(s);
    }

    /** The crew's own crafting table. Only one beside the site is recorded, where cleanup can reach it. */
    private void benched(BlockPos pos) {
        if (!inSite(pos) || targetAt(pos) >= 0) return;
        benches.add(pos.immutable());
        outstanding.add(pos.immutable());
    }

    /** A cell whose planned block is in place. Nothing temporary is ever taken down from it. */
    private boolean finished(BlockPos cell) {
        int t = targetAt(cell);
        return t >= 0 && done.get(t);
    }

    private int targetAt(BlockPos cell) {
        int lx = cell.getX() - origin.getX(), ly = cell.getY() - origin.getY(), lz = cell.getZ() - origin.getZ();
        if (lx < 0 || ly < 0 || lz < 0 || lx >= plan.width() || ly >= plan.height() || lz >= plan.length()) return -1;
        return cellTarget[(ly * plan.length() + lz) * plan.width() + lx];
    }

    private boolean unbuilt(BlockPos cell) {
        int lx = cell.getX() - origin.getX(), ly = cell.getY() - origin.getY(), lz = cell.getZ() - origin.getZ();
        if (lx < 0 || ly < 0 || lz < 0 || lx >= plan.width() || ly >= plan.height() || lz >= plan.length()) return false;
        int t = cellTarget[(ly * plan.length() + lz) * plan.width() + lx];
        return t >= 0 && !done.get(t);
    }

    /** Horizontal distance from a position to the footprint, zero inside it. */
    private int away(BlockPos pos) {
        int dx = Math.max(0, Math.max(origin.getX() - pos.getX(), pos.getX() - (origin.getX() + plan.width() - 1)));
        int dz = Math.max(0, Math.max(origin.getZ() - pos.getZ(), pos.getZ() - (origin.getZ() + plan.length() - 1)));
        return Math.max(dx, dz);
    }

    /** The point three blocks outside the footprint nearest to a position, at floor level. */
    private BlockPos arrival(BlockPos from) {
        int x = Math.clamp(from.getX(), origin.getX() - 3, origin.getX() + plan.width() + 2);
        int z = Math.clamp(from.getZ(), origin.getZ() - 3, origin.getZ() + plan.length() + 2);
        return new BlockPos(x, origin.getY() + 1, z);
    }

    boolean standable(EntityPlayerMPFake p, BlockPos feet) {
        if (!inSite(feet) || !Protection.permits(p, feet)) return false;
        return !Double.isNaN(ground().stand(cell(feet)));
    }

    private List<BlockPos> stances(EntityPlayerMPFake p, BlockPos target) {
        var out = new ArrayList<BlockPos>();
        var here = p.blockPosition();
        for (int dy : new int[]{-1, 0, -2, 1, -3, -4})
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                if (dx * dx + dz * dz > 18) continue;
                var feet = target.offset(dx, dy, dz);
                if ((dx == 0 && dz == 0 && dy >= -1)) continue;
                // A head inside unbuilt work gets boxed in as that layer closes around it, for example on a
                // table under a slab roof. Feet in unbuilt work are fine. That cell is left for last.
                if (standable(p, feet) && !unbuilt(feet.above())) out.add(feet);
            }
        // A door or gate is placed from outside when possible, so the worker is not left in the room it closes.
        int t = targetAt(target);
        boolean closing = t >= 0 && plan.stage[t] == SchematicOrder.CLOSING;
        out.sort(Comparator.comparingDouble(f -> {
            double h = Math.sqrt(Math.pow(f.getX() - target.getX(), 2) + Math.pow(f.getZ() - target.getZ(), 2));
            int lx = f.getX() - origin.getX(), lz = f.getZ() - origin.getZ();
            boolean within = lx >= 0 && lz >= 0 && lx < plan.width() && lz < plan.length();
            return Math.abs(h - 2.0) + Math.abs(f.getY() - target.getY() + 1) * 0.8 + Math.sqrt(f.distSqr(here)) * 0.25
                    + (closing && within ? 4 : 0);
        }));
        return out;
    }

    /** A free column beside the target where a worker can pillar up. Returns {base, top}. */
    private List<BlockPos[]> columns(EntityPlayerMPFake p, BlockPos target) {
        var out = new ArrayList<BlockPos[]>();
        // Up to four blocks out, so an edge pillar can reach the middle of a small roof over the eaves.
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            if (dx == 0 && dz == 0 || dx * dx + dz * dz > 18) continue;
            for (int dy : new int[]{-1, -2, 0, 1}) {
                var top = target.offset(dx, dy, dz);
                if (!passable(top) || !passable(top.above()) || !Protection.permits(p, top.above())) continue;
                BlockPos base = null;
                for (int y = top.getY() - 1; y >= top.getY() - 24; y--) {
                    var cell = new BlockPos(top.getX(), y, top.getZ());
                    if (!sight.known(cell)) break;
                    if (!passable(cell)) {
                        if (level.getBlockState(cell).isFaceSturdy(level, cell, Direction.UP)) base = cell.above();
                        break;
                    }
                }
                // A pillar starts where the worker can walk: its own level, one step up or a short drop.
                int rise = base == null ? 0 : base.getY() - p.blockPosition().getY();
                if (base == null || base.equals(top) || rise > 1 || rise < -3 || !standable(p, base)) continue;
                boolean clear = true;
                for (var c = base; c.getY() < top.getY(); c = c.above()) {
                    int lx = c.getX() - origin.getX(), ly = c.getY() - origin.getY(), lz = c.getZ() - origin.getZ();
                    if (lx >= 0 && ly >= 0 && lz >= 0 && lx < plan.width() && ly < plan.height() && lz < plan.length()) {
                        int t = cellTarget[(ly * plan.length() + lz) * plan.width() + lx];
                        if (t >= 0 && done.get(t)) { clear = false; break; }
                    }
                }
                if (clear) out.add(new BlockPos[]{base, top});
            }
        }
        var here = p.blockPosition();
        out.sort(Comparator.comparingDouble(c -> (c[1].getY() - c[0].getY()) * 2 + Math.sqrt(c[0].distSqr(here)) * 0.3));
        return out;
    }

    private int take(int wanted) {
        int now = level.getServer().getTickCount();
        if (searchTick != now) { searchTick = now; searchLeft = SEARCH_PER_TICK; }
        int grant = Math.min(wanted, searchLeft);
        searchLeft -= grant;
        return grant;
    }

    static int slot(EntityPlayerMPFake p, String item) {
        var key = BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(item)).orElse(null);
        if (key == null) return -1;
        for (int i = 0; i < 36; i++) {
            var s = p.getInventory().getItem(i);
            if (s.is(key) && s.getComponentsPatch().isEmpty()) return i;
        }
        return -1;
    }

    private static boolean holds(EntityPlayerMPFake p, String item) { return slot(p, item) >= 0; }

    // ---- Worker ----

    private final class Worker implements Skill {
        private final Agent agent;
        private Job job;
        private Skill child;
        private SchematicPlace.Aim aim;
        private List<BlockPos> stances;
        private List<BlockPos[]> columns;
        private int cursor, columnCursor, attempts, settle, idle, supplies, missed, clicksLeft, climbs;
        private BlockPos pillarTop, pillarBase, heading;
        /** Footing up on the structure with a click, but no way up from the ground. Boarded from a pillar. */
        private BlockPos lofty;
        /** Footing where this worker keeps deferring work, for example stranded on a wall top. */
        private BlockPos stuckAt;
        private int stuckDefers, peeks;
        private int approaches, descents;
        private int boards;
        /** The pillar being climbed is a lookout over unseen work. Pause on top so the view rays sweep it. */
        private boolean looking;
        private final Map<BlockPos, Integer> unreachable = new HashMap<>();
        /** Removals this worker could not reach, for example from inside a closed room. Teammates take them. */
        private final Map<BlockPos, Integer> avoid = new HashMap<>();
        private int returns, walkFailures;
        private EntityPlayerMPFake body;
        private BlockPos[] pending;
        private String pendingBlock;
        private boolean fetching, descending, triedHere, ended;
        /** The last look for loose stone found no ledge. */
        private boolean bare;
        private int asideWait, sourcingDue, scouted, exits;
        private String sourcing;
        /** Items this worker found no source for lately. A teammate holding the inputs takes those targets. */
        private final Map<String, Integer> shunned = new HashMap<>();
        private String reason = "reading the plan";

        Worker(Agent agent) { this.agent = agent; }

        /**
         * No footing gives a click that reaches the target state, often a log whose axis needs a side face.
         * Place a temporary dirt face beside it. The face is broken again before that cell's own block,
         * or in cleanup.
         */
        private boolean helper(EntityPlayerMPFake p) {
            int t = job.target();
            if (helpers[t] >= 4) return false;
            var pos = job.pos();
            var state = plan.state(plan.targets.get(t));
            var order = new ArrayList<Direction>();
            // Only a pillar block's axis comes from the clicked face alone. Other states need a different
            // footing, not an extra face, and a stray block could close a doorway.
            if (!state.hasProperty(BlockStateProperties.AXIS)) return false;
            var axis = state.getValue(BlockStateProperties.AXIS);
            for (var d : Direction.values()) if (d.getAxis() == axis) order.add(d);
            // The face goes in a cell the plan leaves empty. A temporary block in a planned cell would hold up that
            // cell's own block. A face with nothing to rest on gets a second temporary block beside it first.
            BlockPos cell = null;
            for (var d : order) {
                var c = pos.relative(d);
                if (spare(p, c) && faced(c, pos)) { cell = c; break; }
            }
            if (cell == null) for (var d : order) {
                var c = pos.relative(d);
                if (!spare(p, c)) continue;
                for (var e : Direction.values()) {
                    var under = c.relative(e);
                    if (!under.equals(pos) && spare(p, under) && faced(under, c)) { cell = under; break; }
                }
                if (cell != null) break;
            }
            if (cell != null) {
                helpers[t]++;
                busy.clear(t);
                claimedFix.add(cell.immutable());
                helperOf.put(cell.immutable(), t);
                Olympus.LOG.info("event=schematic_helper agent={} target={} face={}", agent.alias(), pos.toShortString(), cell.toShortString());
                job = new Job(Kind.TEMP, t, -1, cell.immutable(), Blocks.DIRT.defaultBlockState(), "dirt");
                aim = null;
                stances = null;
                columns = null;
                cursor = columnCursor = 0;
                triedHere = false;
                return true;
            }
            return false;
        }

        private boolean spare(EntityPlayerMPFake p, BlockPos cell) {
            if (!sight.known(cell)) return false;
            var state = level.getBlockState(cell);
            if (!state.canBeReplaced() || !state.getFluidState().isEmpty() || claimedFix.contains(cell) || scaffold.contains(cell)
                    || outstanding.contains(cell) || !Protection.permits(p, cell) || Place.occupied(p, cell)) return false;
            int lx = cell.getX() - origin.getX(), ly = cell.getY() - origin.getY(), lz = cell.getZ() - origin.getZ();
            return lx < 0 || ly < 0 || lz < 0 || lx >= plan.width() || ly >= plan.height() || lz >= plan.length()
                    || cellTarget[(ly * plan.length() + lz) * plan.width() + lx] < 0;
        }

        private boolean faced(BlockPos cell, BlockPos except) {
            for (var e : Direction.values()) {
                var n = cell.relative(e);
                if (!n.equals(except) && sight.known(n) && !level.getBlockState(n).getShape(level, n).isEmpty()) return true;
            }
            return false;
        }

        private boolean reachable(BlockPos feet) {
            Integer until = unreachable.get(feet);
            return until == null || until <= level.getServer().getTickCount();
        }

        /** Feet or head in an unbuilt target, or feet on a temporary block that is not our own pillar. */
        private boolean inTheWay(BlockPos feet) {
            var below = feet.below();
            return unbuilt(feet) || unbuilt(feet.above())
                    || (scaffold.contains(below) || outstanding.contains(below)) && !below.equals(pillarBase);
        }

        /** The nearest known footing out of the way, within a few steps. Bounded to one small box. */
        private BlockPos aside(EntityPlayerMPFake p) {
            var here = p.blockPosition();
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            for (int dy : new int[]{0, -1, 1}) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                var feet = here.offset(dx, dy, dz);
                double s = dx * dx + dz * dz + Math.abs(dy) * 2;
                if (s == 0 || s >= score || inTheWay(feet) || !reachable(feet) || !standable(p, feet)) continue;
                best = feet;
                score = s;
            }
            return best;
        }

        @Override public String detail() {
            return "building " + plan.name + " " + (child == null ? reason : child.detail());
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            if (child != null && !child.yieldForRetreat(p)) return false;
            // Release the step's keys and claims. A pillar cut in progress goes back on the list.
            if (child != null) child.stop(p);
            child = null;
            drop();
            return true;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            ended = true;
            if (child != null) child.stop(p);
            child = null;
            drop();
        }

        private void drop() {
            release(job);
            job = null;
            aim = null;
            stances = null;
            columns = null;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var outcome = shift(p);
            if (outcome != Outcome.RUNNING) ended = true;
            return outcome;
        }

        private Outcome shift(EntityPlayerMPFake p) {
            body = p;
            pump(p);
            if (failure != null) return Outcome.FAILED;
            if (relieved.contains(agent.alias())) return Outcome.SUCCESS;
            if (child != null) {
                var outcome = child.tick(p);
                if (outcome == Outcome.RUNNING) return outcome;
                var step = child;
                child = null;
                step.stop(p);
                return after(p, step, outcome);
            }
            if (settle > 0 && settle-- > 0) return Outcome.RUNNING;
            if (job == null) {
                // A worker that defers everything from the same footing on the structure may not have seen the
                // ground below the edge, so it knows no way down. Sneak to the edge and look before planning again.
                if (stuckDefers >= 6 && peeks < 4 && pillarTop == null && p.onGround() && p.blockPosition().equals(stuckAt)) {
                    var side = edge(p);
                    if (side != null) {
                        Olympus.LOG.info("event=schematic_peek agent={} at={} side={} defers={}", agent.alias(),
                                p.blockPosition().toShortString(), side.getName(), stuckDefers);
                        peeks++;
                        stuckDefers = 0;
                        child = new Peek(p.blockPosition(), side);
                        reason = "looking down over the edge";
                        return Outcome.RUNNING;
                    }
                }
                // A builder called while up on a tree climbs down first. No route leads out of a crown.
                if (pillarTop == null && descents < 2 && away(p.blockPosition()) > 10 && TreeDescent.stranded(p)) {
                    descents++;
                    child = new TreeDescent(tasks.claims());
                    reason = "climbing down from a tree";
                    return Outcome.RUNNING;
                }
                // A crew ordered from a distance, "build a house near me" from up a hill for example, first walks
                // to the site. Its ground is planned only from what the crew has seen, within 16 blocks.
                boolean far = away(p.blockPosition()) > 10 || Math.abs(p.getBlockY() - origin.getY()) > plan.height() + 12;
                if (!far) {
                    reached = true;
                    approaches = 0;
                } else if (pillarTop == null && p.onGround() && approaches >= 3) {
                    // Planning from out here only parks every block of the design as out of reach.
                    Olympus.LOG.info("event=schematic_unreached agent={} at={} site={}", agent.alias(),
                            p.blockPosition().toShortString(), center().toShortString());
                    reason = "no safe route to the site";
                    return Outcome.FAILED;
                }
                if (pillarTop == null && p.onGround() && far) {
                    approaches++;
                    var arrival = arrival(p.blockPosition());
                    Olympus.LOG.info("event=schematic_approach agent={} from={} to={} attempt={}", agent.alias(),
                            p.blockPosition().toShortString(), arrival.toShortString(), approaches);
                    child = new Walk(arrival, 3.0).surfaceTrip(p.blockPosition());
                    reason = "walking to the site";
                    return Outcome.RUNNING;
                }
                // Trying the same cell or searching for the same tree again and again is not progress either.
                if (pillarTop == null && level.getServer().getTickCount() - lastProgress > STALLED) return Outcome.SUCCESS;
                job = select(this, p);
                cursor = columnCursor = attempts = supplies = missed = sourcingDue = scouted = exits = boards = 0;
                lofty = null;
                looking = false;
                sourcing = null;
                triedHere = false;
                pending = null;
                aim = null;
                stances = null;
                columns = null;
                if (job == null) {
                    if (pillarTop != null && !descending) return descend(p);
                    if (scannedAll && frontier >= n && cleanup && outstanding.stream().allMatch(claimedFix::contains)
                            && scaffold.stream().allMatch(claimedFix::contains)) {
                        return members.stream().allMatch(m -> m == this || m.job == null && m.pillarTop == null && m.child == null)
                                && outstanding.isEmpty() && scaffold.isEmpty() ? Outcome.SUCCESS : Outcome.RUNNING;
                    }
                    reason = blocker == null ? "waiting for the next course" : blocker;
                    // Waiting inside unbuilt work or on a temporary block keeps teammates from finishing it.
                    if (pillarTop == null && p.onGround() && ++asideWait % 40 == 0 && inTheWay(p.blockPosition())) {
                        var aside = aside(p);
                        if (aside != null) {
                            heading = null;
                            child = hop(p, aside);
                            reason = "stepping out of the work";
                            return Outcome.RUNNING;
                        }
                    }
                    // Only doors, gates and liquids are left. Walk out while the doorway is still open, so nobody
                    // is shut in a finished room.
                    if (openWork == 0 && pillarTop == null && p.onGround() && asideWait % 40 == 20 && leave(p, null)) {
                        reason = "leaving before the door closes";
                        return Outcome.RUNNING;
                    }
                    // A long wait ends the shift once the whole crew is stuck, for example on supplies. A teammate
                    // still working may yet open the remaining targets. The receipt lets the owner resume later.
                    if (++idle > 2400 && level.getServer().getTickCount() - lastProgress > 2400
                            && members.stream().allMatch(m -> m == this || m.ended || m.idle > 2400)) return Outcome.SUCCESS;
                    return Outcome.RUNNING;
                }
                idle = 0;
            }
            return work(p);
        }

        private Outcome after(EntityPlayerMPFake p, Skill step, Outcome outcome) {
            if (step instanceof SchematicPillar pillar) {
                if (outcome == Outcome.FAILED) {
                    reason = pillar.detail();
                    if (pillar.down) { pillarTop = null; descending = false; return Outcome.RUNNING; }
                    // Try a different column next time.
                    if (pillarBase != null) unreachable.put(pillarBase, level.getServer().getTickCount() + 1200);
                    if (job != null) defer(p, 200, "cannot climb for " + job.pos().toShortString() + ": " + pillar.detail());
                    return Outcome.RUNNING;
                }
                if (pillar.down) { pillarTop = pillarBase = null; descending = false; }
                else if (looking) { settle = 30; looking = false; }
                return Outcome.RUNNING;
            }
            if (job == null) return Outcome.RUNNING;
            if (fetching) {
                fetching = false;
                if (step instanceof Quarry quarry) bare = quarry.exhausted();
                else if (step instanceof Procure) bare = false;
                // A portable workbench left standing, for example after a failed craft, is the crew's to take down.
                if (step instanceof Workshop.BenchJob bench && bench.left() != null
                        && level.getBlockState(bench.left()).is(Blocks.CRAFTING_TABLE)) benched(bench.left());
                if (outcome == Outcome.FAILED && ++supplies % 5 == 1)
                    Olympus.LOG.info("event=schematic_supply_failed agent={} job={} step=\"{}\" tries={}", agent.alias(),
                            job.pos().toShortString(), step.detail(), supplies);
                // Three fruitless searches mean this worker's surroundings are bare. Teammates may hold
                // the inputs already, so hand the target back instead of wandering further.
                scouted = outcome == Outcome.FAILED && step instanceof Gather ? scouted + 1 : 0;
                // A search for one kind of tree already walks far. A second empty one rests that wood for everybody.
                if (scouted >= 2 && job.kind() == Kind.PLACE && sourcing != null && !source(sourcing).equals(sourcing))
                    barren.put(source(sourcing), level.getServer().getTickCount() + 3600);
                if ((scouted >= 3 || sourcing != null && barren.getOrDefault(source(sourcing), 0) > level.getServer().getTickCount())
                        && job.kind() == Kind.PLACE && sourcing != null) {
                    shunned.put(sourcing, level.getServer().getTickCount() + 1200);
                    Olympus.LOG.info("event=schematic_no_source agent={} item={} job={}", agent.alias(), sourcing,
                            job.pos().toShortString());
                    tries[job.target()]++;
                    release(job);
                    reason = "found no " + sourcing + " nearby";
                    job = null;
                }
                return Outcome.RUNNING;
            }
            if (step instanceof SchematicBreak) {
                if (outcome == Outcome.SUCCESS) {
                    if (job.kind() == Kind.PLACE) {
                        // The cell is clear. Keep the placement, which still owns its target. A pillar block broken
                        // here is gone, so no later descent may take down what is placed in its cell.
                        outstanding.remove(job.pos());
                        scaffold.remove(job.pos());
                        helperOf.remove(job.pos());
                        fixWait.remove(job.pos());
                        aim = null;
                        stances = null;
                        cursor = 0;
                        triedHere = false;
                        return Outcome.RUNNING;
                    }
                    if (job.kind() == Kind.REMOVE) {
                        outstanding.remove(job.pos());
                        scaffold.remove(job.pos());
                        helperOf.remove(job.pos());
                        fixWait.remove(job.pos());
                    }
                    // Felling the trees on a site can take longer than the crew may go without a block.
                    if (job.kind() == Kind.CLEAR) lastProgress = level.getServer().getTickCount();
                    claimedFix.remove(job.pos());
                    job = null;
                } else {
                    reason = step.detail();
                    if (++attempts > 3) {
                        if (job.kind() == Kind.CLEAR || job.kind() == Kind.REMOVE) {
                            blocker = "cannot clear " + job.pos().toShortString() + ": " + step.detail();
                            claimedFix.remove(job.pos());
                            // A temporary block stays on the list until it is really broken. Someone may be standing on it.
                            if (job.kind() == Kind.REMOVE) fixWait.put(job.pos(), level.getServer().getTickCount() + 400);
                            job = null;
                        } else defer(p, 600, "cannot fix " + job.pos().toShortString());
                    } else { aim = null; stances = null; cursor = 0; }
                }
                return Outcome.RUNNING;
            }
            // A walk finished or failed. Either way, re-check the stance on the next tick.
            if (outcome == Outcome.FAILED && heading != null && !(step instanceof Follow) && p.onGround()) {
                // The navigator plans over what the worker can see. Inside the yard, a known route can lead
                // through a doorway or around a wall the worker cannot see past.
                var route = route(p, heading, ROUTE_EXPANSIONS);
                if (route.size() > 1) {
                    child = new Follow(route);
                    reason = "taking the yard route to " + heading.toShortString();
                    return Outcome.RUNNING;
                }
            }
            if (outcome == Outcome.FAILED) {
                if (heading != null) unreachable.put(heading, level.getServer().getTickCount() + 1200);
                walkFailures++;
                if (walkFailures % 25 == 1)
                    Olympus.LOG.info("event=schematic_step_failed agent={} from={} to={} job={} detail=\"{}\" failures={}", agent.alias(),
                            p.blockPosition().toShortString(), heading == null ? "pillar" : heading.toShortString(),
                            job.pos().toShortString(), step.detail(), walkFailures);
                aim = null;
                if (++attempts > 12) defer(p, 400, "cannot reach " + job.pos().toShortString());
            }
            heading = null;
            settle = 2;
            return Outcome.RUNNING;
        }

        private void defer(EntityPlayerMPFake p, int ticks, String why) {
            if (job == null) return;
            var here = p.blockPosition();
            if (!here.equals(stuckAt)) { stuckAt = here.immutable(); stuckDefers = 0; peeks = 0; }
            stuckDefers++;
            if (job.kind() == Kind.PLACE) {
                tries[job.target()]++;
                park(job.target(), ticks, why);
            } else {
                claimedFix.remove(job.pos());
                if (members.size() > 1) avoid.put(job.pos(), level.getServer().getTickCount() + 1200);
                if (job.kind() == Kind.REMOVE) fixWait.put(job.pos(), level.getServer().getTickCount() + ticks);
                if (job.kind() == Kind.CLEAR) obstructions.addLast(job.pos());
                if (job.kind() == Kind.FILL) {
                    // One hole nobody can close must not hold up the house. The floor above spans it.
                    if (fillTries.merge(job.pos(), 1, Integer::sum) < FILL_TRIES) fills.addLast(job.pos());
                    else Olympus.LOG.info("event=schematic_fill_skipped at={} reason=\"{}\"", job.pos().toShortString(), why);
                }
                blocker = why;
            }
            // A stalled site repeats the same deferral. Log changes and every fiftieth repeat.
            if (!why.equals(lastDeferral) || ++deferrals % 50 == 0)
                Olympus.LOG.info("event=schematic_deferred agent={} at={} reason=\"{}\"", agent.alias(), job.pos().toShortString(), why);
            lastDeferral = why;
            job = null;
            aim = null;
        }

        private String lastDeferral;
        private int deferrals;

        /** Go back to our own pillar and take it down. A pillar we cannot return to is left for cleanup. */
        private Outcome descend(EntityPlayerMPFake p) {
            if (pillarTop != null && !p.blockPosition().equals(pillarTop)) {
                if (++returns > 4 || !p.onGround()) {
                    if (returns > 4) { pillarTop = pillarBase = null; returns = 0; }
                    return Outcome.RUNNING;
                }
                heading = null;
                var back = route(p, pillarTop, ROUTE_EXPANSIONS);
                child = back.size() > 1 ? new Follow(back) : hop(p, pillarTop);
                return Outcome.RUNNING;
            }
            returns = 0;
            descending = true;
            child = SchematicPillar.down(tasks.claims(), scaffold, pillarBase, SchematicBuild.this::finished);
            return Outcome.RUNNING;
        }

        /** Short stance changes use the navigator directly so an unreachable roof fails fast. */
        private Skill hop(EntityPlayerMPFake p, BlockPos feet) {
            if (feet.distSqr(p.blockPosition()) > 16 * 16) return new Walk(feet, 0.22).surfaceTrip(p.blockPosition());
            return new Hop(feet);
        }

        private Outcome work(EntityPlayerMPFake p) {
            var pos = job.pos();
            if (job.kind() == Kind.CLEAR || job.kind() == Kind.REMOVE) {
                // A temporary block in a cell the plan has since filled is already gone. Never break finished work.
                int lx = pos.getX() - origin.getX(), ly = pos.getY() - origin.getY(), lz = pos.getZ() - origin.getZ();
                int inside = lx >= 0 && ly >= 0 && lz >= 0 && lx < plan.width() && ly < plan.height() && lz < plan.length()
                        ? cellTarget[(ly * plan.length() + lz) * plan.width() + lx] : -1;
                String here = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
                if (job.kind() == Kind.REMOVE && (inside >= 0 && done.get(inside)
                        || !level.getBlockState(pos).isAir() && !SCAFFOLD.contains(here) && !here.equals("grass_block")
                        && !(here.equals("crafting_table") && benches.contains(pos)))) {
                    outstanding.remove(pos);
                    scaffold.remove(pos);
                    helperOf.remove(pos);
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (level.getBlockState(pos).isAir()) {
                    if (job.kind() == Kind.REMOVE) { outstanding.remove(pos); scaffold.remove(pos); helperOf.remove(pos); }
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)
                        && !pos.equals(p.blockPosition().below())) {
                    child = new SchematicBreak(tasks.claims(), pos);
                    return Outcome.RUNNING;
                }
                return approach(p, pos, null);
            }
            if (job.kind() == Kind.PLACE) {
                var target = plan.targets.get(job.target());
                var actual = level.getBlockState(pos);
                if (complete(target, actual) && (target.mode() != Mode.TILL && target.mode() != Mode.PATH && target.mode() != Mode.POT
                        || actual.is(plan.state(target).getBlock()))) {
                    if (!clickFix(p, target, actual)) return Outcome.RUNNING;
                    markDone(job.target(), true);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (!actual.isAir() && !actual.canBeReplaced() && SchematicPlace.progress(job.want(), actual) == SchematicRules.Progress.NONE
                        && !(target.mode() == Mode.WATERLOG || target.mode() == Mode.POT && actual.is(Blocks.FLOWER_POT)
                        || (target.mode() == Mode.TILL || target.mode() == Mode.PATH) && actual.is(Blocks.DIRT))) {
                    // Something else is in the cell. Break it with real tools before placing.
                    if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)) {
                        child = new SchematicBreak(tasks.claims(), pos);
                        return Outcome.RUNNING;
                    }
                    return approach(p, pos, null);
                }
                var partner = SchematicPlan.partner(plan.state(target), pos);
                if (partner != null && !level.getBlockState(partner).canBeReplaced()
                        && !level.getBlockState(partner).is(plan.state(target).getBlock())) {
                    if (p.onGround() && p.isWithinBlockInteractionRange(partner, 0) && Sight.sees(p, partner)) {
                        child = new SchematicBreak(tasks.claims(), partner);
                        return Outcome.RUNNING;
                    }
                    return approach(p, partner, null);
                }
            }
            String item = itemFor(p);
            if (item == null) return Outcome.RUNNING;
            if (!holds(p, item)) return fetch(p, item);
            var climbing = pillarStep(p);
            if (climbing != null) return climbing;
            if (aim == null || !p.blockPosition().equals(aim.stance())) {
                if (aim != null) return walkTo(p, aim.stance());
                return search(p, item);
            }
            // The click re-aims from the real eye, so a worker on a one-block pillar need not re-centre.
            if (!p.onGround() || !aim.stance().equals(pillarTop)
                    && Vec3.atBottomCenterOf(aim.stance()).subtract(p.position()).horizontalDistance() > 0.32)
                return p.onGround() ? walkTo(p, aim.stance()) : Outcome.RUNNING;
            return click(p, item);
        }

        /** Which item the next action uses: the block, then any finishing item or tool. */
        private String itemFor(EntityPlayerMPFake p) {
            if (job.kind() != Kind.PLACE) return job.item();
            var target = plan.targets.get(job.target());
            var actual = level.getBlockState(job.pos());
            switch (target.mode()) {
                case WATERLOG, BUCKET -> { return target.item(); }
                case TILL, PATH -> {
                    if (!actual.is(Blocks.DIRT)) return "dirt";
                    for (int i = 0; i < 36; i++) {
                        var s = p.getInventory().getItem(i);
                        if (s.is(target.mode() == Mode.TILL ? ItemTags.HOES : ItemTags.SHOVELS))
                            return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
                    }
                    return target.mode() == Mode.TILL ? "wooden_hoe" : "wooden_shovel";
                }
                case POT -> { return actual.is(Blocks.FLOWER_POT) ? plan.entry(target).extra() : "flower_pot"; }
                case SPREAD -> { return holds(p, "grass_block") ? "grass_block" : "dirt"; }
                default -> { return target.item(); }
            }
        }

        /** Nobody can bring this item now. Park the targets made of it, or only this job for its pillar. */
        private Outcome lacking(EntityPlayerMPFake p, String item) {
            if (job.kind() == Kind.PLACE && item.equals(plan.targets.get(job.target()).item())) {
                // Let go of this cell first. A busy cell is not parked, and it would be picked again on the next tick.
                release(job);
                parkItem(item, 1200);
                job = null;
            } else defer(p, 1200, "needs supplied " + item);
            return Outcome.RUNNING;
        }

        /** The nearest footing around the site where the crew may cut, dig and place, or null. */
        private BlockPos permitted(EntityPlayerMPFake p) {
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            for (int x = -4; x <= plan.width() + 3; x++) for (int z = -4; z <= plan.length() + 3; z++) {
                if (x >= -2 && z >= -2 && x <= plan.width() + 1 && z <= plan.length() + 1) continue;
                for (int dy = 3; dy >= -3; dy--) {
                    var cell = origin.offset(x, dy, z);
                    double s = cell.distSqr(p.blockPosition());
                    if (s >= score || !Protection.permits(p, cell) || !reachable(cell) || !standable(p, cell)) continue;
                    best = cell;
                    score = s;
                }
            }
            return best;
        }

        private Outcome fetch(EntityPlayerMPFake p, String item) {
            if (supplies > 30) return lacking(p, item);
            // Nothing can be gathered or crafted inside the protected spawn. That says nothing about the material,
            // so step outside instead of writing it off for the whole crew.
            if (!Protection.permits(p, p.blockPosition()) && pillarTop == null && p.onGround()) {
                var outside = ++exits > 3 ? null : permitted(p);
                if (outside == null) {
                    shunned.put(item, level.getServer().getTickCount() + 600);
                    defer(p, 60, "cannot work from the protected area at " + p.blockPosition().toShortString());
                    return Outcome.RUNNING;
                }
                heading = outside;
                child = new Walk(outside, 0.6).surfaceTrip(p.blockPosition());
                reason = "leaving the protected area to fetch " + item;
                return Outcome.RUNNING;
            }
            // No climbing down and walking about for something nobody can make and no chest holds.
            if (brought.contains(item) && SchematicSupply.next(tasks, agent, p, item, 1, supplies, recipes, origin, upper()) == null)
                return lacking(p, item);
            if (!item.equals("dirt") && leave(p, item)) return Outcome.RUNNING;
            // Fetch a fair share of what the site still needs, less what teammates carry or are already
            // fetching. Every worker fetching the whole amount at once wastes most of a small forest.
            int left = remaining.getOrDefault(item, 1);
            int crew = (int) Math.max(1, members.stream().filter(m -> m.body != null && m.body.isAlive()
                    && !relieved.contains(m.agent.alias())).count());
            int due = Math.max(1, Math.min(64, Math.min(Math.ceilDiv(left, crew), left - crewHas(item))));
            sourcing = item;
            sourcingDue = due;
            var skill = SchematicSupply.next(tasks, agent, p, item, due, supplies, recipes, origin, upper());
            if (skill == null) return lacking(p, item);
            if (skill instanceof SchematicSupply.Bench bench) benched(bench.spot());
            if (skill instanceof Quarry && bare) {
                // No ledge shows from here, as on any grassy hill. Cut a stair down to stone, clear of the yard.
                var out = SchematicSupply.near(p.blockPosition(), origin, upper(), MARGIN)
                        ? SchematicSupply.away(p, origin, upper(), MARGIN) : null;
                skill = out != null ? out : new Procure(tasks, agent, "cobblestone",
                        Math.min(64, Procure.stock(p, "cobblestone") + Math.max(8, due)), new MineTrail(), null);
            }
            reason = "fetching " + item;
            fetching = true;
            supplies++;
            child = skill;
            return Outcome.RUNNING;
        }

        /**
         * A workbench never goes on the structure, so a worker on a roof or inside the footprint fetches from
         * the ground just outside. Bounded to a few route searches per job.
         */
        private boolean leave(EntityPlayerMPFake p, String item) {
            var feet = p.blockPosition();
            int lx = feet.getX() - origin.getX(), lz = feet.getZ() - origin.getZ();
            boolean over = lx >= -1 && lz >= -1 && lx <= plan.width() && lz <= plan.length();
            if (!over || pillarTop != null || !p.onGround() || ++exits > 3) return false;
            var goals = new ArrayList<BlockPos>();
            for (int x = -3; x <= plan.width() + 2; x++) for (int z = -3; z <= plan.length() + 2; z++) {
                if (x >= -1 && z >= -1 && x <= plan.width() && z <= plan.length()) continue;
                for (int dy = 2; dy >= -3; dy--) {
                    var cell = origin.offset(x, dy, z);
                    if (standable(p, cell) && !inTheWay(cell)) { goals.add(cell); break; }
                }
            }
            goals.sort(java.util.Comparator.comparingDouble(c -> c.distSqr(feet)));
            for (int i = 0; i < Math.min(3, goals.size()); i++) {
                var path = route(p, goals.get(i), ROUTE_EXPANSIONS);
                if (path.size() > 1) {
                    heading = null;
                    child = new Follow(path);
                    reason = item == null ? "leaving the footprint" : "climbing down to fetch " + item;
                    return true;
                }
            }
            return false;
        }

        /** What the rest of the crew carries of an item, or is still fetching before it holds any. */
        private int crewHas(String item) {
            int n = 0;
            for (var m : members) {
                if (m == this || m.body == null || !m.body.isAlive() || relieved.contains(m.agent.alias())) continue;
                int have = SchematicSupply.held(m.body).getOrDefault(item, 0);
                n += have == 0 && m.job != null && item.equals(m.sourcing) ? m.sourcingDue : have;
            }
            return n;
        }

        private Outcome walkTo(EntityPlayerMPFake p, BlockPos stance) {
            // From a pillar a worker may step across onto the structure near the same level, never down.
            if (pillarTop != null && Math.abs(stance.getY() - pillarTop.getY()) > 1) return descend(p);
            if (++attempts > 12) { defer(p, 400, "cannot reach a stance for " + job.pos().toShortString()); return Outcome.RUNNING; }
            heading = stance;
            // The navigator climbs one block at a time. Higher footing, such as a wall top reached from a
            // table inside, follows the yard route step by step.
            if (stance.getY() - p.blockPosition().getY() > 1 && p.onGround()) {
                var climb = route(p, stance, ROUTE_EXPANSIONS);
                if (climb.size() > 1) {
                    child = new Follow(climb);
                    reason = "climbing to " + stance.toShortString();
                    return Outcome.RUNNING;
                }
            }
            child = hop(p, stance);
            reason = "walking to " + stance.toShortString();
            return Outcome.RUNNING;
        }

        /**
         * A pillar column whose top sits beside footing on the structure, level with the goal, from which a
         * known yard route leads to the goal. The pillar does not exist yet, so the way back is checked again on top.
         */
        private BlockPos[] boarding(EntityPlayerMPFake p, BlockPos goal) {
            int routes = 0;
            for (var column : columns) {
                var top = column[1];
                if (Math.abs(top.getY() - goal.getY()) > 1 || !reachable(column[0])) continue;
                for (int dy = 1; dy >= -1; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    var entry = top.offset(dx, dy, dz);
                    if (!standable(p, entry) || inTheWay(entry) || unbuilt(entry.below())) continue;
                    // A worker on the pillar steps up at most one block, for example onto a slab roof.
                    double rise = ground().stand(cell(entry)) - top.getY();
                    if (rise > 1.01 || rise < -1.01) continue;
                    if (entry.equals(goal)) return column;
                    if (routes++ >= 6) return null;
                    if (route(entry, Double.NaN, goal, 600).size() > 1) return column;
                }
            }
            return null;
        }

        /** A column whose top is level with the target, beside finished work at that level, to look from. */
        private BlockPos[] lookout(EntityPlayerMPFake p, BlockPos target) {
            // Level with the target first, so the worker can step across onto a slab or a floor at that height.
            for (int lift : new int[]{0, 1, -1}) for (var column : columns) {
                var top = column[1];
                if (top.getY() != target.getY() + lift || !reachable(column[0])) continue;
                for (int dy = 0; dy >= -1; dy--) for (var side : Direction.Plane.HORIZONTAL) {
                    var beside = top.relative(side).above(dy);
                    int t = targetAt(beside);
                    if (t >= 0 && done.get(t)) return column;
                }
            }
            return null;
        }

        /** A side of footing on the structure with a drop beside it whose lower cells nobody has seen, or null. */
        private Direction edge(EntityPlayerMPFake p) {
            var feet = p.blockPosition();
            // Only high on the structure, a wall top or a roof, not on a floor near the ground.
            if (feet.getY() - origin.getY() < 2 || targetAt(feet.below()) < 0 && !scaffold.contains(feet.below())) return null;
            var ground = ground();
            Direction best = null;
            int most = 0;
            for (var side : Direction.Plane.HORIZONTAL) {
                var beside = feet.relative(side);
                if (!ground.clear(cell(beside)) || !ground.clear(cell(beside.above())) || !ground.clear(cell(beside.below())))
                    continue;
                // Cells down to the first footing the crew knows. A known landing needs no look.
                int unseen = 0;
                for (int k = 2; k <= 5; k++) {
                    var cell = beside.below(k);
                    if (!sight.known(cell)) unseen++;
                    else if (!ground.clear(cell(cell))) break;
                }
                if (unseen > most) { most = unseen; best = side; }
            }
            return best;
        }

        /** Walk to a chosen pillar base, then climb it. Null when no pillar is pending. */
        private Outcome pillarStep(EntityPlayerMPFake p) {
            if (pending == null) return null;
            if (!p.onGround()) return Outcome.RUNNING;
            if (!p.blockPosition().equals(pending[0])) {
                // Take down the pillar underfoot, or go back to it from the structure, before walking to another.
                if (scaffold.contains(p.blockPosition().below()) && (pillarTop == null || p.blockPosition().equals(pillarTop))) {
                    descending = true;
                    child = SchematicPillar.down(tasks.claims(), scaffold, pillarBase, SchematicBuild.this::finished);
                    return Outcome.RUNNING;
                }
                if (pillarTop != null) return descend(p);
                if (++attempts > 8 || !reachable(pending[0])) { pending = null; defer(p, 400, "cannot reach a pillar base"); return Outcome.RUNNING; }
                heading = pending[0];
                child = hop(p, pending[0]);
                return Outcome.RUNNING;
            }
            pillarBase = pending[0];
            pillarTop = pending[1];
            child = SchematicPillar.up(tasks.claims(), scaffold, pending[0], pending[1], pendingBlock);
            pending = null;
            return Outcome.RUNNING;
        }

        /** No footing sees a block to break. Pillar up beside it with spare scaffold, as for a placement. */
        private boolean pillarTo(EntityPlayerMPFake p, BlockPos pos) {
            if (pillarTop != null) return false;
            var held = SchematicSupply.held(p);
            for (var column : columns(p, pos)) {
                if (!reachable(column[0])) continue;
                var eye = SchematicPlace.eye(level, column[1]);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                var hit = SchematicPlace.ray(p, eye, Vec3.atCenterOf(pos));
                if (hit == null || !hit.getBlockPos().equals(pos)) continue;
                int height = column[1].getY() - column[0].getY();
                String block = SCAFFOLD.stream().filter(b -> held.getOrDefault(b, 0)
                        - Math.max(0, remaining.getOrDefault(b, 0)) >= height).findFirst().orElse(null);
                if (block == null) return false;
                pending = column;
                pendingBlock = block;
                return true;
            }
            return false;
        }

        /** Generic approach for clearing: any stance that sees the block. */
        private Outcome approach(EntityPlayerMPFake p, BlockPos pos, String unused) {
            var climbing = pillarStep(p);
            if (climbing != null) return climbing;
            if (stances == null) { stances = stances(p, pos); cursor = 0; }
            while (cursor < stances.size()) {
                var feet = stances.get(cursor++);
                var eye = SchematicPlace.eye(level, feet);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                var hit = SchematicPlace.ray(p, eye, Vec3.atCenterOf(pos));
                if (hit == null || !hit.getBlockPos().equals(pos)) continue;
                if (!reachable(feet)) continue;
                if (++attempts > 12) break;
                heading = feet;
                child = hop(p, feet);
                return Outcome.RUNNING;
            }
            if (attempts <= 12 && pillarTo(p, pos)) return Outcome.RUNNING;
            defer(p, 600, "cannot reach " + pos.toShortString());
            return Outcome.RUNNING;
        }

        private Outcome search(EntityPlayerMPFake p, String item) {
            int[] budget = {take(SEARCH_PER_WORKER)};
            if (budget[0] <= 0) return Outcome.RUNNING;
            var target = job.kind() == Kind.PLACE ? plan.targets.get(job.target()) : null;
            boolean pour = target != null && (target.mode() == Mode.BUCKET || target.mode() == Mode.WATERLOG);
            // Someone stands in the cell. Every click would be refused, so wait briefly instead of planning a pillar.
            if (target != null && target.mode() != Mode.WATERLOG && Place.occupied(p, job.pos())) {
                defer(p, 60, "waiting for room at " + job.pos().toShortString());
                return Outcome.RUNNING;
            }
            // Our own body reaches into the cell, so every click would be refused. Step clear first.
            if (target != null && target.mode() != Mode.WATERLOG && pillarTop == null && p.onGround()
                    && p.getBoundingBox().intersects(new AABB(job.pos()))) {
                var aside = aside(p);
                if (aside != null && ++attempts <= 12) {
                    heading = aside;
                    child = hop(p, aside);
                    reason = "making room at " + job.pos().toShortString();
                    return Outcome.RUNNING;
                }
            }
            int s = slot(p, item);
            var stack = p.getInventory().getItem(s);
            // Try the current footing first, including the top of our own pillar, unless the head is in unbuilt work.
            if (p.onGround() && !triedHere && !unbuilt(p.blockPosition().above())) {
                triedHere = true;
                aim = plan(p, p.blockPosition(), stack, pour, target, budget);
                if (aim != null) return Outcome.RUNNING;
            }
            if (pillarTop == null) {
                if (stances == null) {
                    stances = stances(p, job.pos());
                    cursor = climbs = 0;
                    lofty = null;
                }
                int standing = p.blockPosition().getY();
                while (cursor < stances.size() && budget[0] > 0) {
                    var feet = stances.get(cursor);
                    if (!reachable(feet)) { cursor++; continue; }
                    var found = plan(p, feet, stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    cursor++;
                    // The navigator climbs one block at a time. Higher footing needs a known yard route,
                    // for example over a table or a finished course. Otherwise it is reached by pillar.
                    if (found != null && feet.getY() > standing + 1
                            && (!p.onGround() || ++climbs > 3 || route(p, feet, 600).size() <= 1)) {
                        if (lofty == null) lofty = feet;
                        continue;
                    }
                    if (found != null) { aim = found; return Outcome.RUNNING; }
                }
                if (cursor < stances.size()) return Outcome.RUNNING;
                // No footing within reach. Pillar up from a free column beside the target.
                if (columns == null) columns = columns(p, job.pos());
                while (columnCursor < columns.size() && budget[0] > 0) {
                    var column = columns.get(columnCursor);
                    if (!reachable(column[0])) { columnCursor++; continue; }
                    var found = plan(p, column[1], stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    columnCursor++;
                    if (found == null) continue;
                    int height = column[1].getY() - column[0].getY();
                    var held = SchematicSupply.held(p);
                    String block = SCAFFOLD.stream().filter(b -> held.getOrDefault(b, 0)
                            - Math.max(0, remaining.getOrDefault(b, 0)) >= height).findFirst().orElse(null);
                    if (block == null) return fetch(p, "dirt");
                    aim = found;
                    pending = column;
                    pendingBlock = block;
                    return Outcome.RUNNING;
                }
                if (columnCursor < columns.size()) return Outcome.RUNNING;
                // Footing up on the structure, the middle of a roof for example, has a click that no pillar top
                // reaches. Pillar up beside the structure and step across, then walk over to that footing.
                if (++boards <= 2) {
                    var across = lofty == null ? null : boarding(p, lofty);
                    // Nobody has seen the top of the structure yet, so no footing up there is known. After two
                    // misses, climb beside it to look, then plan from the pillar.
                    boolean lookout = across == null && job.kind() == Kind.PLACE && tries[job.target()] >= 2
                            && (across = lookout(p, job.pos())) != null;
                    if (across != null) {
                        looking = lookout;
                        int height = across[1].getY() - across[0].getY();
                        var held = SchematicSupply.held(p);
                        String block = SCAFFOLD.stream().filter(b -> held.getOrDefault(b, 0)
                                - Math.max(0, remaining.getOrDefault(b, 0)) >= height).findFirst().orElse(null);
                        if (block == null) return fetch(p, "dirt");
                        aim = null;
                        stances = null;
                        cursor = 0;
                        pending = across;
                        pendingBlock = block;
                        reason = lookout ? "climbing to look over " + job.pos().toShortString()
                                : "climbing onto the structure toward " + lofty.toShortString();
                        return Outcome.RUNNING;
                    }
                }
            } else {
                // From a pillar, step onto the structure, a roof for example, only where a yard route leads back.
                if (stances == null) {
                    int top = pillarTop.getY();
                    // A step up from the pillar is at most one block, so a slab roof needs a pillar level with it.
                    stances = new ArrayList<>(stances(p, job.pos()).stream().filter(f -> Math.abs(f.getY() - top) <= 1
                            && ground().stand(cell(f)) - top <= 1.01 && route(f, pillarTop, 600).size() > 1).toList());
                    cursor = 0;
                }
                while (cursor < stances.size() && budget[0] > 0) {
                    var feet = stances.get(cursor);
                    if (!reachable(feet)) { cursor++; continue; }
                    var found = plan(p, feet, stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    cursor++;
                    if (found != null) { aim = found; return Outcome.RUNNING; }
                }
                if (cursor < stances.size()) return Outcome.RUNNING;
                triedHere = false;
                stances = null;
                return descend(p);
            }
            if (job.kind() == Kind.PLACE && helper(p)) return Outcome.RUNNING;
            if (job.kind() == Kind.PLACE && tries[job.target()] % 8 == 0)
                Olympus.LOG.info("event=schematic_no_click agent={} at={} from={} stances={} columns={}", agent.alias(),
                        job.pos().toShortString(), p.blockPosition().toShortString(), stances == null ? 0 : stances.size(),
                        columns == null ? "none" : columns.stream().map(c -> c[0].toShortString() + ">" + c[1].getY()).toList());
            defer(p, 300, "no reachable click for " + job.pos().toShortString());
            return Outcome.RUNNING;
        }

        private SchematicPlace.Aim plan(EntityPlayerMPFake p, BlockPos feet, ItemStack stack, boolean pour, Target target,
                                        int[] budget) {
            if (pour) return SchematicPlace.pourPlan(p, feet, job.pos(), target.mode() == Mode.WATERLOG, budget);
            var current = level.getBlockState(job.pos());
            var want = job.want();
            if (target != null && (target.mode() == Mode.TILL || target.mode() == Mode.PATH) && current.is(Blocks.DIRT)) {
                var eye = SchematicPlace.eye(level, feet);
                var point = Vec3.atBottomCenterOf(job.pos()).add(0, 1.0005, 0);
                var hit = SchematicPlace.ray(p, eye, point);
                return hit != null && hit.getBlockPos().equals(job.pos()) && hit.getDirection() == Direction.UP
                        ? new SchematicPlace.Aim(feet, job.pos(), Direction.UP, SchematicPlace.inside(hit), false) : null;
            }
            if (target != null && target.mode() == Mode.POT && current.is(Blocks.FLOWER_POT)) {
                var eye = SchematicPlace.eye(level, feet);
                var point = Vec3.atBottomCenterOf(job.pos()).add(0, 0.3, 0);
                var hit = SchematicPlace.ray(p, eye, point);
                return hit != null && hit.getBlockPos().equals(job.pos())
                        ? new SchematicPlace.Aim(feet, job.pos(), hit.getDirection(), SchematicPlace.inside(hit), false) : null;
            }
            return SchematicPlace.plan(p, feet, job.pos(), want, stack, budget);
        }

        private Outcome click(EntityPlayerMPFake p, String item) {
            int s = slot(p, item);
            var target = job.kind() == Kind.PLACE ? plan.targets.get(job.target()) : null;
            var pos = job.pos();
            if (Place.occupied(p, pos) && (target == null || target.mode() != Mode.WATERLOG)) {
                if (++missed > 40) defer(p, 200, "work space occupied at " + pos.toShortString());
                return Outcome.RUNNING;
            }
            if (!tasks.claims().acquire(p, pos, this)) {
                if (++missed > 40) defer(p, 200, "cell claimed at " + pos.toShortString());
                return Outcome.RUNNING;
            }
            try {
                if (target != null && (target.mode() == Mode.BUCKET || target.mode() == Mode.WATERLOG)) {
                    boolean poured = SchematicPlace.pour(p, s, aim.support(), aim.point());
                    aim = null;
                    if (!poured) { if (++missed > 6) defer(p, 300, "pour refused at " + pos.toShortString()); }
                    else placements++;
                    return Outcome.RUNNING;
                }
                if (target != null && ((target.mode() == Mode.TILL || target.mode() == Mode.PATH) && level.getBlockState(pos).is(Blocks.DIRT)
                        || target.mode() == Mode.POT && level.getBlockState(pos).is(Blocks.FLOWER_POT))) {
                    if (!Craft.select(p, s)) return Outcome.RUNNING;
                    var hit = Sight.aim(p, aim.support(), aim.point());
                    aim = null;
                    if (hit != null) { UseBlock.click(p, hit); placements++; }
                    else if (++missed > 6) defer(p, 300, "cannot use the tool at " + pos.toShortString());
                    return Outcome.RUNNING;
                }
                var result = SchematicPlace.click(p, pos, job.want(), s, aim);
                switch (result) {
                    case PLACED -> {
                        placements++;
                        aim = null;
                        if (job.kind() == Kind.PLACE) return Outcome.RUNNING;
                        if (job.kind() == Kind.TEMP) {
                            if (job.temp() >= 0) tempPlaced.set(job.temp());
                            outstanding.add(pos.immutable());
                        }
                        claimedFix.remove(pos);
                        job = null;
                    }
                    case PARTIAL -> { placements++; aim = null; cursor = 0; stances = null; }
                    case WRONG -> {
                        placements++;
                        aim = null;
                        Olympus.LOG.info("event=schematic_wrong_state agent={} at={} want={} got={}", agent.alias(),
                                pos.toShortString(), BlockStateParser.serialize(job.want()), BlockStateParser.serialize(level.getBlockState(pos)));
                        if (++attempts > 3) defer(p, 900, "cannot reach the exact state at " + pos.toShortString());
                        else child = new SchematicBreak(tasks.claims(), pos);
                    }
                    case MISSED, REFUSED -> {
                        aim = null;
                        if (++missed > 6) defer(p, 300, "placement refused at " + pos.toShortString() + ": " + SchematicPlace.why);
                    }
                }
                return Outcome.RUNNING;
            } finally {
                tasks.claims().release(this);
            }
        }

        /** Cycle clickable properties such as an open door, a repeater delay or a note. One click per tick. */
        private boolean clickFix(EntityPlayerMPFake p, Target target, BlockState actual) {
            var want = SchematicRules.State.parse(BlockStateParser.serialize(plan.state(target)));
            var have = SchematicRules.State.parse(BlockStateParser.serialize(actual));
            for (var e : want.properties().entrySet()) {
                if (SchematicRules.policy(want.id(), e.getKey()) != SchematicRules.Policy.CLICK) continue;
                String now = have.properties().get(e.getKey());
                if (now == null || now.equals(e.getValue())) continue;
                if (SchematicRules.clicks(want.id(), e.getKey(), now, e.getValue()) <= 0) continue;
                if (++clicksLeft > 32) { clicksLeft = 0; return true; }
                if (!p.isWithinBlockInteractionRange(job.pos(), 0) || !SchematicPlace.toggle(p, job.pos())) {
                    if (clicksLeft > 6) { clicksLeft = 0; return true; }
                }
                return false;
            }
            clicksLeft = 0;
            return true;
        }
    }

    /** A short stance change on the navigator. Fails as soon as the navigator finds no way. */
    private static final class Hop implements Skill {
        private final BlockPos feet;
        private final Navigator route = new Navigator();
        private int ticks, still, stall;
        private Vec3 anchor;
        private boolean keys;
        private Navigator.Result last;
        private String detail = "stepping";

        Hop(BlockPos feet) { this.feet = feet.immutable(); }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            int limit = 60 + (int) Math.sqrt(feet.distSqr(p.blockPosition())) * 20;
            var goal = Vec3.atBottomCenterOf(feet);
            if (++ticks > limit) {
                var gap = goal.subtract(p.position());
                detail = String.format(java.util.Locale.ROOT, "step timed out (%s, gap %.2f/%.2f, speed %.3f, ground %s)", last,
                        gap.horizontalDistance(), gap.y, p.getDeltaMovement().horizontalDistance(), p.onGround());
                return Outcome.FAILED;
            }
            if (keys) return Follow.keys(p, goal, this::stopped);
            var result = route.tick(p, goal, 0.22);
            last = result;
            if (result == Navigator.Result.ARRIVED) {
                if (p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2) return Outcome.SUCCESS;
                return Outcome.RUNNING;
            }
            still = 0;
            if (result == Navigator.Result.WALKING) {
                // The navigator can wait on a start it cannot classify, such as a body resting on a slab edge over
                // a hole. One step to footing the builder checked is then walked with the movement keys.
                if (anchor == null || p.position().distanceToSqr(anchor) > 0.0025) { anchor = p.position(); stall = 0; }
                else if (++stall > 20 && Follow.healthy(p) && p.onGround()) {
                    var gap = goal.subtract(p.position());
                    if (gap.horizontalDistance() < 1.6 && Math.abs(gap.y) < 1.1) { route.stop(p); keys = true; }
                }
                return Outcome.RUNNING;
            }
            detail = "no step: " + result;
            return Outcome.FAILED;
        }

        private boolean stopped(EntityPlayerMPFake p) {
            return p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2;
        }

        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { stop(p); return true; }
        @Override public void stop(EntityPlayerMPFake p) { route.stop(p); Survival.inputs(p).setForward(0).setStrafing(0); }
    }

    /**
     * Sneak to the edge of the footing and look down over it, as a player does before stepping off. Sneaking keeps
     * a player from walking off the edge, and the body stays over its footing. The crew's view rays do the looking.
     */
    private static final class Peek implements Skill {
        private final Vec3 edge;
        private final String detail;
        private int ticks;

        Peek(BlockPos feet, Direction side) {
            edge = Vec3.atBottomCenterOf(feet).add(side.getStepX() * 0.4, 0, side.getStepZ() * 0.4);
            detail = "looking down over the edge toward " + feet.relative(side).toShortString();
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 100 || !p.isAlive() || p.isInLiquid()) return Outcome.SUCCESS;
            Survival.inputs(p).setSneaking(true);
            var gap = edge.subtract(p.position());
            var flat = new Vec3(gap.x, 0, gap.z);
            Navigator.steer(p, flat, ticks <= 40 && p.onGround() && flat.horizontalDistance() > 0.05);
            return Outcome.RUNNING;
        }

        private static void release(EntityPlayerMPFake p) {
            Survival.inputs(p).setSneaking(false);
            Survival.inputs(p).setForward(0).setStrafing(0);
        }

        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { release(p); return true; }
        @Override public void stop(EntityPlayerMPFake p) { release(p); }
    }

    /** Walk a yard route one cell at a time. The navigator still checks and performs every step. */
    private static final class Follow implements Skill {
        private final List<SchematicRoute.Step> steps;
        private int index = 1, ticks, still, stall;
        private Vec3 anchor;
        private Navigator route = new Navigator();
        private boolean direct;
        private String detail = "following the yard route";

        Follow(List<SchematicRoute.Step> steps) { this.steps = steps; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var step = steps.get(index);
            boolean last = index == steps.size() - 1;
            var goal = new Vec3(step.feet().x() + 0.5, step.y(), step.feet().z() + 0.5);
            if (++ticks > 60) { detail = "route step to " + step.feet() + " timed out"; return Outcome.FAILED; }
            var gap = goal.subtract(p.position());
            if (!last && p.onGround() && gap.horizontalDistance() < 0.4 && Math.abs(gap.y) < 0.3) return advance(p);
            if (direct) return walk(p, goal, gap, last);
            var result = route.tick(p, goal, last ? 0.22 : 0.35);
            if (result == Navigator.Result.ARRIVED) {
                if (!last) return advance(p);
                if (p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2) return Outcome.SUCCESS;
                return Outcome.RUNNING;
            }
            still = 0;
            if (result == Navigator.Result.WALKING) {
                // The navigator can also wait on a start it cannot classify, such as a body on a slab edge.
                if (anchor == null || p.position().distanceToSqr(anchor) > 0.0025) { anchor = p.position(); stall = 0; }
                else if (++stall > 20 && healthy(p) && p.onGround() && gap.horizontalDistance() < 1.6 && Math.abs(gap.y) < 1.1) {
                    route.stop(p);
                    direct = true;
                    return walk(p, goal, gap, last);
                }
                return Outcome.RUNNING;
            }
            // The surface navigator can refuse a one-block step it cannot observe, such as slab to doorway.
            // The yard route already checked footing, headroom and the drop for this step. Walk it with the
            // ordinary movement keys, under the navigator's own rules for injury, hunger and hazards.
            // The surface navigator also reports UNSAFE for a start it cannot classify, such as a stair top. The
            // route rejected hazards, and healthy() applies the navigator's injury and hunger limits.
            if (healthy(p) && gap.horizontalDistance() < 1.6 && Math.abs(gap.y) < 1.1) {
                route.stop(p);
                direct = true;
                return walk(p, goal, gap, last);
            }
            // The navigator also refuses the yard route's last-resort drop, such as off a finished slab roof.
            // The route checked the whole fall column and the landing. It costs at most a heart of fall damage.
            if (healthy(p) && p.getHealth() >= 12 && gap.horizontalDistance() < 1.6 && gap.y < -1.1
                    && gap.y > -SchematicRoute.MAX_DROP - 0.05) {
                route.stop(p);
                direct = true;
                return walk(p, goal, gap, last);
            }
            detail = "route step to " + step.feet() + ": " + result;
            return Outcome.FAILED;
        }

        /** One short step with the movement keys, under the navigator's limits for injury and hunger. */
        static Outcome keys(EntityPlayerMPFake p, Vec3 goal, java.util.function.Predicate<EntityPlayerMPFake> stopped) {
            var gap = goal.subtract(p.position());
            if (!healthy(p)) { Navigator.steer(p, gap, false); return Outcome.FAILED; }
            Survival.inputs(p).setSneaking(false);
            // A step's goal can be the bottom of its cell while the footing is a slab within it.
            if (p.onGround() && gap.horizontalDistance() < 0.2 && Math.abs(gap.y) < 0.6) {
                Navigator.steer(p, gap, false);
                return stopped.test(p) ? Outcome.SUCCESS : Outcome.RUNNING;
            }
            Navigator.steer(p, gap, gap.horizontalDistance() > 0.12);
            if (goal.y - p.getY() > 0.6 && p.onGround() && gap.horizontalDistance() < 1.3)
                Survival.inputs(p).start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }

        static boolean healthy(EntityPlayerMPFake p) {
            return p.isAlive() && !p.isPassenger() && !p.isSleeping() && !p.isOnFire() && !p.isInWater() && !p.isInLava()
                    && p.getHealth() > 6 && p.getFoodData().getFoodLevel() > 0;
        }

        private Outcome walk(EntityPlayerMPFake p, Vec3 goal, Vec3 gap, boolean last) {
            if (!healthy(p)) { Navigator.steer(p, gap, false); detail = "unfit to keep walking"; return Outcome.FAILED; }
            if (p.onGround() && gap.horizontalDistance() < (last ? 0.2 : 0.35) && Math.abs(gap.y) < 0.3) {
                if (!last) return advance(p);
                Navigator.steer(p, gap, false);
                if (p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2) return Outcome.SUCCESS;
                return Outcome.RUNNING;
            }
            Navigator.steer(p, gap, gap.horizontalDistance() > 0.12);
            if (goal.y - p.getY() > 0.6 && p.onGround() && gap.horizontalDistance() < 1.3)
                Survival.inputs(p).start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }

        private Outcome advance(EntityPlayerMPFake p) {
            index++;
            ticks = 0;
            stall = 0;
            anchor = null;
            route = new Navigator();
            direct = false;
            return Outcome.RUNNING;
        }

        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { route.stop(p); Survival.inputs(p).setForward(0).setStrafing(0); return true; }
        @Override public void stop(EntityPlayerMPFake p) { route.stop(p); Survival.inputs(p).setForward(0).setStrafing(0); }
    }

    /** Pillar up by jumping and placing beneath the feet, or come down by breaking the block underfoot. */
    static final class SchematicPillar implements Skill {
        private final Claims claims;
        private final Set<BlockPos> scaffold;
        private final java.util.function.Predicate<BlockPos> finished;
        private final BlockPos base, top;
        private final String block;
        final boolean down;
        private int air, ticks;
        private SchematicBreak cut;
        private BlockPos cutting;
        private String detail;

        private SchematicPillar(Claims claims, Set<BlockPos> scaffold, BlockPos base, BlockPos top, String block, boolean down,
                                java.util.function.Predicate<BlockPos> finished) {
            this.claims = claims;
            this.scaffold = scaffold;
            this.finished = finished;
            this.base = base;
            this.top = top;
            this.block = block;
            this.down = down;
            detail = down ? "climbing down" : "pillaring up";
        }

        static SchematicPillar up(Claims claims, Set<BlockPos> scaffold, BlockPos base, BlockPos top, String block) {
            return new SchematicPillar(claims, scaffold, base, top, block, false, cell -> false);
        }

        static SchematicPillar down(Claims claims, Set<BlockPos> scaffold, BlockPos base,
                                    java.util.function.Predicate<BlockPos> finished) {
            return new SchematicPillar(claims, scaffold, base, null, null, true, finished);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 2400 || !p.isAlive() || p.isInLiquid()) return fail("unsafe pillar");
            return down ? descend(p) : climb(p);
        }

        private Outcome climb(EntityPlayerMPFake p) {
            var feet = p.blockPosition();
            if (p.onGround() && feet.equals(top)) return Outcome.SUCCESS;
            if (feet.getX() != top.getX() || feet.getZ() != top.getZ()) return fail("off the column");
            if (Math.abs(p.getX() - feet.getX() - 0.5) > 0.22 || Math.abs(p.getZ() - feet.getZ() - 0.5) > 0.22)
                return fail("not centered on the column");
            if (p.onGround()) {
                if (air > 0) { air = 0; return Outcome.RUNNING; }
                var head = feet.above(2);
                if (!p.level().getBlockState(head).getCollisionShape(p.level(), head).isEmpty()
                        || !Protection.permits(p, head)) return fail("no headroom");
                Survival.inputs(p).start(ActionType.JUMP, Action.once());
                air = 1;
                return Outcome.RUNNING;
            }
            if (air == 0) return Outcome.RUNNING;
            if (++air > 14) return fail("jump too low");
            var cell = BlockPos.containing(p.getX(), Math.floor(p.getY() - 1.0) + 0.5, p.getZ());
            // Place into the cell we just left once the body is clear of it.
            if (p.getY() < cell.getY() + 1.02 || !p.level().getBlockState(cell).isAir()) return Outcome.RUNNING;
            int slot = slot(p, block);
            if (slot < 0 || !Craft.select(p, slot)) return fail("no " + block + " for the pillar");
            var support = cell.below();
            var hit = Sight.aim(p, support, Vec3.atBottomCenterOf(cell).add(0.1, -0.02, 0.1));
            if (hit == null || hit.getDirection() != Direction.UP) return Outcome.RUNNING;
            if (!claims.acquire(p, cell, this)) return fail("pillar cell claimed");
            int before = p.getInventory().countItem(p.getMainHandItem().getItem());
            var inputs = Survival.inputs(p);
            inputs.setSneaking(true);
            try {
                UseBlock.click(p, hit);
            } finally {
                inputs.setSneaking(false);
                claims.release(this);
            }
            if (p.level().getBlockState(cell).isAir() || p.getInventory().countItem(p.getMainHandItem().getItem()) == before)
                return fail("pillar placement unconfirmed");
            scaffold.add(cell.immutable());
            air = 0;
            detail = "pillaring at " + cell.toShortString();
            return Outcome.RUNNING;
        }

        private Outcome descend(EntityPlayerMPFake p) {
            if (cut != null) {
                var outcome = cut.tick(p);
                if (outcome == Outcome.RUNNING) return outcome;
                cut.stop(p);
                var below = cut;
                cut = null;
                if (outcome == Outcome.FAILED) {
                    // The block is still there. Keep it on the list so the crew takes it down later.
                    if (!p.level().getBlockState(cutting).isAir()) scaffold.add(cutting);
                    return fail(below.detail());
                }
                return Outcome.RUNNING;
            }
            if (!p.onGround()) return Outcome.RUNNING;
            var under = p.blockPosition().below();
            if (!scaffold.contains(under)) return Outcome.SUCCESS;
            scaffold.remove(under);
            // Finished work under the feet, a planned block placed where a pillar once stood, stays.
            if (finished.test(under)) return Outcome.SUCCESS;
            cutting = under.immutable();
            cut = new SchematicBreak(claims, under);
            detail = "taking down the pillar at " + under.toShortString();
            return Outcome.RUNNING;
        }

        private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return p.onGround(); }
        @Override public void stop(EntityPlayerMPFake p) {
            if (cut != null) {
                cut.stop(p);
                // An interrupted cut leaves the block standing. Keep it on the list so the crew takes it down.
                if (!p.level().getBlockState(cutting).isAir()) scaffold.add(cutting);
                cut = null;
            }
            Survival.inputs(p).start(ActionType.JUMP, null);
            claims.release(this);
        }
    }

    Map<String, Integer> due() { return SchematicPlan.sorted(remaining); }
    int prefilled() { return prefilled; }
    Set<BlockPos> pillars() { return scaffold; }
}
