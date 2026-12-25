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
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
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
 * One to twenty-five workers build an analysed schematic in survival. Targets open in dependency order
 * within a moving rank window. Each placement is predicted, clicked from the worker's own inventory
 * and verified against the target. Temporary pillars and supports are recorded and removed.
 */
final class SchematicBuild extends ConstructionJob {
    static final int MAX_WORKERS = Roster.SLOTS.size();
    private static final int SCAN_PER_TICK = 8192;
    private static final int RESCAN_PER_TICK = 1024;
    private static final int SEARCH_PER_TICK = 2400;
    private static final int SEARCH_PER_WORKER = 700;
    // Sort the relative cells once for each possible eye level above the feet.
    // No world state is cached. Each worker stops at its first legal click.
    private static final List<List<BlockPos>> NEAREST = List.of(nearby(0), nearby(1), nearby(2));

    private static List<BlockPos> nearby(int eyeHeight) {
        var cells = new ArrayList<BlockPos>();
        for (var cell : BlockPos.withinManhattan(BlockPos.ZERO.above(eyeHeight), 9)) cells.add(cell.immutable());
        cells.sort(Comparator.comparingDouble(cell -> cell.distSqr(BlockPos.ZERO)));
        return List.copyOf(cells);
    }

    private static final int RECORD_EVERY = 64;
    /** Yard routes cross the claimed site and a margin around it. */
    private static final int MARGIN = 6, ROUTE_EXPANSIONS = 2500;
    /** Preferred first. A block the plan still needs is only used from surplus. */
    private static final List<String> SCAFFOLD = List.of("dirt", "netherrack", "cobbled_deepslate", "cobblestone");

    private final SchematicPlan plan;
    private final String title;
    private final Tasks tasks;
    private final SchematicArchive archive;
    private final List<SchematicMaterials.Recipe> recipes;
    final BlockPos origin;
    private final List<String> workers;
    private final List<Worker> members = new ArrayList<>();
    private final Set<String> relieved = new HashSet<>();
    private final int n;
    private final BitSet done, busy, parked, attempted;
    // A rescan may observe the placement before its owner ticks again.
    private final BitSet paidHere = new BitSet();
    private final BitSet restoredChests = new BitSet();
    private final BitSet restoredGlass = new BitSet();
    private final LinkedHashSet<BlockPos> sealedWindows = new LinkedHashSet<>();
    private final int[] missing, tries, parkedUntil, helpers, observedAt;
    private final int[][] dependents;
    /** The unbuilt target directly below each target that must come first, or -1. A block never caps an open cell. */
    private final int[] beneath;
    private final int[] cellTarget;
    private final BitSet exterior;
    private final Map<String, Integer> remaining = new HashMap<>();
    private final Set<String> timberInputs = new java.util.TreeSet<>();
    /** A supply failure delays procurement only. Someone arriving with the exact item can still install it. */
    private final Map<String, Integer> supplyRetry = new HashMap<>();
    private final Map<String, Integer> timberBatches = new HashMap<>();
    private final Map<Integer, int[]> tempsFor = new HashMap<>();
    private final Map<Integer, Integer> carpetAfterTable = new HashMap<>();
    private final BitSet tempPlaced;
    /** Temporary blocks the crew placed that still stand. Keyed by world position. */
    private final LinkedHashSet<BlockPos> outstanding = new LinkedHashSet<>();
    /** Temporary faces and the target each one serves. A face comes down once its target is built. */
    private final Map<BlockPos, Integer> helperOf = new HashMap<>();
    private final Set<BlockPos> scaffold = new HashSet<>();
    // A saved pillar is also visible in the air survey. It must only have one cleanup claim.
    private final LinkedHashSet<BlockPos> obstructions = new LinkedHashSet<>();
    private final Set<BlockPos> indoorSnow = new LinkedHashSet<>();
    private int weatherCursor, finalSnowChecks;
    private final ArrayDeque<BlockPos> fills = new ArrayDeque<>();
    private final Set<BlockPos> footing = new HashSet<>();
    private static final int FILL_TRIES = 4;
    /** Footing on top of the walls round a shaft, and no more than that. */
    private static final int RIM = 12;
    /** Jobs put off one after the other before a builder asks whether it can get anywhere at all. */
    private static final int FRUITLESS = 6;
    /** Ticks a climb has the cells round it to itself, and ticks it may take at all. Bare hands need 600 for rock. */
    private static final int CLIMB_ROOM = 200, CLIMB_LIMIT = 1500;
    /** Blocks walked without getting away from where the walk began. */
    private static final int PACES = 10;
    /** Blocks of soil brought to the foundation in one trip. */
    private static final int SOIL = 8;
    private final Map<BlockPos, Integer> fillTries = new HashMap<>();
    private final Set<BlockPos> claimedFix = new HashSet<>();
    /** The rest of the steps up to a door that the crew could not get to. */
    private final ArrayDeque<BlockPos> entry = new ArrayDeque<>();
    private static final int LOOKS_AHEAD = 12;
    private int looksAhead, nextAhead;
    private int retrySteps;
    /** Logs of the trees on the site. Their wood goes first and the leaves wither after it. */
    private final Set<BlockPos> timber = new HashSet<>();
    /** Limbs of those trees outside the plan, which nothing would clear otherwise, and until when the crew tries. */
    private final Map<BlockPos, Integer> limbs = new HashMap<>();
    private static final int LIMB_TIME = 6000;
    /** With the house done the crew tries once more for the limbs it gave up on, for this long. */
    private static final int LAST_TRY = 600;
    private int lastTry;
    /** Columns of the crew's own logs, climbed to reach a crown and taken down again. */
    private final Set<BlockPos> timberSteps = new HashSet<>();
    private TreeRest trees;
    /** Holes the crew stays out of, and who would be shut in by a block. */
    private final SitePits pits = new SitePits(this::ground);
    /** Temporary blocks whose removal failed. Each waits before the crew tries again. Never forgotten. */
    private final Map<BlockPos, Integer> fixWait = new HashMap<>();
    /** Crafting tables the crew placed for its own recipes. Each is a temporary block until cleanup takes it down. */
    private final Set<BlockPos> benches = new HashSet<>();
    private int scanned, frontier, confirmed, prefilled, placements, lastRecord, searchTick, searchLeft;
    private boolean signedOff;
    /** Targets before doors and liquids. Doors close the way in and water spreads, so both wait for zero. */
    private int openWork;
    private static final int RETRY_ALL = 200;
    private int nextRetry;
    private final int window;
    private int startTick = -1;
    private String blocker;
    private boolean paused;
    private boolean scannedAll, cleanup;
    private ServerLevel level;
    private SchematicSight sight;
    /** Site cells nobody had seen at the first pass. They are checked again as the crew looks around. */
    private final it.unimi.dsi.fastutil.ints.IntArrayList unseen = new it.unimi.dsi.fastutil.ints.IntArrayList();
    private int unseenCursor;

    SchematicBuild(SchematicPlan plan, BlockPos origin, List<Agent> crew, Tasks tasks, SchematicArchive archive,
                   List<SchematicMaterials.Recipe> recipes, SchematicArchive.Site resume) {
        if (crew.isEmpty() || crew.size() > MAX_WORKERS) throw new IllegalArgumentException("Choose one to twenty-five workers");
        this.plan = plan;
        title = StudioDesigns.title(plan.name);
        this.tasks = tasks;
        this.archive = archive;
        this.recipes = SchematicPlan.executable(recipes);
        this.origin = origin.immutable();
        workers = new ArrayList<>(crew.stream().map(Agent::alias).toList());
        n = plan.targets.size();
        done = new BitSet(n);
        busy = new BitSet(n);
        parked = new BitSet(n);
        attempted = new BitSet(n);
        missing = new int[n];
        tries = new int[n];
        observedAt = new int[n];
        java.util.Arrays.fill(observedAt, -1);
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
        exterior = plan.name.startsWith("Studio-") || AstraHouse.authored(plan.name)
                ? SiteGround.exterior(plan.width(), plan.length(), cellTarget) : new BitSet();
        // Build each column from the bottom. A cap over an unbuilt cell can leave it with no open face, for
        // example a wall over a missing floor cell. Doors and liquids close last anyway, and a block hanging
        // from the one above, such as a lantern, must wait for its support instead.
        beneath = new int[n];
        int layer = plan.width() * plan.length();
        for (int t = 0; t < n; t++) {
            int cell = plan.targets.get(t).cell(), self = t;
            // A top-slab table surrounded by carpet needs a full side face to click.
            // Leave one carpet until after the crew has placed and removed that helper.
            var target = plan.targets.get(t);
            if (target.item().endsWith("_slab") && plan.state(target).hasProperty(BlockStateProperties.SLAB_TYPE)
                    && plan.state(target).getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP) {
                int face = -1;
                for (var side : Direction.Plane.HORIZONTAL) {
                    int adjacent = targetAt(at(target).relative(side));
                    if (adjacent < 0 || !plan.targets.get(adjacent).item().endsWith("_carpet")) { face = -1; break; }
                    if (face < 0 && !carpetAfterTable.containsKey(adjacent)) face = adjacent;
                }
                if (face >= 0) carpetAfterTable.put(face, t);
            }
            int b = cell >= layer ? cellTarget[cell - layer] : -1;
            beneath[t] = b >= 0 && b != t && plan.stage[b] < SchematicOrder.CLOSING
                    && java.util.Arrays.stream(plan.deps[b]).noneMatch(d -> d == self) ? b : -1;
        }
        for (var t : plan.targets) {
            remaining.merge(t.item(), t.units(), Integer::sum);
            if (t.mode() == Mode.POT) remaining.merge(plan.entry(t).extra(), 1, Integer::sum);
        }
        for (String item : remaining.keySet()) {
            if (item.endsWith("_log") || item.endsWith("_planks")) {
                String trunk = StudioTimber.log(StudioTimber.species(item));
                if (trunk.endsWith("_log") && HouseEnvelope.log(trunk)) timberInputs.add(trunk);
            }
            var cut = CustomSupply.Cut.price(item, 1);
            if (cut != null) CraftPlan.bill(cut.recipe(), item).ifPresent(b -> timberBatches.put(item, b.count()));
        }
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
            for (int t = bits.nextSetBit(0); t >= 0 && t < n; t = bits.nextSetBit(t + 1))
                if (plan.targets.get(t).item().equals("glass")) restoredGlass.set(t);
            for (int cell : plan.chestPairs.keySet()) if (bits.get(cellTarget[cell])) restoredChests.set(cellTarget[cell]);
            for (int t = bits.nextSetBit(0); t >= 0 && t < n; t = bits.nextSetBit(t + 1)) attempted.set(t);
            for (var p : resume.temporary()) {
                var pos = new BlockPos(p.get(0), p.get(1), p.get(2));
                outstanding.add(pos);
                if (p.size() == 4) benches.add(pos);
            }
        }
    }

    // ---- Views ----

    String fingerprint() { return plan.fingerprint; }

    boolean needsSlate() {
        return active() && remaining.keySet().stream().anyMatch(id -> remaining.get(id) > 0
                && (id.startsWith("cobbled_deepslate") || id.startsWith("polished_deepslate")
                || id.startsWith("deepslate_brick") || id.startsWith("deepslate_tile")));
    }
    @Override int width() { return plan.width(); }
    @Override int depth() { return plan.length(); }
    @Override BlockPos rally() { return origin.offset((width()-1)/2,0,(depth()-1)/2); }
    @Override boolean working(Agent agent) {
        return active() && workers.contains(agent.alias()) && !relieved.contains(agent.alias());
    }
    @Override void releaseExtra(Agent agent) {
        workers.remove(agent.alias());
        members.removeIf(member -> member.agent.equals(agent));
    }
    @Override void transfer(Agent from, Agent to) {
        workers.set(workers.indexOf(from.alias()), to.alias());
        vacancies.remove(from);
        relieved.remove(from.alias());
        relieved.remove(to.alias());
        members.removeIf(member -> member.agent.equals(from));
    }

    boolean active() { return !paused && !signedOff && !workers.isEmpty(); }

    @Override
    boolean accepts(Agent prior, Agent candidate) {
        return candidate.equals(prior) || !workers.contains(candidate.alias());
    }

    boolean matches(SchematicArchive.Site site) {
        return origin.equals(new BlockPos(site.x(), site.y(), site.z())) && fingerprint().equals(site.fingerprint());
    }

    List<Agent> pause() {
        paused = true;
        record(false);
        tasks.claims().releaseYard(this);
        return members.stream().filter(m -> !m.ended).map(m -> m.agent).distinct().toList();
    }

    void checkpoint() { record(false); }

    private String state() {
        if (active()) return blocker != null && idleAll() ? "waiting" : "build";
        return !paused && done.cardinality() == n && outstanding.isEmpty() && scaffold.isEmpty() && indoorSnow.isEmpty()
                ? "built" : "stopped";
    }
    boolean built() { return !active() && state().equals("built"); }
    private boolean idleAll() { return members.stream().allMatch(m -> m.job == null && m.child == null); }

    String status() {
        int left = n - done.cardinality();
        return title + " " + plan.width() + "x" + plan.height() + "x" + plan.length() + " | " + state() + " | "
                + done.cardinality() + "/" + n + " placements" + (left > 0 && blocker != null ? " | " + blocker : "")
               ;
    }

    LiveSnapshot.Project snapshot() {
        var roster = new ArrayList<>(workers);
        roster.removeAll(relieved);
        for (var member : members) if (member.volunteer && !member.ended) roster.add(member.agent.alias());
        var due = SchematicPlan.sorted(remaining);
        var top = new LinkedHashMap<String, Integer>();
        for (var e : due.entrySet()) {
            if (top.size() >= 48) break;
            top.put(e.getKey(), e.getValue());
        }
        return new LiveSnapshot.Project(title, state(), roster, done.cardinality(), n, origin.getX(), origin.getY(),
                origin.getZ(), top, List.of(), List.of(), false, null, null, null, null, null, null, null, null,
                plan.report.withPrefilled(prefilled));
    }

    void teammateLost(Agent agent) {
        if (active() && workers.contains(agent.alias())) relieved.add(agent.alias());
    }

    List<String> scouting() {
        var inputs = new ArrayList<String>();
        for (var worker : members)
            if (!worker.ended && worker.child instanceof MaterialTrip trip) inputs.add(trip.item());
            else if (!worker.ended && worker.child instanceof QuartzTrip trip) inputs.add(trip.item());
            else if (!worker.ended && worker.child instanceof SlateTrip trip) inputs.add(trip.item());
        return inputs;
    }

    Skill member(Agent agent) {
        var worker = new Worker(agent, false);
        members.add(worker);
        return worker;
    }

    /** An idle resident can join a live build without extending the owner's
     * assignment. The original crew still owns cancellation and completion. */
    Skill volunteer(Agent agent, EntityPlayerMPFake p) {
        if (!active() || cleanup || frontier >= n || members.size() >= MAX_WORKERS
                || workers.contains(agent.alias()) || members.stream().anyMatch(m -> m.agent.equals(agent))
                || p.level().dimension() != net.minecraft.world.level.Level.OVERWORLD
                || level != null && p.level() != level || !approaches.ready(agent, p.level().getServer().getTickCount()))
            return null;
        // The original crew can all be in transit after a restart. A resident already
        // on site can start the survey even before the first priority worker arrives.
        if (!scannedAll && away(p.blockPosition()) > 16) return null;
        if (scannedAll && obstructions.isEmpty() && fills.isEmpty()) {
            int now = level.getServer().getTickCount();
            boolean available = false;
            for (int k = frontier, left = window; k < n && left > 0; k++) {
                int t = plan.order[k];
                if (done.get(t)) continue;
                left--;
                if (ready(t, now)) { available = true; break; }
            }
            if (!available) return null;
        }
        if (CaveAscent.underBank(p) && (away(p.blockPosition()) > 10 || p.getBlockY() < origin.getY() - 4)
                && LoadedReturn.forSite(tasks, p, arrival(p.blockPosition()), 4) == null) return null;
        // Full inventories can be precisely what the site needs. Selection, including
        // procurement or a storage visit, happens after the worker reaches the yard.
        return join(agent, p, !scannedAll ? "survey" : "construction and supplies");
    }

    private Skill join(Agent agent, EntityPlayerMPFake p, String activity) {
        var worker = new Worker(agent, true);
        worker.body = p;
        members.add(worker);
        Olympus.LOG.info("event=schematic_join agent={} workers={} material={}", agent.alias(), members.size(), activity);
        return worker;
    }

    void finished(Tasks.Completion result) {
        var agent = result.agent();
        if (!active() || !workers.contains(agent.alias()) || vacancies.containsKey(agent)) return;
        if (!result.status().equals("succeeded") || relieved.contains(agent.alias())) {
            // An interrupted approach may never have started its Worker. The reservation belongs
            // to the site. Only this builder's work is released and offered to the next hand.
            relieved.add(agent.alias());
            members.removeIf(m -> m.agent.equals(agent));
            vacancies.put(agent, level == null ? 0 : level.getServer().getTickCount() + 40);
            blocker = "reassigning " + agent.alias() + " · " + result.detail();
            record(false);
            Olympus.LOG.info("event=schematic_relief name={} worker={} reason={}", plan.name, agent.alias(), result.detail());
            return;
        }
        // One core worker has checked the whole site, including its last
        // snow pass and any hanging limbs. A teammate can still be eating
        // or taking cover. Their personal recovery is not another build step.
        if (cleanSite()) {
            signedOff = true;
            record(true);
            tasks.claims().releaseYard(this);
            Olympus.LOG.info("event=schematic_finished name={} placed={} total={} prefilled={} clicks={} ticks={} state={}",
                    plan.name, done.cardinality(), n, prefilled, placements, ticks(), state());
        }
    }

    private boolean cleanSite() {
        return scannedAll && cleanup && frontier >= n && done.cardinality() == n
                && outstanding.isEmpty() && scaffold.isEmpty() && indoorSnow.isEmpty() && finalSnowChecks == 0
                && members.stream().allMatch(m -> m.job == null && m.pillarTop == null && m.child == null);
    }

    BlockPos corner() { return origin; }
    String title() { return title; }

    /** The ground around the build. Its front door is the lowest door closest to an outer edge. */
    PortalCourt court() {
        var door = plan.targets.stream().filter(t -> t.item() != null && t.item().endsWith("_door"))
                .min(Comparator.comparingInt(Target::y).thenComparingInt(t -> Math.min(
                        Math.min(t.x(), plan.width() - 1 - t.x()), Math.min(t.z(), plan.length() - 1 - t.z())))).orElse(null);
        return new PortalCourt(origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.length(),
                door == null ? null : origin.getX() + door.x(), door == null ? null : origin.getZ() + door.z());
    }

    /** Progress in a player's words. */
    String houseReport() {
        String tally = title() + " has " + done.cardinality() + " of " + n + " blocks at " + rally().toShortString() + ". ";
        if (!active()) return tally + "Work stopped" + (blocker == null ? "." : ": " + blocker + ".");
        var hands = new HashSet<>(workers);
        hands.removeAll(relieved);
        for (var m : members) if (m.volunteer && !m.ended) hands.add(m.agent.alias());
        return tally + (hands.isEmpty() ? "New builders are on their way."
                : hands.size() + (hands.size() == 1 ? " builder is" : " builders are") + " on it.")
                + (blocker == null ? "" : " Right now: " + blocker + ".");
    }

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
    @Override boolean laid(BlockPos pos) { return scaffold.contains(pos) || outstanding.contains(pos) || claimedFix.contains(pos); }

    AABB area() {
        return new AABB(Vec3.atLowerCornerOf(origin), Vec3.atLowerCornerOf(origin.offset(plan.width(), plan.height(), plan.length())));
    }

    private BlockState want(Target t) {
        var state = plan.state(t);
        if (state.is(Blocks.CHEST) && t.mode() == Mode.PLACE) {
            var half = plan.chestPairs.get(t.cell());
            if (half != null) {
                int mate = cellTarget[half.mate()];
                // Only join a verified partner at this exact site. Sneak or stand as
                // required by vanilla prediction, never change a container in place.
                boolean join = done.get(mate) && (paidHere.get(mate) || restoredChests.get(mate))
                        && level.getBlockState(at(plan.targets.get(mate))) == half.placement(false);
                return half.placement(join);
            }
        }
        return switch (t.mode()) {
            case TILL, PATH -> Blocks.DIRT.defaultBlockState();
            case POT -> Blocks.FLOWER_POT.defaultBlockState();
            default -> state;
        };
    }

    private static boolean soilReady(Target t, BlockState actual) {
        return (t.mode() == Mode.TILL || t.mode() == Mode.PATH)
                && (actual.is(Blocks.DIRT) || actual.is(Blocks.GRASS_BLOCK));
    }

    /** The target is finished in the world, allowing neighbor-derived properties and growth. */
    private boolean complete(Target t, BlockState actual) {
        var target = plan.state(t);
        if (t.mode() == Mode.BUCKET) return actual.getFluidState().isSource() && actual.getFluidState().getType() == target.getFluidState().getType()
                && actual.getBlock() instanceof LiquidBlock;
        if (t.mode() == Mode.WATERLOG) return actual.hasProperty(BlockStateProperties.WATERLOGGED) && actual.getValue(BlockStateProperties.WATERLOGGED);
        if (actual.isAir()) return false;
        if (target.is(Blocks.CHEST) && plan.chestPairs.containsKey(t.cell()))
            return plan.chestPairs.get(t.cell()).matches(actual);
        if (actual != target && SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                SchematicRules.State.parse(BlockStateParser.serialize(actual))) == SchematicRules.Match.WRONG) return false;
        var partner = SchematicPlan.partner(target, at(t));
        return partner == null || level.getBlockState(partner).is(actual.getBlock());
    }

    // ---- Shared per-tick work ----

    private void pump(EntityPlayerMPFake p) {
        if (level == null) {
            level = (ServerLevel) p.level();
            // Deep enough to know the walls of a hole that somebody of the crew stands in.
            sight = new SchematicSight(origin.offset(-MARGIN - 2, -8, -MARGIN - 2),
                    origin.offset(plan.width() + MARGIN + 1, plan.height() + 2, plan.length() + MARGIN + 1));
            // The crew's own receipts are what it remembers of the site from before a restart.
            for (int t = attempted.nextSetBit(0); t >= 0 && t < n; t = attempted.nextSetBit(t + 1)) sight.learn(at(plan.targets.get(t)));
            outstanding.forEach(sight::learn);
            startTick = level.getServer().getTickCount();
        }
        sight.look(p);
        int now = level.getServer().getTickCount();
        if (searchTick != now) {
            searchTick = now;
            searchLeft = SEARCH_PER_TICK;
            if (!scannedAll) scan();
            else rescan();
            // New layers can fall after the initial survey. Only revisit cells
            // observed by this crew, once per site tick across all workers.
            for (int k = 0; k < Math.min(32, plan.indoorAir.length); k++) {
                if (weatherCursor == plan.indoorAir.length) weatherCursor = 0;
                if (finalSnowChecks > 0) finalSnowChecks--;
                int i = plan.indoorAir[weatherCursor++];
                var pos = origin.offset(i % plan.width(), i / (plan.width() * plan.length()), i / plan.width() % plan.length());
                if (!sight.known(pos)) continue;
                if (level.getBlockState(pos).is(Blocks.SNOW)) indoorSnow.add(pos);
                else indoorSnow.remove(pos);
            }
        }
        if (trees != null && Math.floorMod(now + p.getId(), 8) == 0) hanging(trees.glance(p));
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
                    markDone(t);
                }
            }
            // Restored receipts whose cell no longer matches are simply rebuilt.
            attempted.clear();
            // Clear the highest obstructions first so nothing collapses onto a worker.
            var sorted = new ArrayList<>(obstructions);
            sorted.sort(Comparator.comparingInt((BlockPos b) -> b.getY()).reversed());
            obstructions.clear();
            obstructions.addAll(sorted);
            // Keep the receipt until the support really comes down, including
            // across a second save while a worker is still walking to it.
            outstanding.removeIf(pos -> {
                var state = level.getBlockState(pos);
                return finished(pos) || !(SCAFFOLD.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath())
                        || state.is(Blocks.GRASS_BLOCK) || benches.contains(pos) && state.is(Blocks.CRAFTING_TABLE));
            });
            obstructions.addAll(outstanding);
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
                markDone(t);
                // A waterlogged twin is checked separately.
                return true;
            }
            // An empty footprint cell also needs its ground seen, to tell whether it needs a footing.
            String bark = SchematicRules.unstripped(target.item());
            if (bark != null && actual == SchematicPlan.bark(plan.state(target), bark)) return true;
            if (target.item().equals("grass_block") && actual.is(Blocks.DIRT)) return true;
            if (soilReady(target, actual) || target.mode() == Mode.POT && actual.is(Blocks.FLOWER_POT)) return true;
            if (y == 0 && target.mode() != Mode.BUCKET && actual.isAir() && !sight.known(pos.below())) return false;
            if (!actual.isAir() && !actual.canBeReplaced() && SchematicPlace.progress(want(target), actual)
                    == SchematicRules.Progress.NONE && actual.getFluidState().isEmpty()) obstruct(pos, actual);
            if (y == 0 && target.mode() != Mode.BUCKET) foundation(pos);
            return true;
        }
        short e = plan.model.cells()[i];
        if (e < 0) return true;
        var mode = plan.entries[e].mode();
        // Weather on a roof is fine, even after multiple layers accumulate.
        // Indoor layers are handled separately, including late snowfall.
        if (mode == Mode.AIR && actual.is(Blocks.SNOW)) return true;
        if (mode == Mode.AIR && y == 0 && exterior.get(i)
                && SiteGround.natural(BuiltInRegistries.BLOCK.getKey(actual.getBlock()).getPath())) return true;
        boolean clear = mode == Mode.AIR || mode == Mode.SECONDARY;
        // Replaceable vegetation disappears under a placement, but no click
        // follows an explicit air cell. Clear the grass there by hand.
        if (clear && !actual.isAir() && actual.getFluidState().isEmpty()
                && (!actual.canBeReplaced() || mode == Mode.AIR && (actual.is(Blocks.SHORT_GRASS)
                || actual.is(Blocks.TALL_GRASS) || actual.is(Blocks.FERN) || actual.is(Blocks.LARGE_FERN)))
                && !(mode == Mode.SECONDARY && actual.is(plan.entries[e].state().getBlock()))) obstruct(pos, actual);
        return true;
    }

    private void obstruct(BlockPos pos, BlockState actual) {
        obstructions.add(pos);
        if (TreeRest.wood(actual)) timber.add(pos);
    }

    /** A log came out of a tree on the site. What hung on it outside the plan comes down too. */
    private void felled(EntityPlayerMPFake p, SchematicBreak cut) {
        timber.remove(cut.position());
        if (trees == null) trees = new TreeRest(tasks.claims(), this);
        hanging(trees.cut(p, cut.position(), cut.broken()));
    }

    private void hanging(List<BlockPos> found) {
        for (var log : found) {
            sight.learn(log);
            if (scaffold.contains(log) || outstanding.contains(log) || claimedFix.contains(log) || !timber.add(log)) continue;
            if (!area().contains(Vec3.atCenterOf(log))) limbs.put(log, level.getServer().getTickCount() + LIMB_TIME);
            obstructions.add(log);
        }
    }

    /**
     * Logs nobody could get at. Standing on a finished floor, without the scaffold, somebody may. Whatever still hangs after
     * that goes on the list of whoever tried last.
     */
    private boolean limbsWait(EntityPlayerMPFake p, int now) {
        timber.removeIf(pos -> sight.known(pos) && !TreeRest.wood(level.getBlockState(pos)));
        var open = timber.stream().filter(pos -> obstructions.contains(pos) || claimedFix.contains(pos)).toList();
        if (open.isEmpty()) return false;
        if (lastTry == 0) {
            lastTry = now + LAST_TRY;
            for (var m : members) m.avoid.keySet().removeAll(open);
            for (var pos : open) limbs.put(pos, lastTry);
        }
        if (now < lastTry + LAST_TRY) return true;
        for (var pos : open) leaveLimb(p, pos, "nobody got there in time");
        return false;
    }

    private void leaveLimb(EntityPlayerMPFake p, BlockPos limb, String why) {
        limbs.remove(limb);
        timber.remove(limb);
        obstructions.remove(limb);
        if (trees != null) trees.leave(p, limb);
        Olympus.LOG.info("event=schematic_limb_left at={} reason=\"{}\"", limb.toShortString(), why);
    }

    /** The highest log this worker has not failed at yet. */
    private BlockPos treetop(Worker worker, BlockPos here, int now) {
        BlockPos best = null;
        for (var pos : timber) {
            if (claimedFix.contains(pos) || scaffold.contains(pos) || worker.avoids(pos, now)
                    || best != null && pos.getY() < best.getY()) continue;
            if (best == null || pos.getY() > best.getY() || pos.distSqr(here) < best.distSqr(here)) best = pos;
        }
        return best;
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

    private String bankMaterial(BlockPos pos, Map<String,Integer> held) {
        // Only use previously observed patches near this height. Stay on our
        // own paid column, never fill the beach or level the surrounding land.
        var counts = new HashMap<String,Integer>();
        String ground = "dirt";
        int best = 0;
        for (int r = 1; r <= 3; r++) for (var dir : Direction.Plane.HORIZONTAL) {
            var edge = pos.relative(dir, r);
            var seen = tasks.claims().sighted(edge.getX(),edge.getZ());
            if (seen == null || Math.abs(seen.y()-pos.getY()) > 2 || !SiteGround.natural(seen.block())) continue;
            String id = seen.block().equals("snow_block") ? "snow" : seen.block();
            int weight = counts.merge(id,4-r,Integer::sum);
            if (weight > best) { best = weight; ground = id; }
        }
        var below = pos.below();
        boolean solid = sight.known(below) && level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
        String id = SiteGround.fill(ground,solid,held,remaining);
        if (id.equals("snow_block") && !held.containsKey(id) && !SchematicSupply.readyCraft(id,held)) return "dirt";
        return id;
    }

    private void foundation(BlockPos pos) {
        for (int depth = 1; depth <= 3; depth++) {
            var below = pos.below(depth);
            // A hole deeper than the crew has seen is left for the cell above to reveal.
            if (!sight.known(below)) return;
            var s = level.getBlockState(below);
            if (s.isFaceSturdy(level, below, Direction.UP) || !s.canBeReplaced() && s.getFluidState().isEmpty()) return;
            // Nobody goes down into a pit to fill it from its bottom, and from the rim it is out of reach. A lid carries the floor.
            if (depth > 1 && !footing.contains(below) && overPit(below)) return;
            if (fillTries.getOrDefault(below, 0) >= tries(below)) continue;
            if (footing.add(below.immutable())) fills.addFirst(below.immutable());
        }
    }

    private boolean overPit(BlockPos at) {
        while (passable(at.below()) && at.getY() > origin.getY() - 8) at = at.below();
        return pits.pit(at, level.getServer().getTickCount());
    }

    /** The bottom of a deep hole is out of reach from the edge. A lid on top is enough. */
    private int tries(BlockPos fill) { return fill.getY() < origin.getY() - 1 ? 1 : FILL_TRIES; }

    private void markDone(int t) {
        if (done.get(t)) return;
        boolean paid = paidHere.get(t);
        if (!paid) prefilled++;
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
            blocker = null;
        }
        while (frontier < n && done.get(plan.order[frontier])) frontier++;
        if (frontier == n) finalSnowChecks = plan.indoorAir.length;
        if (paid && confirmed - lastRecord >= RECORD_EVERY) record(false);
    }

    /** A block somebody took out on the way out of a hole. A finished one is placed again and earth under the floor is
     * filled again, by whoever comes past next. */
    private void takenOut(BlockPos pos) {
        scaffold.remove(pos);
        outstanding.remove(pos);
        int t = targetAt(pos);
        if (t >= 0 && done.get(t)) {
            var target = plan.targets.get(t);
            done.clear(t);
            if (paidHere.get(t)) confirmed--;
            else prefilled--;
            paidHere.clear(t);
            if (plan.stage[t] < SchematicOrder.CLOSING) openWork++;
            remaining.merge(target.item(), target.units(), Integer::sum);
            for (int d : dependents[t]) missing[d]++;
            frontier = 0;
            while (frontier < n && done.get(plan.order[frontier])) frontier++;
            lastRecord = Math.min(lastRecord, confirmed);
        }
        var floor = pos.atY(origin.getY());
        int above = pos.getY() < origin.getY() ? targetAt(floor) : -1;
        if (above >= 0 && !done.get(above) && plan.targets.get(above).mode() != Mode.BUCKET) foundation(floor);
    }

    /**
     * What a builder may spend on the way out of a hole on its own site. A block left under the floor stays there as
     * ground. One that stands in the plan comes down again with the other temporary blocks. A second try may use
     * what the plan needs, and open finished work that the crew then closes again.
     */
    private final class WayOut implements HoleExit.Rules {
        /** After eight seconds of digging round under the own floor a tile of it is the cheaper way. It is laid again. */
        private static final int PATIENCE = 160;

        private final EntityPlayerMPFake body;
        private final Map<String, Integer> held;
        private final boolean again;
        private final int since = level.getServer().getTickCount();

        WayOut(EntityPlayerMPFake p, boolean again) {
            body = p;
            held = SchematicSupply.held(p);
            this.again = again;
        }

        private boolean anything() { return again || level.getServer().getTickCount() - since > PATIENCE; }

        private boolean free(BlockPos pos) {
            return !claimedFix.contains(pos) && !tasks.claims().inYard(pos, SchematicBuild.this)
                    && (area().contains(Vec3.atCenterOf(pos)) || !tasks.claims().building(pos))
                    && members.stream().noneMatch(m -> m.pillarTop != null && m.pillarTop.getX() == pos.getX()
                    && m.pillarTop.getZ() == pos.getZ() && m.pillarTop.getY() > pos.getY());
        }

        @Override public boolean mayCut(EntityPlayerMPFake p, BlockPos pos, BlockState state) {
            if (!free(pos)) return false;
            if (scaffold.contains(pos) || outstanding.contains(pos)) return !benches.contains(pos);
            return finished(pos) ? anything() : HoleSight.natural(p, pos, state);
        }

        @Override public boolean mayPlace(EntityPlayerMPFake p, BlockPos pos) {
            return free(pos) && !finished(pos) && !outstanding.contains(pos) && !scaffold.contains(pos);
        }

        @Override public boolean maySpend(ItemStack stack) {
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            return (SCAFFOLD.contains(id) || stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS))
                    && (anything() || body.getInventory().countItem(stack.getItem())
                    // What was cut on the way does not belong to the plan.
                    > Math.min(held.getOrDefault(id, 0), Math.max(0, remaining.getOrDefault(id, 0))));
        }

        @Override public void cut(BlockPos pos, BlockState was) { takenOut(pos); }

        @Override public void placed(BlockPos pos) {
            if (pos.getY() < origin.getY()) {
                if (footing.remove(pos)) fills.remove(pos);
                return;
            }
            scaffold.add(pos.immutable());
            if (!SCAFFOLD.contains(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath())) timberSteps.add(pos.immutable());
        }
    }

    private void record(boolean last) {
        lastRecord = confirmed;
        var previous = archive.resume(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ());
        if (!scannedAll && previous != null) {
            archive.record(previous.running(!paused));
            return;
        }
        var temps = new ArrayList<List<Integer>>();
        for (var p : outstanding)
            temps.add(benches.contains(p) ? List.of(p.getX(), p.getY(), p.getZ(), 1) : List.of(p.getX(), p.getY(), p.getZ()));
        for (var p : scaffold) temps.add(List.of(p.getX(), p.getY(), p.getZ()));
        boolean complete = last && done.cardinality() == n && temps.isEmpty();
        try {
            archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name.length() > 64 ? plan.name.substring(0, 64)
                    : plan.name, origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length(), n,
                    SchematicArchive.encode(done), temps.size() > 8192 ? temps.subList(0, 8192) : temps, complete, !complete && !paused));
        } catch (RuntimeException full) {
            Olympus.LOG.warn("event=schematic_receipt_failed name={} reason={}", plan.name, full.getMessage());
        }
    }

    // An upright log hanging under a solid ceiling needs the underside of
    // the cap. Keep the opening below clear for a real upward click.
    private boolean hangingLog(int t) {
        var target = plan.targets.get(t);
        if (target.y() < 2 || !(target.item().endsWith("_log") || target.item().endsWith("_stem"))
                || plan.state(target).getOptionalValue(BlockStateProperties.AXIS).orElse(null) != Direction.Axis.Y) return false;
        var pos = at(target);
        int above = targetAt(pos.above());
        int below = targetAt(pos.below());
        if (above < 0 || above == t || plan.stage[above] != SchematicOrder.SOLID || missing[above] > 0
                || (below >= 0 ? !plan.targets.get(below).item().equals("glass") : targetAt(pos.below(2)) >= 0)) return false;
        var cap = plan.targets.get(above);
        return cap.mode() == Mode.PLACE && plan.state(cap).isCollisionShapeFullBlock(level, pos.above())
                && (done.get(above) || permanentFace(pos.above()));
    }

    private boolean ready(int t, int now) {
        if (done.get(t) || busy.get(t) || missing[t] > 0) return false;
        // Serialize the two placements so the second worker predicts against a real first half.
        if (!plan.chestPairs.isEmpty()) {
            var half = plan.chestPairs.get(plan.targets.get(t).cell());
            if (half != null && busy.get(cellTarget[half.mate()])) return false;
        }
        var table = carpetAfterTable.get(t);
        if (table != null && !done.get(table)) return false;
        if (plan.stage[t] >= SchematicOrder.CLOSING && openWork > 0) return false;
        // One repeated miss needn't hold a whole column, but a roof cap would seal the last
        // click face of its unfinished ridge block. Leave the top open until that block is paid.
        int below = beneath[t];
        if (below >= 0 && !done.get(below) && !hangingLog(below) && !hangingLog(t)) {
            // Walking over an unfinished plinth can cause six temporary misses.
            // A solid floor would then permanently seal the only click face.
            // Keep the exception for garden growth and supports built from above.
            if (plan.stage[below] == SchematicOrder.FOUNDATION && plan.stage[t] == SchematicOrder.SOLID
                    && plan.deps[below].length == 0 && !plan.targets.get(below).item().equals("grass_block")) return false;
            var state = plan.state(plan.targets.get(t));
            if (tries[below] < 6 || state.hasProperty(BlockStateProperties.SLAB_TYPE)
                    && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM) return false;
        }
        if (parked.get(t)) {
            if (now < parkedUntil[t]) return false;
            parked.clear(t);
        }
        var target = plan.targets.get(t);
        var pos = at(target);
        if (hangingLog(t) && !finished(pos.above())) return false;
        if (target.item().equals("glass")) {
            int beam = targetAt(pos.above());
            if (beam >= 0 && !done.get(beam) && hangingLog(beam)) return false;
        }
        if (scaffold.contains(pos) || claimedFix.contains(pos) || target.y() == 0 && footing.contains(pos.below())) return false;
        // select() installs temporary supports before claiming the target itself.
        // Requiring them here would make the first support impossible to select.
        return !closesExit(t, pos);
    }

    /** Leave the last head-height opening beside a worker occupying unfinished work.
     * A single step onto a foundation is enough, as is stepping down off a table
     * before the next roof slab goes in. Only consider observed neighboring cells. */
    private boolean closesExit(int t, BlockPos pos) {
        if (plan.stage[t] != SchematicOrder.SOLID && plan.stage[t] != SchematicOrder.SHAPED) return false;
        workers: for (var member : members) {
            var p = member.body;
            if (p == null || member.ended || p.getBlockY() + 1 != pos.getY()
                    || Math.abs(p.getBlockX() - pos.getX()) + Math.abs(p.getBlockZ() - pos.getZ()) != 1
                    || !p.onGround() || !p.isAlive() || p.level() != level) continue;
            var feet = p.blockPosition();
            var head = feet.above();
            if (!unbuilt(feet) && !unbuilt(head)) continue;
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = head.relative(side);
                if (next.equals(pos) || !passable(next)) continue;
                if (passable(next.below()) || passable(head.above()) && passable(next.above())) continue workers;
            }
            return true;
        }
        return false;
    }

    /** A gap the plan leaves in the outer wall, where a body goes in and out. */
    private boolean doorway(BlockPos cell) {
        int x = cell.getX() - origin.getX(), y = cell.getY() - origin.getY(), z = cell.getZ() - origin.getZ();
        return (y == 1 || y == 2) && x >= 0 && z >= 0 && x < plan.width() && z < plan.length()
                && (x == 0 || z == 0 || x == plan.width() - 1 || z == plan.length() - 1) && targetAt(cell) < 0;
    }

    /** Somebody this block would shut in: a teammate, a visitor or the builder. A body on its own column comes down
     * the way it went up. A door is no wall. Those close last, when everybody has left. */
    private Player shutsIn(EntityPlayerMPFake p, BlockPos pos, BlockState want) {
        if (want.getCollisionShape(level, pos).isEmpty() || want.getBlock() instanceof DoorBlock) return null;
        int now = level.getServer().getTickCount();
        // Somebody on the way up beside it needs the room for the head.
        for (var m : members) if (m.body != null && m.body != p && !m.ended && m.climb != null && m.child == m.climb
                && now - m.climbBegan < CLIMB_ROOM && pos.getY() >= m.body.getBlockY() && pos.getY() <= m.body.getBlockY() + 4
                && Math.abs(pos.getX() - m.body.getBlockX()) + Math.abs(pos.getZ() - m.body.getBlockZ()) <= 2) return m.body;
        return pits.shutsIn(p, pos, now, other -> members.stream().anyMatch(m -> m.body == other
                && (m.pillarTop != null || m.child instanceof SchematicPillar)));
    }

    private void park(int t, int ticks, String reason) {
        busy.clear(t);
        parked.set(t);
        parkedUntil[t] = level.getServer().getTickCount() + ticks;
        if (reason != null) blocker = reason;
    }

    /** Pauses after a miss keep a crew at the work it can do. With everybody waiting they only hold up the last blocks. */
    private void retryAll(int now) {
        if (now < nextRetry || frontier >= n || members.stream().anyMatch(m -> m.body != null && !m.ended
                && !relieved.contains(m.agent.alias()) && (m.job != null || m.child != null || m.idle < 60))) return;
        nextRetry = now + RETRY_ALL;
        for (int t = parked.nextSetBit(0); t >= 0; t = parked.nextSetBit(t + 1)) parkedUntil[t] = Math.min(parkedUntil[t], now);
        for (var m : members) {
            m.avoid.clear();
            m.shunned.clear();
        }
    }

    /** One cooldown per unavailable item avoids walking the entire plan for every shortage. */
    private void parkItem(String item, int ticks) {
        supplyRetry.put(item, level.getServer().getTickCount() + ticks);
        var next = "waiting to retry sourcing " + item + " x" + remaining.getOrDefault(item, 1);
        if (!next.equals(blocker)) Olympus.LOG.info("event=schematic_blocked name={} reason=\"{}\"", plan.name, next);
        blocker = next;
    }

    // ---- Jobs ----

    private enum Kind { PLACE, CLEAR, FILL, TEMP, REMOVE, SWEEP, REGLAZE }
    private record Job(Kind kind, int target, int temp, BlockPos pos, BlockState want, String item) {}

    /** A builder inside a room can see a column the rest of the crew cannot get to from the yard. */
    private boolean canRemoveNow(Worker worker, BlockPos pos, int now) {
        var p = worker.body;
        if (p == null || worker.ended || relieved.contains(worker.agent.alias()) || worker.pillarTop != null
                || worker.avoid.getOrDefault(pos, 0) > now || !p.isAlive() || !p.onGround()
                || p.blockPosition().below().equals(pos) || p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))
                > SchematicPlace.REACH * SchematicPlace.REACH) return false;
        return Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos);
    }

    private static int reserveMargin(String item, int crew) {
        return crew < 6 ? crew : SchematicMaterials.kiln(item) ? 0 : 2;
    }

    private Job select(Worker worker, EntityPlayerMPFake p) {
        if (!scannedAll) return null;
        int now = level.getServer().getTickCount();
        var here = p.blockPosition();
        // Older builds may have sealed both ends of an upright beam. Open
        // only our verified plain glass, then pay for its replacement.
        for (var window : sealedWindows) {
            if (worker.pillarTop != null || claimedFix.contains(window) || worker.avoids(window, now)
                    || !canRemoveNow(worker, window, now) && members.stream().anyMatch(m ->
                    m != worker && m.job == null && m.child == null && canRemoveNow(m, window, now))) continue;
            int beam = targetAt(window.above());
            if (!busy.get(beam) && !done.get(beam) && finished(window) && finished(window.above(2))
                    && level.getBlockState(window).is(Blocks.GLASS)) {
                claimedFix.add(window);
                return new Job(Kind.REGLAZE, beam, -1, window, null, null);
            }
        }
        if (!indoorSnow.isEmpty() && worker.pillarTop == null && p.onGround()) {
            BlockPos nearest = null;
            double best = frontier < n ? SchematicPlace.REACH * SchematicPlace.REACH : Double.MAX_VALUE;
            int checked = 0;
            for (var snow : indoorSnow) {
                if (++checked > 96) break;
                double distance = p.getEyePosition().distanceToSqr(Vec3.atBottomCenterOf(snow));
                if (distance >= best || claimedFix.contains(snow) || worker.avoids(snow, now)) continue;
                if (frontier < n && !Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(snow).add(0, .06, 0)), snow)) continue;
                nearest = snow;
                best = distance;
            }
            if (nearest != null) {
                claimedFix.add(nearest);
                return new Job(Kind.SWEEP, -1, -1, nearest, null, null);
            }
        }
        // Clear the site top down, nearest first within the highest open layer.
        if (!obstructions.isEmpty()) {
            BlockPos best = treetop(worker, here, now);
            double score = Double.MAX_VALUE;
            int checked = 0;
            int top = obstructions.getFirst().getY();
            if (best == null) for (var pos : obstructions) {
                if (pos.getY() < top - 1 || checked++ > 256) break;
                // One this worker could not reach, for example from inside before it has seen the yard, waits
                // for a teammate or for later. Plan work goes on meanwhile.
                int target = targetAt(pos);
                if (target >= 0 && busy.get(target) || claimedFix.contains(pos) || scaffold.contains(pos)
                        || worker.avoids(pos, now)) continue;
                double s = pos.distSqr(here);
                if (s < score) { score = s; best = pos; }
            }
            if (best != null) {
                obstructions.remove(best);
                int target = targetAt(best);
                if (level.getBlockState(best).isAir() || target >= 0 && done.get(target)) {
                    outstanding.remove(best);
                    timber.remove(best);
                    return null;
                }
                claimedFix.add(best);
                return new Job(Kind.CLEAR, -1, -1, best, null, null);
            }
            // Another worker clearing the last obstruction doesn't own the entire site.
            // ready() excludes that worker's cell.
        }
        var held = SchematicSupply.held(p);
        // One worker can fetch a footing while others build on sound ground.
        // Never cap an open hole or ask a second worker to fetch the same dirt. A long foundation keeps more hands busy.
        if (!fills.isEmpty() && (held.containsKey("dirt") || members.stream().filter(m -> m != worker
                && (m.job != null && m.job.kind() == Kind.FILL || !m.ended && !m.stuck() && m.body != null && holds(m.body, "dirt")))
                .count() <= fills.size() / SOIL)) {
            var nearest = fills.stream().filter(pos -> !claimedFix.contains(pos) && !footing.contains(pos.below())
                    && !worker.avoids(pos, now))
                    .min(Comparator.comparingDouble(pos -> pos.distSqr(here))).orElse(null);
            if (nearest != null) {
                fills.remove(nearest);
                claimedFix.add(nearest);
                String soil = bankMaterial(nearest,held);
                var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(soil));
                return new Job(Kind.FILL, -1, -1, nearest, block.defaultBlockState(), soil);
            }
        }
        // Leave entrances open until the crew has dismantled its columns. Otherwise a worker
        // outside can repeatedly claim an inside cut after the door has closed behind a teammate.
        if (frontier >= n || openWork == 0 && !scaffold.isEmpty()) {
            if (worker.pillarTop != null) return null; // Descend our own column first.
            if (frontier >= n) {
                if (!cleanup && members.stream().allMatch(m -> m == worker || m.job == null)) cleanup = true;
                if (!cleanup) return null;
                // The steps up to the door last. The scaffold in the house is reached over them.
                boolean more = !scaffold.isEmpty() || outstanding.stream().anyMatch(pos -> !doorstep(pos));
                for (var pos : outstanding) if (!claimedFix.contains(pos) && fixWait.getOrDefault(pos, 0) <= now
                        && !worker.avoids(pos, now) && !(more && doorstep(pos))) {
                    claimedFix.add(pos);
                    return new Job(Kind.REMOVE, -1, -1, pos, null, null);
                }
            }
            // Pillars a worker walked away from. A pillar someone still stands on comes down with them.
            BlockPos highest = null;
            boolean direct = false;
            for (var pos : scaffold) {
                if (claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoids(pos, now)
                        || members.stream().anyMatch(m -> m.pillarTop != null
                        && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ()
                        || m.body != null && pos.equals(m.body.blockPosition().below()))) continue;
                boolean reach = canRemoveNow(worker, pos, now);
                if (!reach && (direct || members.stream().anyMatch(m -> m != worker && canRemoveNow(m, pos, now))))
                    continue;
                if (highest == null || reach && !direct || pos.getY() > highest.getY()) {
                    highest = pos;
                    direct = reach;
                }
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
                    || worker.avoids(pos, now)
                    || pos.distSqr(here) > 100) continue;
            claimedFix.add(pos);
            return new Job(Kind.REMOVE, -1, -1, pos, null, null);
        }
        BlockPos orphan = null;
        for (var pos : scaffold) {
            if (claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoids(pos, now)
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
        int funded = 0, unfunded = 0;
        boolean sow = !held.containsKey("grass_block") && StudioHarvest.silk(p) < 0;
        int strip = Math.max(1, Math.ceilDiv(plan.width(), members.size()));
        int lane = members.indexOf(worker);
        var reserved = new HashMap<String, Integer>();
        int bestPriority = -1;
        boolean portalKit = held.containsKey("diamond_pickaxe") || held.containsKey("netherite_pickaxe")
                || held.getOrDefault("diamond", 0) >= 3 || held.getOrDefault("obsidian", 0) >= PortalFrame.OBSIDIAN;
        var possible = new HashMap<String, Boolean>();
        candidates: for (int k = frontier, open = 0; k < n && open < window && funded < 96; k++) {
            int t = plan.order[k];
            if (done.get(t) || parked.get(t) && now < parkedUntil[t]) continue;
            var target = plan.targets.get(t);
            boolean craft = possible.computeIfAbsent(target.item(), key -> SchematicSupply.readyCraft(key, held));
            if (!craft && supplyRetry.getOrDefault(target.item(), 0) > now && !funded(p, held, target.item())) continue;
            open++;
            if (!ready(t, now)) continue;
            var pos = at(target);
            if (worker.avoids(pos, now)) continue;
            var supports = tempsFor.get(t);
            if (supports != null && !permanentFace(pos)) for (int index : supports) {
                var temp = plan.temps.get(index);
                if (tempPlaced.get(index)) continue;
                var face = origin.offset(temp.x(), temp.y(), temp.z());
                if (claimedFix.contains(face) || worker.avoids(face, now)) continue candidates;
                break;
            }
            String next = target.item();
            boolean lawn = next.equals("grass_block") && sow;
            if (lawn) {
                if (sight.known(pos) && level.getBlockState(pos).is(Blocks.DIRT)) {
                    park(t, 400, null);
                    continue;
                }
                next = "dirt";
            }
            if (target.mode() == Mode.POT && sight.known(pos) && level.getBlockState(pos).is(Blocks.FLOWER_POT))
                next = plan.entry(target).extra();
            final String needed = next;
            boolean stocked = funded(p, held, needed);
            // Don't spend the shift repeatedly climbing to the same failed upper
            // course while a lower wall can be built by fetching its ingredients.
            boolean accessible = target.y() < SchematicOrder.BAND || tries[t] == 0 || worker.pillarTop != null;
            boolean nether = needed.contains("blackstone") || needed.startsWith("crimson_") || needed.contains("quartz");
            boolean steel = needed.equals("iron_chain") || needed.equals("lantern") || StudioHarvest.sheared(needed);
            boolean equipped = nether && portalKit || steel && (held.containsKey("shears") && StudioHarvest.sheared(needed)
                    || held.getOrDefault("raw_iron", 0) + held.getOrDefault("iron_ingot", 0) >= 2);
            boolean heat = SchematicMaterials.heatable(needed, 8, held) > 0;
            int priority = !accessible ? 0 : stocked ? 3 : craft && needed.equals(target.item()) ? 2 : equipped || heat ? 1 : 0;
            if (priority < bestPriority || !stocked && !craft && !equipped && ++unfunded > 96) continue;
            if (stocked && !lawn) funded++;
            if (members.stream().anyMatch(m -> m != worker && m.job != null && m.job.pos().distManhattan(pos) <= 1)) continue;
            // Work outwards from this worker. Rank and lane only break near ties.
            // Dependencies, doors and unsupported upper courses still have hard gates.
            double s = Math.sqrt(pos.distSqr(here)) + 0.5 * Math.max(0, pos.getY() - here.getY() - 2)
                    + Math.min(0.5, (k - frontier) * 0.001);
            // The lawn can cover hundreds of early cells. Leave room for the structure
            // in both the candidate budget and the workers' immediate choices.
            if (lawn) s += 20;
            if (members.size() > 1 && target.x() / strip != lane) s += 0.25;
            // Once on a pillar, use the material in hand while the neighboring course is within reach.
            // Dismantling and rebuilding the column for each click burns through the pickaxe.
            if (worker.pillarTop != null && held.getOrDefault(needed, 0) > 0
                    && p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) < SchematicPlace.REACH * SchematicPlace.REACH)
                s -= 2;
            if (!stocked) {
                if (worker.shunned.getOrDefault(needed, 0) > now) continue;
                // Reserve quantities, not entire materials. One remote block should
                // never suppress crafting hundreds of stairs from stone at the site.
                int stock = reserved.computeIfAbsent(needed, worker::crewHas);
                if (stock >= remaining.getOrDefault(needed, 1) || !craft && stock > 0
                        && remaining.getOrDefault(needed,1) - stock <= reserveMargin(needed,members.size())) continue;
                s += 12;
            }
            if (tries[t] > 0) s += Math.min(8, 2 * tries[t]);
            // Always prefer work that can begin out of this builder's own pack,
            // even if another course of the same floor starts with 96 missing blocks.
            if (priority > bestPriority || s < score) { score = s; best = t; bestPriority = priority; }
        }
        if (best < 0) {
            if (blocker == null && parked.cardinality() == 0 && members.stream().allMatch(m -> m == worker || m.job == null))
                blocker = "waiting for supports";
            return null;
        }
        var temps = tempsFor.get(best);
        if (temps != null && permanentFace(at(plan.targets.get(best)))) temps = null;
        if (temps != null) for (int k : temps) if (!tempPlaced.get(k)) {
            var temp = plan.temps.get(k);
            var pos = origin.offset(temp.x(), temp.y(), temp.z());
            if (claimedFix.contains(pos)) return null;
            claimedFix.add(pos);
            return new Job(Kind.TEMP, best, k, pos, Blocks.DIRT.defaultBlockState(), "dirt");
        }
        busy.set(best);
        var target = plan.targets.get(best);
        if (target.item().equals("grass_block") && sow)
            return new Job(Kind.PLACE, best, -1, at(target), Blocks.DIRT.defaultBlockState(), "dirt");
        return new Job(Kind.PLACE, best, -1, at(target), want(target), target.item());
    }

    private boolean permanentFace(BlockPos pos) {
        for (var direction : Direction.values()) {
            var support = pos.relative(direction);
            if (finished(support) && sight.known(support)
                    && level.getBlockState(support).isCollisionShapeFullBlock(level, support)) return true;
        }
        return false;
    }

    private void release(Job job) {
        if (job == null) return;
        if (job.target() >= 0 && job.kind() == Kind.PLACE) busy.clear(job.target());
        if (job.kind() != Kind.PLACE) claimedFix.remove(job.pos());
        if (job.kind() == Kind.FILL) fills.addLast(job.pos());
        if (job.kind() == Kind.CLEAR) obstructions.addLast(job.pos());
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
        // From a gully beside the plot the way is found by whoever stands in it. Nobody else looks for one down there.
        int low = Math.min(origin.getY() - 3, Math.min(from.getY(), to.getY()) - 1);
        return SchematicRoute.find(ground(), cell(from), standing, cell(to), cell(origin.offset(-MARGIN, 0, -MARGIN).atY(low)),
                cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)), limit);
    }

    /** Footing from collision shapes. Liquids, ice, fences, walls and other tall shapes are not footing. */
    private SchematicRoute.Ground ground() {
        return new SchematicRoute.Ground() {
            private boolean known(BlockPos pos) {
                return sight.known(pos) && level.isLoaded(pos) && level.getWorldBorder().isWithinBounds(pos)
                        && !Protection.blocked(level, pos);
            }

            /** Behind a door or a gate there may be anything. It is no wall. */
            @Override public boolean known(SchematicRoute.Cell c) {
                var pos = new BlockPos(c.x(), c.y(), c.z());
                if (!known(pos)) return false;
                var state = level.getBlockState(pos);
                return !state.is(BlockTags.WOODEN_DOORS) && !state.is(BlockTags.FENCE_GATES);
            }

            @Override public boolean clear(SchematicRoute.Cell c) {
                var pos = new BlockPos(c.x(), c.y(), c.z());
                if (!known(pos)) return false;
                var state = level.getBlockState(pos);
                return !hazard(state) && state.getCollisionShape(level, pos).isEmpty();
            }

            @Override public boolean plannedRung(SchematicRoute.Cell c) {
                int t = targetAt(new BlockPos(c.x(), c.y(), c.z()));
                return t >= 0 && plan.state(plan.targets.get(t)).is(Blocks.LADDER);
            }

            @Override public SchematicRoute.Facing rung(SchematicRoute.Cell c) {
                var pos = new BlockPos(c.x(), c.y(), c.z());
                int t = targetAt(pos);
                if (t < 0 || !done.get(t) || !plan.state(plan.targets.get(t)).is(Blocks.LADDER)
                        || !known(pos)) return null;
                var state = level.getBlockState(pos);
                if (state != plan.state(plan.targets.get(t)) || !state.getFluidState().isEmpty()) return null;
                var facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
                var wall = pos.relative(facing.getOpposite());
                if (!known(wall)) return null;
                var backing = level.getBlockState(wall);
                if (hazard(backing) || !backing.isFaceSturdy(level, wall, facing)) return null;
                return new SchematicRoute.Facing(facing.getStepX(), facing.getStepZ());
            }

            @Override public boolean floor(SchematicRoute.Cell feet) {
                var below = new BlockPos(feet.x(), feet.y() - 1, feet.z());
                if (!known(below)) return false;
                var support = level.getBlockState(below);
                return !hazard(support) && support.isFaceSturdy(level, below, Direction.UP);
            }

            @Override public double stand(SchematicRoute.Cell c) {
                var feet = new BlockPos(c.x(), c.y(), c.z());
                if (!known(feet)) return Double.NaN;
                var state = level.getBlockState(feet);
                if (hazard(state)) return Double.NaN;
                var shape = state.getCollisionShape(level, feet);
                double base;
                if (shape.isEmpty()) {
                    var below = feet.below();
                    if (!known(below)) return Double.NaN;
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
                    // A mattress is 9/16 high, a normal step. A worker can finish placing the
                    // bed while standing at its head and must be able to cross the foot to leave.
                    boolean bed = state.is(net.minecraft.tags.BlockTags.BEDS) && top == 9.0 / 16;
                    if (!bed && (!(top <= 0.55 || top >= 0.8 && top <= 0.99) || shape.min(Direction.Axis.Y) > 0.01))
                        return Double.NaN;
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

    /** A pillar can turn the finished lawn, path or farmland under it back into dirt. */
    private boolean coversGarden(BlockPos base) {
        int t = targetAt(base.below());
        if (t < 0) return false;
        var state = plan.state(plan.targets.get(t));
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT_PATH) || state.is(Blocks.FARMLAND);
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

    /** Filled up a hole under a floor, or earth in a hole in front of the door. It stays there as ground. */
    private boolean buried(BlockPos pos) {
        var state = level.getBlockState(pos);
        if (pos.getY() >= origin.getY() || state.isAir()) return false;
        int t = targetAt(pos.atY(origin.getY()));
        if (t >= 0) return plan.targets.get(t).mode() != Mode.BUCKET;
        return state.is(Blocks.DIRT) && outstanding.contains(pos) && away(pos) > 0;
    }

    /** Below the floor and beside the house: a step over a ditch. */
    private boolean doorstep(BlockPos pos) { return pos.getY() < origin.getY() && away(pos) > 0; }

    /** What the finished house has here: a block, nothing, or the ground as it is. */
    private Boolean planned(BlockPos pos) {
        int t = targetAt(pos);
        if (t >= 0) {
            var state = plan.state(plan.targets.get(t));
            return !(state.getBlock() instanceof DoorBlock) && !state.is(BlockTags.FENCE_GATES) && !state.getCollisionShape(level, pos).isEmpty();
        }
        if (pos.getY() >= origin.getY() && away(pos) == 0 && pos.getY() < origin.getY() + plan.height()) return false;
        if (footing.contains(pos)) return true;
        return (outstanding.contains(pos) || scaffold.contains(pos)) && !buried(pos) ? false : null;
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
        if (!inSite(feet) || !Protection.permits(p, feet) || !Protection.canWalk(p, feet.above())) return false;
        return !Double.isNaN(ground().stand(cell(feet))) && !suspendedSill(feet);
    }

    /** A top slab can be valid footing while still being an isolated window sill. Don't finish a
     * walk or start a pillar on one which the planned shutters and glazing will cut off from the room. */
    private boolean suspendedSill(BlockPos feet) {
        if (feet.getY() - origin.getY() < 4) return false;
        int t = targetAt(feet.below());
        if (t < 0 || targetAt(feet.below(2)) >= 0) return false;
        var floor = plan.state(plan.targets.get(t));
        if (!floor.hasProperty(BlockStateProperties.SLAB_TYPE)
                || floor.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.TOP) return false;
        int exits = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = feet.relative(side);
            if (targetAt(next.below()) < 0 || targetAt(next) >= 0 || targetAt(next.above()) >= 0) continue;
            if (targetAt(next.below(2)) >= 0 || ++exits >= 2) return false;
        }
        return true;
    }

    private List<BlockPos> stances(EntityPlayerMPFake p, BlockPos target) {
        var out = new ArrayList<BlockPos>();
        var here = p.blockPosition();
        // A side face high overhead can be reached from the floor. A worker
        // already up on a roof can also look down over the edge. The usual
        // eye ray and vanilla state prediction still decide actual reach.
        int t = targetAt(target);
        for (int dy : new int[]{-1, 0, -2, 1, -3, -4, -5, 2})
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                if (dx * dx + dz * dz > (dy == -5 ? 9 : dy == 2 ? 13 : 18)) continue;
                var feet = target.offset(dx, dy, dz);
                if ((dx == 0 && dz == 0 && dy >= -1)) continue;
                // A head inside unbuilt work gets boxed in as that layer closes around it, for example on a
                // table under a slab roof. Feet in unbuilt work are fine. That cell is left for last.
                if (standable(p, feet) && !unbuilt(feet.above())) out.add(feet);
            }
        // A door or gate is placed from outside when possible, so the worker is not left in the room it closes.
        boolean closing = t >= 0 && plan.stage[t] == SchematicOrder.CLOSING;
        out.sort(Comparator.comparingDouble(f -> {
            double h = Math.sqrt(Math.pow(f.getX() - target.getX(), 2) + Math.pow(f.getZ() - target.getZ(), 2));
            int lx = f.getX() - origin.getX(), lz = f.getZ() - origin.getZ();
            boolean within = lx >= 0 && lz >= 0 && lx < plan.width() && lz < plan.length();
            return Math.abs(h - 2.0) * 0.5 + Math.abs(f.getY() - target.getY() + 1) * 0.4 + Math.sqrt(f.distSqr(here))
                    + (closing && within ? 4 : 0);
        }));
        return out;
    }

    /** A free column beside the target where a worker can pillar up. Returns {base, top}. */
    private List<BlockPos[]> columns(EntityPlayerMPFake p, BlockPos target) {
        return columns(p, target, false);
    }

    private List<BlockPos[]> columns(EntityPlayerMPFake p, BlockPos target, boolean perimeter) {
        var out = new ArrayList<BlockPos[]>();
        // Up to four blocks out, so an edge pillar can reach the middle of a small roof over the eaves.
        int extent = perimeter ? 8 : 4;
        for (int dx = -extent; dx <= extent; dx++) for (int dz = -extent; dz <= extent; dz++) {
            if (perimeter) {
                // The ridge can be out of reach of every yard pillar. Look
                // for a boarding point along an eave, never a longer click.
                if (Math.min(Math.abs(dx), Math.abs(dz)) > 1 || Math.max(Math.abs(dx), Math.abs(dz)) <= 4) continue;
            } else if (dx == 0 && dz == 0 || dx * dx + dz * dz > 18) continue;
            for (int dy : perimeter ? new int[]{-1, -2, 0, 1, -3, -4} : new int[]{-1, -2, 0, 1, -3, -4, -5}) {
                if (!perimeter && dy <= -4 && dx * dx + dz * dz > (dy == -5 ? 9 : 13)) continue;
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
                if (base == null || base.equals(top) || rise > 1 || rise < -3 || coversGarden(base) || !standable(p, base)) continue;
                boolean clear = true;
                for (var c = base; c.getY() < top.getY(); c = c.above()) {
                    if (!SchematicPillar.replaceable(level.getBlockState(c))) { clear = false; break; }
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
        // Building a tower right at the limit of reach often buys a single
        // click. Keep room in the reach radius for the adjacent wall cells.
        out.sort(Comparator.comparingDouble(c -> {
            int dx = c[0].getX() - target.getX(), dz = c[0].getZ() - target.getZ();
            double lateral = Math.sqrt(dx * dx + dz * dz);
            return (c[1].getY() - c[0].getY()) * 2 + Math.sqrt(c[0].distSqr(here)) * 0.3
                    + (perimeter ? 0 : Math.max(0, lateral - 1.5) * 1.5);
        }));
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
            if (s.is(key) && (s.getComponentsPatch().isEmpty() || usableGardenTool(s))) return i;
        }
        return -1;
    }

    private static boolean usableGardenTool(ItemStack stack) {
        return (stack.is(ItemTags.HOES) || stack.is(ItemTags.SHOVELS))
                && FieldTools.ordinary(stack) && stack.getMaxDamage() - stack.getDamageValue() > 1;
    }

    private String scaffoldFor(EntityPlayerMPFake p, Map<String, Integer> held, int height) {
        return scaffoldFor(p, held, height, 0);
    }

    private String scaffoldFor(EntityPlayerMPFake p, Map<String, Integer> held, int height, int existing) {
        for (String id : SCAFFOLD) {
            if (held.getOrDefault(id, 0) - Math.max(0, remaining.getOrDefault(id, 0)) < height) continue;
            if (id.equals("dirt")) return id;
            // Do not build a pillar its owner has no means of taking down.
            var state = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)).defaultBlockState();
            int slot = SchematicBreak.tool(p, state);
            if (slot < 0) continue;
            var tool = p.getInventory().getItem(slot);
            if (tool.isCorrectToolForDrops(state) && tool.getMaxDamage() - tool.getDamageValue() > height + existing) return id;
        }
        return null;
    }

    /** Logs carry a climb to the crown they came from. They go back into the pack on the way down. */
    private static String timberFor(Map<String, Integer> held, int height) {
        return held.entrySet().stream().filter(e -> e.getValue() >= height && e.getKey().endsWith("_log")
                        && TreeRest.wood(BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(e.getKey())).defaultBlockState()))
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private static boolean holds(EntityPlayerMPFake p, String item) { return slot(p, item) >= 0; }

    private static boolean carriesForPlacement(EntityPlayerMPFake p, String item) {
        if (holds(p, item)) return true;
        String raw = SchematicRules.unstripped(item);
        return raw != null && holds(p, raw) && FieldTools.best(p, "axe") >= 0;
    }

    /** Stripping happens after placing. The paid matching wood and an axe are ready to use now. */
    private static boolean funded(EntityPlayerMPFake p, Map<String, Integer> held, String item) {
        if (held.getOrDefault(item, 0) > 0) return true;
        String raw = SchematicRules.unstripped(item);
        return raw != null && held.getOrDefault(raw, 0) > 0 && FieldTools.best(p, "axe") >= 0;
    }

    // ---- Worker ----

    /** Four visible walls at eye height. Do not jump under a ceiling or in fluid. */
    static boolean enclosedStep(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (!p.onGround() || p.isInLiquid() || !SchematicPillar.replaceable(p.level().getBlockState(here))
                || !Protection.permits(p, here)) return false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var wall = here.above().relative(side);
            // A bottom slab over an adjacent lower floor can block the player's head
            // while a ray through the middle of its cell skims over the slab.
            if (!visibleWall(p, wall, 0.25) && !visibleWall(p, wall, 0.75)) return false;
        }
        var above = here.above(2);
        var hit = Sight.ray(p, Vec3.atCenterOf(above), 4, net.minecraft.world.level.ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                && Protection.permits(p, above) && !Place.occupied(p, above);
    }

    private static boolean visibleWall(EntityPlayerMPFake p, BlockPos wall, double height) {
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(wall).add(0, height, 0));
        return hit != null && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                && wall.equals(hit.getBlockPos()) && !p.level().getBlockState(wall).getCollisionShape(p.level(), wall).isEmpty();
    }

    static boolean betweenJobs(Skill skill, EntityPlayerMPFake p) {
        return skill instanceof Worker worker && worker.canLeaveSite(p);
    }

    static void patchGround(Skill skill, Skill fill) {
        var worker = (Worker) skill;
        worker.idle = 0;
        worker.repair = fill;
    }

    private final class Worker implements Skill {
        private boolean canLeaveSite(EntityPlayerMPFake p) {
            return active() && !ended && repair == null && child == null && job == null && pillarTop == null
                    && nextExit == null && !descending && settle <= 0
                    && !scaffold.contains(p.blockPosition().below()) && p.getBlockY() <= origin.getY() + 2;
        }

        private final Agent agent;
        private final boolean volunteer;
        private Job job;
        private Skill child;
        private Skill repair;
        private SchematicPlace.Aim aim, directAim;
        private BlockPos checkedFrom, missedFrom, nextExit;
        private int retryDirect, retryExit, checkedProgress;
        private BlockPos checkedFeet;
        private boolean surveyedFloor, replanned;
        private int nextEdgeSurvey;

        private List<BlockPos> stances;
        private List<BlockPos[]> columns;
        private int cursor, columnCursor, attempts, settle, idle, supplies, missed, clicksLeft, climbs;
        private BlockPos pillarTop, pillarBase, heading;
        private BlockPos failedCutFrom, veil;
        /** Footing up on the structure with a click, but no way up from the ground. Boarded from a pillar. */
        private BlockPos lofty;
        /** Footing where this worker keeps deferring work, for example stranded on a wall top. */
        private BlockPos stuckAt;
        private int stuckDefers, peeks, retryYardAt;
        /** Jobs put off since the last block, wherever this worker went meanwhile. */
        private int fruitless, retryLook, retryPeek;
        private BlockPos lookedFrom;
        private int climbBegan;
        /** Since when this worker has let somebody else climb out first. */
        private int yielded = Integer.MIN_VALUE / 2;
        private int approaches, contributions, descents;
        private int boards;
        /** The pillar being climbed is a lookout over unseen work. Pause on top so the view rays sweep it. */
        private boolean looking;
        private final Map<BlockPos, Integer> unreachable = new HashMap<>();
        /** Removals this worker could not reach, for example from inside a closed room. Teammates take them. */
        private final Map<BlockPos, Integer> avoid = new HashMap<>();
        /** The hole this worker is in and has not got out of yet. */
        private SitePocket.Room trapped;
        private HoleExit climb, timed;
        private int climbWork, climbSince;
        private Skill judged;
        /** Where the present walk began, and how many blocks it has gone since. */
        private BlockPos judgedFrom;
        private Vec3 lastStep;
        private double paced;
        private int climbFailures, retryClimb, partWay;
        /** A block that waits until this worker has stepped out, and how long it waits. */
        private BlockPos wayOut;
        private int wayOutUntil, nextSpared, outBy;
        private int returns, walkFailures;
        private EntityPlayerMPFake body;
        private BlockPos[] pending;
        private String pendingBlock;
        private boolean fetching, descending, triedHere, ended;
        private int asideWait, sourcingDue, scouted, strolls, noSteps, exits, nextStorage, nextHandoff;
        private int nextSupplyCheck, nextOven;
        private int nextFuel, meetUntil, nextCast, nextPlant, nextShare;
        private Worker courier;
        private HandOver incoming;
        private String sourcing;
        /** Items this worker found no source for lately. A teammate holding the inputs takes those targets. */
        private final Map<String, Integer> shunned = new HashMap<>();
        private String reason = "reading the plan";

        Worker(Agent agent, boolean volunteer) { this.agent = agent; this.volunteer = volunteer; }

        /**
         * No footing gives a click that reaches the target state, often a log whose axis needs a side face.
         * Place a temporary support beside it. The face is broken again before that cell's own block,
         * or in cleanup.
         */
        private boolean helper(EntityPlayerMPFake p) {
            int t = job.target();
            if (helpers[t] >= 4 || hangingLog(t)) return false;
            var pos = job.pos();
            var state = plan.state(plan.targets.get(t));
            var order = new ArrayList<Direction>();
            if (state.hasProperty(BlockStateProperties.SLAB_TYPE)
                    && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP) {
                // A tabletop over a full floor needs the upper half of
                // a side face. Clicking the floor makes a bottom slab.
                for (var d : Direction.Plane.HORIZONTAL) order.add(d);
            } else if (state.hasProperty(BlockStateProperties.AXIS)) {
                var axis = state.getValue(BlockStateProperties.AXIS);
                // Keep the sole opening above a vertical floor log clear.
                if (axis == Direction.Axis.Y && pos.getY() == origin.getY()) return false;
                for (var d : Direction.values()) if (d.getAxis() == axis) {
                    // One end of a beam is the click face, the other is the line of sight.
                    // A second worker must not seal the opening while the first face goes in.
                    if (helperOf.getOrDefault(pos.relative(d), -1) == t) return false;
                    order.add(d);
                }
            } else if (plan.targets.get(t).mode() == Mode.PLACE && plan.targets.get(t).y() > 0
                    && state.isCollisionShapeFullBlock(level, pos) && !faced(pos, pos)) {
                // A suspended floor may be ordered after a border that the crew
                // has not sourced yet. Give the first tile a real support below.
                order.add(Direction.DOWN);
                for (var d : Direction.Plane.HORIZONTAL) order.add(d);
            } else return false;
            // The face goes in a cell the plan leaves empty. A temporary block in a planned cell would hold up that
            // cell's own block. A face with nothing to rest on gets a second temporary block beside it first.
            BlockPos cell = null;
            for (var d : order) {
                var c = pos.relative(d);
                if (face(p, c, t) && faced(c, pos)) { cell = c; break; }
            }
            if (cell == null) for (var d : order) {
                var c = pos.relative(d);
                if (!face(p, c, t)) continue;
                for (var e : Direction.values()) {
                    var under = c.relative(e);
                    if (!under.equals(pos) && face(p, under, t) && faced(under, c)) { cell = under; break; }
                }
                if (cell != null) break;
            }
            // Start longer columns at the lowest visible empty cell, one paid
            // block at a time. No surveying or cutting through an unseen wall.
            if (cell == null && order.contains(Direction.DOWN)) {
                for (int depth = 1; depth <= 4; depth++) {
                    var c = pos.below(depth);
                    if (!face(p, c, t)) break;
                    if (faced(c, pos)) { cell = c; break; }
                }
            }
            if (cell != null) {
                helpers[t]++;
                busy.clear(t);
                claimedFix.add(cell.immutable());
                helperOf.put(cell.immutable(), t);
                Olympus.LOG.info("event=schematic_helper agent={} target={} face={}", agent.alias(), pos.toShortString(), cell.toShortString());
                String material = scaffoldFor(p, SchematicSupply.held(p), 1);
                if (material == null) material = "dirt";
                var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(material));
                job = new Job(Kind.TEMP, t, -1, cell.immutable(), block.defaultBlockState(), material);
                aim = null;
                stances = null;
                columns = null;
                cursor = columnCursor = 0;
                triedHere = false;
                return true;
            }
            return false;
        }

        /** There is work inside and no way in from where the crew stands: a door over a ditch, or too high above a hollow.
         * A few paid blocks in front of it let everybody in. They go again when the house is finished. */
        private boolean steps(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            // Whoever laid the first of these steps found no more earth, or was called away. Plan the rest again.
            if (!entry.isEmpty() && members.stream().noneMatch(m -> !m.ended && m.job != null && m.job.kind() == Kind.TEMP
                    && m.job.target() < 0 && m.job.temp() < 0)) entry.clear();
            if (now < retrySteps || pillarTop != null || !p.onGround() || !entry.isEmpty()
                    || job.kind() == Kind.CLEAR && TreeRest.grown(level.getBlockState(job.pos()))) return false;
            retrySteps = now + 100;
            var ground = ground();
            var outside = SiteSteps.area(ground, cell(p.blockPosition()), p.getY(), false, 600);
            var seen = new HashSet<>(outside);
            int looks = 0;
            for (var feet : stances(p, job.pos())) {
                // Pillars and stairs lead to the upper courses.
                if (feet.getY() > origin.getY() + 2 || seen.contains(cell(feet))) continue;
                if (++looks > 4) return false;
                var inside = SiteSteps.area(ground, cell(feet), Double.NaN, true, 200);
                seen.addAll(inside);
                // Never in the doorway itself, or anywhere else inside the walls.
                for (var at : SiteSteps.find(ground, inside, outside, c -> (c.y() < origin.getY() || away(new BlockPos(c.x(), c.y(), c.z())) > 0)
                        && spare(p, new BlockPos(c.x(), c.y(), c.z()))))
                    entry.add(new BlockPos(at.x(), at.y(), at.z()));
                if (entry.isEmpty()) continue;
                Olympus.LOG.info("event=schematic_entry agent={} toward={} blocks={} at={}", agent.alias(), feet.toShortString(),
                        entry.size(), entry.peek().toShortString());
                release(job);
                return nextStep(p);
            }
            if (++noSteps % 5 == 1) Olympus.LOG.info("event=schematic_no_entry agent={} from={} to={} outside={} rooms={} spare={}", agent.alias(),
                    p.blockPosition().toShortString(), job.pos().toShortString(), outside.size(), looks, spare(p, p.blockPosition()));
            return false;
        }

        /** Before the walls go up: can one walk into the finished house and out again? With a ditch before the only door
         * the steps come first, while the crew is still outside with the earth for them. */
        private boolean stepsAhead(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            if (looksAhead >= LOOKS_AHEAD || now < nextAhead || job.kind() != Kind.PLACE || job.pos().getY() <= origin.getY()
                    || pillarTop != null || !p.onGround() || !entry.isEmpty()) return false;
            nextAhead = now + 100;
            if (away(p.blockPosition()) == 0 || pits.confined(p, now)) return false;
            var ground = SiteSteps.built(ground(), c -> planned(new BlockPos(c.x(), c.y(), c.z())));
            var outside = SiteSteps.area(ground, cell(p.blockPosition()), p.getY(), true, 600);
            // Too little of the yard is known yet to tell a ditch from a dark corner.
            if (outside.size() < SitePocket.ROOM) return false;
            looksAhead++;
            var seen = new HashSet<>(outside);
            int rooms = 0;
            for (int x = 0; x < plan.width(); x++) for (int z = 0; z < plan.length(); z++) {
                var feet = cell(origin.offset(x, 1, z));
                if (seen.contains(feet) || Double.isNaN(ground.stand(feet))) continue;
                if (++rooms > 4) return false;
                var inside = SiteSteps.area(ground, feet, Double.NaN, true, 600);
                seen.addAll(inside);
                if (inside.size() < 4 || inside.stream().anyMatch(outside::contains)) continue;
                for (var at : SiteSteps.find(ground, inside, outside, c -> (c.y() < origin.getY() || away(new BlockPos(c.x(), c.y(), c.z())) > 0)
                        && spare(p, new BlockPos(c.x(), c.y(), c.z()))))
                    entry.add(new BlockPos(at.x(), at.y(), at.z()));
                if (entry.isEmpty()) continue;
                Olympus.LOG.info("event=schematic_entry_ahead agent={} blocks={} at={}", agent.alias(), entry.size(), entry.peek().toShortString());
                release(job);
                return nextStep(p);
            }
            return false;
        }

        private boolean nextStep(EntityPlayerMPFake p) {
            while (!entry.isEmpty() && (claimedFix.contains(entry.peek()) || !passable(entry.peek())
                    || !permittedJob(entry.peek()))) entry.remove();
            if (entry.isEmpty()) return false;
            var cell = entry.remove();
            var held = SchematicSupply.held(p);
            String material = scaffoldFor(p, held, 1);
            int now = level.getServer().getTickCount();
            if (material == null && (shunned.getOrDefault("dirt", 0) > now
                    || members.stream().anyMatch(m -> m.body != null && !m.ended && pits.held(m.body, now)))) {
                // Somebody is shut in, and there is no earth at hand. A board does, too. It goes back into the pack at the end.
                material = held.keySet().stream().filter(id -> id.endsWith("_planks"))
                        .max(Comparator.comparingInt(id -> held.get(id) - remaining.getOrDefault(id, 0))).orElse(null);
                if (material != null) timberSteps.add(cell);
            }
            if (material == null) material = "dirt";
            var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(material));
            claimedFix.add(cell);
            job = new Job(Kind.TEMP, -1, -1, cell, block.defaultBlockState(), material);
            reason = "making steps up to the door";
            aim = null;
            stances = null;
            columns = null;
            cursor = columnCursor = attempts = 0;
            triedHere = false;
            return true;
        }

        private boolean spare(EntityPlayerMPFake p, BlockPos cell) {
            if (!sight.known(cell) || coversGarden(cell) || avoid.getOrDefault(cell, 0) > level.getServer().getTickCount())
                return false;
            var state = level.getBlockState(cell);
            if (!state.canBeReplaced() || !state.getFluidState().isEmpty() || claimedFix.contains(cell) || scaffold.contains(cell)
                    || outstanding.contains(cell) || !Protection.permits(p, cell) || Place.occupied(p, cell)) return false;
            int t = targetAt(cell);
            return t < 0 || !done.get(t) && !busy.get(t) && carpetAfterTable.getOrDefault(t, -1) == job.target();
        }

        /** A temporary face for this target. The way in stays free as long as another face may turn up. */
        private boolean face(EntityPlayerMPFake p, BlockPos cell, int t) {
            return spare(p, cell) && (tries[t] >= 4 || !doorway(cell));
        }

        private boolean faced(BlockPos cell, BlockPos except) {
            for (var e : Direction.values()) {
                var n = cell.relative(e);
                if (!n.equals(except) && sight.known(n) && !level.getBlockState(n).getShape(level, n).isEmpty()) return true;
            }
            return false;
        }

        private boolean stuck() { return trapped != null && climbFailures > 0; }

        // Check before claiming a job, including snow and temporary work. Keep
        // the cell outstanding so a later permission change needs no new order.
        private boolean permittedJob(BlockPos pos) {
            if (body == null) return false;
            boolean allowed = level.isLoaded(pos) ? Protection.permits(body, pos)
                    : level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                    && !Protection.blocked(level, pos) && !level.getServer().isUnderSpawnProtection(level, pos, body);
            if (!allowed && blocker == null) blocker = "waiting for build permission at " + pos.toShortString();
            return allowed;
        }

        /** Work this worker leaves to others for now: what it failed at, what lies out of reach of the hole it is
         * in, and rock while it has found no wood for a pickaxe. */
        private boolean avoids(BlockPos pos, int now) {
            if (avoid.getOrDefault(pos, 0) > now || !permittedJob(pos)) return true;
            if (stuck() && trapped.cells().stream().noneMatch(at -> pos.closerThan(new BlockPos(at.x(), at.y(), at.z()), 5))) return true;
            if (body == null || shunned.isEmpty() || !sight.known(pos)) return false;
            var tool = SiteTools.missing(body, level.getBlockState(pos));
            return tool != null && shunned.getOrDefault(tool, 0) > now;
        }

        private boolean reachable(BlockPos feet) {
            Integer until = unreachable.get(feet);
            return until == null || until <= level.getServer().getTickCount();
        }

        /** Share the crew's intended work positions. No terrain or other players are queried here. */
        private boolean crowded(BlockPos feet) {
            for (var other : members) {
                if (other == this || other.ended || other.body == null || other.body.level() != level
                        || !other.body.isAlive() || relieved.contains(other.agent.alias())) continue;
                if (feet.equals(other.body.blockPosition())) return true;
                if (other.job == null || other.fetching) continue;
                if (feet.equals(other.heading) || other.pending != null && feet.equals(other.pending[0])
                        || other.aim != null && feet.equals(other.aim.stance())) return true;
            }
            return false;
        }

        /** A cached list of work positions can outlive a newly placed floor or wall. */
        private boolean available(EntityPlayerMPFake p, BlockPos feet) {
            return reachable(feet) && standable(p, feet) && !crowded(feet)
                    && !pits.avoid(p, feet, level.getServer().getTickCount());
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
            // A wall top under the eaves can be two blocks above the furniture. A diagonal
            // landing behind a wall is not an escape. Prefer a known, clear step straight down
            // into the room when no same-level or one-step neighbour is available.
            var terrain = ground();
            for (int dy : new int[]{0, -1, -2}) for (var side : Direction.Plane.HORIZONTAL) {
                var feet = here.relative(side).above(dy);
                if (inTheWay(feet) || !available(p, feet)
                        || Place.occupied(p, feet) || Place.occupied(p, feet.above())) continue;
                double drop = p.getY() - terrain.stand(cell(feet));
                if (drop < 0 || drop > SchematicRoute.SAFE_DROP) continue;
                boolean clear = true;
                for (int y = feet.getY() + 2; y <= here.getY() + 1; y++)
                    if (!terrain.clear(cell(new BlockPos(feet.getX(), y, feet.getZ())))) clear = false;
                if (clear) return feet;
            }
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            for (int dy : new int[]{0, -1, 1}) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                var feet = here.offset(dx, dy, dz);
                double s = dx * dx + dz * dz + Math.abs(dy) * 2;
                if (s == 0 || s >= score || inTheWay(feet) || !available(p, feet)
                        || Place.occupied(p, feet) || Place.occupied(p, feet.above())) continue;
                best = feet;
                score = s;
            }
            // An unfinished floor can cover the whole escape route. Step onto
            // a paid foundation first, freeing the lower tile under this worker.
            if (best == null && unbuilt(here) && passable(here.above(2))) {
                for (var side : Direction.Plane.HORIZONTAL) {
                    var foot = here.relative(side);
                    var lip = foot.above();
                    if (finished(foot) && available(p, lip)
                            && !Place.occupied(p, lip) && !Place.occupied(p, lip.above())) return lip;
                }
            }
            return best;
        }

        private Skill stepAside(EntityPlayerMPFake p, BlockPos feet) {
            if (p.blockPosition().getY() - feet.getY() > 1) {
                var path = route(p, feet, 100);
                if (path.size() > 1) return new Follow(path);
            }
            return hop(p, feet);
        }

        @Override public String detail() {
            if (repair != null) return repair.detail();
            return "building " + title + " · " + (child == null ? reason : child.detail());
        }

        @Override public boolean canResumeAway() { return true; }
        /** On the site it climbs out with rules of its own. On a trip it is anybody. */
        @Override public boolean leavesHoles() { return body != null && inSite(body.blockPosition()); }

        @Override public boolean crossed(EntityPlayerMPFake p) { return child != null && child.crossed(p); }

        private void stopRepair(EntityPlayerMPFake p) {
            if (repair == null) return;
            repair.stop(p);
            repair = null;
            reason = "returning to construction";
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            stopRepair(p);
            if (child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof QuartzTrip) return child.yieldForRetreat(p);
            // An interrupted jump must never replay a click from its old takeoff.
            // Abandon that attempt and let the next shift inspect the actual landing.
            if (child != null && !(child instanceof SchematicPillar) && !child.yieldForRetreat(p)) return false;
            if (child instanceof SchematicPillar) {
                pillarTop = pillarBase = null;
                descending = looking = false;
            }
            // Release the step's keys and claims. A pillar cut in progress goes back on the list.
            if (child != null) child.stop(p);
            child = null;
            drop();
            return true;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            ended = true;
            stopRepair(p);
            if (child != null) child.stop(p);
            child = null;
            drop();
            if (volunteer) members.remove(this);
        }

        private void drop() {
            fetching = false;
            sourcing = null;
            release(job);
            job = null;
            heading = null;
            pending = null;
            aim = null;
            stances = null;
            columns = null;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var outcome = shift(p);
            if (outcome != Outcome.RUNNING) ended = true;
            return outcome;
        }

        @Override public String skillName() {
            return child instanceof QuartzTrip ? "quartz" : Skill.super.skillName();
        }

        private Outcome shift(EntityPlayerMPFake p) {
            if (signedOff) {
                reason = "finished " + n + "/" + n + " targets and removed temporary blocks";
                return Outcome.SUCCESS;
            }
            body = p;
            if (repair != null) {
                if (!active() || relieved.contains(agent.alias())) stopRepair(p);
                else {
                    if (repair.tick(p) != Outcome.RUNNING) stopRepair(p);
                    return Outcome.RUNNING;
                }
            }
            if (child instanceof QuartzTrip trip && (p.level() != level || trip.surveyed())) {
                // Neither a Nether ray nor a Nether coordinate belongs in the site's observation cache.
                // Finish stepping off the return portal even when the last target was just filled.
                if (!active() || relieved.contains(agent.alias())) trip.recall();
            } else {
                if (volunteer && !active()) return Outcome.FAILED;
                if (!(child instanceof MaterialTrip || child instanceof SlateTrip) || away(p.blockPosition()) <= 16) pump(p);
                if (relieved.contains(agent.alias())) return Outcome.SUCCESS;
            }
            // Walk only as far as necessary. A route may cross a legal face
            // several steps before the chosen destination.
            boolean walking = child instanceof Hop || child instanceof Follow || child instanceof Walk && heading != null;
            if (!p.blockPosition().equals(missedFrom)
                    && (child instanceof SchematicPillar ascent && !ascent.down || walking && !fetching
                    && level.getServer().getTickCount() % 3 == 0) && p.onGround()
                    && job != null && job.kind() == Kind.PLACE && !looking && p.isWithinBlockInteractionRange(job.pos(), 0)
                    && plan.targets.get(job.target()).mode() == Mode.PLACE && !p.getBoundingBox().intersects(new AABB(job.pos()))) {
                int slot = slot(p, job.item());
                if (slot >= 0) {
                    var hit = SchematicPlace.plan(p, p.blockPosition(), job.pos(), job.want(),
                            p.getInventory().getItem(slot), new int[]{take(96)});
                    if (hit != null) {
                        child.stop(p);
                        child = null;
                        heading = null;
                        pending = null;
                        if (!walking) {
                            if (scaffold.contains(p.blockPosition().below())) pillarTop = p.blockPosition();
                            else pillarTop = pillarBase = null;
                        }
                        aim = hit;
                        return work(p);
                    }
                }
            }
            if (walking && !fetching && heading != null && p.onGround()) {
                if (!standable(p, heading) || crowded(heading)) {
                    // Another worker got here first. Continue the same job's stance search.
                    // A temporary obstruction is not a failed route for the next minute.
                    child.stop(p);
                    child = null;
                    unreachable.put(heading, level.getServer().getTickCount() + 20);
                    heading = null;
                    pending = null;
                    looking = false;
                    aim = null;
                    return Outcome.RUNNING;
                }
                // The long-range walker may search for a faraway staircase to get the exact
                // last step. Hand a nearby destination back to the crew's observed yard.
                if (child instanceof Walk && heading.distSqr(p.blockPosition()) <= 8 * 8) {
                    child.stop(p);
                    child = hop(p, heading);
                }
            }
            if (lastStep != null) paced += lastStep.subtract(p.position()).horizontalDistance();
            lastStep = p.position();
            // A gap in the floor or a dark corner close by gets a look in passing. Until then it may be a way out.
            if ((level.getServer().getTickCount() + p.getId()) % 20 == 10 && p.onGround() && pillarTop == null) {
                var corner = pits.unseen(p, level.getServer().getTickCount());
                if (corner != null && corner[1].closerThan(p.blockPosition(), 8)) sight.glance(p, corner[1]);
            }
            // At the start of every walk, and now and then on the way: the walls of a hole take a moment to look at.
            if (child != null && (child != judged || (level.getServer().getTickCount() + p.getId()) % 20 == 0)) {
                int now = level.getServer().getTickCount();
                if (child != judged) {
                    judged = child;
                    paced = 0;
                    judgedFrom = p.blockPosition();
                }
                boolean going = p.onGround() && pillarTop == null && !(child instanceof SchematicPillar || child instanceof SchematicBreak
                        || child instanceof SchematicCraft || child instanceof Peek || child instanceof Follow || child == climb);
                var out = going
                        ? climbOut(p, child instanceof Hop hop ? hop.feet : heading) : null;
                if (out != null) {
                    child.stop(p);
                    child = judged = out;
                    heading = null;
                    fetching = false;
                } else if (going && (sunken(p, child instanceof Hop hop ? hop.feet : heading, now)
                        || paced > PACES && pits.room(p, now, false).cells().contains(cell(judgedFrom)))) {
                    // Up and down in a small place whose way on lies out of view. No walk stops to look round the corner,
                    // and none goes down into the ditch before the door.
                    var walk = child;
                    paced = 0;
                    if (lookOut(p, now)) {
                        walk.stop(p);
                        fetching = false;
                    }
                }
            }
            if (child != null) {
                // Following the dropped dirt into a two-block hole puts the worker
                // straight back into the pocket it just escaped. Once the cut is
                // confirmed from the rim, release the cell for the permanent floor.
                boolean cleared = child instanceof SchematicBreak cut && job != null && job.kind() == Kind.REMOVE
                        && p.onGround() && cut.position().getY() <= p.getBlockY() - 2
                        && scaffold.contains(cut.position()) && unbuilt(cut.position()) && sight.known(cut.position())
                        && level.getBlockState(cut.position()).isAir();
                boolean over = child == climb && overWalls(p);
                if (over) child.stop(p);
                var outcome = cleared || over ? Outcome.SUCCESS : child == climb && idleClimb() ? Outcome.FAILED : child.tick(p);
                if (outcome == Outcome.RUNNING) return outcome;
                var step = child;
                child = null;
                step.stop(p);
                return after(p, step, outcome);
            }
            if (settle > 0 && settle-- > 0) return Outcome.RUNNING;
            // Confirm a paid block on the following tick, then spend this tick's
            // one click on the next target. Keep a break for pending repairs.
            if (job != null && job.kind() == Kind.PLACE && paidHere.get(job.target())
                    && p.isWithinBlockInteractionRange(job.pos(), 0)) {
                var target = plan.targets.get(job.target());
                if (target.mode() == Mode.PLACE && complete(target, level.getBlockState(job.pos()))) {
                    confirm(target);
                    if (canLeaveSite(p) && Craters.available(level)) return Outcome.RUNNING;
                }
            }
            if (job == null) {
                // At roof height all the exterior column bases are too far below to plan from here.
                // After repeated misses, take an observed way back down (including the room ladder).
                int now = level.getServer().getTickCount();
                if (incoming != null) {
                    if (now < meetUntil && !courier.ended && courier.child == incoming
                            && p.onGround() && !inTheWay(p.blockPosition())) {
                        reason = "receiving " + courier.sourcing + " from " + courier.agent.alias();
                        return Outcome.RUNNING;
                    }
                    incoming = null;
                    courier = null;
                    nextSupplyCheck = 0;
                }
                if (p.onGround() && pillarTop == null && inSite(p.blockPosition()) && now >= retryExit
                        && (nextExit != null || stuckDefers >= 2 && p.blockPosition().equals(stuckAt)
                        || idle >= 20 && unbuilt(p.blockPosition().above()))) {
                    var here = p.blockPosition();
                    if (nextExit != null && (nextExit.atY(here.getY()).equals(here) && here.getY() > nextExit.getY())) {
                        // Get off this column before anyone dismantles it.
                        for (var side : Direction.Plane.HORIZONTAL) for (int dy : new int[]{0, 1}) {
                            var lip = here.relative(side).above(dy);
                            if (!available(p, lip) || inTheWay(lip) || Place.occupied(p, lip)) continue;
                            nextExit = null;
                            stuckDefers = 0;
                            child = new Hop(lip);
                            reason = "stepping out of a wall pocket";
                            return Outcome.RUNNING;
                        }
                    }
                    if (nextExit != null && !nextExit.atY(here.getY()).equals(here)) nextExit = null;
                    if ((nextExit == null || here.getY() - nextExit.getY() < 5) && enclosedStep(p)
                            && !finished(here) && !claimedFix.contains(here) && !outstanding.contains(here)) {
                        var block = scaffoldFor(p, SchematicSupply.held(p), 1);
                        if (block != null) {
                            if (nextExit == null) nextExit = here.immutable();
                            retryExit = now + 12;
                            child = SchematicPillar.escape(tasks.claims(), scaffold, here, block);
                            Olympus.LOG.info("event=schematic_escape agent={} at={}", agent.alias(), here.toShortString());
                            return Outcome.RUNNING;
                        }
                    }
                    retryExit = now + 40;
                }
                // One job after the other fails, wherever this worker goes in here. Out of the room, or first a look at how it ends.
                if (fruitless >= FRUITLESS && pillarTop == null && p.onGround()
                        && ((child = climbOut(p, null)) != null || lookOut(p, now))) return Outcome.RUNNING;
                if (fruitless >= FRUITLESS && pillarTop == null && offWall(p)) return Outcome.RUNNING;
                // Two blocks put off from the same spot: it is the spot. Get out before going through the rest of the plan.
                if (stuckDefers >= 2 && pillarTop == null && p.onGround() && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
                if (wayOut != null && p.onGround() && pillarTop == null) {
                    var to = now > wayOutUntil ? null : pits.out(p, wayOut, now);
                    wayOut = null;
                    if (to != null && available(p, to)) {
                        heading = null;
                        child = hop(p, to);
                        reason = "stepping out before the way closes";
                        return Outcome.RUNNING;
                    }
                }
                // A jump interrupted below the intended top can leave the
                // worker on its own partial column after the return route
                // expires. It is still our scaffold, not a new roof footing.
                if (nextExit == null && pillarTop == null && stuckDefers >= 2 && now >= retryYardAt && p.onGround()
                        && scaffold.contains(p.blockPosition().below()) && !claimedFix.contains(p.blockPosition().below())
                        && members.stream().noneMatch(m -> m != this && m.pillarTop != null
                        && m.pillarTop.getX() == p.getBlockX() && m.pillarTop.getZ() == p.getBlockZ())) {
                    retryYardAt = now + 160;
                    return descend(p);
                }
                boolean perched = stuckDefers >= 2 && pillarTop == null && p.onGround() && p.blockPosition().equals(stuckAt) && ledge(p, stuckAt);
                if ((perched || stuckDefers >= 6 && p.getBlockY() >= origin.getY() + 4) && pillarTop == null
                        && p.onGround() && p.blockPosition().equals(stuckAt) && now >= retryYardAt) {
                    retryYardAt = now + 160;
                    exits = 0;
                    if (leave(p, null)) {
                        stuckDefers = 0;
                        reason = "returning to the yard for a new approach";
                        return Outcome.RUNNING;
                    }
                }
                // A worker that defers everything from the same footing on the structure may not have seen the
                // ground below the edge, so it knows no way down. Sneak to the edge and look before planning again.
                if ((perched || stuckDefers >= 6) && peeks < 4 && pillarTop == null && p.onGround() && p.blockPosition().equals(stuckAt)) {
                    var side = edge(p.blockPosition());
                    var brink = side != null || !perched ? null : pits.ledge(p, RIM).stream()
                            .filter(at -> edge(at) != null && available(p, at) && !Place.occupied(p, at)).findFirst().orElse(null);
                    if (brink != null) {
                        // From a block in its own shaft it sees nothing of the ground. The wall beside it is the place to look from.
                        peeks++;
                        stuckAt = brink;
                        child = hop(p, brink);
                        reason = "stepping up to look down";
                        return Outcome.RUNNING;
                    }
                    if (side != null) {
                        Olympus.LOG.info("event=schematic_peek agent={} at={} side={} defers={}", agent.alias(),
                                p.blockPosition().toShortString(), side.getName(), stuckDefers);
                        peeks++;
                        if (!perched) stuckDefers = 0;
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
                // From a gully beside the plot nothing can be reached, either.
                if (pillarTop == null && (away(p.blockPosition()) > 10 || p.getBlockY() < origin.getY() - 5
                        || fruitless >= FRUITLESS && p.getBlockY() < origin.getY() - 2)) {
                    if (!p.onGround()) return Outcome.RUNNING;
                    if (++approaches > 3) {
                        SchematicBuild.this.approaches.failed(agent, now);
                        reason = "replanning the route to the yard";
                        return Outcome.FAILED;
                    }
                    var arrival = arrival(p.blockPosition());
                    Olympus.LOG.info("event=schematic_approach agent={} from={} to={} attempt={}", agent.alias(),
                            p.blockPosition().toShortString(), arrival.toShortString(), approaches);
                    child = LoadedReturn.forSite(tasks, p, arrival, 4);
                    if (child == null) child = new Walk(arrival, 4).timberReturn(p.blockPosition(), tasks.claims());
                    reason = "walking to the site";
                    return Outcome.RUNNING;
                }
                approaches = 0;
                job = direct(p, now);
                if (job == null) job = select(this, p);
                // A ready click or payable recipe wins. Before a walk for an
                // unfunded target, see whether this pack can help locally.
                if (job != null && job.kind() == Kind.PLACE && members.size() >= 6
                        && pillarTop == null && now >= nextSupplyCheck && p.onGround()
                        && !inTheWay(p.blockPosition()) && !holds(p,job.item())
                        && !SchematicSupply.readyCraft(job.item(),SchematicSupply.held(p))
                        && stockAhead(p,now)) {
                    release(job);
                    job = null;
                    directAim = null;
                    return Outcome.RUNNING;
                }
                if (job != null && stepsAhead(p)) return Outcome.RUNNING;
                cursor = columnCursor = attempts = supplies = missed = sourcingDue = scouted = exits = boards = clicksLeft = 0;
                failedCutFrom = null;
                lofty = null;
                looking = false;
                sourcing = null;
                triedHere = false;
                checkedFrom = missedFrom = null;
                surveyedFloor = replanned = false;
                pending = null;
                aim = directAim;
                directAim = null;
                stances = null;
                columns = null;
                if (job == null) {
                    if (pillarTop != null && !descending) return descend(p);
                    if (scannedAll && frontier < n && !cleanup && pillarTop == null && now >= nextSupplyCheck
                            && p.onGround() && !inTheWay(p.blockPosition()) && stockAhead(p, now)) return Outcome.RUNNING;
                    // A parked click may outlast the idle timeout. A helper walking
                    // away with the last slab would send the crew to fell another tree.
                    if (volunteer && idle >= 120 && p.onGround() && !carryingOutstanding(p)) {
                        if (leave(p, null)) return Outcome.RUNNING;
                        reason = "no more open work on this shift";
                        return Outcome.SUCCESS;
                    }
                    if (scannedAll && frontier >= n && cleanup && outstanding.stream().allMatch(claimedFix::contains)
                            && scaffold.stream().allMatch(claimedFix::contains)) {
                        if (cleanSite()) {
                            if (limbsWait(p, now)) {
                                reason = "waiting for the last limb of a tree";
                                return Outcome.RUNNING;
                            }
                            reason = "finished " + n + "/" + n + " targets and removed temporary blocks";
                            return Outcome.SUCCESS;
                        }
                        reason = "waiting for scaffold cleanup";
                        return Outcome.RUNNING;
                    }
                    reason = idleReason(p);
                    if (now < outBy && pillarTop == null && p.onGround()) {
                        outBy = exits = 0;
                        if (leave(p, null)) return Outcome.RUNNING;
                    }
                    // Nobody waits at the bottom of a hole, where the next course would close over them.
                    if (pillarTop == null && p.onGround() && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
                    // Waiting inside unbuilt work or on a temporary block keeps teammates from finishing it.
                    if (pillarTop == null && p.onGround() && ++asideWait % 40 == 1 && inTheWay(p.blockPosition())) {
                        var aside = aside(p);
                        if (aside != null) {
                            heading = null;
                            child = stepAside(p, aside);
                            reason = "stepping out of the work";
                            return Outcome.RUNNING;
                        }
                        if (offWall(p)) return Outcome.RUNNING;
                    }
                    // Free the remaining stances for the workers finishing a tight room.
                    if (openWork <= members.size() && scaffold.isEmpty() && pillarTop == null && p.onGround()
                            && asideWait % 40 == 20 && leave(p, null)) {
                        reason = "leaving before the door closes";
                        return Outcome.RUNNING;
                    }
                    if (idle >= 60) retryAll(now);
                    // Supplies and natural growth can take days. Keep the order and retry
                    // cheaply while allowing volunteers to return to their own work.
                    if (++idle > 120) settle = 9;
                    return Outcome.RUNNING;
                }
                idle = 0;
            }
            return work(p);
        }

        private String idleReason(EntityPlayerMPFake p) {
            if (frontier >= n) return "waiting for the last scaffold";
            if (!scannedAll) return "waiting for the site survey";
            if (remaining.getOrDefault("glass",0)>0 && p.getInventory().countItem(Items.SAND)>=4
                    && p.getInventory().countItem(Items.GLASS)==0
                    && p.getInventory().countItem(Items.COAL)+p.getInventory().countItem(Items.CHARCOAL)==0)
                return "sand ready · waiting for furnace fuel";
            if (blocker != null && blocker.startsWith("waiting to retry sourcing ")) return blocker;
            return "waiting for the next course";
        }

        private boolean offerFuel(EntityPlayerMPFake p, Map<String,Integer> held, int now) {
            if (now < nextFuel || pillarTop != null || !p.onGround() || !Farm.ready(p)
                    || held.getOrDefault("coal",0) < 2 && held.getOrDefault("charcoal",0) < 2
                    || remaining.getOrDefault("glass",0) == 0) return false;
            nextFuel = now + 60;
            int shortage = remaining.get("glass") - crewHas("glass") - held.getOrDefault("glass",0);
            if (shortage <= 0) return false;
            Worker partner = null;
            String fuel = null;
            double best = 18*18;
            for (var other : members) {
                var q = other.body;
                if (other == this || q == null || other.ended || other.job != null || other.child != null
                        || other.incoming != null || other.pillarTop != null || relieved.contains(other.agent.alias())
                        || !q.isAlive() || q.level()!=level || !q.onGround() || q.getInventory().getFreeSlot()<0
                        || p.distanceToSqr(q) >= best || Math.abs(p.getY()-q.getY()) > 2 || !Farm.ready(q)
                        || other.inTheWay(q.blockPosition()) || !Protection.permits(q,q.blockPosition())) continue;
                var id = SchematicMaterials.shareFuel(shortage,held,SchematicSupply.held(q));
                if (id == null || !p.hasLineOfSight(q)) continue;
                partner = other;
                fuel = id;
                best = p.distanceToSqr(q);
            }
            if (partner == null) return false;
            partner.courier = this;
            partner.incoming = new HandOver(partner.body,fuel,1);
            partner.meetUntil = now + 160;
            partner.shunned.remove("glass");
            nextFuel = now + 200;
            return reserveLoad(partner.incoming,fuel,0);
        }

        // A loaded worker can be on the wrong side of a wall or unable to
        // climb to the next course. Split a paid stack with a nearby idle hand.
        private boolean shareStack(EntityPlayerMPFake p, Map<String,Integer> held, int now) {
            if (now < nextShare || idle < 12 || job != null || p.getHealth() <= 6) return false;
            nextShare = now + 80;
            for (var entry : held.entrySet()) {
                var id = entry.getKey();
                int count = SchematicMaterials.passAlong(id,entry.getValue(),remaining.getOrDefault(id,0));
                if (count == 0) continue;
                Worker partner = null;
                double best = 12*12;
                for (var m : members) {
                    var q = m.body;
                    if (m == this || m.ended || q == null || m.job != null || m.child != null || m.stuck()
                            || m.incoming != null || m.pillarTop != null || m.idle < 5 || relieved.contains(m.agent.alias())
                            || !q.isAlive() || q.level() != level || !q.onGround() || q.getHealth() <= 6
                            || q.getInventory().getFreeSlot()<0 || !Farm.ready(q) || holds(q,id)
                            || p.distanceToSqr(q) >= best || Math.abs(p.getY()-q.getY()) > 2
                            || m.inTheWay(q.blockPosition()) || !Protection.permits(q,q.blockPosition())
                            || !p.hasLineOfSight(q)) continue;
                    partner = m;
                    best = p.distanceToSqr(q);
                }
                if (partner == null) continue;
                partner.courier = this;
                partner.incoming = new HandOver(partner.body,id,count);
                partner.meetUntil = now + 160;
                partner.shunned.remove(id);
                partner.nextShare = nextShare = now + 400;
                return reserveLoad(partner.incoming,id,0);
            }
            return false;
        }

        // At a recessed edge, close a shallow drop from this stance only. Never
        // terraform a cliff, change the bill, or spend a block needed by the house.
        private boolean softenBank(EntityPlayerMPFake p, Map<String,Integer> held) {
            if (exterior.isEmpty() || job != null || p.getBlockY()>origin.getY()+1
                    || p.getBlockY()<origin.getY()-3 || searchLeft < 32) return false;
            int width = plan.width(), length = plan.length();
            var feet = p.blockPosition();
            int probes = 0;
            for (int radius = 1; radius <= 3; radius++) {
                for (int dx=-radius; dx<=radius; dx++) for (int dz=-radius; dz<=radius; dz++) {
                    if (Math.max(Math.abs(dx),Math.abs(dz)) != radius) continue;
                    int x=feet.getX()+dx-origin.getX(), z=feet.getZ()+dz-origin.getZ();
                    if (x<0 || z<0 || x>=width || z>=length || !exterior.get(x+z*width)
                            || !SiteGround.shoulder(x,z,width,length,cellTarget)) continue;
                    if (++probes > 6) return false;
                    var hit = Sight.ray(p,Vec3.atCenterOf(origin.offset(x,-3,z)),6,
                            net.minecraft.world.level.ClipContext.Fluid.ANY);
                    if (hit == null || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK
                            || hit.getDirection()!=Direction.UP) continue;
                    var top = hit.getBlockPos();
                    if (top.getX()!=origin.getX()+x || top.getZ()!=origin.getZ()+z || scaffold.contains(top)
                            || outstanding.contains(top) || claimedFix.contains(top)) continue;
                    var surface = level.getBlockState(top);
                    String id = BuiltInRegistries.BLOCK.getKey(surface.getBlock()).getPath();
                    if (!SiteGround.natural(id) || !surface.getFluidState().isEmpty()) continue;
                    boolean layer = surface.is(Blocks.SNOW) && surface.getValue(BlockStateProperties.LAYERS)==1;
                    if (!layer && !surface.isFaceSturdy(level,top,Direction.UP)) continue;
                    var pos = layer ? top : top.above();
                    int drop = origin.getY()-pos.getY();
                    if (drop < 1 || drop > 2 || !p.isWithinBlockInteractionRange(pos,0)
                            || !permittedJob(pos) || claimedFix.contains(pos) || footing.contains(pos)
                            || Place.occupied(p,pos) || p.getBoundingBox().intersects(new AABB(pos))
                            || !layer && !level.getBlockState(pos).isAir()) continue;
                    String material = SiteGround.fill(id,!layer,held,remaining);
                    if (material.equals("dirt") && !(id.equals("grass_block") || id.equals("dirt"))) continue;
                    int slot = slot(p,material);
                    if (slot<0) {
                        if (!material.equals("snow_block")) continue;
                        var craft = SchematicSupply.onSite(tasks,p,material,1);
                        if (craft!=null) return reserveLoad(craft,material,0);
                        continue;
                    }
                    if (held.getOrDefault(material,0)<=remaining.getOrDefault(material,0)) continue;
                    var want = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(material)).defaultBlockState();
                    var click = SchematicPlace.plan(p,feet,pos,want,p.getInventory().getItem(slot),new int[]{take(32)});
                    if (click==null || !tasks.claims().acquire(p,pos,this)) continue;
                    try {
                        if (SchematicPlace.click(p,pos,want,slot,click)==SchematicPlace.Click.PLACED) {
                            reason = "blending the bank with " + material;
                            Olympus.LOG.info("event=site_bank agent={} at={} block={}",agent.alias(),pos.toShortString(),material);
                        }
                    } finally { tasks.claims().release(this); }
                    return true;
                }
            }
            return false;
        }

        // Prepare materials for later courses without holding a placement or a standing spot.
        private boolean stockAhead(EntityPlayerMPFake p, int now) {
            nextSupplyCheck = now + 40 + Math.floorMod(p.getId(), 20);
            if (members.size() < 6 || p.getInventory().getFreeSlot() < 0 || !Farm.ready(p)
                    || !Protection.permits(p,p.blockPosition()) || !obstructions.isEmpty() && done.isEmpty()) return false;
            var held = SchematicSupply.held(p);
            for (String item : List.of("glass", "stone_bricks", "stone")) {
                int inPack = held.getOrDefault(item,0);
                if (remaining.getOrDefault(item, 0) <= inPack || shunned.getOrDefault(item,0) > now) continue;
                int spare = 0;
                // The last windows needn't wait for a miner. Budget only surplus
                // wood and keep two boards for work away from the furnace.
                if (item.equals("glass") && !held.containsKey("coal") && !held.containsKey("charcoal")
                        && (held.containsKey("sand") || held.containsKey("red_sand"))) {
                    for (var e : held.entrySet()) {
                        String id = e.getKey();
                        if (!id.endsWith("_planks") || id.equals("warped_planks") || id.equals("crimson_planks")) continue;
                        spare += Math.max(0, e.getValue() - Math.max(0,remaining.getOrDefault(id,0) - crewHas(id)));
                    }
                    spare = Math.max(0,spare - 2);
                }
                if (SchematicMaterials.heatable(item,8,held,spare) == 0) continue;
                int due = SchematicMaterials.heatable(item,
                        SchematicMaterials.kilnShare(remaining.get(item), crewHas(item) + inPack),held,spare);
                if (due == 0) continue;
                var heat = SchematicSupply.heatHere(tasks, p, item, due, held, spare);
                if (heat != null) return reserveLoad(heat,item,due);
            }
            if (offerFuel(p,held,now)) return true;
            if (shareStack(p,held,now)) return true;
            if (softenBank(p,held)) return true;
            int hunger = p.getFoodData().getFoodLevel();
            if (now >= nextPlant && hunger>=7 && p.getBlockY()<=origin.getY()+2
                    && members.stream().filter(m -> m.child instanceof SiteTimber).count()<3) {
                nextPlant = now + 240;
                for (var log : timberInputs) {
                    var wood = StudioTimber.species(log);
                    String sapling = wood+"_sapling";
                    if (held.getOrDefault(sapling,0) <= remaining.getOrDefault(sapling,0)
                            || remaining.getOrDefault(log,0)+remaining.getOrDefault(wood+"_planks",0)/4 < 4
                            || held.containsKey(log) || held.containsKey(wood+"_planks")) continue;
                    var trees = SiteTimber.find(tasks.claims(),p,wood,now);
                    if (trees != null) {
                        nextPlant = now+600;
                        return reserveLoad(trees,log,0);
                    }
                }
            }
            if (MealPolicy.low(hunger,p.getHealth()) && now >= nextCast && MealRun.portions(p)==0
                    && (Husbandry.rod(p)>=0 || held.getOrDefault("string",0)>=2 && held.getOrDefault("stick",0)>=3)) {
                nextCast = now+600;
                if (Fishing.nearWater(p)) return reserveLoad(Husbandry.fish(tasks),"food",1);
            }
            // A loaded roof worker needs to use the boards or get off that
            // roof first. MaterialTrip would recall an injured scout at once.
            if (p.getHealth() <= 10 || MealPolicy.low(hunger,p.getHealth())
                    || p.getBlockY() > origin.getY()+3 || carryingOutstanding(p)) return false;
            var out = scouting();
            if (out.size() >= members.size()/2) return false;
            for (String item : timberInputs) {
                if (held.containsKey(item) || shunned.getOrDefault(item,0) > now
                        || supplyRetry.getOrDefault(item,0) > now) continue;
                String boards = StudioTimber.species(item) + "_planks";
                int need = remaining.getOrDefault(item,0) - crewHas(item)
                        + Math.ceilDiv(Math.max(0, remaining.getOrDefault(boards,0) - crewHas(boards)),4);
                if (need < 4) continue;
                int load = Math.min(8,need);
                var trip = new MaterialTrip(tasks.claims(),p,item,load,origin,upper());
                trip.assignGrove(p);
                return reserveLoad(trip,item,load);
            }
            return false;
        }

        private boolean reserveLoad(Skill step, String item, int count) {
            sourcing = item;
            sourcingDue = count;
            child = step;
            fetching = true;
            idle = 0;
            reason = "stocking " + item;
            return true;
        }

        private boolean carryingOutstanding(EntityPlayerMPFake p) {
            if (frontier >= n) return false;
            for (var id : SchematicSupply.held(p).keySet()) {
                int needed = remaining.getOrDefault(id, 0);
                if (needed > 0 && crewHas(id) < needed) return true;
            }
            return false;
        }

        /** The way out of a hole for a builder that has to go somewhere else, or null on open ground. Work that is in
         * reach from the bottom comes first, since only a walk or a wait leads here. The hole is off limits afterwards. */
        private Skill climbOut(EntityPlayerMPFake p, BlockPos goal) {
            int now = level.getServer().getTickCount();
            if (now < retryClimb || !inSite(p.blockPosition())) return null;
            var room = pits.room(p, now, false);
            if (room.open() && !(fruitless >= FRUITLESS && shallow(p, room))) {
                trapped = null;
                climbFailures = 0;
                return null;
            }
            if (goal != null && room.cells().contains(cell(goal))) return null;
            pits.mark(room, now);
            // An ordinary walk goes by its own map. Tell it about shafts and pits, not about whole rooms.
            if (room.cells().size() <= 6) for (var at : room.cells()) HoleWatch.remember(p, new BlockPos(at.x(), at.y(), at.z()));
            if (trapped == null) Olympus.LOG.info("event=schematic_pocket agent={} at={} places={} goal={}", agent.alias(),
                    p.blockPosition().toShortString(), room.cells().size(), goal == null ? "-" : goal.toShortString());
            trapped = room;
            var ditch = beforeDoor(p, room);
            if (ditch == null) ditch = afterMate(p, room, now);
            if (ditch != null) return ditch;
            reason = "climbing out of a hole";
            climbBegan = now;
            return climb = new HoleExit(tasks.claims(), new WayOut(p, climbFailures > 0), goal == null ? null : Vec3.atCenterOf(goal))
                    .room(SitePocket.ROOM);
        }

        /** A ditch of two blocks whose ends are out of view. One is up from it before one has walked along it. */
        private boolean shallow(EntityPlayerMPFake p, SitePocket.Room room) {
            return p.getBlockY() < origin.getY() && p.getBlockY() >= origin.getY() - 2 && room.edge() != null
                    && room.edge().y() <= p.getBlockY() && room.cells().size() <= RIM;
        }

        /** Two in one hole who both want a block under their feet keep each other from it. One goes first and leaves a step. */
        private Skill afterMate(EntityPlayerMPFake p, SitePocket.Room room, int now) {
            Worker first = null;
            for (var m : members) if (m != this && m.body != null && !m.ended && m.climb != null && m.child == m.climb
                    && Math.abs(m.body.getY() - p.getY()) < 3 && room.touches(cell(m.body.blockPosition()))) first = m;
            if (first == null) return null;
            if (now - yielded > 400) yielded = now;
            if (now - yielded > 80) return null;
            var other = first.body.blockPosition();
            reason = "letting a teammate climb first";
            if (Math.abs(other.getX() - p.getBlockX()) + Math.abs(other.getZ() - p.getBlockZ()) > 1) return new Stand();
            return room.cells().stream().map(at -> new BlockPos(at.x(), at.y(), at.z()))
                    .filter(at -> Math.abs(at.getY() - p.getBlockY()) <= 1 && !Place.occupied(p, at)
                            && Math.abs(other.getX() - at.getX()) + Math.abs(other.getZ() - at.getZ()) > 1)
                    .min(Comparator.comparingDouble(at -> at.distSqr(p.blockPosition())))
                    .<Skill>map(at -> new Hop(at)).orElse(null);
        }

        /** The walk leads out of the known places here, and out of those there is at most a way at the bottom of a hole. */
        private boolean sunken(EntityPlayerMPFake p, BlockPos goal, int now) {
            var room = pits.room(p, now, false);
            return room.sunken(p.getBlockY()) && (goal == null || !room.cells().contains(cell(goal)));
        }

        /** The door leads out into a ditch. From down there it is a short climb, and the walls stay whole. */
        private Skill beforeDoor(EntityPlayerMPFake p, SitePocket.Room room) {
            if (away(p.blockPosition()) > 0 || p.getHealth() < 12) return null;
            for (var at : room.cells()) {
                var feet = new BlockPos(at.x(), at.y(), at.z());
                if (away(feet) == 0 || Place.occupied(p, feet)) continue;
                var path = route(p, feet, ROUTE_EXPANSIONS);
                if (path.size() < 2) return null;
                reason = "going out into the ditch";
                return new Follow(path);
            }
            return null;
        }

        /** The floor ends at a ditch nobody has looked into, before the only door for example, and unseen that counts as
         * open ground. Go there and lean over. */
        private boolean lookOut(EntityPlayerMPFake p, int now) {
            if (p.getBlockY() > origin.getY() + 1 || !inSite(p.blockPosition())) return false;
            var look = pits.unseen(p, now);
            if (look == null) return false;
            boolean there = look[0].equals(p.blockPosition());
            if (now < (there ? retryPeek : look[0].equals(lookedFrom) ? retryLook : 0) || !there && Place.occupied(p, look[0])) return false;
            // The side of a ditch under one's own sill shows only from down in it. A walk refuses that step, and this is its reason.
            var path = there || p.getHealth() < 12 ? List.<SchematicRoute.Step>of() : route(p, look[0], ROUTE_EXPANSIONS);
            if (there) retryPeek = now + 400;
            else {
                retryLook = now + 100;
                lookedFrom = look[0];
            }
            heading = null;
            child = path.size() > 1 ? new Follow(path) : there ? new Peek(look[0], Direction.getApproximateNearest(look[1].getX() - look[0].getX(), 0, look[1].getZ() - look[0].getZ()),
                    p.getBlockY() < origin.getY() ? 30 : 100, () -> looked(p, look[1])) : hop(p, look[0]);
            reason = there ? "looking down over the edge" : "going to look over the edge";
            return true;
        }

        /** This column is seen. With more to look at, go on right away. */
        private boolean looked(EntityPlayerMPFake p, BlockPos beyond) {
            sight.glance(p, beyond);
            var next = pits.unseen(p, level.getServer().getTickCount());
            if (next != null && next[1].equals(beyond)) return false;
            retryPeek = 0;
            return true;
        }

        /** In a gap of the wall with the roof too low on the one side and a hole on the other. No walk goes down there, and the
         * whole crew waits for this very gap. Down with it: out of a hole there is always a way. */
        private boolean offWall(EntityPlayerMPFake p) {
            var here = p.blockPosition();
            if (!p.onGround() || p.getHealth() < 10 || here.getY() <= origin.getY() + 1 || !unbuilt(here) || !pits.ledge(p, RIM).contains(here)) return false;
            var ground = ground();
            for (var side : Direction.Plane.HORIZONTAL) for (int dy = -1; dy >= -4; dy--) {
                var feet = here.relative(side).above(dy);
                double y = ground.stand(cell(feet));
                if (Double.isNaN(y)) continue;
                if (!SchematicRoute.canStep(ground, cell(here), p.getY(), cell(feet), y) || Place.occupied(p, feet)) break;
                Olympus.LOG.info("event=schematic_off_wall agent={} from={} to={}", agent.alias(), here.toShortString(), feet.toShortString());
                fruitless = 0;
                heading = null;
                child = new Follow(List.of(new SchematicRoute.Step(cell(here), p.getY(), null), new SchematicRoute.Step(cell(feet), y, null)));
                reason = "climbing down from the wall";
                return true;
            }
            return false;
        }

        /** Level with the top of walls that fall away on the far side. The climb would look for a lower fall, further up
         * or back down in the shaft. The crew knows this ground, and its own drop starts from the wall. */
        private boolean overWalls(EntityPlayerMPFake p) {
            if (!p.onGround() || climb.start() == null || p.getBlockY() <= Math.max(climb.start().getY(), origin.getY() + 1)) return false;
            var room = pits.room(p, level.getServer().getTickCount(), false);
            return room.open() && room.cells().size() <= RIM;
        }

        /** Twenty seconds without a block cut or laid. The others wait for this worker to finish the house. */
        private boolean idleClimb() {
            int now = level.getServer().getTickCount(), worked = climb.cuts() + climb.placed();
            if (climb != timed || worked != climbWork) {
                timed = climb;
                climbWork = worked;
                climbSince = now;
            }
            // Cut after cut without an end to it is no way out, either.
            return now - climbSince > 400 || now - climbBegan > CLIMB_LIMIT;
        }

        /** Others get this worker's work. It tries again soon, and keeps to what it can reach from where it is. */
        private void climbFailed(int now) {
            climbFailures++;
            retryClimb = now + Math.min(400, 60 * climbFailures);
        }

        private Outcome after(EntityPlayerMPFake p, Skill step, Outcome outcome) {
            if (job == null && fetching) {
                if (step instanceof HandOver || step instanceof SiteTimber || step instanceof MaterialTrip
                        || SchematicMaterials.kiln(sourcing == null ? "" : sourcing))
                    Olympus.LOG.info("event=site_supply agent={} step={} result={} detail={}",
                            agent.alias(),step.skillName(),outcome,step.detail());
                if (outcome == Outcome.FAILED && sourcing != null)
                    shunned.put(sourcing, level.getServer().getTickCount() + 200);
                drop();
                return Outcome.RUNNING;
            }
            if (step == climb) {
                climb = null;
                int now = level.getServer().getTickCount();
                if (outcome == Outcome.SUCCESS && !pits.room(p, now, true).open() && ++partWay <= 4) {
                    // Higher up, or into the next hole. Go on from there.
                    retryClimb = now;
                } else if (outcome == Outcome.FAILED || partWay > 4) {
                    partWay = 0;
                    climbFailed(now);
                    Olympus.LOG.info("event=schematic_pocket_failed agent={} at={} failures={} detail=\"{}\"", agent.alias(),
                            p.blockPosition().toShortString(), climbFailures, step.detail());
                    // A whole room with a ditch before the door. A step or two lets everybody out.
                    if (job != null && trapped != null && trapped.cells().size() > RIM) {
                        retrySteps = 0;
                        if (steps(p)) return Outcome.RUNNING;
                    }
                    drop();
                } else {
                    Olympus.LOG.info("event=schematic_pocket_left agent={} at={}", agent.alias(), p.blockPosition().toShortString());
                    trapped = null;
                    partWay = climbFailures = stuckDefers = fruitless = 0;
                    // On its own step in a shaft: over the edge first, before that step is taken away again.
                    if (scaffold.contains(p.blockPosition().below()) && step instanceof HoleExit exit && exit.start() != null
                            && exit.start().atY(p.getBlockY()).equals(p.blockPosition())) nextExit = exit.start();
                }
                aim = null;
                stances = null;
                columns = null;
                pending = null;
                cursor = columnCursor = 0;
                triedHere = false;
                return Outcome.RUNNING;
            }
            if (step instanceof SchematicPillar pillar) {
                if (outcome == Outcome.FAILED) {
                    reason = pillar.detail();
                    if (pillar.down) {
                        pillarTop = pillarBase = null;
                        descending = false;
                        // A broken pick or a blocked cut must not loop on the same underfoot block.
                        // Leave the column registered for cleanup and free it for another crew member.
                        pending = null;
                        if (job != null) defer(p, 200, "cannot descend: " + pillar.detail());
                        if (p.onGround()) {
                            var exit = aside(p);
                            if (exit != null) child = stepAside(p, exit);
                            else leave(p, null);
                        }
                        return Outcome.RUNNING;
                    }
                    // Try a different column next time.
                    if (pillarBase != null) unreachable.put(pillarBase, level.getServer().getTickCount() + 1200);
                    // The intended top may never have existed. Only return to real, paid footing.
                    if (p.onGround() && scaffold.contains(p.blockPosition().below())) pillarTop = p.blockPosition();
                    else pillarTop = pillarBase = null;
                    if (job != null) defer(p, 200, "cannot climb for " + job.pos().toShortString() + ": " + pillar.detail());
                    return Outcome.RUNNING;
                }
                if (pillar.down) { pillarTop = pillarBase = null; descending = false; }
                else if (pillar.landing != null && available(p, pillar.landing)) {
                    child = new Hop(pillar.landing);
                    reason = "stepping onto the foundation";
                } else if (looking) { settle = 30; looking = false; }
                return Outcome.RUNNING;
            }
            if (job == null) return Outcome.RUNNING;
            if (step instanceof FloorSurvey) {
                if (outcome == Outcome.FAILED) {
                    defer(p, 40, "no view of floor at " + job.pos().toShortString());
                    enterFoundation(p);
                }
                return Outcome.RUNNING;
            }
            if (fetching) {
                fetching = false;
                if (step instanceof QuartzTrip trip && outcome == Outcome.FAILED) {
                    reason = step.detail();
                    blocker = trip.item() + " · " + reason;
                    shunned.put(sourcing, level.getServer().getTickCount() + 1200);
                    // Share a fruitless survey. Another worker may still have portal supplies
                    // when the trip failed before departure, so only delay proven empty runs.
                    if (trip.surveyed() && p.level() == level)
                        supplyRetry.put(trip.item(), level.getServer().getTickCount() + 1200);
                    Olympus.LOG.info("event=schematic_quartz_failed agent={} reason={}", agent.alias(), reason);
                    drop();
                    return p.level() == level ? Outcome.RUNNING : Outcome.FAILED;
                }
                // A portable workbench left standing, for example after a failed craft, is the crew's to take down.
                if (step instanceof Workshop.BenchJob bench && bench.left() != null
                        && level.getBlockState(bench.left()).is(Blocks.CRAFTING_TABLE)) benched(bench.left());
                if (outcome == Outcome.FAILED && ++supplies % 5 == 1)
                    Olympus.LOG.info("event=schematic_supply_failed agent={} job={} step=\"{}\" tries={}", agent.alias(),
                            job.pos().toShortString(), step.detail(), supplies);
                // Three fruitless searches mean this worker's surroundings are bare. Teammates may hold
                // the inputs already, so hand the target back instead of wandering further.
                if (away(p.blockPosition()) > 16 && p.level() == level
                        && (step instanceof Procure || step instanceof Gather || step instanceof Walk)) {
                    // A remote mining or timber job may end far from its launch.
                    // Walk its cargo back before claiming further placements.
                    if (outcome == Outcome.FAILED && sourcing != null)
                        shunned.put(sourcing, level.getServer().getTickCount() + 400);
                    drop();
                    return Outcome.RUNNING;
                }
                if (outcome == Outcome.FAILED && (step instanceof MaterialTrip || step instanceof SlateTrip) && away(p.blockPosition()) > 32) {
                    reason = step.detail();
                    drop();
                    return Outcome.FAILED;
                }
                // Shut in, or cut off from the ground outside. A teammate out there fetches it.
                if (step instanceof Walk && members.size() > 1) {
                    strolls = outcome == Outcome.FAILED ? strolls + 1 : 0;
                    if (strolls >= 2 && sourcing != null) {
                        strolls = 0;
                        shunned.put(sourcing, level.getServer().getTickCount() + 400);
                        defer(p, 100, "no way out to fetch " + sourcing);
                        return Outcome.RUNNING;
                    }
                }
                scouted = outcome != Outcome.FAILED ? 0 : step instanceof MaterialTrip || step instanceof SlateTrip ? 3
                        : step instanceof Gather ? scouted + 1 : 0;
                if (scouted >= 3 && job.kind() == Kind.PLACE && sourcing != null) {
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
            if (step instanceof SchematicBreak cut) {
                if (job.kind() == Kind.REGLAZE) {
                    if (level.getBlockState(job.pos()).isAir()) {
                        takenOut(job.pos());
                        sealedWindows.remove(job.pos());
                        parked.clear(job.target());
                        Olympus.LOG.info("event=schematic_reglaze agent={} at={}",agent.alias(),job.pos().toShortString());
                    } else avoid.put(job.pos(), level.getServer().getTickCount() + 200);
                    drop();
                    return Outcome.RUNNING;
                }
                if (outcome == Outcome.SUCCESS) {
                    if (job.kind() == Kind.SWEEP) indoorSnow.remove(job.pos());
                    if (job.kind() == Kind.CLEAR) outstanding.remove(cut.position());
                    if (job.kind() == Kind.CLEAR || job.kind() == Kind.PLACE && !paidHere.get(job.target())) felled(p, cut);
                    if (job.kind() == Kind.PLACE) {
                        // The cell is clear. Keep the placement, which still owns its target. A pillar block broken
                        // here is gone, so no later descent may take down what is placed in its cell.
                        // A bed or door job may have cleared its partner instead.
                        outstanding.remove(cut.position());
                        scaffold.remove(cut.position());
                        helperOf.remove(cut.position());
                        fixWait.remove(cut.position());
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
                    claimedFix.remove(job.pos());
                    job = null;
                } else {
                    reason = step.detail();
                    // A view of the block can still miss under the actual crosshair.
                    // Move to another stance before spending the next break attempt.
                    if (job.kind() == Kind.SWEEP) {
                        // Do not release and instantly reclaim a failed sweep.
                        avoid.put(job.pos(), level.getServer().getTickCount() + 100);
                        drop();
                        return Outcome.RUNNING;
                    }
                    failedCutFrom = p.blockPosition().immutable();
                    if (++attempts > 3) {
                        if (job.kind() == Kind.CLEAR && !timber.contains(job.pos()) || job.kind() == Kind.REMOVE) {
                            blocker = "cannot clear " + job.pos().toShortString() + ": " + step.detail();
                            if (TreeRest.grown(level.getBlockState(job.pos()))) avoid.put(job.pos(), level.getServer().getTickCount() + 1200);
                            claimedFix.remove(job.pos());
                            // A temporary block stays on the list until it is really broken. Someone may be standing on it.
                            if (job.kind() == Kind.REMOVE) postponeRemoval(job.pos(), 400);
                            job = null;
                        } else defer(p, 600, "cannot fix " + job.pos().toShortString());
                    } else { aim = null; stances = null; cursor = 0; }
                }
                return Outcome.RUNNING;
            }
            // A walk finished or failed. Either way, re-check the stance on the next tick.
            // A newly laid course may close the next step while leaving the destination usable.
            // Allow one fresh route per job. Don't avoid a valid destination for a whole minute.
            boolean changed = step instanceof Follow follow && follow.changed;
            if (outcome == Outcome.FAILED && heading != null && p.onGround()
                    && (!(step instanceof Follow) || changed && !replanned)) {
                // The navigator plans over what the worker can see. Inside the yard, a known route can lead
                // through a doorway or around a wall the worker cannot see past.
                if (changed) replanned = true;
                var route = route(p, heading, ROUTE_EXPANSIONS);
                if (route.size() > 1 && (!changed || SchematicRoute.safeDescent(route))) {
                    child = new Follow(route);
                    reason = "taking the yard route to " + heading.toShortString();
                    return Outcome.RUNNING;
                }
            }
            if (outcome == Outcome.FAILED) {
                if (heading != null) unreachable.put(heading, level.getServer().getTickCount() + (changed ? 20 : frontier >= n ? 200 : 1200));
                walkFailures++;
                if (walkFailures % 25 == 1)
                    Olympus.LOG.info("event=schematic_step_failed agent={} from={} to={} job={} detail=\"{}\" failures={}", agent.alias(),
                            p.blockPosition().toShortString(), heading == null ? "pillar" : heading.toShortString(),
                            job.pos().toShortString(), step.detail(), walkFailures);
                aim = null;
                if (++attempts >= 2 && pillarTop == null && inSite(p.blockPosition()) && enclosedStep(p)) {
                    defer(p, 60, "boxed in at " + p.blockPosition().toShortString());
                    stuckDefers = Math.max(2, stuckDefers);
                } else if (attempts > 12) defer(p, 400, "cannot reach " + job.pos().toShortString());
            }
            heading = null;
            settle = 2;
            return Outcome.RUNNING;
        }

        private void postponeRemoval(BlockPos pos, int ticks) {
            int now = level.getServer().getTickCount();
            // Keep the failed worker away, but let a teammate approach from the other side.
            // With the house done nothing else is left to do, and all of them may have failed at a way that is open now.
            if (members.size() > 1) avoid.put(pos, now + (frontier >= n ? 160 : 1200));
            fixWait.put(pos, now + (members.size() > 1 ? Math.min(ticks, 20) : ticks));
        }

        /** A porch roof or the top of a wall with a deep fall beside it: walking up and down there is no new place. */
        private boolean ledge(EntityPlayerMPFake p, BlockPos before) {
            return before != null && p.onGround() && p.getBlockY() >= origin.getY() + 2 && pits.ledge(p, RIM).contains(before);
        }

        private void defer(EntityPlayerMPFake p, int ticks, String why) {
            if (job == null) return;
            var here = p.blockPosition();
            if (!here.equals(stuckAt)) {
                if (!ledge(p, stuckAt)) stuckDefers = peeks = 0;
                stuckAt = here.immutable();
            }
            stuckDefers++;
            fruitless++;
            if (job.kind() == Kind.PLACE) {
                tries[job.target()]++;
                // A failed approach from the upstairs room says nothing
                // about the same click from another worker's roof pillar.
                boolean alternate = members.size() > 1 && tries[job.target()] >= 2 && ticks >= 200
                        && members.stream().anyMatch(m -> m != this && m.body != null && !m.ended
                        && !relieved.contains(m.agent.alias()) && m.body.isAlive() && carriesForPlacement(m.body, job.item()));
                if (alternate) avoid.put(job.pos(), level.getServer().getTickCount() + ticks);
                park(job.target(), alternate ? 20 : ticks, why);
            } else {
                claimedFix.remove(job.pos());
                boolean steps = job.kind() == Kind.TEMP && job.target() < 0 && job.temp() < 0;
                // A face we never managed to place used no material. Preserve the support
                // budget and try a different side once the room or upper floor opens.
                if (job.kind() == Kind.TEMP && job.temp() < 0 && helperOf.remove(job.pos(), job.target()))
                    helpers[job.target()]--;
                if (job.kind() == Kind.REMOVE) postponeRemoval(job.pos(), ticks);
                else if (members.size() > 1 || TreeRest.grown(level.getBlockState(job.pos())))
                    avoid.put(job.pos(), level.getServer().getTickCount() + (job.kind() == Kind.FILL || steps ? 200 : frontier >= n ? 160 : 1200));
                // Alone, too, there is other work while one block is out of reach.
                else if (job.kind() == Kind.CLEAR) avoid.put(job.pos(), level.getServer().getTickCount() + 200);
                if (job.kind() == Kind.CLEAR) {
                    // One limb nobody can get at must not keep the crew. It is not in the way of the plan.
                    if (limbs.getOrDefault(job.pos(), Integer.MAX_VALUE) <= level.getServer().getTickCount()) leaveLimb(p, job.pos(), why);
                    else obstructions.addLast(job.pos());
                }
                if (job.kind() == Kind.FILL) {
                    // One hole nobody can close must not hold up the house. The floor above spans it.
                    if (fillTries.merge(job.pos(), 1, Integer::sum) < tries(job.pos())) fills.addLast(job.pos());
                    else {
                        footing.remove(job.pos());
                        Olympus.LOG.info("event=schematic_fill_skipped at={} reason=\"{}\"", job.pos().toShortString(), why);
                    }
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

        /** A second course laid from outside can cut the whole crew off from the floor.
         * Prefer an observed way up. Only make a single paid step against a completed
         * two-block rim, leaving it for other workers and ordinary scaffold cleanup. */
        private void enterFoundation(EntityPlayerMPFake p) {
            var here = p.blockPosition();
            int now = level.getServer().getTickCount();
            if (now < retryYardAt || !p.onGround() || here.getY() != origin.getY() || away(here) != 1
                    || p.isInLiquid() || pillarTop != null || nextExit != null) return;
            for (var side : Direction.Plane.HORIZONTAL) {
                var wall = here.relative(side);
                var lip = wall.above(2);
                if (!finished(wall) || !finished(wall.above()) || !visibleWall(p, wall.above(), 0.5)) continue;
                var budget = new int[]{take(3)};
                if (!observed(p, lip, budget) || !observed(p, lip.above(), budget) || !available(p, lip)
                        || Place.occupied(p, lip) || Place.occupied(p, lip.above())) return;
                retryYardAt = now + 200;
                var path = route(p, lip, 300);
                if (SchematicRoute.safeDescent(path)) {
                    child = new Follow(path);
                    return;
                }
                if (!observed(p, here.above(2), budget) || !ground().clear(cell(here.above(2)))
                        || !Protection.permits(p, here) || !SchematicPillar.replaceable(level.getBlockState(here))
                        || Place.occupied(p, here) || claimedFix.contains(here) || outstanding.contains(here)) return;
                var block = scaffoldFor(p, SchematicSupply.held(p), 1);
                if (block == null) return;
                // A shared step stays until cleanup. An orphaned pillar would be
                // mined as soon as the first builder stepped off it, pulling them back outside.
                var step = SchematicPillar.escape(tasks.claims(), outstanding, here, block);
                step.landing = lip;
                child = step;
                reason = "making a step onto the foundation";
                return;
            }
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
            child = SchematicPillar.down(tasks.claims(), scaffold, pillarBase, SchematicBuild.this::finished, this::overHole);
            return Outcome.RUNNING;
        }

        /** A block of our own under somebody's feet that stands in a hole. The next one down has no way out. */
        private boolean overHole(EntityPlayerMPFake p, BlockPos under) {
            return pits.sinks(p, under, level.getServer().getTickCount());
        }

        /** Share the checked route to upper courses and safe drops across placements,
         * scaffold takeoffs and clearing. A deeper fall is still a last resort. */
        private Skill hop(EntityPlayerMPFake p, BlockPos feet) {
            if (Math.abs(feet.getY() - p.getBlockY()) > 1 && p.onGround()) {
                var path = route(p, feet, ROUTE_EXPANSIONS);
                // On top of a wall with a shaft behind it, the last-resort drop on the open side is better than the shaft.
                if (path.size() > 1 && (feet.getY() > p.getY() || SchematicRoute.safeDescent(path)
                        || p.getHealth() >= 12 && shaftBeside(p) && !pitted(path)))
                    return new Follow(path);
            }
            if (feet.distSqr(p.blockPosition()) > 16 * 16) return new Walk(feet, 0.22).surfaceTrip(p.blockPosition());
            return new Hop(feet);
        }

        private boolean pitted(List<SchematicRoute.Step> path) {
            int now = level.getServer().getTickCount();
            return path.stream().anyMatch(at -> pits.pit(new BlockPos(at.feet().x(), at.feet().y(), at.feet().z()), now));
        }

        private boolean shaftBeside(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            for (var side : Direction.Plane.HORIZONTAL) for (int down = 1; down <= 4; down++) {
                var foot = p.blockPosition().relative(side).below(down);
                if (!passable(foot)) break;
                if (passable(foot.below())) continue;
                if (pits.pit(foot, now)) return true;
                break;
            }
            // Its own column stands in the shaft.
            return scaffold.contains(p.blockPosition().below()) && pits.pit(pillarFoot(p.blockPosition()), now);
        }

        private BlockPos pillarFoot(BlockPos feet) {
            while (scaffold.contains(feet.below())) feet = feet.below();
            return feet;
        }

        // Look around the builder independently of the distant plan frontier.
        // Keep dependencies, real state prediction, and the ordinary paid click.
        private Job direct(EntityPlayerMPFake p, int now) {
            if (!scannedAll || cleanup || !p.onGround() || frontier >= n) return null;
            var feet = p.blockPosition();
            if (now < retryDirect && feet.equals(checkedFeet) && checkedProgress == confirmed) return null;
            int eyeHeight = Math.clamp(BlockPos.containing(p.getEyePosition()).getY() - feet.getY(), 0, 2);
            int start = Math.min(180, searchLeft);
            if (start <= 0) return null;
            int[] budget = {start};
            var held = SchematicSupply.held(p);
            try {
                // The global order may not include this side of a large plot for
                // hundreds of cells. Look locally even outside its current window.
                int walk = -1;
                boolean shortWalk = pillarTop == null && obstructions.isEmpty() && fills.isEmpty();
                var cell = new BlockPos.MutableBlockPos();
                for (var offset : NEAREST.get(eyeHeight)) {
                    if (budget[0] <= 0 && (!shortWalk || walk >= 0)) break;
                    cell.setWithOffset(feet, offset);
                    int t = targetAt(cell);
                    if (t < 0 || done.get(t) || busy.get(t) || !sight.known(cell)) continue;
                    var target = plan.targets.get(t);
                    if (target.mode() != Mode.PLACE || !held.containsKey(target.item()) || !ready(t, now)
                            || avoid.getOrDefault(cell, 0) > now || !at(target).equals(cell) || !permittedJob(cell)
                            || p.getBoundingBox().intersects(new AABB(cell))) continue;
                    boolean reach = budget[0] > 0 && p.isWithinBlockInteractionRange(cell, 0);
                    boolean step = shortWalk && walk < 0 && tries[t] == 0 && !tempsFor.containsKey(t)
                            && Math.abs(offset.getY()) <= 2;
                    if (!reach && !step || !level.getBlockState(cell).canBeReplaced() || Place.occupied(p, cell)) continue;
                    if (step && faced(cell, cell)) walk = t;
                    if (!reach) continue;
                    int slot = slot(p, target.item());
                    if (slot < 0) continue;
                    var pos = cell.immutable();
                    var hit = SchematicPlace.plan(p, feet, pos, want(target), p.getInventory().getItem(slot), budget);
                    if (hit == null) continue;
                    busy.set(t);
                    directAim = hit;
                    return new Job(Kind.PLACE, t, -1, pos, want(target), target.item());
                }
                retryDirect = now + 5;
                checkedFeet = feet;
                checkedProgress = confirmed;
                // When no click works here, prefer a short walk along this course.
                // Leave complex supports and previously failed approaches to select().
                if (walk >= 0) {
                    busy.set(walk);
                    var target = plan.targets.get(walk);
                    return new Job(Kind.PLACE, walk, -1, at(target), want(target), target.item());
                }
                return null;
            } finally {
                searchLeft -= start - Math.max(0, budget[0]);
            }
        }

        private void confirm(Target target) {
            markDone(job.target());
            stuckDefers = fruitless = 0;
            if (volunteer && ++contributions % 64 == 1)
                Olympus.LOG.info("event=schematic_contribution agent={} paid={} item={} at={}",
                        agent.alias(), contributions, target.item(), job.pos().toShortString());
            job = null;
        }

        private Outcome clearSnow(EntityPlayerMPFake p, BlockPos pos) {
            if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0)
                    && !p.blockPosition().equals(failedCutFrom)
                    && Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, .06, 0)), pos)) {
                child = new SchematicBreak(tasks.claims(), pos).snowOnly();
                reason = "clearing snow at " + pos.toShortString();
            } else if (job.kind() == Kind.PLACE || frontier >= n) return approach(p, pos, null);
            else drop();
            return Outcome.RUNNING;
        }

        private Outcome work(EntityPlayerMPFake p) {
            var pos = job.pos();
            if (!permittedJob(pos)) {
                drop();
                return Outcome.RUNNING;
            }
            if (job.kind() == Kind.REGLAZE) {
                if (done.get(job.target()) || busy.get(job.target()) || !level.getBlockState(pos).is(Blocks.GLASS)) drop();
                else if (!p.onGround() || !p.isWithinBlockInteractionRange(pos,0) || !Sight.sees(p,pos))
                    return approach(p, pos, null);
                else if (Place.occupied(p, pos.above()) || p.blockPosition().below().equals(pos)) drop();
                else child = new SchematicBreak(tasks.claims(), pos).only(Blocks.GLASS.defaultBlockState());
                return Outcome.RUNNING;
            }
            if (job.kind() == Kind.SWEEP) {
                if (level.getBlockState(pos).is(Blocks.SNOW)) return clearSnow(p, pos);
                indoorSnow.remove(pos);
                drop();
                return Outcome.RUNNING;
            }
            if (job.kind() == Kind.CLEAR || job.kind() == Kind.REMOVE) {
                // A temporary block in a cell the plan has since filled is already gone. Never break finished work.
                int lx = pos.getX() - origin.getX(), ly = pos.getY() - origin.getY(), lz = pos.getZ() - origin.getZ();
                int inside = lx >= 0 && ly >= 0 && lz >= 0 && lx < plan.width() && ly < plan.height() && lz < plan.length()
                        ? cellTarget[(ly * plan.length() + lz) * plan.width() + lx] : -1;
                String here = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
                if (job.kind() == Kind.REMOVE && (inside >= 0 && done.get(inside) || buried(pos)
                        || !level.getBlockState(pos).isAir() && !SCAFFOLD.contains(here) && !here.equals("grass_block")
                        && !(timberSteps.contains(pos) && (TreeRest.wood(level.getBlockState(pos)) || level.getBlockState(pos).is(BlockTags.PLANKS)))
                        && !(here.equals("crafting_table") && benches.contains(pos)))) {
                    outstanding.remove(pos);
                    scaffold.remove(pos);
                    helperOf.remove(pos);
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (level.getBlockState(pos).isAir() || job.kind() == Kind.CLEAR && inside >= 0
                        && (done.get(inside) || complete(plan.targets.get(inside), level.getBlockState(pos)))) {
                    if (job.kind() == Kind.CLEAR) outstanding.remove(pos);
                    if (job.kind() == Kind.REMOVE) { outstanding.remove(pos); scaffold.remove(pos); helperOf.remove(pos); }
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                // From below a limb may turn out to be a beam with boards on it.
                if (job.kind() == Kind.CLEAR && trees != null && !area().contains(Vec3.atCenterOf(pos)) && TreeRest.wood(level.getBlockState(pos))
                        && trees.built(p, pos)) {
                    Olympus.LOG.info("event=schematic_beam_spared agent={} at={}", agent.alias(), pos.toShortString());
                    limbs.remove(pos);
                    timber.remove(pos);
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (p.onGround() && lacksTool(p, pos)) return equip(p, pos);
                if (job.kind() == Kind.REMOVE && pos.getY() < origin.getY() + 2) {
                    // The step in front of the door goes when everybody is out.
                    var held = pits.strands(p, pos, level.getServer().getTickCount());
                    if (held != null) {
                        for (var m : members) if (m.body == held) m.outBy = level.getServer().getTickCount() + 200;
                        defer(p, 100, "waiting for " + held.getScoreboardName() + " to come out");
                        return Outcome.RUNNING;
                    }
                    // Not from in here either. Out first, and take it away from there.
                    if (p.onGround() && pits.strands(p.blockPosition(), p.getY(), pos)) return approach(p, pos, null);
                }
                if (p.onGround() && !p.blockPosition().equals(failedCutFrom)
                        && p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) <= SchematicPlace.REACH
                        && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)
                        && !pos.equals(p.blockPosition().below())) {
                    child = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount()));
                    return Outcome.RUNNING;
                }
                return approach(p, pos, null);
            }
            if (job.kind() == Kind.PLACE) {
                var target = plan.targets.get(job.target());
                // An unseen part of a large floor has no known standing places.
                // Approach it on foot once instead of parking every cell on the far side.
                if (target.y() == 0 && pillarTop == null && !surveyedFloor && p.onGround()
                        && Math.abs(p.getBlockY() - pos.getY()) <= 2 && holds(p, job.item())
                        && (!sight.known(pos) || !sight.known(pos.below()))
                        && !p.isWithinBlockInteractionRange(pos, 0)) {
                    surveyedFloor = true;
                    child = new FloorSurvey(p, pos);
                    reason = "walking over to inspect the next floor";
                    return Outcome.RUNNING;
                }
                var actual = level.getBlockState(pos);
                if (complete(target, actual) && (target.mode() != Mode.TILL && target.mode() != Mode.PATH && target.mode() != Mode.POT
                        || actual.is(plan.state(target).getBlock()))) {
                    confirm(target);
                    return Outcome.RUNNING;
                }
                // The generic replaceable flag is true for a drift. Vanilla's
                // placement context accepts a different block only on one layer.
                if (actual.is(Blocks.SNOW) && !plan.state(target).is(Blocks.SNOW)
                        && actual.getValue(BlockStateProperties.LAYERS) > 1) return clearSnow(p, pos);
                if (target.item().equals("grass_block") && actual.is(Blocks.DIRT) && job.item().equals("dirt")) {
                    // Grow lawns from adjacent grass. Only the observed grass block earns credit.
                    park(job.target(), 600, "waiting for grass to spread");
                    drop();
                    return Outcome.RUNNING;
                }
                String bark = SchematicRules.unstripped(target.item());
                if (bark != null) {
                    var raw = SchematicPlan.bark(plan.state(target), bark);
                    if (actual == raw) {
                        int axe = FieldTools.best(p, "axe");
                        return axe < 0 ? fetch(p, "wooden_axe") : finishClick(p, pos, axe);
                    }
                    // An already stripped item is placed directly. Otherwise place the matching
                    // timber only when equipped to finish it. Verification always uses plan.state.
                    if (job.want() != raw && !holds(p, target.item()) && holds(p, bark)) {
                        if (FieldTools.best(p, "axe") < 0) return fetch(p, "wooden_axe");
                        job = new Job(Kind.PLACE, job.target(), -1, pos, raw, bark);
                    }
                }
                // The first click installs a closed shutter. A separate click opens it. Do this
                // before checking inventory, since the shutter has already been paid for.
                if (actual.is(plan.state(target).getBlock()) && target.mode() == Mode.PLACE
                        && SchematicPlace.progress(job.want(), actual) == SchematicRules.Progress.COMPLETE
                        && needsToggle(target, actual)) return finishClick(p, pos, -1);
                if (!actual.isAir() && !actual.canBeReplaced() && SchematicPlace.progress(job.want(), actual) == SchematicRules.Progress.NONE
                        && !(target.mode() == Mode.WATERLOG || target.mode() == Mode.POT && actual.is(Blocks.FLOWER_POT)
                        || soilReady(target, actual))) {
                    // Something else is in the cell. Break it with real tools before placing.
                    if (p.onGround() && lacksTool(p, pos)) return equip(p, pos);
                    if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)) {
                        child = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount()));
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
            if (!holds(p, item)) {
                // Another builder can finish a partially paid stack, such as the second
                // half of a double slab, without spending boards on an extra recipe.
                if (job.kind() == Kind.PLACE && (plan.targets.get(job.target()).mode() == Mode.POT
                        && level.getBlockState(pos).is(Blocks.FLOWER_POT)
                        || SchematicPlace.progress(job.want(), level.getBlockState(pos)) == SchematicRules.Progress.PARTIAL)
                        && crewHas(item) > 0) {
                    sight.learn(pos);
                    drop();
                    return Outcome.RUNNING;
                }
                return fetch(p, item);
            }
            // While the worker stands where soil may be dug, it takes enough for the next holes too.
            if (job.kind() == Kind.FILL && "dirt".equals(sourcing) && supplies < SOIL && pillarTop == null && p.onGround()
                    && SchematicSupply.held(p).getOrDefault("dirt", 0) <= Math.min(SOIL - 1, fills.size())
                    && SchematicSupply.next(tasks, agent, p, item, 1, supplies, recipes, origin, upper()) instanceof CaveLid more) {
                reason = "digging soil for the foundation";
                supplies++;
                child = more;
                fetching = true;
                return Outcome.RUNNING;
            }
            sourcing = job.kind() == Kind.FILL ? null : sourcing;
            // Movement or a new support may have opened a click.
            if (p.onGround() && !p.blockPosition().equals(missedFrom)
                    && (pending != null || aim != null && !p.blockPosition().equals(aim.stance()))
                    && p.isWithinBlockInteractionRange(pos, 0) && !p.getBoundingBox().intersects(new AABB(pos))) {
                var t = job.kind() == Kind.PLACE ? plan.targets.get(job.target()) : null;
                var now = plan(p, p.blockPosition(), p.getInventory().getItem(slot(p, item)),
                        t != null && (t.mode() == Mode.BUCKET || t.mode() == Mode.WATERLOG), t, new int[]{take(96)});
                if (now != null) { aim = now; pending = null; }
            }
            var climbing = pillarStep(p);
            if (climbing != null) return climbing;
            if (aim == null || !p.blockPosition().equals(aim.stance())) {
                if (aim != null) return walkTo(p, aim.stance());
                return search(p, item);
            }
            // Half-block furniture and a second worker may prevent exact centring. The click checks
            // the real eye ray and predicted state again, so don't repeatedly walk to the same cell.
            if (!p.onGround()) return Outcome.RUNNING;
            return click(p, item);
        }

        private boolean lacksTool(EntityPlayerMPFake p, BlockPos pos) {
            return sight.known(pos) && SiteTools.missing(p, level.getBlockState(pos)) != null;
        }

        /** Make the tool for a block in the way instead of hitting at it with bare hands again and again. */
        private Outcome equip(EntityPlayerMPFake p, BlockPos pos) {
            if (pillarTop != null) return descend(p);
            var tool = SiteTools.missing(p, level.getBlockState(pos));
            if (shunned.getOrDefault(tool, 0) <= level.getServer().getTickCount()) return fetch(p, tool);
            drop();
            return Outcome.RUNNING;
        }

        /** Which item the next action uses: the block, then any finishing item or tool. */
        private String itemFor(EntityPlayerMPFake p) {
            if (job.kind() != Kind.PLACE) return job.item();
            var target = plan.targets.get(job.target());
            var actual = level.getBlockState(job.pos());
            switch (target.mode()) {
                case WATERLOG, BUCKET -> { return target.item(); }
                case TILL, PATH -> {
                    if (!soilReady(target, actual)) return "dirt";
                    for (int i = 0; i < 36; i++) {
                        var s = p.getInventory().getItem(i);
                        if (s.is(target.mode() == Mode.TILL ? ItemTags.HOES : ItemTags.SHOVELS) && usableGardenTool(s))
                            return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
                    }
                    return target.mode() == Mode.TILL ? "wooden_hoe" : "wooden_shovel";
                }
                case POT -> { return actual.is(Blocks.FLOWER_POT) ? plan.entry(target).extra() : "flower_pot"; }
                default -> { return job.item(); }
            }
        }

        /** Nobody can bring this item now. Park the targets made of it, or only this job for its pillar. */
        private Outcome lacking(EntityPlayerMPFake p, String item) {
            if (job.kind() == Kind.PLACE && item.equals(plan.targets.get(job.target()).item())) {
                // Let go of this cell first. A busy cell is not parked, and it would be picked again on the next tick.
                release(job);
                // A full pack, a blocked workshop or a missing tool is local to this
                // worker. A teammate may already be at a furnace with the inputs.
                shunned.put(item, level.getServer().getTickCount() + 400);
                if (members.stream().noneMatch(m -> m != this && !m.ended && m.body != null
                        && !relieved.contains(m.agent.alias()) && m.body.isAlive()
                        && m.shunned.getOrDefault(item, 0) <= level.getServer().getTickCount()))
                    parkItem(item, SchematicSupply.mineral(item) ? 100 : 400);
                job = null;
            } else defer(p, job.kind() == Kind.FILL ? 400 : 1200, "waiting to retry sourcing " + item);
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
            if (supplies > 30) {
                shunned.put(item, level.getServer().getTickCount() + 400);
                return lacking(p, item);
            }
            // Wait for the first inventory sample from the whole crew. A funded teammate may
            // still be joining the job when the first worker reaches a crafting-table target.
            if (ticks() < 20 && members.stream().anyMatch(m -> !m.ended && m.body == null)) return Outcome.RUNNING;
            // Fetch a fair share of what the site still needs, less what teammates carry or are already
            // fetching. Every worker fetching the whole amount at once wastes most of a small forest.
            int left = remaining.getOrDefault(item, 1);
            if (item.equals("dirt") && job.kind() == Kind.PLACE && plan.targets.get(job.target()).item().equals("grass_block"))
                left = Math.max(left, remaining.getOrDefault("grass_block", 1));
            int crew = (int) Math.max(1, members.stream().filter(m -> m.body != null && m.body.isAlive()
                    && !relieved.contains(m.agent.alias())).count());
            int reserved = crewHas(item);
            if (job.kind() == Kind.PLACE && remaining.containsKey(item) && (reserved >= left
                    || reserved > 0 && left - reserved <= reserveMargin(item, crew) && !SchematicSupply.readyCraft(item, SchematicSupply.held(p)))) {
                drop();
                return Outcome.RUNNING;
            }
            // Do not let every glass target send a worker out for one log
            // while a nearby teammate can run a complete coal-fired batch.
            if (crew >= 6 && SchematicMaterials.kiln(item) && job.kind() == Kind.PLACE) {
                var mine = SchematicSupply.held(p);
                if (item.equals("glass") && !mine.containsKey("sand") && !mine.containsKey("red_sand")
                        && offerFuel(p,mine,level.getServer().getTickCount())) {
                    release(job);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (!SchematicSupply.readyCraft(item,mine) && !mine.containsKey("coal") && !mine.containsKey("charcoal")
                        && members.stream().anyMatch(m -> m != this && m.body != null && !m.ended && m.body.isAlive()
                        && !relieved.contains(m.agent.alias()) && !m.stuck() && m.body.level()==level
                        && away(m.body.blockPosition()) <= 12 && Farm.ready(m.body)
                        && m.shunned.getOrDefault(item,0) <= level.getServer().getTickCount()
                        && SchematicMaterials.heatable(item,8,SchematicSupply.held(m.body)) > 0)) {
                    shunned.put(item,level.getServer().getTickCount()+120);
                    drop();
                    return Outcome.RUNNING;
                }
            }
            int due = Math.max(1, Math.min(64, Math.min(Math.ceilDiv(left, crew), left - reserved)));
            if (SchematicMaterials.kiln(item)) {
                due = Math.max(1, SchematicMaterials.kilnShare(left, reserved));
            } else if (FieldMaterials.source(item)) {
                due = SchematicMaterials.fieldShare(left, crew, reserved);
            } else if (FieldMaterials.input(item) != null || item.equals("clay")
                    || item.contains("quartz") || SchematicSupply.mineral(item) || StudioHarvest.supports(item)) {
                due = Math.max(1, Math.min(64, left - reserved));
            }
            if (timberBatches.containsKey(item)) {
                due = SchematicMaterials.share(left, crew, reserved, timberBatches.get(item));
                if (due == 0) {
                    // Someone else's in-flight batch now covers this target. Let them install it.
                    drop();
                    return Outcome.RUNNING;
                }
            }
            if (crew >= 6 && item.endsWith("_log") && left - reserved >= 8) due = 8;
            if (crew >= 6 && item.endsWith("_planks") && left - reserved >= 16) due = 16;
            // Check coverage and the worker's own grid before planning an exit. A worker on
            // the upper floor can often pay for the next course from the same stance.
            int now = level.getServer().getTickCount();
            Skill local = SchematicSupply.onSite(tasks, p, item, due);
            if (local == null && SchematicMaterials.kiln(item) && now >= nextOven) {
                nextOven = now + 30;
                local = SchematicSupply.heatHere(tasks, p, item, due, SchematicSupply.held(p));
            }
            if (local == null) {
                if (leave(p, item)) return Outcome.RUNNING;
                if (now >= nextStorage && Prospect.packHeavy(p) && pillarTop == null && p.onGround()
                        && !SchematicSupply.packedCraft(p, item, due)) {
                    nextStorage = now + 200;
                    var space = tasks.mineStore.construction(agent, p, tasks, due().keySet());
                    if (space != null) {
                        child = space;
                        fetching = true;
                        reason = "making room for " + item;
                        return Outcome.RUNNING;
                    }
                }
            }
            sourcing = item;
            sourcingDue = due;
            var skill = local != null ? local : SchematicSupply.next(tasks, agent, p, item, due, supplies, recipes, origin, upper());
            if (skill == null) {
                shunned.put(item, now + 400);
                return lacking(p, item);
            }
            // Give a free worker with the lumber a chance at the last door or roof tiles
            // before heading out for another tree. A blocked worker cannot defer us forever.
            if (now >= nextHandoff && timberBatches.containsKey(item)
                    && (skill instanceof Gather || skill instanceof MaterialTrip trip && trip.item().endsWith("_log"))) {
                var cut = CustomSupply.Cut.price(item, 1);
                for (var m : members) {
                    if (m == this || m.ended || m.job != null || m.child != null || m.body == null
                            || m.body.level() != level || !m.body.isAlive() || relieved.contains(m.agent.alias())
                            || away(m.body.blockPosition()) > 10 || m.shunned.getOrDefault(item, 0) > now
                            || !SchematicMaterials.canCut(cut, SchematicSupply.held(m.body))) continue;
                    nextHandoff = now + 200;
                    shunned.put(item, now + 40);
                    drop();
                    return Outcome.RUNNING;
                }
            }
            if (skill instanceof MaterialTrip || skill instanceof QuartzTrip || skill instanceof SlateTrip) {
                // A brick and a flower pot can both send a builder looking for clay.
                // Reserve by raw input and keep a crew at the site for local work.
                var out = scouting();
                String raw = skill instanceof MaterialTrip trip ? trip.item()
                        : skill instanceof QuartzTrip nether ? nether.item() : ((SlateTrip) skill).item();
                boolean otherSurvey = skill instanceof QuartzTrip && members.stream()
                        .anyMatch(m -> m != this && m.child instanceof QuartzTrip);
                int trips = java.util.Collections.frequency(out,raw);
                int limit = raw.endsWith("_log") ? SchematicMaterials.timberTrips(crew,
                        remaining.getOrDefault(raw,0) + Math.ceilDiv(remaining.getOrDefault(StudioTimber.species(raw)+"_planks",0),4)) : 1;
                boolean nearby = crew >= 3 && trips >= limit && raw.endsWith("_log")
                        && (item.equals(raw) && left - reserved >= 4
                            || item.equals(StudioTimber.species(raw) + "_planks") && left - reserved >= 16)
                        && members.stream().noneMatch(m -> !m.ended && m.child instanceof Gather);
                if (nearby && supplyRetry.getOrDefault(raw, 0) <= now) {
                    skill = Gather.localTree(tasks.claims(), p.blockPosition(), StudioTimber.species(raw));
                } else if (supplyRetry.getOrDefault(raw, 0) > now || trips >= limit
                        || otherSurvey || out.size() >= Math.max(1, crew / 2)) {
                    // A busy scout is not a failed search. Recheck soon after the load returns.
                    shunned.put(item, now + (raw.endsWith("_log") ? 40 : 400));
                    drop();
                    return Outcome.RUNNING;
                }
            }
            if (crew >= 6 && skill instanceof MaterialTrip trip && trip.item().endsWith("_log"))
                trip.assignGrove(p);
            if (skill instanceof SchematicSupply.Bench bench) benched(bench.spot());
            // A distant gatherer can reserve a load, but has no use for the
            // click. Leave it open to a builder already carrying the block.
            if (crew >= 6 && job.kind() == Kind.PLACE && job.item().equals(item)
                    && pillarTop == null && (skill instanceof MaterialTrip || skill instanceof Gather)
                    && (item.endsWith("_log") || item.endsWith("_planks") || item.equals("glass"))) {
                release(job);
                job = null;
                reserveLoad(skill,item,due);
                return Outcome.RUNNING;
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
            // Storage, smelting, and portal preparation need a real outside
            // work area. The exclusion margin extends beyond the house walls.
            boolean workshop = item != null && (Prospect.packHeavy(p) || SchematicSupply.mineral(item)
                    || item.equals("flower_pot") || item.equals("brick") || StudioHarvest.sheared(item));
            boolean over = workshop ? tasks.claims().inYard(feet)
                    : lx >= -1 && lz >= -1 && lx <= plan.width() && lz <= plan.length();
            if (!over || pillarTop != null || !p.onGround() || ++exits > 3) return false;
            var goals = new ArrayList<BlockPos>();
            int apron = workshop ? MARGIN : 3;
            for (int x = -apron; x < plan.width() + apron; x++) for (int z = -apron; z < plan.length() + apron; z++) {
                if (x >= -1 && z >= -1 && x <= plan.width() && z <= plan.length()) continue;
                if (workshop && tasks.claims().inYard(origin.offset(x, 0, z))) continue;
                for (int dy = 2; dy >= -3; dy--) {
                    var cell = origin.offset(x, dy, z);
                    if (standable(p, cell) && !inTheWay(cell)) {
                        if (!pits.avoid(p, cell, level.getServer().getTickCount())) goals.add(cell);
                        break;
                    }
                }
            }
            goals.sort(java.util.Comparator.comparingDouble(c -> c.distSqr(feet)));
            int looked = 0;
            for (var goal : goals) {
                // The nearest low ground beside the plot is often the bottom of a hole.
                if (pits.trap(p, goal, level.getServer().getTickCount())) continue;
                if (++looked > 3) break;
                var path = route(p, goal, ROUTE_EXPANSIONS);
                if (path.size() > 1) {
                    heading = null;
                    child = new Follow(path);
                    reason = item == null ? "leaving the footprint" : "climbing down to fetch " + item;
                    return true;
                }
            }
            return false;
        }

        /** What the rest of the crew carries or is actively making for this material. */
        private int crewHas(String item) {
            int n = 0;
            String raw = SchematicRules.unstripped(item);
            for (var m : members) {
                if (m == this || m.ended || m.stuck() || m.body == null || !m.body.isAlive() || relieved.contains(m.agent.alias())) continue;
                // Inbound couriers have yet to prove they can reach this site.
                if (m.job == null && !m.fetching && (m.body.level() != level || away(m.body.blockPosition()) > 16)) continue;
                if (m.job != null && m.job.kind() == Kind.PLACE && m.job.item().equals(item)
                        && paidHere.get(m.job.target()) && !done.get(m.job.target())) n++;
                var held = SchematicSupply.held(m.body);
                int have = held.getOrDefault(item, 0);
                if (raw != null && held.containsKey(raw) && FieldTools.best(m.body, "axe") >= 0) have += held.get(raw);
                // A multi-run craft puts its first few items into the pack while the rest
                // are still being made. Count its entire payable output once, not each run.
                if (m.fetching && item.equals(m.sourcing) && m.child instanceof SchematicCraft craft)
                    have = Math.max(have, craft.outputCount(item));
                // Picking up the first block doesn't release the rest of a live outcrop run.
                if (m.fetching && item.equals(m.sourcing) && m.child instanceof MaterialTrip trip
                        && item.equals(trip.item()) && FieldMaterials.source(item))
                    have = Math.max(have, m.sourcingDue);
                if (m.fetching && item.equals(m.sourcing)) have = Math.max(have,m.sourcingDue);
                n += have == 0 && m.job != null && item.equals(m.sourcing) ? m.sourcingDue : have;
            }
            return n;
        }

        private Outcome walkTo(EntityPlayerMPFake p, BlockPos stance) {
            // A higher ridge is accessible only when the crew knows a route up and back to the pillar.
            if (pillarTop != null && Math.abs(stance.getY() - pillarTop.getY()) > 1) {
                if (stance.getY() < pillarTop.getY() || route(stance, pillarTop, 600).size() <= 1) return descend(p);
                var ascent = route(p, stance, 600);
                if (ascent.size() <= 1) return descend(p);
                if (++attempts > 12) { defer(p, 400, "cannot reach ridge for " + job.pos().toShortString()); return Outcome.RUNNING; }
                heading = stance;
                child = new Follow(ascent);
                return Outcome.RUNNING;
            }
            if (++attempts > 12) {
                if (!steps(p)) defer(p, 400, "cannot reach a stance for " + job.pos().toShortString());
                return Outcome.RUNNING;
            }
            // Nobody jumps into a hole to work from its bottom. It is known as one from now on, and another footing is next.
            if (stance.getY() < p.getBlockY() - 1 && (pits.pit(stance, level.getServer().getTickCount()) || noReturn(p, stance))) {
                aim = null;
                pending = null;
                return Outcome.RUNNING;
            }
            heading = stance;
            child = hop(p, stance);
            reason = "walking to " + stance.toShortString();
            return Outcome.RUNNING;
        }

        /**
         * A pillar column whose top sits beside footing on the structure, from which a
         * known yard route leads to the goal. The pillar does not exist yet, so the way back is checked again on top.
         */
        private BlockPos[] boarding(EntityPlayerMPFake p, BlockPos goal) {
            int routes = 0;
            for (var column : columns) {
                var top = column[1];
                if (top.getY() > goal.getY() + 1 || top.getY() < goal.getY() - 4 || !reachable(column[0])) continue;
                for (int dy = 1; dy >= -1; dy--) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    // Follow uses cardinal steps. A diagonal-only contact
                    // across an empty corner strands the worker on top.
                    if (Math.abs(dx) + Math.abs(dz) != 1) continue;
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
        private Direction edge(BlockPos feet) {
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
            var base = pending[0];
            if (!available(p, base) || !p.blockPosition().equals(base) && (pit(base) || noReturn(p, base)) || Place.occupied(p, base) || members.stream().anyMatch(m -> m != this && !m.ended
                    && m.pillarTop != null && base.equals(m.pillarTop.atY(base.getY())))) {
                // Another builder got here during planning. Keep the job and
                // try the next candidate rather than sharing a takeoff spot.
                unreachable.put(base, level.getServer().getTickCount() + 40);
                pending = null;
                aim = null;
                looking = false;
                return Outcome.RUNNING;
            }
            if (!p.blockPosition().equals(pending[0])) {
                // Take down the pillar underfoot, or go back to it from the structure, before walking to another.
                if (scaffold.contains(p.blockPosition().below()) && (pillarTop == null || p.blockPosition().equals(pillarTop))
                        && !overHole(p, p.blockPosition().below())) {
                    descending = true;
                    child = SchematicPillar.down(tasks.claims(), scaffold, pillarBase, SchematicBuild.this::finished, this::overHole);
                    return Outcome.RUNNING;
                }
                if (pillarTop != null) return descend(p);
                if (++attempts > 8 || !reachable(pending[0])) { pending = null; defer(p, 400, "cannot reach a pillar base"); return Outcome.RUNNING; }
                heading = pending[0];
                child = hop(p, pending[0]);
                return Outcome.RUNNING;
            }
            // Reaching the block can leave us on its edge, particularly after a ladder dismount.
            // Center before jumping so momentum cannot carry the worker off the column.
            if (p.position().subtract(Vec3.atBottomCenterOf(pending[0])).horizontalDistance() > 0.22) {
                if (++attempts > 8) { defer(p, 400, "cannot center on a pillar base"); return Outcome.RUNNING; }
                var center = new Hop(pending[0]);
                center.keys = true;
                child = center;
                return Outcome.RUNNING;
            }
            pillarBase = pending[0];
            pillarTop = pending[1];
            child = SchematicPillar.up(tasks.claims(), scaffold, pending[0], pending[1], pendingBlock);
            pending = null;
            return Outcome.RUNNING;
        }

        /** A worker under the opposite eave cannot see the approach to the
         * far side. Walk around to inspect it before retrying the same rays.
         * Pick a direction from the plan, leaving terrain discovery to Walk. */
        private BlockPos outsideEdge(BlockPos pos) {
            int x = pos.getX() - origin.getX(), z = pos.getZ() - origin.getZ();
            int east = plan.width() - 1 - x, south = plan.length() - 1 - z;
            int nearest = Math.min(Math.min(x, east), Math.min(z, south));
            if (nearest < 0 || nearest > 2) return null;
            var side = nearest == z ? Direction.NORTH : nearest == south ? Direction.SOUTH
                    : nearest == x ? Direction.WEST : Direction.EAST;
            return pos.relative(side, nearest + 2).atY(origin.getY());
        }

        private boolean inspectEdge(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            if (job.pos().getY() < origin.getY() + 3 || !p.onGround()
                    || now < nextEdgeSurvey || p.getBlockY() > origin.getY() + 2) return false;
            var view = outsideEdge(job.pos());
            if (view == null || view.distSqr(p.blockPosition()) < (job.kind() == Kind.PLACE ? 16 : 4)
                    || !Protection.canWalk(p, view)
                    || tasks.claims().inYard(view, SchematicBuild.this)) return false;
            nextEdgeSurvey = now + 200;
            stances = null;
            columns = null;
            cursor = columnCursor = 0;
            triedHere = false;
            child = new Walk(view, 1.25).surfaceTrip(p.blockPosition());
            reason = "checking the outside of the roof";
            return true;
        }

        /** A wall can hide a nearby foundation. End the survey as soon as a click can be planned,
         * and leave a long detour for a builder approaching the floor from the other side. */
        private final class FloorSurvey implements Skill {
            private final BlockPos pos;
            private final Walk walk;
            private final int limit;
            private int ticks;

            FloorSurvey(EntityPlayerMPFake p, BlockPos pos) {
                this.pos = pos;
                // From a finished floor, the outside face can be the only
                // visible part of a covered perimeter block. Aim beyond the
                // edge so the walk does not stop on the inside of the wall.
                BlockPos view = pos;
                var edge = outsideEdge(pos);
                if (tries[job.target()] >= 2 && edge != null && !sight.known(pos) && Protection.canWalk(p, edge)) {
                    view = edge;
                } else if (away(p.blockPosition()) == 0 && finished(pos.above()) && !sight.known(pos)) {
                    for (var side : Direction.Plane.HORIZONTAL) {
                        if (away(pos.relative(side)) == 0) continue;
                        view = pos.relative(side, 2);
                        break;
                    }
                }
                walk = new Walk(view, view.equals(pos) ? 2.8 : 1.2);
                limit = 40 + (int) (Math.sqrt(p.blockPosition().distSqr(pos)) * 10);
            }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (done.get(job.target())) return Outcome.SUCCESS;
                if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0)) {
                    var budget = new int[]{take(2)};
                    if (observed(p, pos, budget) && (!level.getBlockState(pos).isAir()
                            || observed(p, pos.below(), budget))) return Outcome.SUCCESS;
                }
                if (++ticks > limit && p.onGround()) return Outcome.FAILED;
                var result = walk.tick(p);
                return result == Outcome.SUCCESS && !sight.known(pos) ? Outcome.FAILED : result;
            }

            @Override public String detail() { return "looking for floor at " + pos.toShortString(); }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return walk.yieldForRetreat(p); }
            @Override public void stop(EntityPlayerMPFake p) { walk.stop(p); }
        }

        /** Check one point directly when the regular site sweep misses it. */
        private boolean observed(EntityPlayerMPFake p, BlockPos pos, int[] budget) {
            if (sight.known(pos)) return true;
            if (budget[0] <= 0) return false;
            budget[0]--;
            var hit = Sight.ray(p, Vec3.atCenterOf(pos), 8, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS
                    && !pos.equals(hit.getBlockPos())) return false;
            sight.learn(pos);
            return sight.known(pos);
        }

        /** Reuse a paid column for the next course instead of dismantling it and rebuilding from the yard. */
        private boolean extendPillar(EntityPlayerMPFake p, Target target, ItemStack stack, int[] budget) {
            if (target == null || target.mode() != Mode.PLACE || pillarBase == null || !p.onGround()
                    || !pillarTop.equals(p.blockPosition()) || !scaffold.contains(pillarTop.below())
                    || job.pos().getY() <= pillarTop.getY()) return false;
            int existing = pillarTop.getY() - pillarBase.getY();
            int limit = Math.min(4, Math.min(24 - existing, job.pos().getY() + 1 - pillarTop.getY()));
            if (limit <= 0 || pillarTop.atY(job.pos().getY()).distSqr(job.pos()) > 18
                    || !observed(p, job.pos(), budget)) return false;
            var held = SchematicSupply.held(p);
            for (int rise = 1; rise <= limit && budget[0] > 0; rise++) {
                var top = pillarTop.above(rise);
                var step = top.below();
                if (targetAt(step) >= 0 || claimedFix.contains(step) || outstanding.contains(step)
                        || !passable(step) || !SchematicPillar.replaceable(level.getBlockState(step))
                        || !passable(top) || !observed(p, top.above(), budget) || !passable(top.above()) || !Protection.permits(p, step)
                        || !Protection.permits(p, top) || !Protection.permits(p, top.above())
                        || Place.occupied(p, step) || Place.occupied(p, top) || Place.occupied(p, top.above())) break;
                if (unbuilt(top.above()) || !reachable(top) || top.equals(missedFrom)) continue;
                var found = plan(p, top, stack, false, target, budget);
                if (found == null) continue;
                var block = scaffoldFor(p, held, rise, existing);
                if (block == null) break;
                // Keep the original base for the return trip. Every new step
                // still needs its own jump, claim, real click and payment.
                child = SchematicPillar.up(tasks.claims(), scaffold, pillarTop, top, block);
                pillarTop = top;
                aim = found;
                stances = null;
                return true;
            }
            return false;
        }

        /** No footing sees a block to break. Pillar up beside it with spare scaffold, as for a placement. */
        private boolean pillarTo(EntityPlayerMPFake p, BlockPos pos) {
            if (pillarTop != null || pos.getY() <= p.getBlockY() && pos.getY() == origin.getY()) return false;
            var held = SchematicSupply.held(p);
            for (var column : columns(p, pos)) {
                if (!reachable(column[0]) || pit(column[0])) continue;
                var eye = SchematicPlace.eye(level, column[1]);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                var hit = SchematicPlace.ray(p, eye, Vec3.atCenterOf(pos));
                if (veiled(hit, pos)) continue;
                int height = column[1].getY() - column[0].getY();
                String block = scaffoldFor(p, held, height);
                if (block == null && TreeRest.grown(level.getBlockState(pos)) && (block = timberFor(held, height)) != null)
                    for (int up = 0; up < height; up++) timberSteps.add(column[0].above(up));
                if (block == null) return false;
                pending = column;
                pendingBlock = block;
                return true;
            }
            return false;
        }

        /** Anything but the block itself on the line to it. The first leaf that grew in the way is worth a cut. */
        private boolean veiled(BlockHitResult hit, BlockPos pos) {
            if (hit != null && hit.getBlockPos().equals(pos)) return false;
            if (hit != null && veil == null && sight.known(hit.getBlockPos())) {
                var state = level.getBlockState(hit.getBlockPos());
                if (TreeRest.grown(state) && !TreeRest.wood(state)) veil = hit.getBlockPos().immutable();
            }
            return true;
        }

        /** A leaf hides the log from every side. Take the leaf first and come back for the log. */
        private boolean part(BlockPos leaf) {
            if (claimedFix.contains(leaf) || !permittedJob(leaf) || avoid.getOrDefault(leaf, 0) > level.getServer().getTickCount()
                    || !area().contains(Vec3.atCenterOf(leaf)) && tasks.claims().building(leaf)
                    || tasks.claims().inYard(leaf, SchematicBuild.this)) return false;
            release(job);
            obstructions.remove(leaf);
            claimedFix.add(leaf);
            job = new Job(Kind.CLEAR, -1, -1, leaf, null, null);
            stances = null;
            cursor = attempts = 0;
            return true;
        }

        /** Visible roof ledges still need a route up. Bound the route searches per list of stances. */
        private boolean needsClimb(EntityPlayerMPFake p, BlockPos feet) {
            return feet.getY() > p.getBlockY() + 1
                    && (!p.onGround() || ++climbs > 3 || route(p, feet, 600).size() <= 1);
        }

        /** Generic approach for clearing: any reachable stance that sees the block. */
        private Outcome approach(EntityPlayerMPFake p, BlockPos pos, String unused) {
            var climbing = pillarStep(p);
            if (climbing != null) return climbing;
            boolean shaft = false;
            if (stances == null) { stances = stances(p, pos); cursor = climbs = 0; veil = null; }
            while (cursor < stances.size()) {
                var feet = stances.get(cursor++);
                if (feet.equals(failedCutFrom) || feet.below().equals(pos) || !available(p, feet)) continue;
                if (job.kind() == Kind.REMOVE && pos.getY() < origin.getY() + 2 && pits.strands(feet, feet.getY(), pos)) continue;
                // Nobody walks up onto a crown. Take a known way up, or climb beside it.
                if (feet.getY() > p.getBlockY() + 1 && pillarTop == null && TreeRest.grown(level.getBlockState(pos))
                        && (++climbs > 3 || route(p, feet, 600).size() <= 1)) continue;
                var eye = SchematicPlace.eye(level, feet);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                var hit = SchematicPlace.ray(p, eye, level.getBlockState(pos).is(Blocks.SNOW)
                        ? Vec3.atBottomCenterOf(pos).add(0, .06, 0) : Vec3.atCenterOf(pos));
                if (veiled(hit, pos) || hole(p, feet)) continue;
                if (frontier >= n && needsClimb(p, feet)) continue;
                // A step left in a closed shaft is not worth getting shut in again.
                if (job.kind() == Kind.REMOVE && pits.trap(p, feet, level.getServer().getTickCount())) { shaft = true; continue; }
                if (++attempts > 12) break;
                if (noReturn(p, feet)) return Outcome.RUNNING;
                heading = feet;
                child = hop(p, feet);
                return Outcome.RUNNING;
            }
            if (attempts <= 12 && pillarTo(p, pos)) return Outcome.RUNNING;
            if (frontier >= n && (job.kind() == Kind.REMOVE || job.kind() == Kind.CLEAR) && inspectEdge(p))
                return Outcome.RUNNING;
            if (timber.contains(pos) && veil != null && part(veil) || steps(p)) return Outcome.RUNNING;
            // Nobody goes down into a ditch for one board either.
            if ((shaft || job.kind() == Kind.REMOVE && frontier >= n && doorstep(pos)) && fillTries.merge(pos, 1, Integer::sum) >= FILL_TRIES) {
                Olympus.LOG.info("event=schematic_step_left agent={} at={}", agent.alias(), pos.toShortString());
                outstanding.remove(pos);
                scaffold.remove(pos);
                helperOf.remove(pos);
                release(job);
                job = null;
                return Outcome.RUNNING;
            }
            // With the house done there is nothing else to do meanwhile, and the others move about.
            defer(p, frontier >= n ? 160 : 600, "cannot reach " + pos.toShortString());
            return Outcome.RUNNING;
        }

        private Outcome search(EntityPlayerMPFake p, String item) {
            int[] budget = {take(SEARCH_PER_WORKER)};
            if (budget[0] <= 0) return Outcome.RUNNING;
            try {
                return search(p, item, budget);
            } finally {
                // A worker that found its face on the first ray should leave
                // the other 699 available for teammates in this server tick.
                searchLeft += Math.max(0, budget[0]);
            }
        }

        private Outcome search(EntityPlayerMPFake p, String item, int[] budget) {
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
                    child = stepAside(p, aside);
                    reason = "making room at " + job.pos().toShortString();
                    return Outcome.RUNNING;
                }
            }
            int s = slot(p, item);
            var stack = p.getInventory().getItem(s);
            // A future head-height block does not obstruct a legal click now.
            if (p.onGround() && !p.blockPosition().equals(missedFrom) && (!triedHere || !p.blockPosition().equals(checkedFrom))) {
                checkedFrom = p.blockPosition();
                triedHere = true;
                aim = plan(p, p.blockPosition(), stack, pour, target, budget);
                if (aim != null) return click(p, item);
            }
            if (pillarTop == null) {
                if (stances == null) {
                    stances = stances(p, job.pos());
                    cursor = climbs = 0;
                    lofty = null;
                }
                while (cursor < stances.size() && budget[0] > 0) {
                    var feet = stances.get(cursor);
                    if (feet.equals(missedFrom) || !available(p, feet)) { cursor++; continue; }
                    var found = plan(p, feet, stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    cursor++;
                    // The navigator climbs one block at a time. Higher footing needs a known yard route,
                    // for example over a table or a finished course. Otherwise it is reached by pillar.
                    if (found != null && needsClimb(p, feet)) {
                        if (lofty == null) lofty = feet;
                        continue;
                    }
                    // Not down into a hole, and not where this very block closes the way back.
                    if (found != null && (hole(p, feet) || target != null && solid(job.want()) && pits.shutsIn(feet, job.pos()))) continue;
                    if (found != null) { aim = found; return Outcome.RUNNING; }
                }
                if (cursor < stances.size()) return Outcome.RUNNING;
                // No footing within reach. Pillar up from a free column beside the target.
                if (columns == null) {
                    // A blocked stance on a supported floor is a routing or
                    // crowding issue. Don't tower up for a downward click.
                    // Unknown support is a reason to approach and look, never to
                    // climb for a floor tile. The click checks its footing again.
                    boolean ground = target != null && target.y() == 0 && job.pos().getY() <= p.getBlockY();
                    columns = ground ? new ArrayList<>() : columns(p, job.pos());
                }
                while (columnCursor < columns.size() && budget[0] > 0) {
                    var column = columns.get(columnCursor);
                    if (!available(p, column[0])) { columnCursor++; continue; }
                    var found = plan(p, column[1], stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    columnCursor++;
                    if (found == null) continue;
                    int height = column[1].getY() - column[0].getY();
                    var held = SchematicSupply.held(p);
                    String block = scaffoldFor(p, held, height);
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
                    if (job.kind() == Kind.PLACE && tries[job.target()] >= 2
                            && job.pos().getY() > p.getBlockY() + 3 && Math.max(plan.width(), plan.length()) > 8) {
                        // The near and far rings must share a center. Shifting
                        // only the far ring to an off-center stance skips the
                        // columns just outside that side of the roof.
                        columns.addAll(columns(p, job.pos(), true));
                    }
                    var across = lofty == null || job.pos().getY() <= p.getBlockY() ? null : boarding(p, lofty);
                    // Nobody has seen the top of the structure yet, so no footing up there is known. After two
                    // misses, climb beside it to look, then plan from the pillar.
                    boolean lookout = across == null && job.kind() == Kind.PLACE
                            && SchematicOrder.needsLookout(target.y(), job.pos().getY() - p.getBlockY(),
                                    tries[job.target()], observedAt[job.target()], confirmed)
                            && (across = lookout(p, job.pos())) != null;
                    if (across != null) {
                        looking = lookout;
                        int height = across[1].getY() - across[0].getY();
                        var held = SchematicSupply.held(p);
                        String block = scaffoldFor(p, held, height);
                        if (block == null) return fetch(p, "dirt");
                        // Revisiting the same view will not uncover a new route until the build changes.
                        if (lookout) observedAt[job.target()] = confirmed;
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
                    // A course several blocks above an eave can be reached over finished roof stairs.
                    // Check both routes after finding a click, not for every nearby cell.
                    stances = new ArrayList<>(stances(p, job.pos()).stream().filter(f -> f.getY() >= top - 1
                            && f.getY() <= top + 4).toList());
                    // Try the landing that justified boarding before spending
                    // the limited route budget on closer interior floors.
                    if (lofty != null && stances.remove(lofty)) stances.addFirst(lofty);
                    cursor = 0;
                    climbs = 0;
                }
                while (cursor < stances.size() && budget[0] > 0) {
                    var feet = stances.get(cursor);
                    if (!available(p, feet)) { cursor++; continue; }
                    var found = plan(p, feet, stack, pour, target, budget);
                    if (budget[0] <= 0 && found == null) return Outcome.RUNNING;
                    cursor++;
                    if (found != null && ++climbs <= 6 && route(feet, pillarTop, 600).size() > 1
                            && route(p, feet, 600).size() > 1) { aim = found; return Outcome.RUNNING; }
                }
                if (cursor < stances.size() || extendPillar(p, target, stack, budget)) return Outcome.RUNNING;
                triedHere = false;
                stances = null;
                return descend(p);
            }
            if (job.kind() == Kind.PLACE && tries[job.target()] >= 4 && hangingLog(job.target())) {
                int glass = targetAt(job.pos().below());
                if (glass >= 0 && done.get(glass) && (paidHere.get(glass) || restoredGlass.get(glass))
                        && sealedWindows.size() < 16) sealedWindows.add(job.pos().below());
            }
            if (target != null && tries[job.target()] > 0 && inspectEdge(p)) return Outcome.RUNNING;
            if (job.kind() != Kind.TEMP && steps(p) || job.kind() == Kind.PLACE && helper(p)) return Outcome.RUNNING;
            if (job.kind() == Kind.PLACE && tries[job.target()] % 8 == 0)
                Olympus.LOG.info("event=schematic_no_click agent={} at={} from={} stances={} columns={}", agent.alias(),
                        job.pos().toShortString(), p.blockPosition().toShortString(), stances == null ? 0 : stances.size(),
                        columns == null ? 0 : columns.size());
            // Early in a survey the crew may not yet have seen headroom for
            // even one pillar. Let the first landing retry a nearby wall cell
            // before the crew builds past it and has to climb a second time.
            boolean surveying = columns != null && columns.isEmpty() && p.isWithinBlockInteractionRange(job.pos(), 0);
            int retry = target != null && tries[job.target()] == 0 && (target.y() == 0 || surveying) ? 20 : 300;
            defer(p, retry, "no reachable click for " + job.pos().toShortString());
            return Outcome.RUNNING;
        }

        /** Below the floor of the plan there are only holes. Look before going down there. */
        private boolean hole(EntityPlayerMPFake p, BlockPos feet) {
            return feet.getY() < origin.getY() && pits.trap(p, feet, level.getServer().getTickCount());
        }

        /** The bottom of a hole nobody has looked at from inside: open as far as the crew knows, but with no known way back. */
        private boolean noReturn(EntityPlayerMPFake p, BlockPos feet) {
            if (feet.getY() >= Math.min(p.getBlockY(), origin.getY()) - 1 || away(feet) > 0
                    || route(feet, p.blockPosition(), 600).size() > 1) return false;
            pits.mark(feet, level.getServer().getTickCount());
            return true;
        }

        /** A column from the bottom of a hole leads back into it. */
        private boolean pit(BlockPos base) {
            return base.getY() < origin.getY() && pits.pit(base, level.getServer().getTickCount());
        }

        private boolean solid(BlockState want) {
            return !want.getCollisionShape(level, job.pos()).isEmpty() && !(want.getBlock() instanceof DoorBlock);
        }

        private SchematicPlace.Aim plan(EntityPlayerMPFake p, BlockPos feet, ItemStack stack, boolean pour, Target target,
                                        int[] budget) {
            if (pour) return SchematicPlace.pourPlan(p, feet, job.pos(), target.mode() == Mode.WATERLOG, budget);
            var current = level.getBlockState(job.pos());
            var want = job.want();
            if (target != null && soilReady(target, current)) {
                if (budget[0]-- <= 0) return null;
                var eye = SchematicPlace.eye(level, feet);
                var point = Vec3.atBottomCenterOf(job.pos()).add(0, 0.9995, 0);
                var hit = SchematicPlace.ray(p, eye, point);
                return hit != null && hit.getBlockPos().equals(job.pos()) && hit.getDirection() == Direction.UP
                        ? new SchematicPlace.Aim(feet, job.pos(), Direction.UP, SchematicPlace.inside(hit), false) : null;
            }
            if (target != null && target.mode() == Mode.POT && current.is(Blocks.FLOWER_POT)) {
                if (budget[0]-- <= 0) return null;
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
            // A teammate may have stepped into the gap since the job was claimed.
            if (target != null && closesExit(job.target(), pos)) {
                drop();
                return Outcome.RUNNING;
            }
            var inside = shutsIn(p, pos, job.want());
            if (inside != null) return letOut(p, inside, pos);
            if (Place.occupied(p, pos) && (target == null || target.mode() != Mode.WATERLOG)) {
                if (++missed > 40) defer(p, 200, "work space occupied at " + pos.toShortString());
                return Outcome.RUNNING;
            }
            // A side click can span a hole. Look through the intended ground cell
            // before covering it, including when the first yard sweep missed the gap.
            if (target != null && target.y() == 0 && target.mode() != Mode.BUCKET && level.getBlockState(pos).isAir()) {
                var below = pos.below();
                if (!sight.known(below)) {
                    var hit = Sight.soil(p, Vec3.atBottomCenterOf(pos).add(0, -0.02, 0));
                    if (hit != null && (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                            || hit.getBlockPos().equals(below))) sight.learn(below);
                }
                foundation(pos);
                if (footing.contains(below)) {
                    drop();
                    return Outcome.RUNNING;
                }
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
                    else { placements++; paidHere.set(job.target()); }
                    return Outcome.RUNNING;
                }
                if (target != null && (soilReady(target, level.getBlockState(pos))
                        || target.mode() == Mode.POT && level.getBlockState(pos).is(Blocks.FLOWER_POT))) {
                    if (!Craft.select(p, s)) return Outcome.RUNNING;
                    var hit = Sight.aim(p, aim.support(), aim.point());
                    aim = null;
                    if (hit != null) {
                        if (target.mode() == Mode.POT) UseBlock.click(p, hit);
                        else UseBlock.transform(p, hit);
                        placements++;
                        paidHere.set(job.target());
                    } else if (++missed > 6) defer(p, 300, "cannot use the tool at " + pos.toShortString());
                    return Outcome.RUNNING;
                }
                var result = SchematicPlace.click(p, pos, job.want(), s, aim);
                switch (result) {
                    case PLACED -> {
                        placements++;
                        aim = null;
                        if (job.kind() == Kind.PLACE) {
                            paidHere.set(job.target());
                            return Outcome.RUNNING;
                        }
                        if (job.kind() == Kind.FILL) footing.remove(pos);
                        if (job.kind() == Kind.TEMP) {
                            if (job.temp() >= 0) tempPlaced.set(job.temp());
                            outstanding.add(pos.immutable());
                        }
                        claimedFix.remove(pos);
                        boolean more = job.kind() == Kind.TEMP && job.temp() < 0;
                        job = null;
                        if (more) nextStep(p);
                    }
                    case PARTIAL -> {
                        if (target != null) paidHere.set(job.target());
                        placements++; aim = null; cursor = 0; stances = null;
                    }
                    case WRONG -> {
                        placements++;
                        aim = null;
                        Olympus.LOG.info("event=schematic_wrong_state agent={} at={} want={} got={}", agent.alias(),
                                pos.toShortString(), BlockStateParser.serialize(job.want()), BlockStateParser.serialize(level.getBlockState(pos)));
                        if (++attempts > 3) defer(p, 900, "cannot reach the exact state at " + pos.toShortString());
                        else child = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount()));
                    }
                    case MISSED, REFUSED -> {
                        // The planned stance may have been centred differently, or another
                        // builder walked across it. Re-aim from the real eye once before walking.
                        aim = result == SchematicPlace.Click.MISSED && missed == 0 && target != null
                                && target.mode() == Mode.PLACE ? SchematicPlace.plan(p, p.blockPosition(),
                                pos, job.want(), p.getInventory().getItem(s), new int[]{take(96)}) : null;
                        if (aim == null) missedFrom = p.blockPosition().immutable();
                        if (++missed > 6) {
                            // A glancing click from one stance should not park the last
                            // nearby tile for 15 seconds and force two long walks.
                            int retry = target != null && tries[job.target()] == 0 ? 1 : 300;
                            defer(p, retry, "placement refused at " + pos.toShortString() + ": " + SchematicPlace.why);
                        }
                    }
                }
                return Outcome.RUNNING;
            } finally {
                tasks.claims().release(this);
            }
        }

        /** This block would shut somebody in. It waits, and a teammate in there is asked to step out. The builder
         * itself goes round and places it from the other side. */
        private Outcome letOut(EntityPlayerMPFake p, Player inside, BlockPos pos) {
            int now = level.getServer().getTickCount();
            if (now >= nextSpared) Olympus.LOG.info("event=schematic_spared agent={} at={} inside={} feet={}", agent.alias(),
                    pos.toShortString(), inside.getScoreboardName(), inside.blockPosition().toShortString());
            nextSpared = now + 100;
            if (inside == p) {
                missedFrom = p.blockPosition().immutable();
                aim = null;
                if (++missed > 6) defer(p, 300, "no way to place " + pos.toShortString() + " from outside");
                return Outcome.RUNNING;
            }
            for (var m : members) if (m.body == inside) {
                m.wayOut = pos.immutable();
                m.wayOutUntil = now + 100;
            }
            avoid.put(pos.immutable(), now + 40);
            drop();
            return Outcome.RUNNING;
        }

        /** A placed block needs one more use. Only the next survey of its actual state can finish the job. */
        private Outcome finishClick(EntityPlayerMPFake p, BlockPos pos, int toolSlot) {
            if (!p.onGround() || !p.isWithinBlockInteractionRange(pos, 0)) return approach(p, pos, null);
            if (++clicksLeft > 32) defer(p, 300, "could not adjust " + pos.toShortString());
            else if (tasks.claims().acquire(p, pos, this)) {
                try {
                    if (toolSlot >= 0 && !Craft.select(p, toolSlot)) return Outcome.RUNNING;
                    if (!SchematicPlace.toggle(p, pos, toolSlot >= 0)) return approach(p, pos, null);
                } finally {
                    tasks.claims().release(this);
                }
            }
            return Outcome.RUNNING;
        }

        private boolean needsToggle(Target target, BlockState actual) {
            var want = SchematicRules.State.parse(BlockStateParser.serialize(plan.state(target)));
            var have = SchematicRules.State.parse(BlockStateParser.serialize(actual));
            for (var e : want.properties().entrySet()) {
                if (SchematicRules.policy(want.id(), e.getKey()) != SchematicRules.Policy.CLICK) continue;
                String now = have.properties().get(e.getKey());
                if (now == null || now.equals(e.getValue())) continue;
                if (SchematicRules.clicks(want.id(), e.getKey(), now, e.getValue()) > 0) return true;
            }
            return false;
        }
    }

    /** A short stance change on the navigator. Fails as soon as the navigator finds no way. */
    private final class Hop implements Skill {
        private final BlockPos feet;
        private final Navigator route = new Navigator();
        private int ticks, still, stall, limit;
        private Vec3 anchor;
        private boolean keys;
        private Navigator.Result last;
        private String detail = "stepping";

        Hop(BlockPos feet) { this.feet = feet.immutable(); }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            // Base the deadline on the original distance. A shrinking allowance
            // can expire on arrival, before the worker has even stopped sliding.
            if (ticks == 0) limit = 60 + (int) Math.sqrt(feet.distSqr(p.blockPosition())) * 20;
            // A chest, path or farmland can raise the landing by more than the
            // navigator's vertical tolerance. Aim at its actual standing height.
            double y = ground().stand(cell(feet));
            if (Double.isNaN(y) || !Protection.canWalk(p, feet) || !Protection.canWalk(p, feet.above())) {
                detail = "step lost its footing";
                return Outcome.FAILED;
            }
            var goal = new Vec3(feet.getX() + 0.5, y, feet.getZ() + 0.5);
            if (++ticks > limit) {
                var gap = goal.subtract(p.position());
                detail = String.format(java.util.Locale.ROOT, "step timed out (%s, gap %.2f/%.2f, speed %.3f, ground %s)", last,
                        gap.horizontalDistance(), gap.y, p.getDeltaMovement().horizontalDistance(), p.onGround());
                return Outcome.FAILED;
            }
            if (keys) return Follow.keys(p, goal, this::stopped);
            var result = route.leg(p, goal, true);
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
        private final java.util.function.BooleanSupplier seen;
        private final int patience;
        private int ticks;

        Peek(BlockPos feet, Direction side) { this(feet, side, 100, () -> false); }

        /** @param seen whether there is nothing left to look at */
        Peek(BlockPos feet, Direction side, int patience, java.util.function.BooleanSupplier seen) {
            this.patience = patience;
            this.seen = seen;
            edge = Vec3.atBottomCenterOf(feet).add(side.getStepX() * 0.4, 0, side.getStepZ() * 0.4);
            detail = "looking down over the edge toward " + feet.relative(side).toShortString();
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > patience || !p.isAlive() || p.isInLiquid() || ticks % 5 == 0 && seen.getAsBoolean()) return Outcome.SUCCESS;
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

    private static final class Stand implements Skill {
        private int ticks;
        @Override public Outcome tick(EntityPlayerMPFake p) { return ++ticks > 10 ? Outcome.SUCCESS : Outcome.RUNNING; }
        @Override public String detail() { return "letting a teammate climb first"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }

    /** Walk a yard route one cell at a time. The navigator still checks and performs every step. */
    private final class Follow implements Skill {
        private final List<SchematicRoute.Step> steps;
        private int index = 1, ticks, still, stall;
        private Vec3 anchor;
        private Navigator route = new Navigator();
        private boolean direct, onRun, leaving, changed;
        private String detail = "following the yard route";

        Follow(List<SchematicRoute.Step> steps) { this.steps = steps; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var step = steps.get(index);
            boolean last = index == steps.size() - 1;
            var goal = new Vec3(step.feet().x() + 0.5, step.y(), step.feet().z() + 0.5);
            if (step.ladder() != null) return climb(p, step, goal, last);
            var feet = new BlockPos(step.feet().x(), step.feet().y(), step.feet().z());
            if (!Protection.canWalk(p, feet) || !Protection.canWalk(p, feet.above())
                    || !SchematicRoute.intact(ground(), steps.get(index - 1), step)) {
                changed = true;
                detail = "route step to " + step.feet() + " changed";
                return Outcome.FAILED;
            }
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

        /** Recheck the whole run before and during the climb. A teammate can remove temporary footing. */
        private boolean intact(EntityPlayerMPFake p, SchematicRoute.Step step) {
            var yard = ground();
            var ladder = step.ladder();
            var from = steps.get(index - 1);
            if (yard.stand(from.feet()) != from.y() || yard.stand(step.feet()) != step.y()
                    || !yard.floor(ladder.foot()) || !yard.clear(ladder.top().offset(0, 1, 0))
                    || !yard.clear(ladder.top().offset(0, 2, 0))) return false;
            for (var c = ladder.foot(); c.y() <= ladder.top().y(); c = c.offset(0, 1, 0)) {
                if (!ladder.facing().equals(yard.rung(c)) || !Protection.permits(p, new BlockPos(c.x(), c.y(), c.z()))) return false;
            }
            var dest = new BlockPos(step.feet().x(), step.feet().y(), step.feet().z());
            return Protection.permits(p, dest) && Protection.permits(p, dest.above());
        }

        /** Enter the shaft, climb by pressing the wall or slide down hands-free, then step off onto the landing. */
        private Outcome climb(EntityPlayerMPFake p, SchematicRoute.Step step, Vec3 goal, boolean last) {
            var ladder = step.ladder();
            var foot = ladder.foot();
            var shaft = new Vec3(foot.x() + 0.5, foot.y(), foot.z() + 0.5).subtract(p.position());
            boolean up = step.y() > steps.get(index - 1).y();
            if (++ticks > 50 + (ladder.top().y() - foot.y()) * 14 || !healthy(p) || !MenuActions.canUseMenu(p)
                    || shaft.horizontalDistance() > 1.8 || shaft.y > 0.1 || !intact(p, step)) {
                detail = "ladder to " + step.feet() + " interrupted at " + p.blockPosition().toShortString() + " after " + ticks + " ticks";
                Survival.inputs(p).stopMovement();
                return Outcome.FAILED;
            }
            var gap = goal.subtract(p.position());
            Survival.inputs(p).setSneaking(false).setSprinting(false).start(ActionType.JUMP, null);
            if (!onRun && p.getBlockX() == foot.x() && p.getBlockZ() == foot.z()
                    && (p.onClimbable() || shaft.horizontalDistance() < 0.3)) onRun = true;
            if (!onRun) {
                Navigator.steer(p, shaft, true);
                return Outcome.RUNNING;
            }
            if (up) {
                // A room can open beside the top rung instead of over the wall. Rise above its carpet first.
                if (gap.y < (goal.y > ladder.top().y() + 0.5 ? 0.05 : -0.22)) leaving = true;
                if (gap.y > 0.18) leaving = false;
            } else if (p.onGround() && Math.abs(gap.y) < 0.3) leaving = true;
            if (leaving) {
                int before = index;
                var result = walk(p, goal, gap, last);
                if (index != before || result == Outcome.SUCCESS)
                    Olympus.LOG.info("event=schematic_ladder agent={} direction={} to={}", p.getGameProfile().name(),
                            up ? "up" : "down", step.feet());
                return result;
            }
            if (up) {
                var wall = shaft.add(-ladder.facing().x(), 0, -ladder.facing().z());
                Navigator.steer(p, wall, true);
            } else {
                // Release forward motion before hitting the backing, or the collision would make us climb.
                Navigator.steer(p, shaft, shaft.horizontalDistance() > 0.3);
            }
            return Outcome.RUNNING;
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
            direct = onRun = leaving = false;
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
        private final java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds;
        private final BlockPos base, top;
        private final String block;
        final boolean down;
        private int air, ticks, centering;
        private boolean escape;
        private BlockPos landing;
        private BlockPos launch;

        static boolean replaceable(BlockState state) {
            return state.isAir() || state.is(Blocks.SHORT_GRASS) && state.canBeReplaced()
                    || state.is(Blocks.SNOW) && state.getValue(BlockStateProperties.LAYERS) == 1;
        }
        private SchematicBreak cut;
        private BlockPos cutting;
        private String detail;

        private SchematicPillar(Claims claims, Set<BlockPos> scaffold, BlockPos base, BlockPos top, String block, boolean down,
                                java.util.function.Predicate<BlockPos> finished, java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds) {
            this.holds = holds;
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
            return new SchematicPillar(claims, scaffold, base, top, block, false, cell -> false, (p, cell) -> false);
        }

        static SchematicPillar escape(Claims claims, Set<BlockPos> scaffold, BlockPos base, String block) {
            var step = up(claims, scaffold, base, base.above(), block);
            step.escape = true;
            return step;
        }

        /** @param holds whether the block under this player keeps them out of a hole. It stays for the crew to build over */
        static SchematicPillar down(Claims claims, Set<BlockPos> scaffold, BlockPos base, java.util.function.Predicate<BlockPos> finished,
                                    java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds) {
            return new SchematicPillar(claims, scaffold, base, null, null, true, finished, holds);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 2400 || !p.isAlive() || p.isInLiquid()) return fail("unsafe pillar");
            return down ? descend(p) : climb(p);
        }

        private Outcome climb(EntityPlayerMPFake p) {
            var feet = p.blockPosition();
            if (p.onGround() && feet.equals(top)) return Outcome.SUCCESS;
            if (feet.getX() != top.getX() || feet.getZ() != top.getZ()) return fail("off the column");
            if (p.onGround()) {
                if (air > 0) return fail("landed without adding a scaffold block");
                // Two builders in a one-cell pocket cannot center simultaneously.
                // Jump on the same beat so the first legal click lifts both.
                boolean shared = escape && Place.occupied(p, feet);
                if (shared) {
                    Survival.inputs(p).setForward(0).setStrafing(0);
                    if (p.level().getServer().getTickCount() % 8 != 0) return Outcome.RUNNING;
                }
                // A landing can drift a few hundredths each jump. Let the
                // builder stabilize on this tread instead of abandoning an
                // entire tall pillar over cumulative horizontal motion.
                var gap = Vec3.atBottomCenterOf(feet).subtract(p.position());
                if (!shared && (gap.horizontalDistance() > 0.20 || p.getDeltaMovement().horizontalDistance() > 0.01)) {
                    if (++centering > 24 || !Follow.healthy(p)) return fail("cannot settle on the column");
                    Navigator.steer(p, gap, gap.horizontalDistance() > 0.18);
                    return Outcome.RUNNING;
                }
                centering = 0;
                Survival.inputs(p).setForward(0).setStrafing(0);
                var head = feet.above(2);
                if (!p.level().getBlockState(head).getCollisionShape(p.level(), head).isEmpty()
                        || !Protection.permits(p, head)) return fail("no headroom");
                if (!replaceable(p.level().getBlockState(feet)) || !Protection.permits(p, feet))
                    return fail("obstructed scaffold cell");
                if (slot(p, block) < 0) return fail("missing scaffold material");
                launch = feet.immutable();
                Survival.inputs(p).start(ActionType.JUMP, Action.once());
                air = 1;
                return Outcome.RUNNING;
            }
            if (air == 0) return Outcome.RUNNING;
            if (++air > 14) return fail("jump too low");
            // Only the cell just vacated can be used, even if a collision changes the jump.
            var cell = launch;
            if (p.getY() < cell.getY() + 1.02) return Outcome.RUNNING;
            var state = p.level().getBlockState(cell);
            if (escape && scaffold.contains(cell) && !replaceable(state)) return Outcome.RUNNING;
            if (!replaceable(state) || !Protection.permits(p, cell)) return fail("scaffold cell changed");
            int slot = slot(p, block);
            if (slot < 0 || !Craft.select(p, slot)) return fail("no " + block + " for the pillar");
            // In a shared pocket the ray to the middle crosses the other worker.
            // Aim straight down through our own side of the gap instead.
            var point = escape ? new Vec3(p.getX(), cell.getY() - 0.02, p.getZ())
                    : Vec3.atBottomCenterOf(cell).add(0, -0.02, 0);
            var hit = state.isAir() ? null : Sight.aim(p, cell, point);
            if (hit == null) hit = Sight.aim(p, cell.below(), point);
            if (hit == null || hit.getDirection() != Direction.UP
                    || SchematicPlace.predict(p, p.getMainHandItem(), hit, cell) == null) return Outcome.RUNNING;
            if (!claims.acquire(p, cell, this)) return fail("pillar cell claimed");
            var placedItem = p.getMainHandItem().getItem();
            int before = p.getInventory().countItem(placedItem);
            var inputs = Survival.inputs(p);
            inputs.setSneaking(true);
            try {
                UseBlock.click(p, hit);
            } finally {
                inputs.setSneaking(false);
                claims.release(this);
            }
            if (p.level().getBlockState(cell).getBlock().asItem() != placedItem
                    || p.getInventory().countItem(placedItem) != before - 1)
                return fail("pillar placement unconfirmed");
            scaffold.add(cell.immutable());
            air = 0;
            detail = "pillaring at " + cell.toShortString();
            return Outcome.RUNNING;
        }

        private Outcome descend(EntityPlayerMPFake p) {
            if (cut != null) {
                // A normal cut walks to the nearest drop. On a narrow pillar
                // that can steer us off the edge toward an earlier drop.
                // Hold the claim until landing, then let vanilla pick up the
                // drop while we mine the next step. Collect normally at base.
                boolean landedOnPillar = false;
                if (p.level().getBlockState(cutting).isAir()) {
                    Survival.inputs(p).setForward(0).setStrafing(0);
                    if (!p.onGround()) return Outcome.RUNNING;
                    landedOnPillar = scaffold.contains(p.blockPosition().below());
                }
                var outcome = landedOnPillar ? Outcome.SUCCESS : cut.tick(p);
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
            if (!scaffold.contains(under) || holds.test(p, under)) return Outcome.SUCCESS;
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
            Survival.inputs(p).setForward(0).setStrafing(0);
            claims.release(this);
        }
    }

    Map<String, Integer> due() { return SchematicPlan.sorted(remaining); }
    int prefilled() { return prefilled; }
    double volunteerDemand() {
        return CrewOrder.volunteerDemand(width(), depth(), n - done.cardinality(), members.size());
    }
    Set<BlockPos> pillars() { return scaffold; }
}
