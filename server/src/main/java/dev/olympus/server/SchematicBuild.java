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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private static final int MARGIN = 6, ROUTE_EXPANSIONS = 2500, CORNER_EXPANSIONS = 600;
    /** Preferred first. A block the plan still needs is only used from surplus. */
    private static final int[] NO_TEMPS = {};
    private static final List<String> SCAFFOLD = List.of("dirt", "netherrack", "cobbled_deepslate", "cobblestone");

    private final SchematicPlan plan;
    private final String title;
    private final Tasks tasks;
    private final SchematicArchive archive;
    /** Set when this is no new building but the missing part of one that stands. */
    private final RepairCase mend;
    private final List<SchematicMaterials.Recipe> recipes;
    final BlockPos origin;
    /** Names the site to its furnaces. */
    private final BlockPos hearth;
    private final List<String> workers;
    private final List<Worker> members = new ArrayList<>();
    private final Set<String> relieved = new HashSet<>();
    private final int n;
    private final BitSet exterior;
    private final BitSet done, busy, parked, attempted;
    // A rescan may observe the placement before its owner ticks again.
    private final BitSet paidHere = new BitSet();
    private final BitSet restoredGlass = new BitSet();
    private final Set<BlockPos> sealedWindows = new LinkedHashSet<>();
    private final BitSet openWindows = new BitSet();
    private final BitSet restoredChests = new BitSet();
    private final boolean resumed;
    private final int[] missing, tries, parkedUntil, helpers, observedAt, facesDue, countedAt;
    /** What a click could start from when a target was last looked at, see {@link #face(int, int)}. */
    private final byte[] faces;
    private static final byte FACED = 0, ASKEW = 1, NONE = 2;
    /** Targets without a reachable click, which rest until something beside them changes. */
    private final BitSet resting = new BitSet();
    /**
     * Those that a builder missed without a place planned for them, a stair of the far eaves tried from the ridge. Nobody tries
     * them that way for a while. Whoever finds a place with a click on them may go there at once.
     */
    private final BitSet untried = new BitSet();
    /** Who stands where a block belongs, and since when. One entry for each cell that had to wait. */
    private record Standing(java.util.UUID who, int since, int last) {}
    private final Map<BlockPos, Standing> standing = new HashMap<>();
    /** A resident inside the plan who is not on the crew. Forgotten when it has left. */
    private static final class Guest {
        /** Landings tried from up on the house. */
        final Set<BlockPos> leapt = new HashSet<>();
        /** The crew needs the place where it stands. */
        boolean asked;
        int walks, next;
    }
    private final Map<java.util.UUID, Guest> guests = new HashMap<>();
    /** Since when somebody up on the house has been looking for a way off, of the crew or not. */
    private final Map<java.util.UUID, StuckUp> stuckUp = new HashMap<>();
    /** Since when a target has been left to a teammate who has the block in the pack. */
    private final Map<Integer, Integer> leftSince = new HashMap<>();
    private final int[][] dependents;
    /** The unbuilt target directly below each target that must come first, or -1. A block never caps an open cell. */
    private final int[] beneath;
    private final int[] cellTarget;
    private final Map<String, Integer> remaining = new HashMap<>();
    /** A supply failure delays procurement only. Someone arriving with the exact item can still install it. */
    private final Map<String, Integer> supplyRetry = new HashMap<>();
    /** Since when open work for an item has been left to those who have it, and hand-overs since the last block of it. */
    private final Map<String, Integer> waiting = new HashMap<>(), passes = new HashMap<>();
    private final EmptyTrips empties = new EmptyTrips();
    private final GiftTally gifts = new GiftTally();
    private final Sought sought = new Sought();
    private final GatherPace pace = new GatherPace();
    private final SparePieces spares = new SparePieces();
    /** Where somebody looked round for a tree beside the site and found none. */
    private final GivenUpTrees treeless = new GivenUpTrees();
    /** Blocks around such a place, and ticks that count as the wait there. */
    private static final int BARE = 24, BARE_WAIT = 200;
    /** Rock the plan needs, looked up this often, and the tick since which logs are kept out of the wall for a pickaxe. */
    private static final int ROCK_AGE = 40;
    private int rockDue, rockHeads, rockPlaces, rockAt = -ROCK_AGE, keptSince = -1;
    /** A helper found nothing to do. Ask nobody else until then, and the same one later still. */
    private int quietUntil;
    final Approaches idled = new Approaches();
    private final Map<String, Integer> timberBatches = new HashMap<>();
    private final Map<Integer, int[]> tempsFor = new HashMap<>();
    private final Map<Integer, Integer> carpetAfterTable = new HashMap<>();
    private final BitSet tempPlaced;
    /** Those of them that were taken away for their own target, because they shut its last open side. Never laid twice. */
    private final BitSet tempSpent = new BitSet();
    /** Temporary blocks the crew placed that still stand. Keyed by world position. */
    private final LinkedHashSet<BlockPos> outstanding = new LinkedHashSet<>();
    /** Those of them that the receipt named after a restart. */
    private final Set<BlockPos> restored = new HashSet<>();
    /** Temporary faces and the target each one serves. A face comes down once its target is built. */
    private final Map<BlockPos, Integer> helperOf = new HashMap<>();
    private final SiteStats stats = new SiteStats();
    private final SiteIdle idling = new SiteIdle();
    private final Set<BlockPos> scaffold = new HashSet<>() {
        @Override public boolean add(BlockPos pos) {
            boolean fresh = super.add(pos);
            if (fresh) { stats.raised(); altered(pos); }
            return fresh;
        }
        @Override public boolean remove(Object pos) {
            boolean gone = super.remove(pos);
            if (gone) stats.lowered();
            if (gone && yard != null && pos instanceof BlockPos at) yard.changed(at.getX(), at.getY(), at.getZ());
            return gone;
        }
    };
    private final ArrayDeque<BlockPos> obstructions = new ArrayDeque<>();
    private final Set<BlockPos> indoorSnow = new LinkedHashSet<>();
    private int weatherCursor, finalSnowChecks;
    /** What nobody could get at, and whether the crew itself had put it there. With any of it standing the site is not built. */
    private final Map<BlockPos, Boolean> abandoned = new LinkedHashMap<>();
    /** Those of them that somebody would not step off. They go back to the crew's list as soon as nobody stands there. */
    private final Set<BlockPos> underfoot = new HashSet<>();
    private final SupportPlan.Stay stays = new SupportPlan.Stay();
    private static final int ROUNDS = 5, ROUND = 400;
    private int fewest = Integer.MAX_VALUE, rounds, roundEnd;
    /** Indoor cells without a way in, such as a hollow wall. After six of those nobody looks for more. */
    private final Set<BlockPos> shut = new HashSet<>();
    private int dead;
    private final ArrayDeque<BlockPos> fills = new ArrayDeque<>();
    private final Set<BlockPos> footing = new HashSet<>();
    /** The part of it that somebody else fills. */
    private final Set<BlockPos> ground = new HashSet<>();
    private static final int FILL_TRIES = 4;
    private final FoundationWork groundwork = new FoundationWork(new FoundationWork.View() {
        @Override public boolean open(SchematicRoute.Cell at) { return passable(pos(at)); }
        @Override public boolean solid(SchematicRoute.Cell at) { return sight.known(pos(at)) && !passable(pos(at)); }
        @Override public boolean missing(SchematicRoute.Cell at) {
            int t = targetAt(pos(at));
            return t >= 0 && !done.get(t) && tries[t] < 2 * FILL_TRIES && plan.targets.get(t).mode() != Mode.BUCKET;
        }
        @Override public boolean wall(SchematicRoute.Cell at) {
            int t = targetAt(pos(at));
            return t >= 0 && !done.get(t) && tries[t] < 2 * FILL_TRIES && plan.stage[t] == SchematicOrder.SOLID && plan.deps[t].length == 0
                    && plan.targets.get(t).mode() == Mode.PLACE;
        }
        @Override public boolean taken(SchematicRoute.Cell at) {
            int t = targetAt(pos(at));
            return t >= 0 && busy.get(t);
        }
        @Override public boolean inside(SchematicRoute.Cell at) {
            int x = at.x() - origin.getX(), z = at.z() - origin.getZ();
            return x >= 0 && z >= 0 && x < plan.width() && z < plan.length();
        }
    });
    /** Footing on top of the walls round a shaft, and no more than that. */
    private static final int RIM = 12;
    /** Places up on a house that are looked over for a way down, at least. */
    private static final int ALOFT = 240;
    /** Jobs put off one after the other before a builder asks whether it can get anywhere at all. */
    private static final int FRUITLESS = 6;
    /** Ticks a climb has the cells round it to itself, and ticks it may take at all. Bare hands need 600 for rock. */
    private static final int CLIMB_ROOM = 200, CLIMB_LIMIT = 1500;
    /** Blocks walked without getting away from where the walk began. */
    private static final int PACES = 10;
    /** Blocks of soil brought to the foundation in one trip. */
    private static final int SOIL = 8;
    /** Where this crew has found earth beside its site, and where there was none. */
    private final EarthSpots earth = new EarthSpots();
    /** Places beside the plot where somebody of the crew saw ground at the height of the floor. 24 at most. */
    private final Set<BlockPos> levelGround = new HashSet<>();
    private final Map<BlockPos, Integer> fillTries = new HashMap<>();
    private final Set<BlockPos> claimedFix = new HashSet<>();
    /** The rest of the steps up to a door that the crew could not get to. */
    private final ArrayDeque<BlockPos> entry = new ArrayDeque<>();
    private static final int LOOKS_AHEAD = 12;
    private int looksAhead, nextAhead, reachTick;
    private final ClickSurvey survey;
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
    /** Who lays what from where, see {@link Worker#station}. */
    private final SiteStations stations;
    private YardMemo yard;
    /** For every kind of block of the plan: the neighbors to click and the side to look at. */
    private final byte[] entrySides, entryLook;
    private int topTick = -1, topRow;
    /** Holes the crew stays out of, and who would be shut in by a block. */
    private final SitePits pits = new SitePits(this::ground);
    /** Temporary blocks whose removal failed. Each waits before the crew tries again. Never forgotten. */
    private final Map<BlockPos, Integer> fixWait = new HashMap<>();
    private static final int FEW_STONES = 4;
    /** Since when a temporary block or one of the last stones on the plot is left to somebody who has the pickaxe for it. */
    private final Map<BlockPos, Integer> toolSince = new HashMap<>();
    /** Crafting tables the crew placed for its own recipes. Each is a temporary block until cleanup takes it down. */
    private final Set<BlockPos> benches = new HashSet<>();
    private int scanned, frontier, finished, confirmed, prefilled, placements, lastRecord, searchTick, searchLeft;
    /** Targets before doors and liquids. Doors close the way in and water spreads, so both wait for zero. */
    private int openWork;
    private static final int RETRY_ALL = 200;
    /** Work ticks between two lines about what the crew did with its time. */
    private static final int REPORT = 1200;
    private int nextRetry;
    private final int window;
    /** Cells that a worker went to see and did not get a view of, and until when nobody tries again. */
    private final Map<BlockPos, Integer> blind = new HashMap<>();
    private int nextGlance, misses;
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
        this(plan, origin, crew, tasks, archive, recipes, resume, null);
    }

    /** One turn of a repair. Its receipts are the damage record and the repair's own list of steps. */
    SchematicBuild(SchematicPlan plan, List<Agent> crew, Tasks tasks, List<SchematicMaterials.Recipe> recipes, RepairCase mend) {
        this(plan, mend.draft.origin(), crew, tasks, null, recipes, mend.receipt(plan), mend);
    }

    private SchematicBuild(SchematicPlan plan, BlockPos origin, List<Agent> crew, Tasks tasks, SchematicArchive archive,
                           List<SchematicMaterials.Recipe> recipes, SchematicArchive.Site resume, RepairCase mend) {
        if (crew.isEmpty() || crew.size() > MAX_WORKERS) throw new IllegalArgumentException("Choose one to twenty-five workers");
        this.plan = plan;
        title = StudioDesigns.title(plan.name);
        this.tasks = tasks;
        this.archive = archive;
        this.mend = mend;
        this.recipes = SchematicPlan.executable(recipes);
        this.origin = origin.immutable();
        // What one turn of a repair has put on the fire is there for the next.
        hearth = mend == null || mend.site == null ? this.origin : mend.site.corner();
        if (mend == null) SiteDamage.remember(plan);
        survey = new ClickSurvey(plan.width(), plan.length());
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
        facesDue = new int[n];
        countedAt = new int[n];
        faces = new byte[n];
        helpers = new int[n];
        for (int t = 0; t < n; t++) if (plan.stage[t] < SchematicOrder.CLOSING) openWork++;
        window = Math.max(384, 96 * crew.size());
        ordered = crew.size();
        stations = new SiteStations(n);
        entrySides = new byte[plan.entries.length];
        entryLook = new byte[plan.entries.length];
        for (int e = 0; e < plan.entries.length; e++) if (plan.entries[e] != null && plan.entries[e].state() != null) {
            entrySides[e] = (byte) SiteStations.sides(plan.entries[e].state());
            entryLook[e] = (byte) SiteStations.look(plan.entries[e].state());
        }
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
        if (plan.grounded) {
            var doors = List.copyOf(DoorSteps.exits(DoorSteps.of(plan)));
            if (mend == null) exits.addAll(doors);
            earth.keep(at -> DoorSteps.lane(doors, at.x() - origin.getX(), at.z() - origin.getZ()));
        }
        // Build each column from the bottom. A cap over an unbuilt cell can leave it with no open face, for
        // example a wall over a missing floor cell. Doors and liquids close last anyway, and a block hanging
        // from the one above, such as a lantern, must wait for its support instead.
        beneath = new int[n];
        int layer = plan.width() * plan.length();
        for (int t = 0; t < n; t++) {
            int cell = plan.targets.get(t).cell();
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
            beneath[t] = b >= 0 && b != t && plan.waitsFor(t, b) ? b : -1;
        }
        for (var t : plan.targets) {
            remaining.merge(t.item(), t.units(), Integer::sum);
            if (t.mode() == Mode.POT) remaining.merge(plan.entry(t).extra(), 1, Integer::sum);
        }
        for (String item : remaining.keySet()) {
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
        resumed = resume != null;
        if (resume != null) {
            var bits = resume.done();
            for (int cell : plan.chestPairs.keySet()) if (bits.get(cellTarget[cell])) restoredChests.set(cellTarget[cell]);
            for (int t = bits.nextSetBit(0); t >= 0 && t < n; t = bits.nextSetBit(t + 1)) attempted.set(t);
            for (var p : resume.temporary()) {
                var pos = new BlockPos(p.get(0), p.get(1), p.get(2));
                outstanding.add(pos);
                restored.add(pos);
                timberSteps.add(pos);
                if (p.size() == 4) benches.add(pos);
            }
            for (int i = 0; i < plan.temps.size(); i++) {
                var temp = plan.temps.get(i);
                var pos = origin.offset(temp.x(), temp.y(), temp.z());
                if (outstanding.contains(pos) && !benches.contains(pos)) propOf.put(pos, i);
            }
        }
    }

    // ---- Views ----

    String fingerprint() { return plan.fingerprint; }
    String file() { return plan.name; }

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
    @Override boolean builds(java.util.UUID player) {
        for (var m : members) if (!m.ended && m.body != null && m.body.getUUID().equals(player)) return true;
        return false;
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

    private boolean signedOff;
    boolean active() { return !paused && !signedOff && finished < workers.size(); }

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
        return !paused && done.cardinality() == n && clean() ? "built" : "stopped";
    }

    /** No step, bench or snow of the site is left, and nothing the crew has seen still stands in the way of the drawing.
     * A log out of reach is settled by {@link #limbsWait}. */
    private boolean clean() {
        abandoned.keySet().removeIf(pos -> level.getBlockState(pos).isAir());
        obstructions.removeIf(pos -> level.getBlockState(pos).isAir() || finished(pos));
        return abandoned.isEmpty() && swept();
    }

    private boolean swept() {
        return outstanding.isEmpty() && scaffold.isEmpty() && indoorSnow.isEmpty() && timber.containsAll(obstructions);
    }

    private String leftover() {
        return "cannot get at " + abandoned.size() + (abandoned.size() == 1 ? " leftover block at " : " leftover blocks, the first at ")
                + abandoned.keySet().iterator().next().toShortString();
    }

    /**
     * Every target is done and something still lies about. Everybody may try again each round, and one block less starts the
     * count anew. After the last round it is written down as left, so that nobody stays for ever and nobody calls it built.
     */
    private void lastRounds(int now) {
        if (fieldOver(now)) return;
        // Not while somebody is at it, unless that takes ten rounds.
        if (now < roundEnd + 10 * ROUND && members.stream().anyMatch(m -> !m.ended && (m.job != null || m.child != null || m.pillarTop != null))) return;
        var open = new LinkedHashMap<BlockPos, Boolean>();
        for (var pos : outstanding) open.put(pos, true);
        for (var pos : scaffold) open.put(pos, true);
        for (var pos : indoorSnow) open.putIfAbsent(pos, false);
        for (var pos : obstructions) if (!timber.contains(pos)) open.putIfAbsent(pos, false);
        if (open.isEmpty() || open.size() >= fewest && now < roundEnd) return;
        rounds = open.size() < fewest ? 0 : rounds + 1;
        fewest = open.size();
        roundEnd = now + ROUND;
        if (rounds < ROUNDS) {
            for (var m : members) m.avoid.keySet().removeAll(open.keySet());
            fixWait.keySet().removeAll(open.keySet());
            return;
        }
        outstanding.clear();
        scaffold.clear();
        indoorSnow.clear();
        obstructions.removeAll(open.keySet());
        abandoned.putAll(open);
        Olympus.LOG.info("event=schematic_left name={} count={} at={}", plan.name, abandoned.size(),
                abandoned.keySet().stream().limit(8).map(BlockPos::toShortString).toList());
    }

    private final FieldSteps field = new FieldSteps();

    /** Nothing is left but steps out in the field, and nobody has got at them for a while. The house is done without. Not while
     * somebody is up on a pillar for one. Goes over what is left once, every twenty ticks for each builder without work. */
    private boolean fieldOver(int now) {
        var far = java.util.stream.Stream.concat(outstanding.stream(), scaffold.stream()).filter(this::afield).distinct().toList();
        long near = java.util.stream.Stream.concat(outstanding.stream(), scaffold.stream()).filter(pos -> !afield(pos)).count() + indoorSnow.size()
                + obstructions.stream().filter(pos -> !timber.contains(pos)).count();
        if (!field.over(now, (int) near, far.size()) || members.stream().anyMatch(m -> !m.ended && m.pillarTop != null)) return false;
        far.forEach(this::leaveInField);
        return true;
    }

    /** A step of the crew's own past the margin of the house. A workbench is no ground, and is always fetched. */
    private boolean afield(BlockPos pos) { return away(pos) > MARGIN && !benches.contains(pos); }

    private void leaveInField(BlockPos pos) {
        field.leave(pos);
        outstanding.remove(pos);
        scaffold.remove(pos);
        helperOf.remove(pos);
        fixWait.remove(pos);
        // The stair and the lid of a stone pit are earth of the crew's own as well.
        if (level == level.getServer().overworld() && !tasks.claims().pits.owns(pos)) tasks.claims().leftSteps.add(pos);
        Olympus.LOG.info("event=schematic_field_step name={} at={} away={}", plan.name, pos.toShortString(), away(pos));
    }

    /** What a crew stands on. */
    static boolean footing(BlockState state) { return SCAFFOLD.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath()); }

    boolean built() { return !active() && state().equals("built"); }
    /** What nobody has found within reach, once all that holds the house up stands. Null while there is other work. */
    private String unfound() {
        if (notFound.isEmpty() || Trim.structure(remaining)) return null;
        var names = notFound.stream().filter(item -> !plan.bill.containsKey(item) || remaining.getOrDefault(item, 0) > 0).sorted().limit(4)
                .map(item -> item.replace('_', ' ')).toList();
        return names.isEmpty() ? null : String.join(", ", names) + ": nobody knows a place";
    }
    /** Why the site waits, in the words of a player, or null. */
    private String obstacle() {
        String unfound = unfound();
        return unfound == null ? blocker : unfound;
    }

    private final ComeOut comeOut = new ComeOut();

    /** Everybody of the crew who is shut in gets asked again, and climbs out or goes through a door. One look at each. */
    private boolean anybodyShutIn(int now) {
        var in = members.stream().filter(m -> m.closedIn(now)).toList();
        for (var m : in) m.askedIn = false;
        if (!in.isEmpty()) Olympus.LOG.info("event=schematic_shut_inside name={} who={}", plan.name, in.stream().map(m -> m.agent.alias()).toList());
        return !in.isEmpty();
    }

    private boolean idleAll() { return members.stream().allMatch(m -> m.job == null && m.child == null); }

    /** Nobody has anything to do, and nothing burns for the site either. */
    boolean idle() {
        // Asked for the first time before the crew has set foot on the site.
        if (level == null) return idleAll();
        int now = level.getServer().getTickCount();
        return idleAll() && remaining.entrySet().stream().allMatch(left -> left.getValue() <= 0 || SiteKiln.smelting(tasks.claims(), hearth, left.getKey(), now) == 0);
    }

    /** Somebody is out for material or makes some. The last furnace somebody has been to says nothing once the job is dropped. */
    boolean fetching() { return !scouting().isEmpty() || members.stream().anyMatch(m -> !m.ended && (m.fetching || m.job != null && m.kiln != null)); }
    String blocker() { return !abandoned.isEmpty() ? leftover() : obstacle(); }

    String status() {
        if (mend != null) return mend.report();
        int left = n - done.cardinality();
        return title + " " + plan.width() + "x" + plan.height() + "x" + plan.length() + " | " + state() + " | "
                + done.cardinality() + "/" + n + " placements" + (!abandoned.isEmpty() ? " | " + leftover() : left > 0 && obstacle() != null ? " | " + obstacle() : "")
                + (shutDoors.isEmpty() ? "" : " | " + DoorSteps.told(shutDoors));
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
            if (!worker.ended && sought(worker.child) instanceof String item) inputs.add(item);
            else if (!worker.ended && worker.child instanceof SiteErrand errand && errand.out()) inputs.add(errand.load().item());
        return inputs;
    }

    /** What a worker has gone out to find, or null. One of them goes for each material. */
    private static String sought(Skill trip) {
        return trip instanceof MaterialTrip wild ? wild.item() : trip instanceof QuartzTrip nether ? nether.item()
                : trip instanceof SlateTrip slate ? slate.item() : trip instanceof MobDropOrder hunt ? hunt.item()
                : trip instanceof LavaMine ? "obsidian" : null;
    }

    Skill member(Agent agent) {
        var worker = new Worker(agent, false);
        members.add(worker);
        return worker;
    }

    /** An idle resident can join a live build without extending the owner's
     * assignment. The original crew still owns cancellation and completion. */
    Skill volunteer(Agent agent, EntityPlayerMPFake p) {
        // Full inventories can be precisely what the site needs. Selection, including
        // procurement or a storage visit, happens after the worker reaches the yard.
        return takes(agent, p) ? join(agent, p, !scannedAll ? "survey" : "construction and supplies") : null;
    }

    /** Whether this resident could join now. Changes nothing, so it may be asked before anybody stops their own work. */
    boolean takes(Agent agent, EntityPlayerMPFake p) {
        if (!active() || cleanup || frontier >= n || members.size() >= MAX_WORKERS
                || workers.contains(agent.alias()) || members.stream().anyMatch(m -> m.agent.equals(agent))
                || p.level().dimension() != net.minecraft.world.level.Level.OVERWORLD
                || level != null && p.level() != level || !approaches.ready(agent, p.level().getServer().getTickCount()))
            return false;
        // The original crew can all be in transit after a restart. A resident already
        // on site can start the survey even before the first priority worker arrives.
        if (!scannedAll && away(p.blockPosition()) > 16) return false;
        if (scannedAll && obstructions.isEmpty() && fills.isEmpty()) {
            int now = level.getServer().getTickCount();
            boolean available = false;
            for (int k = frontier, left = window; k < n && left > 0; k++) {
                int t = plan.order[k];
                if (done.get(t)) continue;
                left--;
                if (ready(t, now)) { available = true; break; }
            }
            if (!available) return false;
        }
        return !CaveAscent.underBank(p) || away(p.blockPosition()) <= 10 && p.getBlockY() >= origin.getY() - 4
                || LoadedReturn.forSite(tasks, p, arrival(p.blockPosition()), 4) != null;
    }

    /** Here to help for a while. A more urgent job may call this resident away. */
    boolean volunteers(Agent agent) { return members.stream().anyMatch(m -> m.volunteer && !m.ended && m.agent.equals(agent)); }

    private Skill join(Agent agent, EntityPlayerMPFake p, String activity) {
        var worker = new Worker(agent, true);
        worker.body = p;
        members.add(worker);
        Olympus.LOG.info("event=schematic_join agent={} workers={} material={}", agent.alias(), members.size(), activity);
        return worker;
    }

    void finished(Tasks.Completion result) {
        var agent = result.agent();
        if (paused || signedOff || !workers.contains(agent.alias()) || vacancies.containsKey(agent)) return;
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
        // A worker can be recovering before reaching the job. Once the last
        // builder has checked the whole site, that walk must not hold the yard.
        boolean verified = scannedAll && cleanup && frontier >= n && done.cardinality() == n
                && finalSnowChecks == 0 && members.stream().anyMatch(m -> m.agent.equals(agent) && m.inspected)
                && members.stream().allMatch(m -> m.job == null && m.pillarTop == null && m.child == null) && clean();
        if (++finished == workers.size() || verified) {
            signedOff = true;
            record(true);
            // A resumed site has boxes from an earlier session. HomeReceipts goes through its whole receipt.
            if (built() && !resumed) tasks.homes.receipt(HomeStores.key(plan.fingerprint, origin), StudioDesigns.title(plan.name),
                    HomeStores.boxes(plan, origin, paidHere));
            tasks.claims().releaseYard(this);
            Olympus.LOG.info("event=schematic_finished name={} placed={} total={} prefilled={} clicks={} ticks={} state={}",
                    plan.name, done.cardinality(), n, prefilled, placements, ticks(), state());
        }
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
        if (mend != null) return mend.report() + ".";
        String tally = title() + " has " + done.cardinality() + " of " + n + " blocks at " + rally().toShortString() + ". ";
        if (!active()) return tally + "Work stopped" + (!abandoned.isEmpty() ? ": " + leftover() + "." : blocker == null ? "." : ": " + blocker + ".");
        var hands = new HashSet<>(workers);
        hands.removeAll(relieved);
        for (var m : members) if (m.volunteer && !m.ended) hands.add(m.agent.alias());
        return tally + (hands.isEmpty() ? "New builders are on their way."
                : hands.size() + (hands.size() == 1 ? " builder is" : " builders are") + " on it.")
                + (obstacle() == null ? "" : " Right now: " + obstacle() + ".");
    }

    int ticks() { return level == null || startTick < 0 ? 0 : level.getServer().getTickCount() - startTick; }
    int verified() { return done.cardinality(); }
    int total() { return n; }
    int clicks() { return placements; }
    /** Cells still to look at, to clear or to fill before blocks go in. */
    int groundwork() { return plan.model.cells().length - scanned + unseen.size() + obstructions.size() + fills.size(); }
    /** What everybody here waits for, or null. */
    String trouble() { return !abandoned.isEmpty() ? leftover() : unfound() != null ? unfound() : blocker != null && idleAll() ? blocker : null; }
    int containers() { return (int) plan.targets.stream().filter(t -> t.item() != null && (t.item().endsWith("chest") || t.item().equals("barrel"))).count(); }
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
            // A crew that is clearing up takes along what others left on its ground.
            if (now % 100 == 0 || frontier >= n) Workshop.handOver(level, frontier >= n ? 0 : Workshop.ABANDONED, this::inSite, this::benched);
            if (!ground.isEmpty() && now % 20 == 0) groundwork(now);
            if (!scannedAll) scan();
            else rescan();
            if (now % 10 == 0 && !exits.isEmpty()) doorSteps(p);
            if (!underfoot.isEmpty() && now % 40 == 0) freed();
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
            for (int t = attempted.nextSetBit(0); t >= 0; t = attempted.nextSetBit(t + 1))
                if (done.get(t) && plan.targets.get(t).item().equals("glass")) restoredGlass.set(t);
            attempted.clear();
            // Clear the highest obstructions first so nothing collapses onto a worker.
            var sorted = new ArrayList<>(obstructions);
            sorted.sort(Comparator.comparingInt((BlockPos b) -> b.getY()).reversed());
            obstructions.clear();
            obstructions.addAll(sorted);
            // The crew's own blocks from before a restart stay on this list until they are down. Every later receipt still
            // names them, nothing is finished without them, and cleanup leaves alone what somebody else has put there since.
            outstanding.removeIf(temp -> level.getBlockState(temp).isAir());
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
            // It stood when the repair was planned, or it is off the damage record: back already, or somebody wants it as it is.
            if (mend != null && (mend.given(i) || SiteDamage.target(level, pos) == null)) {
                markDone(t);
                return true;
            }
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
            else if (y == 0 && SiteSpoil.sweeps(actual) && !plan.state(target).is(actual.getBlock())) obstruct(pos, actual);
            if (y == 0 && plan.grounded && target.mode() != Mode.BUCKET) foundation(pos);
            return true;
        }
        short e = plan.model.cells()[i];
        if (e < 0) return true;
        var mode = plan.entries[e].mode();
        if (mend == null && mode == Mode.AIR && y == 0 && exterior.get(i)
                && SiteGround.natural(BuiltInRegistries.BLOCK.getKey(actual.getBlock()).getPath())) return true;
        // Weather on a roof is fine, even after multiple layers accumulate.
        // Indoor layers are handled separately, including late snowfall.
        if (mode == Mode.AIR && actual.is(Blocks.SNOW)) return true;
        // A repair clears only what slid down there, never a torch or a chair somebody has put there since.
        if (mode == Mode.AIR && mend != null && !(actual.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)) return true;
        boolean clear = mode == Mode.AIR || mode == Mode.SECONDARY;
        // Replaceable vegetation disappears under a placement, but no click
        // follows an explicit air cell. Clear the grass there by hand.
        if (clear && !actual.isAir() && actual.getFluidState().isEmpty()
                && (!actual.canBeReplaced() || mode == Mode.AIR && (actual.is(Blocks.SHORT_GRASS)
                || actual.is(Blocks.TALL_GRASS) || actual.is(Blocks.FERN) || actual.is(Blocks.LARGE_FERN)))
                && !(mode == Mode.SECONDARY && actual.is(plan.entries[e].state().getBlock()))) obstruct(pos, actual);
        return true;
    }

    /** Doorways whose ground is still to be judged, the way before the others, and what is to be dug there for which one. */
    private final List<DoorSteps.Exit> exits = new ArrayList<>();
    private final Set<SchematicRoute.Cell> doorWay = new HashSet<>();
    private final Map<BlockPos, DoorSteps.Exit> doorEarth = new HashMap<>();
    private final Map<BlockPos, Integer> doorMisses = new HashMap<>();
    private static final int DOOR_MISSES = 6;

    /** The bank before a doorway goes with the plot. A few looks for each doorway, until it is open or nobody may dig there. */
    private void doorSteps(EntityPlayerMPFake p) {
        for (var exit : List.copyOf(exits)) {
            var stair = DoorSteps.stair(exit, bank(p), doorWay);
            if (stair.unseen()) continue;
            if (stair.refused() != null) {
                leaveBank(exit, stair.refused());
                continue;
            }
            if (stair.cells().isEmpty()) {
                exits.remove(exit);
                if (doorEarth.containsValue(exit)) Olympus.LOG.info("event=schematic_door_steps at={} blocks={}", outside(exit).toShortString(),
                        java.util.Collections.frequency(doorEarth.values(), exit));
                continue;
            }
            doorWay.addAll(stair.way());
            // What lies under the turf shows only once the turf is gone.
            for (var cell : stair.cells()) {
                var pos = fromCorner(cell);
                if (sight.known(pos) && doorEarth.putIfAbsent(pos, exit) == null) obstructions.add(pos);
            }
        }
    }

    /** Doorways nobody gets to. The owner hears of it. */
    private final List<DoorSteps.Shut> shutDoors = new ArrayList<>();

    private void leaveBank(DoorSteps.Exit exit, String why) {
        exits.remove(exit);
        shutDoors.add(new DoorSteps.Shut(exit, why));
        obstructions.removeIf(pos -> doorEarth.get(pos) == exit);
        Olympus.LOG.info("event=schematic_bank_left at={} reason=\"{}\"", outside(exit).toShortString(), why);
    }

    /** Ground that somebody could not clear waits for the next try. Before a doorway there is an end to that. */
    private void clearLater(BlockPos pos, String why) {
        var exit = doorEarth.get(pos);
        if (exit == null) obstructions.addLast(pos);
        else if (exits.contains(exit)) {
            if (doorMisses.merge(pos, 1, Integer::sum) < DOOR_MISSES) obstructions.addLast(pos);
            else leaveBank(exit, why);
        }
    }

    private BlockPos fromCorner(SchematicRoute.Cell cell) { return origin.offset(cell.x(), cell.y(), cell.z()); }
    private BlockPos outside(DoorSteps.Exit exit) { return origin.offset(exit.x(), exit.feet(), exit.z()); }
    /** On the steps before a doorway. No earth, no column and no step of anybody goes there. */
    private boolean beforeDoorway(BlockPos pos) {
        return doorWay.contains(new SchematicRoute.Cell(pos.getX() - origin.getX(), pos.getY() - origin.getY(), pos.getZ() - origin.getZ()));
    }

    private DoorSteps.View bank(EntityPlayerMPFake p) {
        return new DoorSteps.View() {
            @Override public DoorSteps.Is at(SchematicRoute.Cell cell) {
                var pos = fromCorner(cell);
                if (!sight.known(pos)) return DoorSteps.Is.UNSEEN;
                var state = level.getBlockState(pos);
                if (state.getFluidState().isEmpty() && (state.getCollisionShape(level, pos).isEmpty() || state.is(Blocks.SNOW) || state.getBlock() instanceof LeavesBlock)
                        || scaffold.contains(pos) || outstanding.contains(pos)) return DoorSteps.Is.OPEN;
                return Excavate.allowed(state) && owned(pos) ? DoorSteps.Is.EARTH : DoorSteps.Is.SHUT;
            }
            private boolean owned(BlockPos pos) {
                return !tasks.claims().inYard(pos, SchematicBuild.this) && !tasks.claims().building(pos) && Protection.permits(p, pos);
            }
            @Override public boolean wet(SchematicRoute.Cell cell) {
                var pos = fromCorner(cell);
                return sight.known(pos) && !level.getBlockState(pos).getFluidState().isEmpty();
            }
            @Override public String why(SchematicRoute.Cell cell) {
                var pos = fromCorner(cell);
                return (owned(pos) ? "" : "not ours to dig: ") + BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath() + " at " + pos.toShortString();
            }
        };
    }

    private void obstruct(BlockPos pos, BlockState actual) {
        // A step of the crew's own from before a restart is no obstruction. Nothing waits for it: whoever builds in its cell
        // takes it out first, and otherwise it goes at the end with the rest.
        if (outstanding.contains(pos) && ownStep(pos, actual) || scaffold.contains(pos) && timberSteps.contains(pos)) return;
        obstructions.add(pos);
        if (TreeRest.wood(actual)) timber.add(pos);
    }

    /** Of a kind the crew climbs on or works at. Something else in the cell of a step has been put there since by somebody else. */
    private boolean ownStep(BlockPos pos, BlockState actual) {
        String here = BuiltInRegistries.BLOCK.getKey(actual.getBlock()).getPath();
        return SCAFFOLD.contains(here) || here.equals("grass_block") || (here.equals("crafting_table") || here.equals("stonecutter")) && benches.contains(pos)
                || timberSteps.contains(pos) && (TreeRest.wood(actual) || actual.is(BlockTags.PLANKS));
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

    /** The nearest indoor cell nobody of this crew has seen, as after a restart. One pass over the rooms, once nothing else is left to do. */
    private BlockPos unseenRoom(BlockPos here) {
        BlockPos best = null;
        if (dead < 6) for (int i : plan.indoorAir) {
            var pos = origin.offset(i % plan.width(), i / (plan.width() * plan.length()), i / plan.width() % plan.length());
            if (!sight.known(pos) && !shut.contains(pos) && (best == null || pos.distSqr(here) < best.distSqr(here))) best = pos;
        }
        return best;
    }

    /**
     * The open cell nearest to here that can be seen from the ground and that nobody has looked at. While somebody has seen
     * other cells that are really open, only one of a material that the packs have enough of for those, see {@link DarkCells}: the
     * walls of a house that lacks its last tiles. A crew went off for a hundred boards for them, and they stood.
     */
    private BlockPos darkest(BlockPos here, int now) {
        var open = new HashMap<String, Integer>();
        var dark = new HashMap<String, BlockPos>();
        var due = new HashMap<String, Integer>();
        for (int k = frontier, left = window; k < n && left > 0; k++) {
            if (done.get(plan.order[k])) continue;
            left--;
            var target = plan.targets.get(plan.order[k]);
            var pos = at(target);
            if (sight.known(pos)) {
                // One that stands is marked by the next pass over the site.
                if (!complete(target, level.getBlockState(pos))) open.merge(target.item(), target.units(), Integer::sum);
                continue;
            }
            due.merge(target.item(), target.units(), Integer::sum);
            if (pos.getY() - origin.getY() > SchematicPlace.REACH || blind.getOrDefault(pos, 0) > now) continue;
            dark.merge(target.item(), pos, (one, other) -> other.distSqr(here) < one.distSqr(here) ? other : one);
        }
        if (!open.isEmpty()) {
            var held = new HashMap<String, Integer>();
            if (!dark.isEmpty()) for (var m : members) if (!m.ended && m.body != null) SchematicSupply.held(m.body).forEach((item, count) -> held.merge(item, count, Integer::sum));
            dark.keySet().removeIf(item -> !DarkCells.first(open.getOrDefault(item, 0), due.get(item), held.getOrDefault(item, 0)));
        }
        return dark.values().stream().min(Comparator.comparingDouble(pos -> pos.distSqr(here))).orElse(null);
    }

    /** A look that showed nothing rules out this one cell for a minute. After four in a row the crew stops looking for as long. */
    private void noView(Agent agent, BlockPos pos, int now) {
        Olympus.LOG.info("event=schematic_glance_failed agent={} at={}", agent.alias(), pos.toShortString());
        blind.values().removeIf(until -> until <= now);
        blind.put(pos, now + 1200);
        if (++misses < 4) return;
        misses = 0;
        nextGlance = now + 1200;
    }

    private GroundCut groundCut;
    private int groundCutAt = -1;

    /** The highest layers of what is in the way. Found at most once a tick, in at most {@link GroundCut#MOST} cells. */
    private GroundCut groundCut(int now) {
        if (groundCutAt != now) {
            groundCutAt = now;
            groundCut = new GroundCut(obstructions, workers.size(), pos -> timber.contains(pos) || level.getBlockState(pos).getBlock() instanceof LeavesBlock);
        }
        return groundCut;
    }

    /** This one has a pickaxe, the house needs one more at the rock, and there is a place for it. One pass over the crew. */
    private boolean digs(Worker worker, EntityPlayerMPFake p, int now) {
        if (!awaited || FieldTools.level(p, "pickaxe") < 1 || Math.max(worker.shunned.getOrDefault("cobblestone", 0), supplyRetry.getOrDefault("cobblestone", 0)) > now) return false;
        picksDue(now);
        return members.stream().filter(m -> m != worker && !m.ended && m.child instanceof SiteErrand errand && ToolWood.rock(errand.load().item())).count()
                < Math.min(rockHeads, rockPlaces);
    }

    private int buriedAt = -20, buried;
    private final GroundTime groundTime = new GroundTime();

    /** Ground of the plot that nobody has seen yet because other ground lies on it. Counted once a second, over the cells of the plot. */
    private int buried(int now) {
        if (now - buriedAt < 20) return buried;
        buriedAt = now;
        var top = new int[plan.width() * plan.length()];
        java.util.Arrays.fill(top, -1);
        for (var pos : obstructions) {
            int x = pos.getX() - origin.getX(), z = pos.getZ() - origin.getZ();
            if (x >= 0 && z >= 0 && x < plan.width() && z < plan.length()) top[z * plan.width() + x] = Math.max(top[z * plan.width() + x], pos.getY() - origin.getY());
        }
        return buried = GroundShare.buried(top, unseen);
    }

    /** How many are at the ground, of how many, how many the crew wants there, and for how many loads others are to go. For the log. */
    private String diggers(int now) {
        int crew = 0, clearing = 0, loads = trips(now);
        for (var m : members) {
            if (m.ended || m.body == null) continue;
            crew++;
            if (m.job != null && m.job.kind() == Kind.CLEAR) clearing++;
        }
        return "diggers=" + clearing + "/" + crew + " wanted=" + GroundShare.clearing(crew, obstructions.size() + clearing, buried(now), loads) + " loads=" + loads;
    }

    /** Why a plot stays open: too few at the ground, no open layer, or cells that nobody gets at. For the log, once in 400 ticks, one pass over crew and cells. */
    private String front(int now) {
        int lowest = groundCut(now).lowest(), open = 0, refused = 0;
        for (var pos : obstructions) {
            if (pos.getY() < lowest) continue;
            open++;
            if (members.stream().anyMatch(m -> m.avoid.getOrDefault(pos, 0) > now)) refused++;
        }
        var out = new java.util.TreeMap<String, Integer>();
        for (var m : members) if (!m.ended && m.child instanceof SiteErrand errand) out.merge(errand.load().item(), 1, Integer::sum);
        return "known=" + obstructions.size() + " open=" + open + " refused=" + refused + " lowest=" + (lowest - origin.getY()) + " unseen=" + unseen.size() + " buried=" + buried(now)
                + " " + diggers(now) + " out=" + out + " " + groundTime.line();
    }

    /**
     * This one has something for the fire, and there is a furnace for it or the stones for one. At a lodge of the 25th somebody came home
     * with thirty-three stones at tick 2,820, cleared ground with them until 5,100 and then went to the pit again. One plan a second for
     * each of those who carry some.
     */
    private boolean lights(Worker worker, EntityPlayerMPFake p, int now) {
        if (!awaited || !scannedAll || cleanup || frontier >= n) return false;
        if (now - worker.lightsAt < 20) return worker.lights;
        worker.lightsAt = now;
        worker.lights = false;
        var held = SchematicSupply.held(p);
        if (SiteKiln.raw(held) < 4) return false;
        var loads = tasks.claims().loads;
        var home = SiteKiln.cell(hearth);
        boolean place = loads.free(home, SiteKiln.cell(p.blockPosition()), now) != null || loads.count(home, now) < kilns()
                && (held.containsKey("furnace") || Math.max(benchless.getOrDefault("furnace", 0), worker.shunned.getOrDefault("furnace", 0)) <= now && supply().own(held) > 0);
        return worker.lights = place && supply().burns(held);
    }

    /**
     * Enough others are at the ground already, and this one can go for a load now. Whoever has a cell in reach takes it
     * first. One pass over the crew, and one over the cells only when the crew has hands to spare.
     */
    private boolean hauls(Worker worker, EntityPlayerMPFake p, int now) {
        if (now < worker.nextErrand || worker.pillarTop != null || !p.onGround()) return false;
        boolean lights = lights(worker, p, now);
        int loads = trips(now);
        if (loads == 0 && !lights) return false;
        int crew = 0, clearing = 0;
        for (var m : members) {
            if (m.ended || m.body == null) continue;
            crew++;
            if (m != worker && m.job != null && m.job.kind() == Kind.CLEAR) clearing++;
        }
        boolean digs = digs(worker, p, now);
        // To the furnace and back is a short way, so one other is enough for that.
        if (clearing < (lights ? 1 : GroundShare.others(crew, obstructions.size() + clearing, buried(now), loads, digs))) return false;
        // In the middle of the ground there is always one more cell in reach.
        if (lights || digs) return true;
        var eye = p.getEyePosition();
        for (var pos : obstructions) if (eye.distanceToSqr(Vec3.atCenterOf(pos)) <= SchematicPlace.REACH * SchematicPlace.REACH
                && !worker.avoids(pos, now) && !claimedFix.contains(pos)) return false;
        return true;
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
        // A hole can turn out to be deeper than it looked from the yard. Four gaps a tick, in turn.
        for (int k = Math.min(4, fills.size()); k > 0; k--) {
            var gap = fills.removeFirst();
            fills.addLast(gap);
            foundation(gap.atY(origin.getY()));
        }
    }

    private void foundation(BlockPos pos) {
        // A bridge hangs between its towers. Earth under it would be a wall that nobody drew and nobody takes away.
        if (!plan.grounded) return;
        for (int depth = 1; depth <= 3; depth++) {
            var below = pos.below(depth);
            // A hole deeper than the crew has seen is left for the cell above to reveal.
            if (!sight.known(below)) return;
            var s = level.getBlockState(below);
            if (s.isFaceSturdy(level, below, Direction.UP) || !s.canBeReplaced() && s.getFluidState().isEmpty()) return;
            // Nobody goes down into a pit to fill it from its bottom, and from the rim it is out of reach. A lid carries the floor.
            if (mend != null && mend.groundWork(level.getServer().getTickCount()) && Craters.open(level, new net.minecraft.world.phys.AABB(below)) > 0) {
                footing.add(below.immutable());
                ground.add(below.immutable());
                continue;
            }
            if (depth > 1 && !footing.contains(below) && overPit(below)) return;
            if (given(below)) continue;
            if (footing.add(below.immutable())) fills.addFirst(below.immutable());
        }
    }

    /** Under a damaged building the crater crew fills the ground. What it has done or left is judged again. */
    private void groundwork(int now) {
        for (var pos : List.copyOf(ground)) if (!mend.groundWork(now) || Craters.open(level, new net.minecraft.world.phys.AABB(pos)) == 0) {
            ground.remove(pos);
            footing.remove(pos);
            if (sight != null) sight.learn(pos);
            foundation(pos.atY(origin.getY()));
        }
    }

    private boolean overPit(BlockPos at) {
        while (passable(at.below()) && at.getY() > origin.getY() - 8) at = at.below();
        return pits.pit(at, level.getServer().getTickCount());
    }

    /** The bottom of a deep hole is out of reach from the edge. A lid on top is enough. Sand and doors need the ground. */
    private boolean given(BlockPos fill) {
        int depth = origin.getY() - fill.getY();
        var tile = fill.above(depth);
        int t = depth > 1 ? -1 : targetAt(tile);
        boolean needed = t >= 0 && (plan.state(plan.targets.get(t)).getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                || !plan.state(plan.targets.get(t)).canSurvive(level, tile));
        return FoundationWork.given(fillTries.getOrDefault(fill, 0), depth, needed);
    }

    /** So little is left that a pause only keeps everybody waiting, see {@link LastBlocks}. */
    private boolean few() { return scannedAll && LastBlocks.few(n - confirmed - prefilled, members.size()); }

    /** Another miss of this block, see {@link LastBlocks#counts}. */
    private void missed(int t) {
        int now = level.getServer().getTickCount();
        if (!LastBlocks.counts(now, countedAt[t], few())) return;
        countedAt[t] = now;
        tries[t]++;
    }

    /** Something changed beside these cells. Whoever missed one of them has a new reason to try. 26 cells. */
    private void stir(BlockPos pos) {
        int now = level.getServer().getTickCount();
        boolean few = few();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            var cell = pos.offset(dx, dy, dz);
            int t = targetAt(cell);
            // Near the end this holds for a block that nobody could get to as well.
            if (t < 0 || !resting.get(t) && !(few && parked.get(t))) continue;
            resting.clear(t);
            for (var m : members) {
                m.missedTargets.remove(t);
                if (few) m.avoid.remove(cell);
            }
            parkedUntil[t] = Math.min(parkedUntil[t], now);
            facesDue[t] = 0;
        }
    }

    /** The yard as the crew read it last, for the choice of a place to stand. */
    private YardMemo yard(int now) {
        if (yard == null) yard = new YardMemo(cell(origin.offset(-MARGIN, -4, -MARGIN)),
                cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 3, plan.length() + MARGIN - 1)));
        return yard.at(now);
    }

    private void altered(BlockPos pos) {
        if (stations != null) stations.changed(pos);
        if (yard != null) yard.changed(pos.getX(), pos.getY(), pos.getZ());
    }

    /** More places than the roof of this house can have, and no more than 2,000. */
    private int aloft() { return (int) Math.clamp(2L * plan.width() * plan.length(), ALOFT, 2000); }

    /** Whether somebody stands more than three blocks up on the house and nothing the crew knows leads down from there. One
     * walk over at most {@link #aloft} places. With more than that around it, it is not on a ledge. */
    private boolean leftUp(EntityPlayerMPFake p) { return leftUp(p, 4); }

    private boolean leftUp(EntityPlayerMPFake p, int least) {
        if (p.getBlockY() < origin.getY() + least) return false;
        var up = SiteSteps.area(ground(), cell(p.blockPosition()), p.getY(), false, aloft());
        return up.size() < aloft() && up.stream().noneMatch(at -> at.y() <= origin.getY() + 1);
    }

    /**
     * The way off the house for a resident who is not on the crew, or null if there is no need for one. No walk leads
     * anywhere from a ledge, so it would stand there for good, in the way of the crew. Whoever could walk goes only if
     * the crew has waited for its place, see {@link #roomAt}. Once in five seconds at most for each resident.
     */
    Skill wayDown(EntityPlayerMPFake p) {
        if (level == null || p.level() != level || !p.onGround() || members.stream().anyMatch(m -> !m.ended && m.body == p)) return null;
        var here = p.blockPosition();
        if (away(here) > 0) { guests.remove(p.getUUID()); return null; }
        var guest = guests.computeIfAbsent(p.getUUID(), who -> new Guest());
        int now = level.getServer().getTickCount();
        if (now < guest.next) return null;
        guest.next = now + 100;
        if (here.getY() <= origin.getY() + 3) guest.leapt.clear();
        if (leftUp(p)) return leap(p, guest.leapt);
        return guest.asked ? new Walk(HouseEdge.outside(here, origin, plan.width(), plan.length(), guest.walks++), HouseEdge.NEAR) : null;
    }

    /** One step off the edge, only where the floor may be as far as the crew has seen, and never twice onto the same place
     * before all of them have had their turn. */
    private ShelfDescent leap(EntityPlayerMPFake p, Set<BlockPos> tried) {
        var not = HouseEdge.wrong(p.blockPosition(), c -> sight.known(c) && !passable(c), this::passable);
        not.addAll(tried);
        int now = level.getServer().getTickCount();
        // One look for monsters within sixteen blocks, and one through the pack.
        boolean threat = !level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(16),
                e -> e instanceof net.minecraft.world.entity.monster.Enemy && e.isAlive() && p.hasLineOfSight(e)).isEmpty();
        boolean food = p.getFoodData().getFoodLevel() >= 18 || Provisions.count(p) > 0;
        var leap = ShelfDescent.offHouse(p, not, stuckUp.computeIfAbsent(p.getUUID(), who -> new StuckUp()).left(food, threat, now));
        if (leap == null) tried.clear();
        else tried.add(leap.landing());
        return leap;
    }

    /**
     * Somebody stands where the next block belongs. One of the crew is asked to step out at once, or after ten seconds if it
     * is laying a block from there. Another resident is asked after ten seconds, a player or an animal never.
     *
     * @return the ticks until the crew looks at the cell again
     */
    private int roomAt(EntityPlayerMPFake p, BlockPos pos, int now) {
        var bodies = level.getEntities(p, new AABB(pos), e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator());
        if (bodies.isEmpty()) return 60;
        var body = bodies.getFirst();
        var before = standing.get(pos);
        // Not asked about for a minute: another visit, not the same one.
        int since = before != null && before.who.equals(body.getUUID()) && now - before.last <= 1_200 ? before.since : now;
        standing.put(pos.immutable(), new Standing(body.getUUID(), since, now));
        if (!(body instanceof EntityPlayerMPFake)) return NearbyWork.room(now - since);
        for (var m : members) if (m.body == body && !m.ended) {
            if (m.job == null || now - since > NearbyWork.ROOM) {
                m.roomFor = pos.immutable();
                m.roomUntil = now + 100;
            }
            return NearbyWork.room(now - since);
        }
        if (now - since > NearbyWork.ROOM) {
            var guest = guests.computeIfAbsent(body.getUUID(), who -> new Guest());
            if (!guest.asked) Olympus.LOG.info("event=schematic_asked_out name={} at={} resident={} feet={} waited={}",
                    plan.name, pos.toShortString(), body.getScoreboardName(), body.blockPosition().toShortString(), now - since);
            guest.asked = true;
        }
        return NearbyWork.room(now - since);
    }

    /** A free member of the crew and what it carries. */
    private record Free(Worker who, Map<String, Integer> held) {}

    private List<Free> free(Worker worker) {
        return members.stream().filter(m -> m != worker && m.body != null && m.body.isAlive() && m.body.level() == level && !m.ended && !m.lent && !m.fetching
                && m.job == null && m.child == null && !m.called && !relieved.contains(m.agent.alias()))
                .map(m -> new Free(m, SchematicSupply.held(m.body))).toList();
    }

    /** Somebody digs earth for the climb to this block. Meanwhile it is for those who have some, or who stand up there already.
     * Anybody else would only dig as well. One look at each of the crew. */
    private boolean awaitsEarth(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, int t) {
        for (var m : members) if (m != worker && m.lent && m.job != null && m.job.target() == t && m.child instanceof EarthLoad)
            return at(plan.targets.get(t)).getY() > p.getBlockY() + 2 && climbOn(p, held, null, m.unpaid, 0, plan.targets.get(t).item()) == null;
        return false;
    }

    /** Whoever has the block in the pack and nothing else to do lays it, before somebody without one asks for it and before
     * somebody climbs up from the ground. For a while only: that one may have a reason not to. One look at each of the crew. */
    private boolean leaves(EntityPlayerMPFake p, List<Free> free, int t, BlockPos pos, String item, boolean paid, int now) {
        for (var m : free) if (m.held.getOrDefault(item, 0) > 0 && !m.who.avoids(pos, now) && NearbyWork.leaves(paid, pos.getY(),
                p.getBlockY(), m.who.body.getBlockY(), m.who.missedTargets.getOrDefault(t, 0)))
            return now - leftSince.computeIfAbsent(t, k -> now) <= CrewStock.HOLD;
        return false;
    }

    private void markDone(int t) {
        if (done.get(t)) return;
        leftSince.remove(t);
        standing.remove(at(plan.targets.get(t)));
        boolean paid = paidHere.get(t);
        if (!paid) prefilled++;
        done.set(t);
        var cell = at(plan.targets.get(t));
        if (!openWindows.isEmpty()) {
            int glass = targetAt(cell.below());
            if (glass >= 0) openWindows.clear(glass);
        }
        if (sight != null) sight.learn(cell);
        altered(cell);
        if (plan.stage[t] < SchematicOrder.CLOSING) openWork--;
        else sideDoors.clear();
        busy.clear(t);
        parked.clear(t);
        var target = plan.targets.get(t);
        // A repair may let go of a cell before its crew has arrived.
        if (level != null && (target.item().equals("furnace") || target.item().equals("crafting_table")))
            Workshop.learnIndoor(level, at(target), target.item().equals("furnace"));
        remaining.merge(target.item(), -target.units(), Integer::sum);
        if (target.mode() == Mode.POT) remaining.merge(plan.entry(target).extra(), -1, Integer::sum);
        for (int d : dependents[t]) missing[d]--;
        if (paid) {
            confirmed++;
            waiting.remove(target.item());
            waiting.remove(FieldMaterials.substitute(target.item()));
            passes.remove(target.item());
            empties.found("more " + target.item());
            stats.verified();
            blocker = null;
            stir(at(target));
        }
        while (frontier < n && done.get(plan.order[frontier])) frontier++;
        if (frontier == n) finalSnowChecks = plan.indoorAir.length;
        if (paid && confirmed - lastRecord >= RECORD_EVERY) record(false);
    }

    /** Until when the crew comes together after a start. Before that nobody makes or fetches what a mate may bring. */
    private final Muster muster = new Muster();
    /** Workers in the order. Some of them get their first turn a second after the others. */
    private final int ordered;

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
            // Its supports count again, also one that had to make way for it.
            for (int k : tempsFor.getOrDefault(t, NO_TEMPS)) tempSpent.clear(k);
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
     * What this block needs stood once and has changed since. Tilled soil without water turns back to earth before anything
     * is sown on it, and so does soil that somebody jumped on. It is open again and comes before the crop.
     */
    private boolean sunk(int t) {
        var gone = new ArrayList<BlockPos>();
        for (int d : plan.deps[t]) {
            var need = plan.targets.get(d);
            if (done.get(d) && sight.known(at(need)) && !complete(need, level.getBlockState(at(need)))) gone.add(at(need));
        }
        lost(gone);
        return missing[t] > 0;
    }

    /** An explosion has torn these out of what already stood. They are open again, with the ground under the floor. */
    void lost(Collection<BlockPos> cells) {
        if (!scannedAll || !active()) return;
        for (var pos : cells) {
            int t = targetAt(pos);
            if (t < 0 || !done.get(t) || complete(plan.targets.get(t), level.getBlockState(pos))) continue;
            takenOut(pos);
            stations.changed(pos);
            stir(pos);
            if (plan.targets.get(t).y() == 0) foundation(pos);
        }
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
            // The log wall beside a breach is no tree.
            if (mend != null && SiteDamage.target(level, pos) == null && BlastDamage.owned(level, pos)) return false;
            return finished(pos) ? anything() : HoleSight.natural(p, pos, state);
        }

        @Override public boolean mayPlace(EntityPlayerMPFake p, BlockPos pos) {
            return free(pos) && !finished(pos) && !outstanding.contains(pos) && !scaffold.contains(pos) && !beforeDoorway(pos);
        }

        @Override public boolean maySpend(ItemStack stack) {
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            return (SCAFFOLD.contains(id) || stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS))
                    && (anything() || body.getInventory().countItem(stack.getItem())
                    // What was cut on the way does not belong to the plan.
                    > Math.min(held.getOrDefault(id, 0), Math.max(0, remaining.getOrDefault(id, 0))));
        }

        @Override public void cut(BlockPos pos, BlockState was) { takenOut(pos); }

        @Override public void placed(BlockPos pos) { raised(pos); }
    }

    /** A block under the feet of somebody who climbed out of a hole here. */
    private void raised(BlockPos pos) {
        if (plan.grounded && pos.getY() < origin.getY()) {
            if (footing.remove(pos)) fills.remove(pos);
            return;
        }
        scaffold.add(pos.immutable());
        if (!SCAFFOLD.contains(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath())) timberSteps.add(pos.immutable());
    }

    @Override boolean stepped(BlockPos pos) {
        if (!active() || away(pos) > CrewStock.YARD || Math.abs(pos.getY() - origin.getY()) > plan.height() + CrewStock.YARD) return false;
        // Out in the field one lay deep in somebody's shaft, and a whole crew tried 97 times to get at it.
        if (away(pos) > MARGIN && SupportPlan.fills(ground(), cell(pos))) return true;
        raised(pos);
        return true;
    }

    /** Cells of a repair that nobody has to fill any more. */
    void waive(java.util.function.Predicate<BlockPos> settled) {
        for (int t = 0; t < n; t++) if (!done.get(t) && !mend.given(plan.targets.get(t).cell()) && settled.test(at(plan.targets.get(t)))) markDone(t);
    }

    /** Every block of the crew's own that still has to come down. A fourth number marks a workbench. */
    List<List<Integer>> temporary() {
        var temps = new ArrayList<List<Integer>>();
        for (var p : outstanding)
            temps.add(benches.contains(p) ? List.of(p.getX(), p.getY(), p.getZ(), 1) : List.of(p.getX(), p.getY(), p.getZ()));
        for (var p : scaffold) temps.add(List.of(p.getX(), p.getY(), p.getZ()));
        abandoned.forEach((p, own) -> { if (own) temps.add(benches.contains(p) ? List.of(p.getX(), p.getY(), p.getZ(), 1) : List.of(p.getX(), p.getY(), p.getZ())); });
        return temps;
    }

    private void record(boolean last) {
        lastRecord = confirmed;
        if (mend != null) return;
        var previous = archive.resume(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ());
        if (!scannedAll && previous != null) {
            archive.record(previous.running(!paused));
            return;
        }
        var temps = temporary();
        boolean complete = last && done.cardinality() == n && temps.isEmpty() && clean();
        // The crew has tried everything. Only the owner sends another one.
        boolean over = last && !abandoned.isEmpty();
        try {
            archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name.length() > 64 ? plan.name.substring(0, 64)
                    : plan.name, origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length(), n,
                    SchematicArchive.encode(done), temps.size() > 8192 ? temps.subList(0, 8192) : temps, complete, !complete && !paused && !over));
        } catch (RuntimeException full) {
            Olympus.LOG.warn("event=schematic_receipt_failed name={} reason={}", plan.name, full.getMessage());
        }
    }

    private final CrewLack lack = new CrewLack();

    /** Whether the wall goes on above this open cell, because nobody at the site has had its block for a while. Whoever brings
     * it later clicks it from a side. At most 25 packs every two seconds for each kind of block, and five cells. */
    private boolean passes(int below, int now) {
        if (openWindows.get(below)) return true;
        var target = plan.targets.get(below);
        var pos = at(target);
        boolean strict = target.mode() != Mode.PLACE || plan.stage[below] == SchematicOrder.FOUNDATION || plan.state(target).getBlock() instanceof DoorBlock;
        return CrewLack.passes(!strict && lack.without(target.item(), now, () -> atHandFor(target.item())), strict, shutIn(pos, pos.above()));
    }

    /** Somebody of the crew within forty blocks of the plan has the block, its raw material or the parts to craft it. */
    private boolean atHandFor(String item) {
        var raw = FieldMaterials.substitute(item);
        return members.stream().filter(m -> !m.ended && m.body != null && m.body.isAlive() && m.body.level() == level && away(m.body.blockPosition()) <= 40)
                .map(m -> SchematicSupply.held(m.body)).anyMatch(held -> held.getOrDefault(item, 0) > 0 || held.getOrDefault(raw, 0) > 0
                        || SchematicSupply.readyCraft(item, held));
    }

    private boolean ready(int t, int now) { return ready(t, now, false); }

    /** @param planned for a builder that works out where to stand first, see {@link #untried} */
    private boolean ready(int t, int now, boolean planned) {
        if (done.get(t) || busy.get(t) || missing[t] > 0 || openWindows.get(t)) return false;
        // Serialize the two placements so the second worker predicts against a real first half.
        if (!plan.chestPairs.isEmpty()) {
            var half = plan.chestPairs.get(plan.targets.get(t).cell());
            if (half != null && busy.get(cellTarget[half.mate()])) return false;
        }
        var table = carpetAfterTable.get(t);
        if (table != null && !done.get(table)) return false;
        // Nor while something temporary stands in the rooms, where nobody would get at it any more. A door goes in before
        // that only when there is another way round.
        if (plan.stage[t] >= SchematicOrder.CLOSING && (openWork > 0 || faceInside()) && !sideDoor(t, now)) return false;
        // One repeated miss needn't hold a whole column, but a roof cap would seal the last
        // click face of its unfinished ridge block. Leave the top open until that block is paid.
        int below = beneath[t];
        if (below >= 0 && !done.get(below) && !openWindows.get(below)) {
            // Walking over an unfinished plinth can cause six temporary misses.
            // A solid floor would then permanently seal the only click face.
            // Keep the exception for garden growth and supports built from above.
            if (plan.stage[below] == SchematicOrder.FOUNDATION && plan.stage[t] == SchematicOrder.SOLID
                    && plan.deps[below].length == 0 && !plan.targets.get(below).item().equals("grass_block")) return false;
            var state = plan.state(plan.targets.get(t));
            // A block that hangs gets a face from this one. One miss shows that it has no other.
            int misses = ClickSpots.hangs(plan.state(plan.targets.get(below))) ? 1 : 4;
            if (tries[below] < misses && !passes(below, now) || state.hasProperty(BlockStateProperties.SLAB_TYPE)
                    && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM || entombs(state, at(plan.targets.get(below)))) return false;
        }
        if (parked.get(t)) {
            if (now >= parkedUntil[t]) parked.clear(t);
            else if (!planned || !untried.get(t)) return false;
        }
        var target = plan.targets.get(t);
        var pos = at(target);
        var held = helperOf.get(pos);
        if (held != null && !done.get(held)) return false; // Its cell lends the neighbor a face.
        if (scaffold.contains(pos) || claimedFix.contains(pos) || !helperOf.isEmpty() && shutsHelper(t, pos, now)
                || target.y() == 0 && (footing.contains(pos.below()) || groundwork.seals(cell(pos)))
                || target.y() == 1 && plan.grounded && groundwork.corners(cell(pos))
                || target.y() > 0 && plan.grounded && plan.stage[t] == SchematicOrder.SOLID && groundwork.pockets(cell(pos))) return false;
        // select() installs temporary supports before claiming the target itself.
        // Requiring them here would make the first support impossible to select.
        return !closesExit(t, pos);
    }

    /** The next cell of a row of lying logs, with something under it to set a temporary block on. That gives the row its first
     * face without a scaffold at either end, and goes again before the log of that cell. */
    private boolean rowStep(BlockPos cell, BlockState want) {
        int t = targetAt(cell);
        if (t < 0 || done.get(t) || !want.hasProperty(BlockStateProperties.AXIS) || want.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y
                || plan.state(plan.targets.get(t)) != want) return false;
        var below = cell.below();
        return sight.known(below) && !scaffold.contains(below) && !level.getBlockState(below).getShape(level, below).isEmpty();
    }

    /** What one builder reaches of a row from one place. Closer together than that two starts only cost a second temporary block. */
    private static final int STRETCH = 8;

    /** This part of the row of logs grows by itself: somebody is at its first face, or a log stands in it already. One start
     * is enough for as much as one builder reaches, and a long row gets one for each of them. No more than sixteen cells. */
    private boolean begun(int t) {
        var want = plan.state(plan.targets.get(t));
        if (!want.hasProperty(BlockStateProperties.AXIS)) return false;
        for (var side : Direction.values()) if (side.getAxis() == want.getValue(BlockStateProperties.AXIS)) {
            var cell = at(plan.targets.get(t));
            for (int i = 0; i < STRETCH; i++) {
                cell = cell.relative(side);
                if (claimedFix.contains(cell) || helperOf.containsKey(cell)) return true;
                int beside = targetAt(cell);
                // Past a log that nobody could lay the row does not grow either.
                if (beside < 0 || plan.state(plan.targets.get(beside)) != want || tries[beside] > 1 && !done.get(beside)) break;
                if (done.get(beside) || busy.get(beside)) return true;
            }
        }
        return false;
    }

    /** Doors that somebody has looked at while the house was open, and until when the answer counts. Positive for a door that may go in. */
    private final Map<Integer, Integer> sideDoors = new HashMap<>();
    private static final int DOOR = 60, STRIP = 3, HALL = 1200;

    /**
     * Whether this door shuts nobody in or out although there is work left: its frame stands, and from one side of it a known
     * way leads round to the other. With only the last blocks left one of two doors goes in as early as that, and only the
     * last way in waits for the end. Before that the crew has more use for the short way than for the door. A walk over at
     * most 1200 places in and right round the house, once in three seconds for each door.
     */
    private boolean sideDoor(int t, int now) {
        if (!few() || plan.stage[t] != SchematicOrder.CLOSING || !(plan.state(plan.targets.get(t)).getBlock() instanceof DoorBlock)) return false;
        // The way round may be a window that is filled next. What stands inside has to be out before that.
        if (outstanding.stream().anyMatch(this::indoors)) return false;
        // One after the other. Each of two doors would count on the other one for the way out.
        for (int other : sideDoors.keySet()) if (other != t && busy.get(other)) return false;
        var known = sideDoors.get(t);
        if (known != null && now < Math.abs(known)) return known > 0;
        var pos = at(plan.targets.get(t));
        var facing = plan.state(plan.targets.get(t)).getValue(BlockStateProperties.HORIZONTAL_FACING);
        boolean free = true;
        // The hinge goes by what stands beside the door when it is hung.
        for (var cell : List.of(pos, pos.above())) for (var side : List.of(facing.getClockWise(), facing.getCounterClockWise())) {
            int beside = targetAt(cell.relative(side));
            free &= beside < 0 || done.get(beside) || plan.stage[beside] == SchematicOrder.CLOSING;
        }
        free = free && SiteSteps.around(ground(), cell(pos), cell(pos.relative(facing)), cell(pos.relative(facing.getOpposite())),
                c -> away(pos(c)) <= STRIP, HALL);
        sideDoors.put(t, free ? now + DOOR : -(now + DOOR));
        return free;
    }

    /** Whether this block still waits for the temporary ones that the drawing counted on. A neighbour that stands by now is as good. */
    private boolean propped(int t, int now) { return tempsFor.containsKey(t) && facing(t, now) != FACED; }

    /** A mate has taken on the temporary block that this one needs next. */
    private boolean underWay(int t, int now) {
        if (propped(t, now)) for (int k : tempsFor.get(t)) if (!tempPlaced.get(k)) {
            var temp = plan.temps.get(k);
            return claimedFix.contains(origin.offset(temp.x(), temp.y(), temp.z()));
        }
        return false;
    }

    private int nextFace;

    /** A row of logs that waits for its first face holds up all that lies on it. Somebody near sees to that before anything
     * else, and so does whoever is near a block that hangs in the air until its temporary support stands. One look over the
     * open window every twenty ticks for the whole crew. */
    private int firstFace(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
        if (now < nextFace || scaffoldFor(p, held, 1) == null) return -1;
        nextFace = now + 20;
        int best = -1, top = topRow(now), open = 0;
        double score = 24 * 24;
        for (int k = frontier; k < n && open < window; k++) {
            int t = plan.order[k];
            if (done.get(t)) continue;
            open++;
            var target = plan.targets.get(t);
            double far = at(target).distSqr(p.blockPosition());
            if (far >= score || target.y() > top || target.y() == 0 || busy.get(t)
                    || !tempsFor.containsKey(t) && !plan.state(target).hasProperty(BlockStateProperties.AXIS)
                    || !ready(t, now) || (tempsFor.containsKey(t) ? !propped(t, now) : facing(t, now) != ASKEW) || begun(t) || underWay(t, now)) continue;
            score = far;
            best = t;
        }
        // One row has its start. Whoever asks next may begin another one at once.
        if (best >= 0) nextFace = now + 2;
        return best;
    }

    /** Until when a block waits for the temporary block it would shut in. */
    private final Map<Integer, Integer> lets = new HashMap<>();

    /** Whether this block takes the last open side of a temporary block beside it, which then nobody gets out again. It waits
     * until that one has served and is gone, a minute at most, and not when the crew keeps missing the block it is for. Six
     * cells, and rarely their neighbours. */
    private boolean shutsHelper(int t, BlockPos pos, int now) {
        for (var side : Direction.values()) {
            var cell = pos.relative(side);
            int served = helperOf.getOrDefault(cell, -1);
            if (served < 0 || served == t || tries[served] >= 4) continue;
            if (BorrowedCell.shut(cell, at(plan.targets.get(served)), pos, beside -> sight.known(beside) && !scaffold.contains(beside)
                    && !helperOf.containsKey(beside) && !passable(beside) && !level.getBlockState(beside).canBeReplaced()))
                return now < lets.computeIfAbsent(t, first -> now + 1200);
        }
        return false;
    }

    /** Whether nothing can be clicked in this cell once this side of it is closed as well. The high back of a stair closes one
     * as a full block does. Reads five cells. */
    private boolean shutIn(BlockPos cell, BlockPos last) {
        for (var side : Direction.values()) {
            var beside = cell.relative(side);
            if (!beside.equals(last) && (!sight.known(beside) || scaffold.contains(beside) || helperOf.containsKey(beside)
                    || !level.getBlockState(beside).isFaceSturdy(level, beside, side.getOpposite()))) return false;
        }
        return true;
    }

    /** A temporary face that is by now the lid on its own target: the last log of a lying row, under the roof and before a
     * stair. Without it there is a way in to the face of the next log. */
    private boolean lid(int t, BlockPos face) { return tries[t] >= 4 && !busy.get(t) && shutIn(at(plan.targets.get(t)), face); }

    /**
     * A temporary block that shuts the last open side of a cell the crew keeps missing: the column under the edge of a roof
     * beside the last log of the wall. Columns otherwise wait for the end of the work, and that end would never come.
     * At most 32 parked cells for one look.
     */
    private Job unseal(Worker worker, EntityPlayerMPFake p, BlockPos here, int now) {
        if (outstanding.isEmpty() && scaffold.isEmpty()) return null;
        int looked = 0;
        for (int t = parked.nextSetBit(0); t >= 0 && looked < 32; t = parked.nextSetBit(t + 1)) {
            if (done.get(t) || busy.get(t) || tries[t] < 2 || plan.targets.get(t).mode() != Mode.PLACE) continue;
            looked++;
            var cell = at(plan.targets.get(t));
            // A face laid for this very cell last. It is what the block will be clicked on.
            for (boolean face : new boolean[]{false, true}) for (var side : Direction.values()) {
                var lid = cell.relative(side);
                if (helperOf.containsKey(lid) != face) continue;
                if (!outstanding.contains(lid) && !scaffold.contains(lid) || benches.contains(lid) || claimedFix.contains(lid)
                        || fixWait.getOrDefault(lid, 0) > now || worker.avoids(lid, now) || worker.cutOff(lid, here, now)
                        || !sealed(cell, lid) || waitedFor(lid, t) || standsOn(p, lid) != null) continue;
                claimedFix.add(lid);
                for (int k : tempsFor.getOrDefault(t, NO_TEMPS)) {
                    var temp = plan.temps.get(k);
                    if (origin.offset(temp.x(), temp.y(), temp.z()).equals(lid)) tempSpent.set(k);
                }
                Olympus.LOG.info("event=schematic_unseal name={} agent={} lid={} cell={}", plan.name, worker.agent.alias(),
                        lid.toShortString(), cell.toShortString());
                return new Job(Kind.REMOVE, -1, -1, lid, null, null);
            }
        }
        return null;
    }

    /** Whether nothing can be clicked in this cell while this block stands, whoever laid the others. Of two blocks of the
     * crew each would otherwise wait for the other one to go. Reads five cells. */
    private boolean sealed(BlockPos cell, BlockPos lid) {
        for (var side : Direction.values()) {
            var beside = cell.relative(side);
            if (!beside.equals(lid) && (!sight.known(beside) || !level.getBlockState(beside).isFaceSturdy(level, beside, side.getOpposite()))) return false;
        }
        return true;
    }

    /** Planned supports that stand, by their number in the plan. */
    private final Map<BlockPos, Integer> propOf = new LinkedHashMap<>();

    /** A planned support whose block is laid, the top of its column first. Left for the end of the work it can close the last
     * side of a block that has to be laid before that. Only for a builder who reaches it from the ground or has the blocks
     * for the climb: nobody digs earth for one while the house needs work. One pass over the supports that stand. */
    private Job spentProp(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, BlockPos here, int far, int now) {
        propOf.keySet().removeIf(pos -> !outstanding.contains(pos));
        for (var prop : propOf.entrySet()) {
            var pos = prop.getKey();
            if (pos.distSqr(here) > far || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoids(pos, now) || aloft(worker, p, pos) || worker.cutOff(pos, here, now)
                    || !SupportPlan.spent(cell(pos), done.get(plan.temps.get(prop.getValue()).forTarget()),
                    c -> propOf.containsKey(new BlockPos(c.x(), c.y(), c.z())), c -> {
                        int t = targetAt(new BlockPos(c.x(), c.y(), c.z()));
                        return t >= 0 && !done.get(t);
                    }, c -> faced(targetAt(new BlockPos(c.x(), c.y(), c.z())), pos))
                    || waitedFor(pos, -1) || standsOn(p, pos) != null) continue;
            int up = pos.getY() - here.getY();
            if (up > SchematicPlace.REACH && scaffoldFor(p, held, up - 1) == null) continue;
            claimedFix.add(pos);
            // Should its block be lost again, the support is laid again, too.
            tempPlaced.clear(prop.getValue());
            return new Job(Kind.REMOVE, -1, -1, pos, null, null);
        }
        return null;
    }

    /** Whether something other than this support, and nothing temporary, offers an open block a face that gives its state. */
    private boolean faced(int t, BlockPos support) {
        var target = plan.targets.get(t);
        if (target.y() == 0) return true;
        if (target.mode() != Mode.PLACE) return false;
        var cell = at(target);
        var want = plan.state(target);
        for (var side : Direction.values()) {
            var beside = cell.relative(side);
            if (!NearbyWork.serves(want, side)) {
                if (beside.equals(support)) return true;
                continue;
            }
            if (!beside.equals(support) && sight.known(beside) && !scaffold.contains(beside) && !outstanding.contains(beside)
                    && !level.getBlockState(beside).getShape(level, beside).isEmpty()) return true;
        }
        return false;
    }

    /** Whether a planned support in this cell still has a block to carry other than the shut one. For that one it is of no more
     * use: nobody can click on it once every other side is closed as well. */
    private boolean waitedFor(BlockPos pos, int shut) {
        for (var e : tempsFor.entrySet()) if (e.getKey() != shut && !done.get(e.getKey())) for (int k : e.getValue()) {
            var temp = plan.temps.get(k);
            if (pos.equals(origin.offset(temp.x(), temp.y(), temp.z()))) return true;
        }
        return false;
    }

    /** Whether this block on top would leave an open cell without any side to click through. The house could never be finished,
     * so it waits however often the cell was missed. */
    private boolean entombs(BlockState cover, BlockPos cell) {
        return cover.isCollisionShapeFullBlock(level, cell.above()) && shutIn(cell, cell.above());
    }

    /**
     * Whether a block that the crew has seen offers this cell a face for its state. ASKEW: only faces that give another
     * state, such as the post under a beam, but room for a temporary one on a side that would do. NONE: nothing until a
     * neighbor stands. Six cells, asked at most twice a second for one target.
     */
    private byte facing(int t, int now) {
        var target = plan.targets.get(t);
        if (target.y() == 0 || target.mode() != Mode.PLACE) return FACED;
        if (now < facesDue[t]) return faces[t];
        facesDue[t] = now + 10;
        var pos = at(target);
        var want = plan.state(target);
        // The cell itself, when a first half or a first candle stands in it.
        if (sight.known(pos) && !level.getBlockState(pos).getShape(level, pos).isEmpty()) return faces[t] = FACED;
        boolean touched = false, room = false;
        for (var side : Direction.values()) {
            var beside = pos.relative(side);
            if (!sight.known(beside)) continue;
            boolean serves = NearbyWork.serves(want, side);
            if (level.getBlockState(beside).getShape(level, beside).isEmpty()) room |= serves && (targetAt(beside) < 0 || rowStep(beside, want));
            // A teammate's pillar is gone before anybody gets there.
            else if (!scaffold.contains(beside)) {
                if (serves) return faces[t] = FACED;
                touched = true;
            }
        }
        return faces[t] = touched && room ? ASKEW : NONE;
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

    /** Set while nobody has any work, and true only until somebody finds some. */
    private static final String SUPPORTS = "waiting for supports";

    private void park(int t, int ticks, String reason) {
        busy.clear(t);
        parked.set(t);
        parkedUntil[t] = level.getServer().getTickCount() + ticks;
        if (reason != null) blocker = reason;
    }

    /** Pauses after a miss keep a crew at the work it can do. With everybody waiting they only hold up the last blocks. */
    private void retryAll(int now) {
        // At the end one block more or less in somebody's hands is no reason for the others to stand about.
        if (now < nextRetry || frontier >= n || !few() && members.stream().anyMatch(m -> m.body != null && !m.ended && !m.lent && !(m.child instanceof MaterialTrip)
                && !relieved.contains(m.agent.alias()) && (m.job != null || m.child != null || m.idle < 60))) return;
        nextRetry = now + (few() ? LastBlocks.AGAIN : RETRY_ALL);
        for (int t = parked.nextSetBit(0); t >= 0; t = parked.nextSetBit(t + 1)) parkedUntil[t] = Math.min(parkedUntil[t], now);
        // Nobody is at any block, so none is taken.
        if (members.stream().allMatch(m -> m.job == null)) claimedFix.clear();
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

    /** Who else, a teammate or a visitor, stands on this support or on the temporary blocks it carries. One pass over the
     * players of this world. */
    private net.minecraft.world.entity.player.Player standsOn(EntityPlayerMPFake worker, BlockPos pos) {
        for (var other : level.players()) if (other != worker && other.isAlive() && !other.isSpectator()
                && Math.abs(other.getX() - pos.getX()) < 3 && Math.abs(other.getZ() - pos.getZ()) < 3
                && SupportPlan.carries(ground(), cell(pos), c -> {
                    var above = new BlockPos(c.x(), c.y(), c.z());
                    return scaffold.contains(above) || underfoot.contains(above);
                }, List.of(new SupportPlan.Body(other.getX(), other.getY(), other.getZ())))) return other;
        return null;
    }

    /** Somebody stays on it. The whole column under and over this block is left to them, at most as many blocks each way as
     * the tallest pillar has, so that the order can end. */
    private void leaveTo(BlockPos pos) {
        for (var way : List.of(Direction.DOWN, Direction.UP)) {
            var at = way == Direction.DOWN ? pos : pos.above();
            for (int i = 0; i < SupportPlan.TALLEST && (scaffold.contains(at) || outstanding.contains(at)); i++, at = at.relative(way)) {
                outstanding.remove(at);
                scaffold.remove(at);
                helperOf.remove(at);
                fixWait.remove(at);
                abandoned.put(at.immutable(), true);
                underfoot.add(at.immutable());
            }
        }
        Olympus.LOG.info("event=schematic_support_left name={} at={}", plan.name, pos.toShortString());
    }

    /** They have gone. The crew takes the blocks down after all. Every two seconds, one look at each block left that way. */
    private void freed() {
        for (var it = underfoot.iterator(); it.hasNext(); ) {
            var pos = it.next();
            if (abandoned.containsKey(pos) && standsOn(null, pos) != null) continue;
            it.remove();
            if (abandoned.remove(pos) != null && !level.getBlockState(pos).isAir()) outstanding.add(pos);
        }
    }

    /** A builder inside a room can see a column the rest of the crew cannot get to from the yard. */
    private boolean canRemoveNow(Worker worker, BlockPos pos, int now) {
        var p = worker.body;
        if (p == null || worker.ended || relieved.contains(worker.agent.alias()) || worker.pillarTop != null
                || worker.avoid.getOrDefault(pos, 0) > now || !p.isAlive() || !p.onGround()) return false;
        return atHand(p, pos) && !worker.lacksTool(p, pos);
    }

    /** Whether a mate without work has this block at hand and this builder has not. From the yard one after the other tried
     * for a support in a closed room, with somebody idle beside it. */
    private boolean nearer(Worker worker, BlockPos pos, int now) {
        return !canRemoveNow(worker, pos, now) && members.stream().anyMatch(m -> m != worker && m.idle() && canRemoveNow(m, pos, now));
    }

    /** Whether somebody can break this block from where he stands, other than the one under his feet. */
    private static boolean atHand(EntityPlayerMPFake p, BlockPos pos) {
        return !p.blockPosition().below().equals(pos)
                && p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= SchematicPlace.REACH * SchematicPlace.REACH
                && Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos);
    }

    /** Nobody up on his own pillar leaves it for one temporary block somewhere else. There is work to do from up there first,
     * and somebody else walks past that block. */
    private static boolean aloft(Worker worker, EntityPlayerMPFake p, BlockPos pos) { return worker.pillarTop != null && !atHand(p, pos); }

    /** So few places to stand are a ledge or a hole, not a building site. */
    private static final int LEDGE = 8;

    private final HiddenTops hiddenTops = new HiddenTops();
    private final NearestHand<Worker> lastHands = new NearestHand<>();

    /** More of the same pillar stands on it. From the top down, or the last blocks hang in the air where nobody gets to. Only
     * a top that no place shows waits for the one below it, see {@link HiddenTops}, and never with somebody up there. */
    private boolean carries(BlockPos pos) {
        return hiddenTops.waits(pos, scaffold, top -> shutIn(top, top.below())) || scaffold.contains(pos.above()) && members.stream().anyMatch(m -> m.body != null
                && m.body.getBlockX() == pos.getX() && m.body.getBlockZ() == pos.getZ() && m.body.getY() > pos.getY());
    }

    private Job select(Worker worker, EntityPlayerMPFake p) {
        // Left from the last look for a station. Once the last block stands no other look comes, and the builder would wait for ever.
        worker.waitTurn = false;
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
        // Clear the site top down, nearest first within the highest open layers.
        if (!obstructions.isEmpty() && !hauls(worker, p, now)) {
            BlockPos best = worker.groundAtHand(p, now);
            if (best == null) best = treetop(worker, here, now);
            if (best == null) {
                // One this worker could not reach, for example from inside before it has seen the yard, waits
                // for a teammate or for later. Plan work goes on meanwhile.
                java.util.function.Predicate<BlockPos> barred = pos -> {
                    int target = targetAt(pos);
                    return target >= 0 && busy.get(target) || claimedFix.contains(pos) || scaffold.contains(pos) || worker.avoids(pos, now);
                };
                // Rock is for those with a pickaxe, as long as the others have earth to dig. The second look finds what is left.
                best = groundCut(now).next(here, pos -> barred.test(pos) || worker.lacksTool(p, pos));
                if (best == null) best = groundCut(now).next(here, barred);
            }
            if (best != null) {
                obstructions.remove(best);
                int target = targetAt(best);
                if (level.getBlockState(best).isAir() || target >= 0 && done.get(target)) {
                    timber.remove(best);
                    return null;
                }
                claimedFix.add(best);
                return new Job(Kind.CLEAR, -1, -1, best, null, null);
            }
            if (obstructions.stream().allMatch(claimedFix::contains)) return null;
        }
        var held = SchematicSupply.held(p);
        var fill = fill(worker, held, here, now, false);
        if (fill != null) return fill;
        // Leave entrances open until the crew has dismantled its columns. Otherwise a worker
        // outside can repeatedly claim an inside cut after the door has closed behind a teammate.
        // That goes for the columns from before a restart as well. A bench and a step over a ditch wait for the end.
        // What stands in the house itself comes down at once, like any other column that nobody uses. Under it a cell of the
        // floor may still be open, and nobody would ever get at that.
        if (!restored.isEmpty()) restored.removeIf(pos -> {
            if (openWork > 0 && !area().contains(Vec3.atCenterOf(pos))) return false;
            if (!benches.contains(pos) && pos.getY() >= origin.getY() && outstanding.remove(pos)) scaffold.add(pos);
            return true;
        });
        if (frontier >= n || openWork == 0 && (!scaffold.isEmpty() || faceInside())) {
            if (worker.pillarTop != null) return null; // Descend our own column first.
            if (frontier >= n) {
                if (!cleanup && members.stream().allMatch(m -> m == worker || m.job == null || m.outForNothing())) cleanup = true;
                if (!cleanup) return null;
                // The steps up to the door last. The scaffold in the house is reached over them.
                boolean more = !scaffold.isEmpty() || outstanding.stream().anyMatch(pos -> !doorstep(pos));
                for (var pos : outstanding) if (!claimedFix.contains(pos) && fixWait.getOrDefault(pos, 0) <= now
                        && !worker.avoids(pos, now) && !(more && doorstep(pos)) && !nearer(worker, pos, now)) {
                    claimedFix.add(pos);
                    return new Job(Kind.REMOVE, -1, -1, pos, null, null);
                }
            }
            // Pillars a worker walked away from. A pillar someone still stands on comes down with them.
            BlockPos highest = null;
            boolean direct = false;
            for (var pos : scaffold) {
                if (claimedFix.contains(pos) || carries(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoids(pos, now)
                        || members.stream().anyMatch(m -> m.pillarTop != null
                        && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ()
                        // Whoever has left the work does not make room by themselves. That one is waited for at the cut.
                        || m.body != null && !m.ended && pos.equals(m.body.blockPosition().below()))) continue;
                boolean reach = canRemoveNow(worker, pos, now);
                if (!reach && (direct || worker.cutOff(pos, here, now) || members.stream().anyMatch(m -> m != worker && canRemoveNow(m, pos, now))))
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
            // The doors wait for what still stands in the rooms, and not for a pillar in the yard.
            if (frontier >= n) return null;
            var last = spentFace(worker, p, here, Integer.MAX_VALUE, now);
            if (last == null) last = spentProp(worker, p, held, here, Integer.MAX_VALUE, now);
            if (last != null || scaffold.stream().anyMatch(pos -> away(pos) == 0)) return last;
        }
        var lid = unseal(worker, p, here, now);
        if (lid != null) return lid;
        // A temporary face whose target is built, then a pillar nobody stands on. Both block footing and walkways.
        var spent = spentFace(worker, p, here, 100, now);
        if (spent != null) return spent;
        var prop = spentProp(worker, p, held, here, 100, now);
        if (prop != null) return prop;
        BlockPos orphan = null;
        for (var pos : scaffold) {
            if (claimedFix.contains(pos) || carries(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoids(pos, now)
                    || pos.distSqr(here) > 64 || aloft(worker, p, pos) || worker.cutOff(pos, here, now) || members.stream().anyMatch(m ->
                    m.pillarTop != null && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ()
                    || m.pending != null && m.pending[0].getX() == pos.getX() && m.pending[0].getZ() == pos.getZ()
                    || m.body != null && m.body.getBlockX() == pos.getX() && m.body.getBlockZ() == pos.getZ())) continue;
            if (orphan == null || pos.getY() > orphan.getY()) orphan = pos;
        }
        if (orphan != null) {
            claimedFix.add(orphan);
            return new Job(Kind.REMOVE, -1, -1, orphan, null, null);
        }
        int due = firstFace(p, held, now);
        var start = due < 0 ? null : begin(due, false, now);
        if (start != null) return start;
        var placed = worker.station(p, held, now);
        if (placed != null || worker.comeDown || worker.waitTurn) return placed;
        int best = -1;
        double score = Double.MAX_VALUE;
        int funded = 0, unfunded = 0;
        boolean sow = !held.containsKey("grass_block") && StudioHarvest.silk(p) < 0;
        int strip = Math.max(1, Math.ceilDiv(plan.width(), members.size()));
        int lane = members.indexOf(worker);
        var reserved = new HashMap<String, CrewStock.Cover>();
        int[] crowd = new int[plan.height() / SchematicOrder.BAND + 1];
        for (var m : members) if (m != worker && m.job != null && m.job.target() >= 0)
            crowd[plan.targets.get(m.job.target()).y() / SchematicOrder.BAND]++;
        var free = free(worker);
        int bestPriority = -1, bestBand = Integer.MAX_VALUE, floating = -1;
        double floatingScore = Double.MAX_VALUE;
        boolean portalKit = held.containsKey("diamond_pickaxe") || held.containsKey("netherite_pickaxe")
                || held.getOrDefault("diamond", 0) >= 3 || held.getOrDefault("obsidian", 0) >= PortalFrame.OBSIDIAN;
        var possible = new HashMap<String, Boolean>();
        boolean digging = members.stream().anyMatch(m -> m.lent && m.child instanceof EarthLoad);
        for (int k = frontier, open = 0, trims = 0; k < n && open < window && funded < 96; k++) {
            int t = plan.order[k];
            if (done.get(t) || parked.get(t) && now < parkedUntil[t]) continue;
            var target = plan.targets.get(t);
            boolean craft = possible.computeIfAbsent(target.item(), key -> SchematicSupply.readyCraft(key, held));
            if (!craft && supplyRetry.getOrDefault(target.item(), 0) > now && !funded(p, held, target.item())) continue;
            // A garden that nobody has a flower for yet must not hide the walls behind it.
            boolean late = !craft && Trim.late(target.item()) && !funded(p, held, target.item());
            if (!late) open++;
            else if (++trims > window) continue;
            if (!ready(t, now) || digging && awaitsEarth(worker, p, held, t) || cannotClimb(worker, p, held, t, now)) continue;
            var pos = at(target);
            if (worker.cutOff(pos, here, now)) continue;
            // Without a face there is nothing to click. Such a block waits for its neighbor, or for its temporary support.
            byte face = facing(t, now);
            if (face != FACED) {
                double far = pos.distSqr(here) + 100 * tries[t] + (tempsFor.containsKey(t) || face == ASKEW ? 0 : 1e9);
                if (far < floatingScore && !worker.avoids(pos, now) && !begun(t)) { floatingScore = far; floating = t; }
                continue;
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
            if (stocked && target.mode() == Mode.PLACE && !drifted(target, pos) && worker.patient(now)) continue;
            // Don't spend the shift repeatedly climbing to the same failed upper
            // course while a lower wall can be built by fetching its ingredients.
            boolean accessible = target.y() < SchematicOrder.BAND || tries[t] == 0 || worker.pillarTop != null;
            boolean nether = SchematicSupply.nether(needed);
            boolean steel = needed.equals("iron_chain") || needed.equals("lantern") || StudioHarvest.sheared(needed);
            boolean equipped = nether && portalKit || steel && (held.containsKey("shears") && StudioHarvest.sheared(needed)
                    || held.getOrDefault("raw_iron", 0) + held.getOrDefault("iron_ingot", 0) >= 2);
            int priority = !accessible ? 0 : stocked ? 3 : craft && needed.equals(target.item()) ? 2 : equipped ? 1 : 0;
            int band = NearbyWork.band(target.y(), tries[t], priority >= 2);
            // Behind every other band, but still better than nothing to do.
            if (NearbyWork.crowded(crowd[target.y() / SchematicOrder.BAND], members.size())) band += plan.height();
            if (late) band += NearbyWork.LAST;
            if (band > bestBand || band == bestBand && priority < bestPriority || !stocked && !craft && !equipped && ++unfunded > 96) continue;
            if (stocked && !lawn) funded++;
            if (worker.avoids(pos, now) || stocked && stations.others(members.indexOf(worker), t, now)) continue;
            if (members.stream().anyMatch(m -> m != worker && m.job != null && !m.lent && m.job.pos().distManhattan(pos) <= 1)) continue;
            if (leaves(p, free, t, pos, needed, stocked || craft, now)) continue;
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
                if (reserved.computeIfAbsent(needed, worker::cover).missing(remaining.getOrDefault(needed, 1), craft) == 0 && !(craft && worker.sooner(needed, pos, now))) {
                    waiting.putIfAbsent(needed, now);
                    continue;
                }
                s += 12;
            }
            if (tries[t] > 0) s += Math.min(8, 2 * tries[t]);
            // Always prefer work that can begin out of this builder's own pack,
            // even if another course of the same floor starts with 96 missing blocks.
            if (!NearbyWork.better(band, priority, s, bestBand, bestPriority, score)) continue;
            score = s;
            best = t;
            bestPriority = priority;
            bestBand = band;
        }
        // Only a builder with nothing else to do starts on a temporary support. Without a planned one that is the way
        // out when nobody else has work either: the neighbor may never come.
        if (best < 0 && floating >= 0 && (tempsFor.containsKey(floating) || faces[floating] == ASKEW
                || members.stream().allMatch(m -> m == worker || m.job == null))) best = floating;
        if (best < 0) {
            var taken = takeOver(worker, p, held, here, now);
            if (taken != null) return taken;
            fill = fill(worker, held, here, now, true);
            if (fill != null) return fill;
            var leftover = leftover(worker, here, now);
            if (leftover != null) return leftover;
            if (blocker == null && parked.cardinality() == 0 && members.stream().allMatch(m -> m == worker || m.job == null))
                blocker = SUPPORTS;
            return null;
        }
        return begin(best, sow, now);
    }

    /**
     * A block of the wall whose builder has no piece for it and is out for one, or has one and gets nowhere with it. This one has the
     * piece and nothing else to lay. At a lodge of the 25th four bricks lay in a pack for 660 ticks while a mate burnt stones for the
     * same place. That mate finds its claim lent when it comes back, as after a long trip. One look at each of the crew.
     */
    private Job takeOver(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, BlockPos here, int now) {
        for (var m : members) {
            if (m == worker || m.lent || m.body == null || m.job == null || m.job.kind() != Kind.PLACE || done.get(m.job.target())) continue;
            int t = m.job.target();
            var pos = m.job.pos();
            String item = plan.targets.get(t).item();
            if (!funded(p, held, item) || !NearbyWork.takes(m.fetching, holds(m.body, item), counts(m, item, now))
                    || worker.avoids(pos, now) || worker.cutOff(pos, here, now)) continue;
            busy.clear(t);
            if (ready(t, now) && facing(t, now) == FACED) {
                Olympus.LOG.info("event=schematic_taken_over by={} from={} at={} item={}", worker.agent.alias(), m.agent.alias(), pos.toShortString(), item);
                m.lent = true;
                m.loaded = false;
                m.load = Integer.MAX_VALUE;
                return begin(t, false, now);
            }
            busy.set(t);
        }
        return null;
    }

    /** The nearest temporary block that has served, wherever it stands. Whoever finds no block to lay takes it down while the
     * others still build, and the end is no shift of its own for it. One look at each temporary block and at each builder. */
    private Job leftover(Worker worker, BlockPos here, int now) {
        if (worker.pillarTop != null) return null;
        BlockPos best = null;
        for (int pass = 0; pass < 2; pass++) for (var pos : pass == 0 ? helperOf.keySet() : scaffold) {
            if (best != null && pos.distSqr(here) >= best.distSqr(here) || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoids(pos, now) || (pass == 0 ? !done.get(helperOf.get(pos)) : carries(pos))
                    || worker.cutOff(pos, here, now) || members.stream().anyMatch(m ->
                    m.pillarTop != null && m.pillarTop.getX() == pos.getX() && m.pillarTop.getZ() == pos.getZ()
                    || m.pending != null && m.pending[0].getX() == pos.getX() && m.pending[0].getZ() == pos.getZ()
                    || m.body != null && m.body.getBlockX() == pos.getX() && m.body.getBlockZ() == pos.getZ())) continue;
            best = pos;
        }
        if (best == null) return null;
        claimedFix.add(best);
        return new Job(Kind.REMOVE, -1, -1, best, null, null);
    }

    /** Take on this block, or the next temporary one that it needs first. Null while a teammate is at that. */
    private Job begin(int best, boolean sow, int now) {
        if (propped(best, now)) for (int k : tempsFor.get(best)) {
            var temp = plan.temps.get(k);
            var pos = origin.offset(temp.x(), temp.y(), temp.z());
            // Taken for laid while the pillar of a teammate stood there, and gone with it. The next one up would have no face for ever.
            // One that was the lid on this very target is gone on purpose. Laid again it would have to go again, over and over.
            if (tempPlaced.get(k) && !tempSpent.get(k) && passable(pos)) tempPlaced.clear(k);
            if (tempPlaced.get(k)) continue;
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

    /** A gap under the floor. One nobody could close before must not keep a worker from the walls. */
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

    private Job fill(Worker worker, Map<String, Integer> held, BlockPos here, int now, boolean late) {
        // One worker can fetch a footing while others build on sound ground.
        // Never cap an open hole or ask a second worker to fetch the same dirt. A long foundation keeps more hands busy.
        // Looks at every open gap once.
        if (fills.isEmpty() || !held.containsKey("dirt") && members.stream().filter(m -> m != worker
                && (m.job != null && m.job.kind() == Kind.FILL || !m.ended && !m.stuck() && m.body != null && holds(m.body, "dirt")))
                .count() > fills.size() / SOIL) return null;
        var next = groundwork.next(fills.stream().filter(pos -> !claimedFix.contains(pos) && !footing.contains(pos.below())
                && !worker.avoids(pos, now) && !beforeDoorway(pos)).map(SchematicBuild::cell).toList(), cell(here), origin.getY(),
                gap -> fillTries.getOrDefault(pos(gap), 0), late);
        if (next == null) return null;
        var gap = pos(next);
        fills.remove(gap);
        claimedFix.add(gap);
        String soil = bankMaterial(gap, held);
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(soil));
        return new Job(Kind.FILL, -1, -1, gap, block.defaultBlockState(), soil);
    }

    // ---- Loads for the site ----

    /** Cells ahead for each builder whose material comes before the rest of the building, and plans worked out in one tick. */
    private static final int SOON = 24, PLANS = 4, WINDOW = 1024;
    /** Blocks that one builder lays before the next one is worth waiting for, and ticks it may look for a place to lay them. */
    private static final int REACHED = 4, LINGER = 100;
    /** Blocks from the site beyond which a pack counts only when it is on its way home. */
    private static final int FAR = 96;
    /** Ticks that a material is closed for whoever has looked for it in vain, and for the whole crew. */
    private static final int CLOSED = 4800, REOPENED = 400;
    /** Items for which somebody has just found no bench, or no place for one. */
    private final Map<String, Integer> benchless = new HashMap<>();
    /** What dresses the house and was not to be found on the last search. */
    private final Set<String> notFound = new HashSet<>();
    private int plannedAt, plans;
    /** Blocks for this site that lie ready in houses of the crew, looked up every two seconds. */
    private List<HomeStores.Lot> lots = List.of();
    private Map<String, Integer> lying = Map.of();
    private int lyingAt = -1;
    /** Visits in a row that found none of an item although the books name some, and until when it counts as not there. */
    private final Map<String, Integer> strikes = new HashMap<>(), dry = new HashMap<>();

    private Map<String, Integer> lying(int now) {
        if (lyingAt >= 0 && now - lyingAt < 40) return lying;
        lyingAt = now;
        var due = new HashMap<String, Integer>();
        remaining.forEach((item, count) -> { if (count > 0 && !item.equals("dirt") && dry.getOrDefault(item, 0) <= now) due.put(item, count); });
        lots = tasks.homes.lots(origin, due, now).stream().filter(this::pays).toList();
        var sum = new HashMap<String, Integer>();
        for (var lot : lots) lot.goods().forEach((item, count) -> sum.merge(item, count, Integer::sum));
        return lying = sum;
    }

    /** Whether the way to that house and back is less work than making the same blocks anew. */
    private boolean pays(HomeStores.Lot lot) {
        var anew = SchematicMaterials.plan(lot.goods(), Map.of(), recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        if (!anew.missing().isEmpty() || !anew.shut().isEmpty()) return true;
        int pieces = 0, stacks = 0;
        for (int count : lot.goods().values()) {
            pieces += count;
            stacks += Math.ceilDiv(count, 64);
        }
        // Four ticks for a block of the way, there and back, and some for the door and the boxes.
        return anew.effortTicks() - (long) pieces * SchematicMaterials.PLACE_TICKS > Math.ceilDiv(stacks, HouseTrip.LOAD) * (100 + 8 * lot.way());
    }

    /** Whether every piece that comes out of a furnace is in the wall or in a pack. */
    private boolean smelted() {
        if (frontier >= n) return true;
        var open = new HashMap<>(remaining);
        for (var m : members) if (!m.ended && m.body != null)
            SchematicSupply.held(m.body).forEach((item, count) -> open.computeIfPresent(item, (key, left) -> Math.max(0, left - count)));
        return SmeltPlan.pieces(open) == 0;
    }

    private int kilnsBy, kilnsAsked;

    /** A site takes its furnaces along before it calls itself finished. One that burns is waited for as long as one coal
     * lasts. After that it is up to whoever has nothing to do, see {@link FieldKilns#collect}. */
    private boolean kilnsWait(int now) {
        if (!tasks.claims().kilns.standing(tasks.claims(), level, this, hearth)) return false;
        if (kilnsBy == 0) kilnsBy = now + FieldKilns.LAST;
        // A crew without a pickaxe would wait for nothing.
        if (now >= kilnsAsked) {
            kilnsAsked = now + 20;
            if (members.stream().noneMatch(m -> !m.ended && m.body != null && FieldKilns.able(m.body))) kilnsBy = now;
        }
        return now < kilnsBy;
    }

    /** Since when nothing at all is left to do here, or 0. */
    private int restSince;

    /** Every block stands, nothing of the crew's own lies about, every room has been seen and no furnace is waited for. */
    private boolean nothingLeft(BlockPos here, int now) {
        boolean rest = scannedAll && frontier >= n && cleanup && swept() && finalSnowChecks == 0 && unseenRoom(here) == null && !kilnsWait(now);
        restSince = !rest ? 0 : restSince == 0 ? now : restSince;
        return rest;
    }

    /** When somebody last looked what the open cells wait for out of the fire. */
    private int hurried = -20;

    /** Furnaces that the whole order is worth. */
    private int kilns() { return SmeltPlan.kilns(SmeltPlan.pieces(remaining), (int) members.stream().filter(m -> !m.ended).count()); }

    /** Somebody of the order has not had a turn yet, so nobody knows what is in that pack. */
    private boolean gathering(int now) {
        return muster.waits(Math.max(ordered, members.size()), (int) members.stream().filter(m -> m.body != null || m.ended).count(), now);
    }

    /** How many can dig for this house at the same time. */
    private int pitPlaces(int now) { return tasks.claims().pits.places(origin.offset(plan.width() / 2, 0, plan.length() / 2), rockDue, now); }

    /** Pickaxes this crew still has to make before anybody brings a stone. One pass over the crew, and the plan at most once in {@link #ROCK_AGE} ticks. */
    private int picksDue(int now) {
        // Before the others have come, their share of the stone looks as if nobody had it. A crew with the whole house in its packs
        // sawed eleven of its boards for a pickaxe.
        if (gathering(now)) return 0;
        int picks = 0;
        for (var m : members) {
            if (m.ended || m.body == null || !m.body.isAlive()) continue;
            boolean making = m.child instanceof SiteErrand errand && errand.makesPick();
            if (making || FieldTools.level(m.body, "pickaxe") >= 1) picks++;
        }
        if (now - rockAt >= ROCK_AGE) {
            rockAt = now;
            var supply = supply();
            rockDue = supply.rock();
            rockHeads = supply.rockHeads();
            // Nobody knows yet whether there is bare rock. If not, no more than these begin a pit at once.
            int places = pitPlaces(now);
            rockPlaces = places == Integer.MAX_VALUE ? StonePits.MANY : places;
        }
        int due = Math.max(0, rockHeads - picks);
        // Only the first one is worth logs that the wall could use.
        if (due == 0 || picks > 0) keptSince = -1;
        else if (keptSince < 0) keptSince = now;
        return due;
    }

    /** The first look round says it for the whole site, and while one looks the others go where somebody has seen trees. */
    private int wait(Skill step, String goal, Worker who, BlockPos at, int now) {
        int wait = empties.wait(goal, now);
        if (wait > 0 || !(step instanceof Gather tree) || tree.local()) return wait;
        return treeless.noted(at, now, BARE) || members.stream().anyMatch(m -> m != who && !m.ended && m.body != null && m.soughtFor != null
                && m.sought instanceof Gather other && !other.local() && m.child != null && (m.child == other || m.child instanceof SiteErrand errand && errand.doing(other))
                && m.body.blockPosition().closerThan(at, BARE)) ? BARE_WAIT : 0;
    }

    /** Furnaces that are worth making now, by those who dig the stones for them. The house itself takes some in the end. */
    private SiteKiln.Row row() {
        int most = kilns(), diggers = 0;
        for (var m : members) if (!m.ended && m.body != null && FieldTools.level(m.body, "pickaxe") >= 1
                && !(m.child instanceof SiteErrand errand && errand.out() && !ToolWood.rock(errand.load().item()))) diggers++;
        return new SiteKiln.Row(SmeltPlan.row(SmeltPlan.pieces(remaining), diggers, remaining.getOrDefault("furnace", 0), most), most);
    }

    /** The first stones have come, and the house still takes some through the fire. */
    private boolean stoned, stony;

    private final Astray astray = new Astray();

    /** What the crew should bring next, by what everybody carries, burns and is out for at this moment. Earth is dug beside the site. */
    private SupplyPlan supply() {
        int now = level.getServer().getTickCount(), top = topRow(now);
        Map<String, Integer> here = new HashMap<>(), packs = new HashMap<>(), back = new HashMap<>(), coming = new HashMap<>(), quick = new HashMap<>(), out = new HashMap<>();
        var sent = new HashMap<String, SupplyPlan.Sent>();
        int crew = 0, runners = 0;
        for (var m : members) {
            if (m.ended || m.body == null || !m.body.isAlive() || relieved.contains(m.agent.alias())) continue;
            crew++;
            var errand = m.child instanceof SiteErrand load ? load : null;
            // Nobody counts on a pack whose bearer does not get home.
            if (astray.gone(m.agent.alias(), errand != null || m.fetching || away(m.body.blockPosition()) <= CrewStock.YARD, now)) continue;
            // Nor does anybody count on what is in a pack that no way leads to.
            if (errand == null && m.stranded(now)) continue;
            // Nobody counts on the stones of somebody who is digging for iron seven hundred blocks from here.
            if (errand == null && m.fetching && away(m.body.blockPosition()) > FAR && !(m.child instanceof MaterialTrip trip && trip.homebound())) {
                if (m.sourcing != null) out.merge(m.sourcing, 1, Integer::sum);
                continue;
            }
            var pack = errand != null && errand.called() ? back : (errand == null || !errand.out()) && away(m.body.blockPosition()) <= CrewStock.YARD ? here : null;
            // Whoever fetches wood for the fire under its own stones comes back with both.
            String awayFor = errand != null && errand.load().work() == SupplyPlan.Work.GATHER && !errand.homebound()
                    && away(m.body.blockPosition()) > CrewStock.YARD ? errand.load().item() : null;
            SchematicSupply.held(m.body).forEach((item, count) -> {
                if (!CrewStock.counts(item, awayFor) || !counts(m, item, now)) return;
                packs.merge(item, count, Integer::sum);
                if (pack != null) pack.merge(item, count, Integer::sum);
            });
            // The last trapdoor hangs for a few ticks before it is verified. It is in no pack any more, and still on the bill.
            // Somebody made a second one out of six boards, and the logs for those were missing in the wall.
            if (m.job != null && m.job.kind() == Kind.PLACE && paidHere.get(m.job.target()) && !done.get(m.job.target())) {
                var laid = plan.targets.get(m.job.target());
                for (var count : List.of(here, packs)) count.merge(laid.item(), laid.units(), Integer::sum);
            }
            // What somebody makes on the site right now is as good as there. Two at once sawed the same boards.
            if (errand != null && errand.load().work() == SupplyPlan.Work.CRAFT && !errand.out() && away(m.body.blockPosition()) <= CrewStock.YARD)
                here.merge(errand.load().item(), errand.open(m.body), Integer::sum);
            // What burns or is about to counts by its raw material and by the furnace.
            if (errand != null && errand.load().work() != SupplyPlan.Work.SMELT) {
                // A load that comes no nearer covers nothing, and neither does its runner.
                int open = now - errand.gained() <= SupplyPlan.PATIENCE ? errand.open(m.body) : 0;
                coming.merge(errand.load().item(), open, Integer::sum);
                if (errand.out() && errand.open(m.body) > 0) {
                    out.merge(errand.load().item(), 1, Integer::sum);
                    if (errand.counts(m.body, now)) sent.merge(errand.load().item(), new SupplyPlan.Sent(1, errand.open(m.body)), SupplyPlan.Sent::and);
                    sought.out(errand.load().item(), errand.finds(m.body), now);
                }
                if (errand.load().quick() && open > 0) runners++;
                if (errand.load().quick() && open > 0 || !errand.out()) quick.merge(errand.load().item(), open, Integer::sum);
            } else if (errand != null) {
                if (errand.load().count() > 0 && now - errand.gained() <= SupplyPlan.PATIENCE) out.merge(errand.load().item(), 1, Integer::sum);
            } else if (m.child instanceof MaterialTrip trip && m.fetching && !trip.homebound()) {
                if (now - m.after.getOrDefault(m.sourcing, now) <= SupplyPlan.PATIENCE) coming.merge(trip.item(), m.sourcingDue, Integer::sum);
                out.merge(trip.item(), 1, Integer::sum);
                if (trip.counts(m.body)) sent.merge(trip.item(), new SupplyPlan.Sent(1, m.sourcingDue), SupplyPlan.Sent::and);
                sought.out(trip.item(), trip.finds(m.body), now);
            }
        }
        // What nobody has found for a while is looked for by one alone, and at the rock there are only so many places.
        var most = sought.most(out.keySet(), now);
        int places = pitPlaces(now);
        if (places < Integer.MAX_VALUE) most.merge("cobblestone", places, Math::min);
        // Nobody makes what only has to be fetched from the house next door.
        for (var count : List.of(coming, quick)) lying(now).forEach((item, pieces) -> count.merge(item, pieces, Integer::sum));
        // A box or a bench takes any wood: the kind of the house or the kind that grows here. Not one that nobody finds just now.
        String wood = plan.bill.keySet().stream().map(item -> SchematicMaterials.raw(item, SchematicPlan.SOURCES)).filter(item -> item.endsWith("_log") && supplyRetry.getOrDefault(item, 0) <= now).min(Comparator.naturalOrder())
                .orElseGet(() -> SiteWood.log(tasks.claims().vision.forage, origin.getX(), origin.getZ(), now));
        for (var product : List.of("stone", "glass")) {
            int burning = tasks.claims().loads.holding(SiteKiln.cell(hearth), product);
            for (var count : List.of(here, packs)) count.merge(product, burning, Integer::sum);
        }
        var front = new NextBlocks(here, t -> ready(t, now) && facing(t, now) == FACED);
        var soon = new HashMap<String, Integer>();
        for (int k = frontier, left = Math.max(192, SOON * members.size()); k < n && left > 0; k++) {
            int t = plan.order[k];
            if (done.get(t)) continue;
            left--;
            var target = plan.targets.get(t);
            soon.merge(target.item(), target.units(), Integer::sum);
            if (target.y() <= top && tempsFor.get(t) == null) front.offer(t, target.item(), target.units());
        }
        var next = front.bill();
        var all = new HashMap<>(remaining);
        all.values().removeIf(count -> count <= 0);
        // What dresses the house waits until everything is there that holds it up.
        boolean structure = Trim.structure(remaining);
        for (var bill : List.of(next, soon, all)) bill.keySet().removeIf(item -> item.equals("dirt") || item.equals("grass_block") || structure && Trim.late(item));
        return new SupplyPlan(next, soon, all, new SupplyPlan.Stock(here, packs, back, coming, quick, runners, out,
                row().worth() - tasks.claims().loads.count(SiteKiln.cell(hearth), now), tasks.claims().loads.empty(SiteKiln.cell(hearth), now), sent, most), crew, tasks.routes(recipes), wood, pace);
    }

    /** Whether the crew counts on the pieces of this kind in that pack, see {@link SparePieces}. Goes through the crew once for the last few of a kind. */
    private boolean counts(Worker m, String item, int now) {
        return !SparePieces.few(remaining.getOrDefault(item, 0)) || spares.counts(CrewGift.pair(m.body, item), atIt(m, item),
                now - Math.max(waiting.getOrDefault(item, now), m.served.getOrDefault(item, 0)), now);
    }

    /** This one lays such a piece at the moment, or takes it to somebody. */
    private boolean atIt(Worker m, String item) {
        if (m.job != null && m.job.kind() == Kind.PLACE && item.equals(m.job.item()) && !m.fetching) return true;
        var pack = CrewGift.pair(m.body, item);
        return members.stream().anyMatch(o -> o.taking != null && o.taking.open() && o.taking.pair().equals(pack));
    }

    /** One of the last few of a kind that somebody else has in the pack. */
    private boolean elsewhere(Worker worker, String item) {
        return SparePieces.few(remaining.getOrDefault(item, 0)) && members.stream().anyMatch(m -> m != worker && m.body != null && holds(m.body, item));
    }

    /** Whoever has nothing to do looks for work with this at once. */
    private void lose(EntityPlayerMPFake owner, String item, int now) {
        if (!SparePieces.few(remaining.getOrDefault(item, 0)) || spares.lost(CrewGift.pair(owner, item))) return;
        spares.lose(CrewGift.pair(owner, item));
        Olympus.LOG.info("event=schematic_piece_lost owner={} at={} item={} left={}", owner.getScoreboardName(), owner.blockPosition().toShortString(), item, remaining.get(item));
        for (var m : members) if (m.job == null && m.child == null) {
            m.nextErrand = Math.min(m.nextErrand, now);
            m.shunned.remove(item);
        }
    }

    /** Whether blocks of the first two courses are still open. Looks at 128 open ones at most. */
    private boolean lowCourse() {
        for (int k = frontier, open = 0; k < n && open < 128; k++) {
            int t = plan.order[k];
            if (done.get(t)) continue;
            open++;
            if (plan.targets.get(t).y() <= 1) return true;
        }
        return false;
    }

    /** The highest course anybody works on now: two bands over the lowest one with open blocks. Looked up once a tick. */
    private int topRow(int now) {
        if (topTick == now) return topRow;
        topTick = now;
        int lowest = Integer.MAX_VALUE;
        for (int k = frontier, open = 0; k < n && open < 128; k++) {
            int t = plan.order[k];
            if (done.get(t) || plan.stage[t] >= SchematicOrder.CLOSING) continue;
            open++;
            if (tries[t] < NearbyWork.PATIENCE) lowest = Math.min(lowest, plan.targets.get(t).y() / SchematicOrder.BAND);
        }
        return topRow = lowest == Integer.MAX_VALUE ? plan.height() : (lowest + 3) * SchematicOrder.BAND - 1;
    }

    /** The item this builder places for a target, the raw log for a stripped one, or null when it carries neither. */
    private static String carried(EntityPlayerMPFake p, Map<String, Integer> held, String item) {
        if (held.getOrDefault(item, 0) > 0) return item;
        return funded(p, held, item) ? SchematicRules.unstripped(item) : null;
    }

    /** Cells in which a pillar was refused, for the whole crew, and until when. */
    private final Map<BlockPos, Integer> refused = new HashMap<>();

    /** Known empty room with nothing planned. */
    private boolean spareRoom(int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        return targetAt(pos) < 0 && sight.known(pos) && SchematicPillar.footing(level.getBlockState(pos))
                && refused.getOrDefault(pos, 0) <= level.getServer().getTickCount();
    }

    /** Snow that somebody has seen here has to be cut before a block goes in. No standing place offers a click for it, so it is
     * no reason to go there, and whoever finds no such place takes these cells one by one without waiting for the others. */
    private boolean drifted(SchematicPlan.Target target, BlockPos pos) {
        if (!sight.known(pos)) return false;
        var state = level.getBlockState(pos);
        return state.is(Blocks.SNOW) && state.getValue(BlockStateProperties.LAYERS) > 1 && !plan.state(target).is(Blocks.SNOW);
    }

    /** A block to click on that is there to stay. */
    private boolean firm(int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        if (!sight.known(pos) || scaffold.contains(pos)) return false;
        var state = level.getBlockState(pos);
        return !state.canBeReplaced() && !state.getShape(level, pos).isEmpty();
    }

    /** What stands of the plan, from what the crew has laid itself. Each column is looked through once. */
    private SiteWays.House house(YardMemo memo) {
        var tops = new HashMap<Long, Integer>();
        return new SiteWays.House() {
            @Override public int top(int x, int z) {
                return tops.computeIfAbsent(BlockPos.asLong(x, 0, z), key -> {
                    for (int y = plan.height() - 1; y >= 0; y--) {
                        int t = targetAt(new BlockPos(x, origin.getY() + y, z));
                        if (t >= 0 && done.get(t) && plan.targets.get(t).mode() == Mode.PLACE) return origin.getY() + y + 1;
                    }
                    return Integer.MIN_VALUE;
                });
            }
            @Override public boolean room(int x, int y, int z) { return memo.ask(YardMemo.ROOM, x, y, z, SchematicBuild.this::spareRoom); }
        };
    }

    /** What one builder can lay with the things in its pack, for {@link StationPlan}. Reads only what the crew has seen.
     * @param ways how this builder gets to each place
     * @param free also what teammates have taken on, when nothing else is open */
    private StationPlan.Site view(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, SiteWays ways, int now, boolean free) {
        var memo = yard(now);
        int who = members.indexOf(worker), top = topRow(now);
        var kinds = new HashMap<String, Integer>();
        var stock = new int[64];
        var taken = new HashSet<Long>();
        for (var m : members) {
            if (m == worker || m.body == null || m.ended || m.lent || m.body.level() != level) continue;
            taken.add(BlockPos.asLong(m.body.getBlockX(), 0, m.body.getBlockZ()));
            var column = m.pending != null ? m.pending[0] : m.pillarTop != null ? m.pillarTop : m.aim != null ? m.aim.stance() : null;
            if (column == null) continue;
            taken.add(BlockPos.asLong(column.getX(), 0, column.getZ()));
            // Two pillars side by side are in each other's way.
            if (m.pillarTop != null || m.pending != null) for (var side : Direction.Plane.HORIZONTAL)
                taken.add(BlockPos.asLong(column.getX() + side.getStepX(), 0, column.getZ() + side.getStepZ()));
        }
        return new StationPlan.Site() {
            private int kind(String item) {
                return kinds.computeIfAbsent(item, key -> {
                    var used = carried(p, held, key);
                    if (used == null || kinds.size() >= 64) return -1;
                    stock[kinds.size()] = held.get(used);
                    return kinds.size();
                });
            }

            @Override public int open(int x, int y, int z) {
                if (y - origin.getY() > top) return -1;
                var pos = new BlockPos(x, y, z);
                int t = targetAt(pos);
                if (t < 0 || done.get(t) || busy.get(t) || missing[t] > 0) return -1;
                var target = plan.targets.get(t);
                if (target.mode() != Mode.PLACE || kind(target.item()) < 0 || tempsFor.containsKey(t) || !free && stations.others(who, t, now)
                        || worker.avoid.getOrDefault(pos, 0) > now || !at(target).equals(pos) || drifted(target, pos)) return -1;
                int below = beneath[t];
                if (below < 0 || done.get(below) || passes(below, now)) return ready(t, now, true) ? t : -1;
                return parked.get(t) && now < parkedUntil[t] || plan.stage[t] >= SchematicOrder.CLOSING && openWork > 0
                        || scaffold.contains(pos) || claimedFix.contains(pos) ? -1 : t;
            }
            @Override public boolean waits(int t) { return beneath[t] >= 0 && !done.get(beneath[t]) && !passes(beneath[t], now); }
            @Override public int sides(int t) { return entrySides[plan.targets.get(t).entry()]; }
            @Override public int look(int t) { return entryLook[plan.targets.get(t).entry()]; }
            @Override public int item(int t) { return kind(plan.targets.get(t).item()); }
            @Override public int stock(int item) { return stock[item]; }

            @Override public boolean solid(int x, int y, int z) { return memo.ask(YardMemo.SOLID, x, y, z, SchematicBuild.this::firm); }

            @Override public double way(int x, int y, int z) {
                var way = ways.to(x, y, z);
                if (way == null) return -1;
                var feet = new BlockPos(x, y, z);
                return unbuilt(feet.above()) || scaffold.contains(feet.below()) && !feet.equals(worker.pillarTop) ? -1 : way.ticks();
            }
            @Override public int climb(int x, int y, int z) { return ways.to(x, y, z).climb(); }

            @Override public boolean room(int x, int y, int z) { return memo.ask(YardMemo.ROOM, x, y, z, SchematicBuild.this::spareRoom); }

            @Override public boolean taken(int x, int z) { return taken.contains(BlockPos.asLong(x, 0, z)); }
        };
    }

    private void release(Job job) {
        if (job == null) return;
        if (job.target() >= 0 && job.kind() == Kind.PLACE) busy.clear(job.target());
        if (job.kind() != Kind.PLACE) claimedFix.remove(job.pos());
        // Called away before the temporary face stood. While it was still on the list the whole crew took that row of logs
        // for begun, and waited beside it with the logs in their packs.
        if (job.kind() == Kind.TEMP && job.temp() < 0 && job.target() >= 0 && !outstanding.contains(job.pos())
                && helperOf.remove(job.pos(), job.target())) helpers[job.target()]--;
        if (job.kind() == Kind.FILL) fills.addLast(job.pos());
        if (job.kind() == Kind.CLEAR) obstructions.addLast(job.pos());
    }

    // ---- Standing places ----

    private boolean passable(BlockPos pos) {
        if (!sight.known(pos)) return false;
        var s = level.getBlockState(pos);
        return s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty();
    }

    private RoundWalk.Yard yard() { return new RoundWalk.Yard(origin, plan.width(), plan.length(), this::column, this::finished); }

    /** A column of the house or the yard for somebody on foot, from the crew's own blocks and what it has seen. At most five cells. */
    private FloorWay.Column column(int x, int z) {
        var at = origin.offset(x, 0, z);
        boolean floor = finished(at);
        var feet = floor ? at.above() : at;
        if (stands(feet) || stands(feet.above())) return FloorWay.Column.SHUT;
        if (floor || sight.known(at.below()) && !passable(at.below())) return FloorWay.Column.WALK;
        // Nobody knows what is under an open floor, and nobody walks into a ditch.
        return targetAt(at) >= 0 || passable(at.below()) && passable(at.below(2)) ? FloorWay.Column.LOOK : FloorWay.Column.WALK;
    }

    /** Takes the room of a body: a finished block, or one that somebody has seen. Doors open, and thin snow is walked over. */
    private boolean stands(BlockPos pos) {
        int t = targetAt(pos);
        if (t < 0 || !done.get(t)) return sight.known(pos) && !passable(pos) && !level.getBlockState(pos).is(Blocks.SNOW);
        var state = plan.state(plan.targets.get(t));
        return !(state.getBlock() instanceof DoorBlock) && !state.getCollisionShape(level, pos).isEmpty();
    }

    private static SchematicRoute.Cell cell(BlockPos p) { return new SchematicRoute.Cell(p.getX(), p.getY(), p.getZ()); }
    private static BlockPos pos(SchematicRoute.Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    private List<SchematicRoute.Step> route(BlockPos from, BlockPos to, int limit) {
        return route(from, Double.NaN, to, limit);
    }

    /** The way the crew knows to the cell before that one, to hand something over there. Null where nobody has seen one. */
    Skill before(EntityPlayerMPFake p, BlockPos to) {
        var path = route(p, to, ROUTE_EXPANSIONS);
        return path.size() > 2 ? new Follow(path.subList(0, path.size() - 1)) : null;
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
                if (!known(below)) return sight.snowed(level, below.above());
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
                if (shape.isEmpty() && state.is(Blocks.SNOW) && !sight.known(feet.below())) {
                    // A look ends on the snow and never shows the ground. One layer lies only on a full face.
                    base = feet.getY();
                } else if (shape.isEmpty()) {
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

    /** The crew's own crafting table. Beside the site its cleanup reaches it. One further off is for whoever is nearby. */
    private void benched(BlockPos pos) {
        if (targetAt(pos) >= 0) return;
        if (!inSite(pos)) {
            Workshop.left(level, pos);
            return;
        }
        benches.add(pos.immutable());
        outstanding.add(pos.immutable());
        Workshop.learn(level, pos, false);
    }

    private int facesUntil;

    /** A temporary face or a planned support in the house whose block stands. Behind the shut door nobody would get at it any
     * more, so the door waits for it, a minute at most. Goes over the few that stand, and only once the doors are due. */
    private boolean faceInside() {
        int now = level.getServer().getTickCount();
        boolean inside = helperOf.entrySet().stream().anyMatch(face -> done.get(face.getValue()) && indoors(face.getKey()))
                || propOf.entrySet().stream().anyMatch(prop -> done.get(plan.temps.get(prop.getValue()).forTarget()) && indoors(prop.getKey()));
        if (!inside) facesUntil = 0;
        else if (facesUntil == 0) facesUntil = now + 1200;
        return inside && now < facesUntil;
    }

    private boolean indoors(BlockPos pos) { return outstanding.contains(pos) && area().contains(Vec3.atCenterOf(pos)); }

    /** One temporary face that has done its service and stands no farther away than this. One pass over the few that stand. */
    private Job spentFace(Worker worker, EntityPlayerMPFake p, BlockPos here, int far, int now) {
        for (var face : helperOf.entrySet()) {
            var pos = face.getKey();
            int lent = face.getValue();
            // One in the next cell of a row goes as well when nobody could use it. That cell and what hangs on it are waiting.
            boolean idle = targetAt(pos) >= 0 && parked.get(lent) && !busy.get(lent);
            if (!done.get(lent) && !idle && !lid(lent, pos) || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoids(pos, now) || pos.distSqr(here) > far || aloft(worker, p, pos) || worker.cutOff(pos, here, now)) continue;
            claimedFix.add(pos);
            return new Job(Kind.REMOVE, -1, -1, pos, null, null);
        }
        return null;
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
        // Grass grows on it when it lies open for a while. It is the same earth.
        return (state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)) && outstanding.contains(pos) && away(pos) > 0;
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

    private DoorRooms doorRooms;

    /** The rooms behind the wooden doors of the drawing. One pass over it, when somebody first asks. */
    private DoorRooms doorRooms() {
        if (doorRooms != null) return doorRooms;
        var doors = new ArrayList<DoorRooms.Door>();
        for (var t : plan.targets) {
            var state = plan.state(t);
            if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.HALF) != net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) continue;
            var ahead = state.getValue(DoorBlock.FACING);
            doors.add(new DoorRooms.Door(cell(at(t)), ahead.getStepX(), ahead.getStepZ()));
        }
        var drawn = SiteSteps.built(ground(), c -> {
            var pos = new BlockPos(c.x(), c.y(), c.z());
            if (pos.getY() < origin.getY()) return true;
            int t = targetAt(pos);
            return t >= 0 && plan.state(plan.targets.get(t)).getBlock() instanceof DoorBlock || Boolean.TRUE.equals(planned(pos));
        });
        return doorRooms = new DoorRooms(drawn, doors, c -> away(new BlockPos(c.x(), c.y(), c.z())) == 0);
    }

    /** Where one stands in this column beside a door, a step up or down included. A look at it comes first. In the house the
     * drawing knows it otherwise, and the ground outside is most likely as high as where this builder stands. */
    private BlockPos footing(EntityPlayerMPFake p, BlockPos beside) {
        sight.glance(p, beside);
        for (int dy : new int[]{0, -1, 1}) if (!Double.isNaN(ground().stand(cell(beside.above(dy))))) return beside.above(dy);
        return away(beside) == 0 ? beside : beside.atY(Math.clamp(p.getBlockY(), beside.getY() - 1, beside.getY() + 1));
    }

    /** Whether one can walk through the place of this door as it is. One that nobody has seen since a restart is shut. */
    private boolean opens(SchematicRoute.Cell door) {
        var pos = new BlockPos(door.x(), door.y(), door.z());
        if (!sight.known(pos)) return !finished(pos);
        var state = level.getBlockState(pos);
        return !state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.OPEN);
    }

    /** Horizontal distance from a position to the footprint, zero inside it. */
    int away(BlockPos pos) {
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
            // Two higher, right beside it, sees the bottom of a gap in a wall that has grown past it on the other sides.
            for (int dy : perimeter ? new int[]{-1, -2, 0, 1, -3, -4} : dx * dx + dz * dz <= 4 ? new int[]{-1, -2, 0, 1, -3, -4, -5, 2} : new int[]{-1, -2, 0, 1, -3, -4, -5}) {
                if (!perimeter && dy <= -4 && dx * dx + dz * dz > (dy == -5 ? 9 : 13)) continue;
                var top = target.offset(dx, dy, dz);
                if (!passable(top) || !passable(top.above()) || !Protection.permits(p, top.above())) continue;
                BlockPos base = null;
                for (int y = top.getY() - 1; y >= top.getY() - 24; y--) {
                    var cell = new BlockPos(top.getX(), y, top.getZ());
                    if (!sight.known(cell)) {
                        if (sight.snowed(level, cell.above())) base = cell.above();
                        break;
                    }
                    if (!passable(cell)) {
                        if (level.getBlockState(cell).isFaceSturdy(level, cell, Direction.UP)) base = cell.above();
                        else if (SchematicPillar.footing(level.getBlockState(cell))) base = cell;
                        break;
                    }
                }
                // A pillar starts where the worker can walk: its own level, one step up or a short drop.
                int rise = base == null ? 0 : base.getY() - p.blockPosition().getY();
                if (base == null || base.equals(top) || rise > 1 || rise < -3 || coversGarden(base) || !standable(p, base)) continue;
                boolean clear = true;
                for (var c = base; c.getY() < top.getY(); c = c.above()) {
                    var state = level.getBlockState(c);
                    if (!(c.equals(base) ? SchematicPillar.footing(state) : SchematicPillar.replaceable(state))
                            || refused.getOrDefault(c, 0) > level.getServer().getTickCount() || beforeDoorway(c)) { clear = false; break; }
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
            // Do not build a pillar its owner has no means of taking down.
            if (takesDown(p, id, height + existing)) return id;
        }
        return null;
    }

    /**
     * What a pillar is laid of, from the foot up, or null when the pack has not enough for it. Wood only where there is too little
     * earth and rock, and where the house does not miss it. One supply plan, and only when the pack has enough of everything together.
     * @param base the foot, or null when no column is chosen yet, @param item what goes into the wall from up there, or null
     */
    private ClimbSteps.Climb climbOn(EntityPlayerMPFake p, Map<String, Integer> held, BlockPos base, int height, int existing, String item) {
        String one = scaffoldFor(p, held, height, existing);
        if (one != null) return ClimbSteps.Climb.on(Collections.nCopies(height, one));
        // A log in a cell where the house takes one would stay there as laid.
        for (int up = 0; base != null && up < height; up++) if (targetAt(base.above(up)) >= 0) return null;
        var ground = new LinkedHashMap<String, Integer>();
        for (String id : SCAFFOLD) {
            int spare = held.getOrDefault(id, 0) - Math.max(0, remaining.getOrDefault(id, 0));
            for (; spare > 0 && !takesDown(p, id, spare + existing); spare--) { }
            if (spare > 0) ground.put(id, spare);
        }
        var wood = new HashMap<String, Integer>();
        var sawn = new HashMap<String, String>();
        held.forEach((id, count) -> {
            if (!id.endsWith("_log") && !id.endsWith("_planks")) return;
            var state = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)).defaultBlockState();
            if (TreeRest.wood(state)) sawn.put(id, StudioTimber.species(id) + "_planks");
            else if (!state.is(BlockTags.PLANKS)) return;
            wood.put(id, count);
        });
        if (ground.values().stream().mapToInt(n -> n).sum() + wood.entrySet().stream().mapToInt(e -> sawn.containsKey(e.getKey()) ? 4 * e.getValue() : e.getValue()).sum()
                < height) return null;
        int now = level.getServer().getTickCount();
        if (lending == null || lendingAt != now) {
            lending = supply();
            lendingAt = now;
        }
        return ClimbSteps.of(ground, wood, sawn, height, taken -> lending.lends(taken, held, item));
    }

    /** What the crew can do without in this tick. One plan does for everybody who asks. */
    private SupplyPlan lending;
    private int lendingAt;

    /** Climbs that somebody had nothing to climb on for, by the cell. */
    private final Map<Integer, NoClimb> noClimbs = new HashMap<>();
    private record NoClimb(int height, int until) {}
    /** Until then nobody goes round the site for earth again. The last one who did found none. */
    private int noEarthUntil;

    /**
     * This one could not get up to the block, and a mate can, or there is no earth to be had. Then nobody claims it only to give it
     * back. House 1 of the lab waited 4,700 ticks for a log that one builder without steps claimed every 14 ticks, beside a mate with
     * enough wood. One look at each of the crew, for blocks that somebody has failed at in the last twenty seconds.
     */
    private boolean cannotClimb(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, int t, int now) {
        var failed = noClimbs.get(t);
        if (failed == null || now >= failed.until || at(plan.targets.get(t)).getY() <= p.getBlockY() + 2) return false;
        String item = plan.targets.get(t).item();
        if (climbOn(p, held, null, failed.height, 0, item) != null) return false;
        return now < noEarthUntil || members.stream().anyMatch(m -> m != worker && !m.ended && !m.fetching && m.body != null && m.body.isAlive() && m.body.level() == level
                && away(m.body.blockPosition()) <= CrewStock.YARD && climbOn(m.body, SchematicSupply.held(m.body), null, failed.height, 0, item) != null);
    }

    /** Whether this one can cut so many of them and gets them back. */
    private static boolean takesDown(EntityPlayerMPFake p, String id, int count) {
        if (id.equals("dirt")) return true;
        var state = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)).defaultBlockState();
        int slot = SchematicBreak.tool(p, state);
        if (slot < 0) return false;
        var tool = p.getInventory().getItem(slot);
        return tool.isCorrectToolForDrops(state) && tool.getMaxDamage() - tool.getDamageValue() > count;
    }

    /** Steps of wood are the crew's own. They come down like earth does, and nobody takes them for a tree or for a part of the house. */
    private void own(BlockPos base, List<String> steps) {
        for (int up = 0; up < steps.size(); up++) if (!SCAFFOLD.contains(steps.get(up))) timberSteps.add(base.above(up).immutable());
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
        private boolean inspected;
        private final boolean volunteer;
        private Job job;
        private Skill child;
        private Skill repair;
        private SchematicPlace.Aim aim, directAim;
        /** Where it works now: the feet, and the blocks to lay from there in their order. */
        private BlockPos post;
        private int[] section = {};
        /** For every use click but those under a pillar. A jump lies between them. */
        private final ClickPace hand = new ClickPace();
        /** Blocks laid on the way keep the eyes, while the feet go on. */
        private final SideView eyes = new SideView();
        /** Cells that gave no click in passing, and when they are looked at again. */
        private final Map<Integer, Integer> passedBy = new HashMap<>();
        /** The block of this job was laid on the way up. The next one is chosen on top. */
        private boolean laidAhead;
        /** Cells of the section that gave no click, and how far the house was when the last of them was tried. */
        private final Set<Integer> missedHere = new HashSet<>();
        private int missedProgress;
        /** No place to work was found when the house stood like this. */
        private int nowhere = -1, retryStation;
        /** The next post, chosen together with its first block: the pillar to climb there, or null on the ground. */
        private BlockPos[] directColumn;
        private String directBlock;
        /** Nothing more to do up on this pillar, or no search for a place left in this tick. */
        private boolean comeDown, waitTurn;
        private BlockPos checkedFrom, missedFrom, nextExit;
        /** The cell of the last look at what may stand already. */
        private BlockPos glanced;
        private int retryDirect, retryExit, checkedProgress;
        private BlockPos checkedFeet;
        private boolean surveyedFloor, replanned;
        private int peers;
        private YardReach yard;
        private int yardAt;

        private List<BlockPos> stances;
        private List<BlockPos[]> columns;
        private int cursor, columnCursor, attempts, settle, idle, supplies, missed, clicksLeft, climbs;
        /** The last tick with a turn here, and the last one with something to do. */
        private int turn, worked, waited;
        /** Wanted at another site. */
        private boolean called;
        private BlockPos pillarTop, pillarBase, heading;
        private BlockPos failedCutFrom, veil;
        /** Footing up on the structure with a click, but no way up from the ground. Boarded from a pillar. */
        private BlockPos lofty;
        /** Footing where this worker keeps deferring work, for example stranded on a wall top. */
        private BlockPos stuckAt;
        private int stuckDefers, peeks, retryYardAt;
        /** Since the last look for work a block was put off. */
        private boolean gaveUp;
        /** Jobs put off since the last block, wherever this worker went meanwhile. */
        private int fruitless, retryLook, retryPeek, retryOutside;
        private BlockPos lookedFrom;
        private int climbBegan;
        /** Since when this worker has let somebody else climb out first. */
        private int yielded = Integer.MIN_VALUE / 2;
        private int approaches, contributions, descents;
        /** How far down the way to the site may lead, over all attempts. */
        private Downhill descent = new Downhill();
        /** The side of the plot this builder is on the way to. */
        private BlockPos side;
        private SiteSides sides;
        private int nextSide;
        private int nextUp;
        private int boards;
        /** For the present job: walks round the house to see a footing, and ticks spent on somebody in the way of the click. */
        private int looks, passing;
        /** Looks at the air round the present job, and why the last look for a pillar found none. */
        private int gazes;
        private String noClimb = "";
        /** What came closest to a click for the present job. */
        private ClickStats.Miss closest = ClickStats.Miss.NONE;
        /** The pillar being climbed is a lookout over unseen work. Pause on top so the view rays sweep it. */
        private boolean looking;
        /** On the way up to walk about on the house. The work up there is chosen from the top. */
        private boolean boarding;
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
        private int climbFailures, retryClimb, partWay, retryDrop, downSince, nextDown;
        /** Own misses by target since something changed there. */
        private final Map<Integer, Integer> missedTargets = new HashMap<>();
        /** Landings below the house that this builder has tried to step down to since it was last on the ground. */
        private final Set<BlockPos> leapt = new HashSet<>();
        /** A block that waits until this worker has stepped out, and how long it waits. */
        private static final String ROOM = "waiting for room at ";
        /** Steps of one tick: a walk that ends, what comes next, and the start of that. */
        private static final int TURNS = 4;
        private BlockPos wayOut;
        /** A teammate has a block for the cell where this worker stands. */
        private BlockPos roomFor;
        private int roomUntil;
        private int wayOutUntil, nextSpared, outBy;
        private int returns, walkFailures;
        private EntityPlayerMPFake body;
        private BlockPos[] pending;
        private List<String> pendingSteps;
        private final CutPillars<BlockPos> cutPillars = new CutPillars<>();
        /** The cell of ground this one is at, what it is and since how many ticks, and the trip it was on last. For the log. */
        private BlockPos groundAt;
        private GroundTime.Stuff ground;
        private int groundTicks;
        private Skill outWith;
        /** The ground on the floor block given up last, that job, and the earliest tick for the next line about one. */
        private BlockPos buriedUnder;
        private Job buriedJob;
        private int nextBuried;
        /** The job for which this builder is on the way to a block to cut, and since when. */
        private Job cutJob;
        private int cutSince;
        private boolean fetching, descending, triedHere, ended;
        private int nextErrand, outings;
        /** Earliest tick for the next line about a load that this one does not go for. */
        private int nextRefusal;
        /** Since when the stones in the pack pay for a furnace that is not made yet, or -1. */
        private int unlit = -1;
        /** Whether this pack is due at the fire, and when that was looked up. */
        private int lightsAt = -20;
        private boolean lights;
        private int asideWait, sourcingDue, scouted, strolls, noSteps, exits, borrowed, nextStorage, nextHandoff, nextAsk, moves;
        /** Out on a trip for the cell of its job. Nobody lays a block from there, so the cell is open to the others. */
        private boolean lent;
        /** On that trip: things in the pack at the last look, whether any came in, and how near a load has come since. */
        private int load, nearest;
        private boolean loaded;
        /** Its last turn here, and the last time a step for a material worked. */
        private int lastTurn, gained = Integer.MIN_VALUE / 2;
        /** Since when it has been after an item without getting any. A new attempt does not start that again, a success does. */
        private final Map<String, Integer> after = new HashMap<>();
        private SiteKiln.Step kiln;
        private String sourcing;
        /** Where it was when it could not get out for a trip, and until when there is no use in trying that again from there. */
        private BlockPos shutAt;
        private int shutUntil;
        /** The one item it may fetch although there is enough of it already, and until when. */
        private String more;
        private int moreUntil;
        /** When it last laid a block of an item or got one into the pack. */
        private final Map<String, Integer> served = new HashMap<>();
        /** Somebody has asked for what this worker carries. It goes over before its next job. */
        private CrewGift asked;
        /** The last one of them for which this worker has made up its mind on the way, and when it last turned round for one. */
        private CrewGift turned;
        private int turnedAt = Integer.MIN_VALUE / 2;
        /** The last hand-over to this worker, and until when a pair of holder and item is not worth another try. */
        private CrewGift taking;
        /** What it brings somebody right now. */
        private CrewGift giving;
        /** How many in a row did not even set out. */
        private int ignored;
        private final Map<String, Integer> closed = new HashMap<>();
        /** The last load of earth has found none to dig. */
        private boolean barren;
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
            if (helpers[t] >= 4) return false;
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
                    if (helperOf.getOrDefault(pos.relative(d), -1) == t || shutIn(pos, pos.relative(d))) return false;
                    order.add(d);
                }
                if (axis != Direction.Axis.Y) for (var d : order) {
                    var c = pos.relative(d);
                    int there = rowStep(c, state) ? targetAt(c) : -1;
                    if (there >= 0 && !busy.get(there) && BorrowedCell.may(plan.rank[t], plan.rank[there], helperOf.containsValue(there), tries[there],
                            shutIn(c, pos)) && loose(p, c)) return support(p, t, c);
                }
            } else if (plan.targets.get(t).mode() == Mode.PLACE && plan.targets.get(t).y() > 0
                    && state.isCollisionShapeFullBlock(level, pos) && !faced(pos, pos)) {
                // A suspended floor may be ordered after a border that the crew
                // has not sourced yet. Give the first tile a real support below.
                order.add(Direction.DOWN);
                for (var d : Direction.Plane.HORIZONTAL) order.add(d);
            } else if (plan.targets.get(t).mode() == Mode.PLACE && plan.targets.get(t).y() > 0 && SchematicPlan.standsAlone(state)) {
                // An upside-down stair in a corner or a slab above a like one. The support goes to a side that gives the state.
                // Never for a torch or a sign, which falls when the support is taken away.
                for (var d : ClickSpots.sides(state)) if (d.getAxis() != Direction.Axis.Y) order.add(d);
                for (var d : ClickSpots.sides(state)) if (d.getAxis() == Direction.Axis.Y) order.add(d);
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
            return cell != null && support(p, t, cell);
        }

        /** Set a temporary block in this cell for the click on that target. */
        private boolean support(EntityPlayerMPFake p, int t, BlockPos cell) {
            helpers[t]++;
            busy.clear(t);
            claimedFix.add(cell.immutable());
            helperOf.put(cell.immutable(), t);
            Olympus.LOG.info("event=schematic_helper agent={} target={} face={}", agent.alias(), job.pos().toShortString(), cell.toShortString());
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
            while (!entry.isEmpty() && (claimedFix.contains(entry.peek()) || !passable(entry.peek()))) entry.remove();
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
            if (!loose(p, cell)) return false;
            int t = targetAt(cell);
            return t < 0 || !done.get(t) && !busy.get(t) && carpetAfterTable.getOrDefault(t, -1) == job.target();
        }

        /** Room for a block of dirt for now. */
        private boolean loose(EntityPlayerMPFake p, BlockPos cell) {
            if (!sight.known(cell) || coversGarden(cell) || avoid.getOrDefault(cell, 0) > level.getServer().getTickCount())
                return false;
            var state = level.getBlockState(cell);
            return state.canBeReplaced() && state.getFluidState().isEmpty() && !claimedFix.contains(cell) && !scaffold.contains(cell)
                    && !outstanding.contains(cell) && Protection.permits(p, cell) && !Place.occupied(p, cell);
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

        /** Earth that this builder has cut out of the way and not picked up yet. */
        private final SiteSpoil spoil = new SiteSpoil();
        /** Rays for the next cell at hand, at most. */
        private static final int HAND = 16;
        /** The tick from which the next stroke may start. */
        private int nextStroke;

        /**
         * The next ground in the way that comes out from where this builder stands, the highest first. A plot is cleared one
         * standing place after the other and not one block here and one there. One pass over what is in the way, at most
         * {@link #HAND} looks.
         */
        private BlockPos groundAtHand(EntityPlayerMPFake p, int now) {
            if (obstructions.isEmpty() || !p.onGround() || p.blockPosition().equals(failedCutFrom)) return null;
            var eye = p.getEyePosition();
            var near = new ArrayList<BlockPos>();
            // No deeper than the crew is anyway, or the plot is full of pits.
            int lowest = groundCut(now).lowest();
            for (var pos : obstructions) {
                if (pos.getY() < lowest || eye.distanceToSqr(Vec3.atCenterOf(pos)) > SchematicPlace.REACH * SchematicPlace.REACH || pos.equals(p.blockPosition().below())
                        || timber.contains(pos) || claimedFix.contains(pos) || scaffold.contains(pos) || avoids(pos, now) || !p.isWithinBlockInteractionRange(pos, 0)
                        || targetAt(pos) >= 0 && busy.get(targetAt(pos))) continue;
                near.add(pos);
            }
            near.sort(Comparator.comparingInt((BlockPos pos) -> -pos.getY()).thenComparingDouble(pos -> eye.distanceToSqr(Vec3.atCenterOf(pos))));
            for (int i = 0; i < Math.min(HAND, near.size()); i++)
                if ((exposed(p, near.get(i)) || covered(p, near.get(i)) && shows(p, near.get(i).above()))
                        && (level.getBlockState(near.get(i)).is(Blocks.SNOW) || !lacksTool(p, near.get(i)))) return near.get(i);
            return null;
        }

        /**
         * It has no way on foot from where it stands, and somebody else has. At a lodge of the 25th the only twenty-five logs were in such a
         * pack for 9,000 ticks. They counted as being on the site, nobody fetched others, and eleven mates were sent for them in vain.
         */
        private boolean stranded(int now) {
            return body != null && reach != null && now < reachUntil && pillarTop == null && reach.pocket(body.getBlockX(), body.getBlockY(), body.getBlockZ(), LEDGE)
                    && members.stream().anyMatch(m -> m != this && !m.ended && m.reach != null && m.reach.places() > LEDGE)
                    && SiteWays.closed(ground(), cell(body.blockPosition()), body.getY(), LEDGE, cell(origin.offset(-MARGIN, -3, -MARGIN)),
                    cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)));
        }

        /** Work this worker leaves to others for now: what it failed at, what lies out of reach of the hole it is
         * in, and rock while it has found no wood for a pickaxe. */
        private boolean permittedJob(BlockPos pos) {
            if (body == null) return false;
            boolean allowed = level.isLoaded(pos) ? Protection.permits(body, pos)
                    : level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                    && !Protection.blocked(level, pos) && !level.getServer().isUnderSpawnProtection(level, pos, body);
            if (!allowed && blocker == null) blocker = "waiting for build permission at " + pos.toShortString();
            return allowed;
        }

        private int nextPlant;

        private boolean plantTimber(EntityPlayerMPFake p, Map<String,Integer> held, int now) {
            int hunger = p.getFoodData().getFoodLevel();
            if (now >= nextPlant && hunger>=7 && p.getBlockY()<=origin.getY()+2
                    && members.stream().filter(m -> m.child instanceof SiteTimber).count()<3) {
                nextPlant = now + 240;
                for (var wood : List.of("oak", "birch", "spruce")) {
                    var log = wood + "_log";
                    String sapling = wood+"_sapling";
                    if (held.getOrDefault(sapling,0) <= remaining.getOrDefault(sapling,0)
                            || remaining.getOrDefault(log,0)+remaining.getOrDefault(wood+"_planks",0)/4 < 4
                            || held.containsKey(log) || held.containsKey(wood+"_planks")) continue;
                    var trees = SiteTimber.find(tasks.claims(),p,wood,now);
                    if (trees != null) {
                        nextPlant = now+600;
                        child = trees;
                        return true;
                    }
                }
            }
            return false;
        }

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
                        if (craft != null) { child = craft; return true; }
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

        private boolean avoids(BlockPos pos, int now) {
            if (avoid.getOrDefault(pos, 0) > now || !permittedJob(pos)) return true;
            if (stuck() && trapped.cells().stream().noneMatch(at -> pos.closerThan(new BlockPos(at.x(), at.y(), at.z()), 5))) return true;
            // With much rock on the plot everybody makes a pickaxe. The last few stones are for whoever has one, like the crew's own.
            boolean own = outstanding.contains(pos) || scaffold.contains(pos) || obstructions.size() < FEW_STONES && obstructions.contains(pos);
            if (body == null || shunned.isEmpty() && !own || !sight.known(pos)) return false;
            var tool = SiteTools.missing(body, level.getBlockState(pos));
            return tool != null && (shunned.getOrDefault(tool, 0) > now || own && !toolTurn(pos, tool, now));
        }

        /** Whether this builder, who has not got the pickaxe for this temporary block, takes it all the same, see
         * {@link ToolTurn}. Goes over the crew once. */
        private boolean toolTurn(BlockPos pos, String tool, int now) {
            if (!tool.endsWith("_pickaxe")) return true;
            var state = level.getBlockState(pos);
            boolean trip = false;
            var mates = new ArrayList<ToolTurn.Has>();
            for (var m : members) {
                if (m == this || m.ended || relieved.contains(m.agent.alias())) continue;
                // Nobody knows yet what is in the pack of one who has not had a turn. It may be the pickaxe.
                if (m.body == null) { mates.add(ToolTurn.Has.TOOL); continue; }
                if (!m.body.isAlive() || m.body.level() != level) continue;
                if (m.lent && m.job != null && m.job.pos().equals(pos)) trip = true;
                else if (!m.lent && !m.stuck() && m.avoid.getOrDefault(pos, 0) <= now && away(m.body.blockPosition()) <= CrewStock.YARD)
                    mates.add(m.pick(state, now));
            }
            boolean mine = ToolTurn.mine(pick(state, now), mates, trip, now - toolSince.getOrDefault(pos, now));
            if (!mine) {
                if (toolSince.size() > 64) toolSince.keySet().removeIf(at -> !outstanding.contains(at) && !scaffold.contains(at));
                toolSince.putIfAbsent(pos.immutable(), now);
            }
            return mine;
        }

        private ToolTurn.Has pick;
        private int pickDue;

        /** What this builder has for a stone of the crew's own. One look into the pack twice a second. */
        private ToolTurn.Has pick(BlockState stone, int now) {
            if (pick == null || now >= pickDue) {
                pickDue = now + 10;
                pick = ToolTurn.has(SiteTools.missing(body, stone) == null, ToolWood.boards(SchematicSupply.held(body), false) == 0);
            }
            return pick;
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

        /** Places with a way there first. What this builder can reach is looked up again when it stands somewhere else or after
         * three seconds, by one of the crew in a tick. */
        private <T> List<T> known(EntityPlayerMPFake p, List<T> places, java.util.function.Function<T, BlockPos> feet) {
            int now = level.getServer().getTickCount();
            if (places.isEmpty() || !p.onGround()) return places;
            if (yard == null || now - yardAt > 60 || !yard.cells().contains(cell(p.blockPosition()))) {
                yard = null;
                if (reachTick == now) return places;
                reachTick = now;
                yardAt = now;
                int low = Math.min(origin.getY() - 3, p.getBlockY() - 1);
                yard = YardReach.from(ground(), cell(p.blockPosition()), p.getY(), cell(origin.offset(-MARGIN, 0, -MARGIN).atY(low)),
                        cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)));
            }
            return yard.order(places, place -> cell(feet.apply(place)));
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

        /** Nobody packs a furnace while a mate stands on it. */
        private boolean onKiln(EntityPlayerMPFake p) {
            var box = p.getBoundingBox();
            for (var at : BlockPos.betweenClosed(BlockPos.containing(box.minX, p.getY() - 0.1, box.minZ), BlockPos.containing(box.maxX, p.getY() - 0.1, box.maxZ)))
                if (FieldKilns.crews(level, at)) return true;
            return false;
        }

        /** So close to a furnace of the crew that a mate who comes for it has no room. At most 27 cells. */
        private boolean crowdsKiln(BlockPos feet) {
            for (var at : BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, 1, 1))) if (FieldKilns.crews(level, at)) return true;
            return false;
        }

        /** On the doorstep of the finished house, where a mate wants to go in or out. */
        private boolean onDoorstep(BlockPos feet) { return openWork == 0 && !cameIn && doorRooms().doorstep(cell(feet)); }

        /** Waiting on top of a furnace, right beside it or on a temporary block keeps the others from taking it away, and
         * waiting on a doorstep keeps them out. One look every two seconds. */
        private boolean offTop(EntityPlayerMPFake p) {
            if (pillarTop != null || !p.onGround() || ++asideWait % 40 != 1) return false;
            boolean top = inTheWay(p.blockPosition()) || onKiln(p);
            if (!top && !crowdsKiln(p.blockPosition()) && !onDoorstep(p.blockPosition())) return false;
            var aside = aside(p, feet -> crowdsKiln(feet) || onDoorstep(feet));
            if (aside == null && top) aside = aside(p, feet -> FieldKilns.crews(level, feet.below()));
            if (aside == null) return false;
            heading = null;
            child = stepAside(p, aside);
            reason = "stepping out of the work";
            return true;
        }

        private BlockPos aside(EntityPlayerMPFake p) { return aside(p, feet -> false); }

        /** The nearest known footing out of the way, within a few steps. Bounded to one small box. */
        private BlockPos aside(EntityPlayerMPFake p, java.util.function.Predicate<BlockPos> shun) {
            var here = p.blockPosition();
            // A wall top under the eaves can be two blocks above the furniture. A diagonal
            // landing behind a wall is not an escape. Prefer a known, clear step straight down
            // into the room when no same-level or one-step neighbour is available.
            var terrain = ground();
            for (int dy : new int[]{0, -1, -2}) for (var side : Direction.Plane.HORIZONTAL) {
                var feet = here.relative(side).above(dy);
                if (inTheWay(feet) || shun.test(feet) || !available(p, feet)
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
                if (s == 0 || s >= score || inTheWay(feet) || shun.test(feet) || !available(p, feet)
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
        @Override public boolean leavesHoles() { return body != null && inSite(body.blockPosition()) || child instanceof QuartzTrip trip && trip.leavesHoles(); }

        @Override public boolean crossed(EntityPlayerMPFake p) { return child != null && child.crossed(p); }

        private void stopRepair(EntityPlayerMPFake p) {
            if (repair == null) return;
            repair.stop(p);
            repair = null;
            reason = "returning to construction";
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
            stopRepair(p);
            if (child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof QuartzTrip || child instanceof SiteErrand || child instanceof HouseTrip) return child.yieldForRetreat(p);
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
            if (asked != null) asked.cancel("called away");
            asked = null;
            drop();
            if (volunteer) members.remove(this);
        }

        /** A trip gets on when something comes into the pack, and then with every sixteen blocks of the way back. */
        private void progress(EntityPlayerMPFake p) {
            int now = 0, left = p.level() == level ? away(p.blockPosition()) : Integer.MAX_VALUE;
            for (int slot = 0; slot < 36; slot++) now += p.getInventory().getItem(slot).getCount();
            if (now > load || loaded && left <= nearest - 16) {
                loaded = true;
                nearest = left;
                after.put(sourcing, lastTurn);
            }
            load = now;
        }

        /** Out for so long without any that nobody can count on it. */
        private boolean overdue() { return lent && lastTurn - after.getOrDefault(sourcing, lastTurn) > CrewStock.TRIP; }

        /** The last step that set out for something, and what for. It may end far from where it began. */
        private Skill sought;
        private String soughtFor;

        /** Tells the crew what a trip has found. One who did not get out of the yard has nothing to tell, but keeps it in mind. */
        private void report(EntityPlayerMPFake p, Skill step, Outcome outcome) {
            String goal = step == sought ? soughtFor : EmptyTrips.goal(step);
            if (goal == null) return;
            int now = level.getServer().getTickCount();
            if (outcome == Outcome.FAILED) Olympus.LOG.info("event=schematic_trip_failed agent={} goal=\"{}\" for={} at={} reason=\"{}\"",
                    agent.alias(), goal, sourcing, p.blockPosition().toShortString(), step.detail());
            if (outcome == Outcome.SUCCESS) {
                if (step instanceof MaterialTrip trip && !trip.searched()) return;
                empties.found(goal);
                notFound.remove(sourcing);
                if (step instanceof MaterialTrip trip) notFound.remove(trip.item());
                // There is some after all, and everybody may go for it again.
                if (step instanceof MaterialTrip trip) for (var m : members) if (m.shunned.getOrDefault(trip.item(), 0) > now + 400) m.shunned.remove(trip.item());
            } else if (step instanceof MaterialTrip trip && !trip.searched()) {
                shutAt = p.blockPosition().immutable();
                shutUntil = now + EmptyTrips.LONGEST;
            } else if (step instanceof MaterialTrip trip) {
                closed(trip.item(), now);
                // The next one goes to the next report or in the next direction.
                if (tasks.claims().vision.forage.lead(trip.item(), p.getBlockX(), p.getBlockZ(), origin.getX(), origin.getZ(), MaterialTrip.KNOWN, now) == null)
                    empties.again(goal, now, EmptyTrips.ROUND);
            } else if (step instanceof Procure dig) {
                if (dig.spent()) closed(dig.wants().getFirst().item(), now);
                empties.again(goal, now, 1);
            } else if (!(step instanceof Gather tree) || tree.bare() && tree.collected() == 0) {
                empties.empty(goal, now, false);
                if (step instanceof Gather tree && !tree.local()) treeless.add(p.blockPosition(), now, p.getUUID());
            }
        }

        /** So long without a single piece. This worker looks for something else, and the others wait a moment before one of them tries. */
        private void closed(String item, int now) {
            shunned.merge(item, now + CLOSED, Math::max);
            // What a single cell of the wall sent it for. An errand has no cell.
            if (sourcing != null && !(child instanceof SiteErrand)) shunned.merge(sourcing, now + CLOSED, Math::max);
            supplyRetry.merge(item, now + (Trim.late(item) ? 3 : 1) * REOPENED, Math::max);
            String due = child instanceof SiteErrand || sourcing == null ? item : sourcing;
            if (Trim.late(due) || !Trim.structure(remaining)) notFound.add(due);
        }

        /** What this worker looks out for on the trip it is on now. */
        private List<WayWant> along = List.of();

        /**
         * What else the house needs and nobody has or brings, for a trip that passes by. Flowers count from the first day:
         * nobody sets out for them early, but whoever walks past them takes them along.
         */
        private Wayside wayside(EntityPlayerMPFake p, String main) {
            var held = new HashMap<String, Integer>();
            for (var m : members) {
                if (m.ended || m.body == null || !m.body.isAlive()) continue;
                SchematicSupply.held(m.body).forEach((item, count) -> held.merge(item, count, Integer::sum));
                if (m == this) continue;
                // What somebody is out for, and what others on the way look out for already.
                if (m.child instanceof SiteErrand errand && errand.out()) held.merge(errand.load().item(), errand.open(m.body), Integer::sum);
                if (m.child instanceof SiteErrand || m.child instanceof MaterialTrip) for (var want : m.along) held.merge(want.item(), want.count(), Integer::sum);
            }
            var due = new HashMap<>(remaining);
            due.values().removeIf(count -> count <= 0);
            due.keySet().removeAll(List.of("dirt", "grass_block"));
            // Everything that a skill exists for: what nobody has seen yet may well stand beside this way.
            var plan = SchematicMaterials.plan(due, held, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
            var wants = WayWant.of(plan.gather(), main, item -> StudioHarvest.supports(item) ? StudioHarvest.slot(p, item) >= 0
                    : FieldMaterials.BANK.contains(item) || FieldTools.level(p, "pickaxe") >= 1);
            along = wants;
            return wants.isEmpty() ? null : new Wayside(tasks.claims(), wants, origin, upper());
        }

        /** For the log: the cell by its place in the drawing, and whether others may take it. */
        private String claim() {
            var cell = job.pos().subtract(origin);
            return agent.alias() + ":" + job.kind() + (job.item() == null ? "" : " " + job.item()) + " " + cell.getX() + "," + cell.getY() + "," + cell.getZ()
                    + (lent ? " lent " : " ") + (child == null ? reason : child.detail());
        }

        /** Back from a trip. False if somebody has laid that cell meanwhile, or is at it. */
        private boolean reclaim() {
            if (!lent) return true;
            // Where a mate is at it, that is the mate's claim. It stays lent, so that dropping the job does not free it.
            if (job != null && job.kind() == Kind.REMOVE) {
                if (!outstanding.contains(job.pos()) && !scaffold.contains(job.pos()) || !claimedFix.add(job.pos())) return false;
            } else {
                if (job == null || done.get(job.target()) || busy.get(job.target())) return false;
                busy.set(job.target());
            }
            lent = false;
            return true;
        }

        private int nextAshore;
        /** Where the last walk off a stone in the water began, until it is over. */
        private BlockPos ashoreFrom;

        /** On foot from here, counted no further than a ledge. */
        private int places(EntityPlayerMPFake p, SchematicRoute.Ground ground) {
            return SchematicRoute.reach(ground, Map.of(cell(p.blockPosition()), 0.0), p.getY(), cell(origin.offset(-MARGIN, -3, -MARGIN)),
                    cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)), LEDGE + 1, false).size();
        }

        /**
         * Off a stone in the water, see {@link Ashore}, for whoever waits or has just given a block back. Nine places are looked at,
         * and when those are not there nine for each of the crew, once in 400 ticks. On the house there are other ways down.
         */
        private boolean ashore(EntityPlayerMPFake p, int now) {
            if (now < nextAshore || pillarTop != null || !p.onGround() || p.getBlockY() > origin.getY() + 1 && away(p.blockPosition()) == 0) return false;
            var ground = yard(now).over(ground());
            int own = places(p, ground);
            if (own > LEDGE) return false;
            nextAshore = now + Ashore.AGAIN;
            var who = new ArrayList<Worker>();
            var mates = new ArrayList<Ashore.Mate>();
            for (var m : members) if (m != this && !m.ended && m.body != null && m.body.isAlive() && m.body.level() == level && m.pillarTop == null
                    && m.body.onGround() && away(m.body.blockPosition()) < MARGIN) {
                who.add(m);
                mates.add(new Ashore.Mate(m.places(m.body, ground), m.body.getBlockY() - p.getBlockY(), m.body.distanceTo(p)));
            }
            if (!Ashore.cutOff(own, LEDGE, mates)) return false;
            int to = Ashore.nearest(LEDGE, mates);
            var goal = to < 0 ? arrival(p.blockPosition()) : who.get(to).body.blockPosition();
            ashoreFrom = p.blockPosition();
            Olympus.LOG.info("event=schematic_ashore agent={} from={} places={} to={} mate={}", agent.alias(), ashoreFrom.toShortString(), own,
                    goal.toShortString(), to < 0 ? "-" : who.get(to).agent.alias());
            heading = null;
            child = new Walk(goal, 2.5).timberReturn(p.blockPosition(), tasks.claims());
            reason = "walking off a stone in the water";
            return true;
        }

        private void drop() {
            fetching = false;
            sourcing = null;
            if (!lent) release(job);
            lent = false;
            job = null;
            heading = null;
            pending = null;
            aim = null;
            stances = null;
            columns = null;
        }

        /** The step that has had its tick, and whether one came to its end. */
        private Skill ticked;
        private boolean stepped;

        private static boolean strides(Skill step) { return step instanceof Follow || step instanceof Hop || step instanceof SchematicPillar; }

        /** Nobody stands still for a tick to make up their mind. The end of a walk, the choice of what comes next and the first
         * step of that go into one tick, up to {@link #TURNS} of them. The hand and the searches keep their own limits. */
        @Override public Outcome tick(EntityPlayerMPFake p) {
            Outcome outcome;
            int turns = 0;
            ticked = null;
            do {
                stepped = false;
                outcome = shift(p, turns == 0);
            } while (outcome == Outcome.RUNNING && ++turns < TURNS && repair == null && (child == null ? stepped
                    : child != ticked && strides(child) && (!(child instanceof SchematicPillar pillar) || pillar.climbs() || hand.ready(turn(p)))));
            if (outcome != Outcome.RUNNING) ended = true;
            tally();
            return outcome;
        }

        private void tally() {
            var use = child instanceof SchematicPillar ? SiteStats.Use.CLIMB : child instanceof SchematicBreak ? SiteStats.Use.CUT
                    : child instanceof SiteErrand || child instanceof HouseTrip || child != null && fetching ? SiteStats.Use.FETCH : child instanceof Hop || child instanceof Follow || child instanceof Walk ? SiteStats.Use.WALK
                    : child != null ? SiteStats.Use.LOOK : job != null ? SiteStats.Use.PLACE : SiteStats.Use.WAIT;
            if (level == null) return;
            turn = level.getServer().getTickCount();
            // Whoever fills a blast hole beside the site is not idle.
            if (use != SiteStats.Use.WAIT || repair != null) worked = turn;
            waited = worked == turn ? 0 : waited + 1;
            int before = stats.ticks();
            stats.worked(turn, use, reason);
            if (buriedJob != null && job != null && job != buriedJob) {
                groundTime.then(job.kind() != Kind.CLEAR ? "other" : job.pos().equals(buriedUnder) ? "that" : "ground");
                buriedJob = null;
            }
            if (job != null && job.kind() == Kind.CLEAR) {
                stats.digging();
                if (!job.pos().equals(groundAt)) {
                    groundAt = job.pos();
                    groundTicks = 0;
                    ground = null;
                }
                groundTicks++;
                var state = level.getBlockState(groundAt);
                if (ground == null || !state.isAir()) ground = GroundTime.of(state);
                groundTime.spent(ground, use);
            }
            if (child instanceof SiteErrand errand && !obstructions.isEmpty()) groundTime.out(errand.load().item(), errand != outWith);
            if (child == null || child instanceof SiteErrand) outWith = child;
            if (stats.ticks() != before && stats.ticks() % REPORT == 0)
                Olympus.LOG.info("event=schematic_stats name={} done={}/{} {} {}", plan.name, done.cardinality(), n, gifts, stats.line(origin) + " left=" + obstructions.size());
            if (stats.ticks() != before && stats.ticks() % 40 == 0 && scannedAll && frontier < n) barred(turn);
            if (stats.ticks() != before && stats.ticks() % 400 == 0) {
                if (!obstructions.isEmpty()) Olympus.LOG.info("event=schematic_ground name={} ticks={} {}", plan.name, stats.ticks(), front(turn));
                var line = idling.line();
                if (!line.isEmpty()) Olympus.LOG.info("event=schematic_idle name={} ticks={} done={}/{} {}", plan.name, stats.ticks(), done.cardinality(), n, line);
            }
            // The wall has not grown for ten seconds. What it waits for goes into the log, again every twenty seconds.
            if (stats.ticks() != before && stats.gap() % 400 == 200 && scannedAll && frontier < n) {
                var loads = tasks.claims().loads;
                var home = SiteKiln.cell(hearth);
                var supply = supply();
                // Empty furnaces beside a pack that has something for them.
                int cold = members.stream().anyMatch(m -> !m.ended && m.body != null && supply.burns(SchematicSupply.held(m.body))) ? loads.cold(home, turn) : 0;
                // Who has pieces for the open blocks, and what keeps them.
                var holds = members.stream().filter(m -> !m.ended && m.body != null && supply.layable(SchematicSupply.held(m.body)) > 0).limit(4)
                        .map(m -> m.agent.alias() + ":" + supply.layable(SchematicSupply.held(m.body)) + " " + (m.child == null ? m.reason : m.child.detail())).toList();
                // Which blocks somebody has taken, and what that one does meanwhile.
                var claims = members.stream().filter(m -> !m.ended && m.job != null).limit(6).map(Worker::claim).toList();
                Olympus.LOG.info("event=schematic_standstill ticks={} done={}/{} {} fire=\"{}{}\" {} waits=\"{}\" holds={} claims={}", stats.gap(), done.cardinality(), n,
                        supply.shortage(Map.of("stone", loads.holding(home, "stone"), "glass", loads.holding(home, "glass"))), loads.fire(home, turn), cold > 0 ? " cold:" + cold : "", gifts, reason, holds, claims);
            }
        }

        @Override public String skillName() {
            return child instanceof QuartzTrip ? "quartz" : Skill.super.skillName();
        }

        private static int turn(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

        private Outcome shift(EntityPlayerMPFake p, boolean first) {
            body = p;
            lastTurn = p.level().getServer().getTickCount();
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
                if (signedOff) return Outcome.SUCCESS;
                if (volunteer && !active()) return Outcome.FAILED;
                if (!(child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof SiteErrand || child instanceof HouseTrip) || away(p.blockPosition()) <= 16) {
                    if (first) pump(p);
                }
                if (relieved.contains(agent.alias())) return Outcome.SUCCESS;
                if (child instanceof SiteErrand errand && errand.out() && frontier >= n) {
                    reason = "called back, the house has all its blocks";
                    return Outcome.SUCCESS;
                }
                // Nobody has laid a block for a while. What is in this pack helps the house more than a full load later.
                if (child instanceof SiteErrand errand && (lastTurn + p.getId()) % 20 == 0 && calledFor(p, errand) && !woodForPick(p, errand, lastTurn)) {
                    errand.recall();
                    Olympus.LOG.info("event=schematic_errand_called agent={} item={} brought={} gap={}", agent.alias(), errand.load().item(),
                            errand.brought(p), stats.gap());
                }
                if (child instanceof SiteErrand errand && (lastTurn + p.getId()) % 100 == 0 && stoneFor(p, errand)) {
                    errand.recall();
                    Olympus.LOG.info("event=schematic_errand_called agent={} item={} brought={} gap={}", agent.alias(), errand.load().item(),
                            errand.brought(p), stats.gap());
                }
                // Somebody else has come with it meanwhile, or with something it is made from.
                if (owing && child instanceof SiteErrand errand && errand.out() && !errand.called() && (lastTurn + p.getId()) % 100 == 0
                        && !supply().owed(errand.load().item()) && !woodForPick(p, errand, lastTurn)) {
                    errand.recall();
                    Olympus.LOG.info("event=schematic_errand_spare agent={} item={} brought={}", agent.alias(), errand.load().item(), errand.brought(p));
                }
                if (child instanceof MaterialTrip trip && sourcing != null) {
                    // The house stands. Nobody waits with the cleanup for somebody who still looks for a block of it.
                    if (frontier >= n) {
                        reason = "called back, the house has all its blocks";
                        return Outcome.SUCCESS;
                    }
                    if (remaining.getOrDefault(sourcing, 1) <= 0) trip.recall();
                }
                // A mate has taken the temporary block down meanwhile. The tool for it is not needed any more.
                if (child != null && takenDown() && child.yieldForRetreat(p)) {
                    Olympus.LOG.info("event=schematic_tool_trip_over agent={} at={} trip=\"{}\"", agent.alias(), p.blockPosition().toShortString(), child.detail());
                    child.stop(p);
                    child = null;
                    drop();
                }
                // The same for whoever digs, or looks for rock. An open stair to the stone is closed by the crew afterwards.
                // Only those are asked whether they can stop here, because a walk that is asked stands still.
                var call = child == null || frontier < n ? TripCall.GO_ON : TripCall.of(true, forBlock(), () -> child.yieldForRetreat(p), distance(p));
                if (call != TripCall.GO_ON) {
                    Olympus.LOG.info("event=schematic_trip_called agent={} at={} trip=\"{}\" call={}", agent.alias(), p.blockPosition().toShortString(), child.detail(), call);
                    reason = "called back, the house has all its blocks";
                    if (call == TripCall.LEAVE) return Outcome.SUCCESS;
                    child.stop(p);
                    child = null;
                    drop();
                }
            }
            // The tree was for the logs of this house. No sapling is owed here, because whoever fells a tree plants one itself.
            if (frontier >= n && child instanceof SiteTimber tree && tree.growing()) {
                child.stop(p);
                child = null;
                reason = "leaving the sapling, the house has all its blocks";
            }
            if (!lent && fetching && job != null && job.kind() == Kind.PLACE && (child instanceof EarthLoad earth && earth.lends() || (p.level() != level || away(p.blockPosition()) > CrewStock.YARD)
                    && (child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof QuartzTrip || child instanceof Procure || child instanceof RockFaces || child instanceof StoneTrip))) {
                busy.clear(job.target());
                lent = true;
                loaded = false;
                load = Integer.MAX_VALUE;
            }
            // The same for a temporary block that needs a tool, wherever the tool comes from. Whoever has one takes the block down meanwhile.
            if (!lent && fetching && child != null && job != null && job.kind() == Kind.REMOVE) {
                claimedFix.remove(job.pos());
                lent = true;
                loaded = false;
                load = Integer.MAX_VALUE;
            }
            if (lent && lastTurn % 20 == 0) progress(p);
            if (lent && child == null && !reclaim()) drop();
            // Walk only as far as necessary. A route may cross a legal face
            // several steps before the chosen destination.
            boolean walking = child instanceof Hop || child instanceof Follow || child instanceof Walk && heading != null
                    || child instanceof ClickLook;
            if (!p.blockPosition().equals(missedFrom)
                    && (child instanceof SchematicPillar ascent && !ascent.down && !ascent.top.equals(post) || walking && !fetching && !(post != null && post.equals(heading))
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
                        || child instanceof SchematicCraft || child instanceof StonecutterCut || child instanceof Peek || child instanceof Follow || child == climb);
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
            if (child != null && calledOff(p)) return Outcome.RUNNING;
            if (turnsRound(p)) {
                child.stop(p);
                child = null;
                heading = null;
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
                int now = level.getServer().getTickCount();
                if (passing(p, now) && passedOut(p)) return Outcome.RUNNING;
                if (!(child instanceof Follow || child instanceof Hop || child instanceof SchematicPillar up && up.climbs())) eyes.done();
                eyes.before(p);
                ticked = child;
                var outcome = cleared || over ? Outcome.SUCCESS : child == climb && idleClimb() ? Outcome.FAILED : child.tick(p);
                if (outcome == Outcome.RUNNING) eyes.after(p, now);
                else eyes.done();
                if (outcome == Outcome.RUNNING) return outcome;
                var step = child;
                child = null;
                step.stop(p);
                stepped = strides(step);
                return after(p, step, outcome);
            }
            if (settle > 0 && settle-- > 0) return Outcome.RUNNING;
            if (asked != null) {
                var turn = handOver(p);
                if (turn != null) return turn;
            }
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
                if (fruitless >= FRUITLESS && pillarTop == null && (otherSide(p, now) || offWall(p) || offHouse(p, now))) return Outcome.RUNNING;
                // Two blocks put off from the same spot: it is the spot. Get out before going through the rest of the plan.
                // The same for whoever waits, for planks or a mate or anything else: nobody waits shut in. A failed climb sets the pause.
                if ((stuckDefers >= 2 || waited >= WAITED) && pillarTop == null && p.onGround() && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
                if (roomFor != null && p.onGround() && pillarTop == null) {
                    var cell = roomFor;
                    roomFor = null;
                    if (now <= roomUntil && p.getBoundingBox().intersects(new AABB(cell))) {
                        reason = "making room at " + cell.toShortString();
                        var aside = aside(p);
                        if (aside != null) {
                            heading = null;
                            child = stepAside(p, aside);
                            return Outcome.RUNNING;
                        }
                        exits = 0;
                        if (offWall(p) || leave(p, null) || offHouse(p, now)) return Outcome.RUNNING;
                    }
                }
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
                    // Back from a stone pit or a fight after somebody has gone over the whole house. Nobody waits for this way.
                    if (members.stream().anyMatch(m -> m.inspected) && nothingLeft(p.blockPosition(), now)) {
                        reason = "the house was finished meanwhile";
                        return Outcome.SUCCESS;
                    }
                    if (++approaches > 3) {
                        SchematicBuild.this.approaches.failed(agent, now);
                        reason = "replanning the route to the yard";
                        return Outcome.FAILED;
                    }
                    boolean beside = away(p.blockPosition()) <= 10;
                    var ground = beside ? null : levelSide(p);
                    var arrival = ground == null ? arrival(p.blockPosition()) : ground;
                    Olympus.LOG.info("event=schematic_approach agent={} from={} to={} attempt={} seen={}", agent.alias(),
                            p.blockPosition().toShortString(), arrival.toShortString(), approaches, ground != null);
                    child = LoadedReturn.forSite(tasks, p, arrival, 4);
                    if (child == null) {
                        if (approaches == 1) descent = new Downhill();
                        var walk = new Walk(arrival, 4).timberReturn(p.blockPosition(), tasks.claims());
                        // Beside a plot on a slope the ground may lie far over the floor or under it, and nobody has seen it yet.
                        // Something may stand over that place, which is no open ground then, so the second attempt goes to the
                        // height of the floor.
                        child = beside || ground != null || approaches == 2 ? walk : walk.overland(descent);
                    }
                    reason = "walking to the site";
                    return Outcome.RUNNING;
                }
                boolean arrived = approaches > 0;
                approaches = 0;
                side = null;
                if (called && p.onGround()) {
                    if (pillarTop != null) return descend(p);
                    if (leave(p, null) || firstDown(p, now)) return Outcome.RUNNING;
                    reason = "taking blocks to another site";
                    return Outcome.SUCCESS;
                }
                // Nothing came of the last block. It may be the place.
                if (ashoreFrom != null) {
                    Olympus.LOG.info("event=schematic_ashore_done agent={} from={} at={}", agent.alias(), ashoreFrom.toShortString(), p.blockPosition().toShortString());
                    ashoreFrom = null;
                }
                if (gaveUp && ashore(p, now)) return Outcome.RUNNING;
                gaveUp = false;
                // Up on a bank with nothing up there to dig away.
                if (arrived && obstructions.isEmpty() && otherSide(p, now)) return Outcome.RUNNING;
                // The earth of the mound that has just gone comes along before the next piece of work, or the crew digs for it elsewhere.
                if (spoil.lies() && p.onGround() && pillarTop == null && groundAtHand(p, now) == null
                        && (child = spoil.walk(tasks.claims(), p.getInventory().countItem(Items.DIRT), fills.size())) != null) {
                    reason = child.detail();
                    return Outcome.RUNNING;
                }
                lastHands.lapsed(now, busy::clear);
                int left = lastHands.of(this);
                if (left >= 0) busy.clear(left);
                job = unface(p, now);
                if (job == null) job = direct(p, now);
                if (job == null) job = select(this, p);
                if (job != null && SUPPORTS.equals(blocker)) blocker = null;
                // The others look for places in this tick. The block stays with this builder until its own look.
                if (left >= 0 && job == null && waitTurn) busy.set(left);
                else if (left >= 0) lastHands.settled(left);
                if (job != null && leavesToNearest(p, now)) return Outcome.RUNNING;
                if (job != null && stepsAhead(p)) return Outcome.RUNNING;
                exits = 0;
                if (Muster.lacks(job != null, waitTurn) && (pickFirst(p, now) || errand(p, now))) return Outcome.RUNNING;
                cursor = columnCursor = attempts = supplies = missed = sourcingDue = scouted = exits = boards = clicksLeft = 0;
                looks = passing = gazes = 0;
                closest = ClickStats.Miss.NONE;
                borrowed = 0;
                laidAhead = false;
                failedCutFrom = null;
                lofty = null;
                looking = false;
                sourcing = null;
                triedHere = false;
                checkedFrom = missedFrom = null;
                surveyedFloor = replanned = false;
                peers = 0;
                pending = directColumn;
                pendingSteps = directColumn == null ? null : Collections.nCopies(directColumn[1].getY() - directColumn[0].getY(), directBlock);
                aim = directAim;
                directAim = null;
                directColumn = null;
                stances = null;
                columns = null;
                if (job == null) {
                    if (waitTurn) {
                        reason = "looking for the next place to stand";
                        return Outcome.RUNNING;
                    }
                    adopt(p);
                    if (pillarTop != null && !descending) return descend(p);
                    if (clearsKiln(p, now) || closesPit(p, now)) return Outcome.RUNNING;
                    // A parked click may outlast the idle timeout. A helper walking
                    // away with the last slab would send the crew to fell another tree.
                    if (volunteer && idle >= 120 && p.onGround() && !carryingOutstanding(p) && (darkSince < 0 || now - darkSince > SupplyPlan.STOCKED)) {
                        if (leave(p, null) || firstDown(p, now)) return Outcome.RUNNING;
                        reason = "no more open work on this shift";
                        quietUntil = now + CrewBalance.QUIET;
                        idled.failed(agent, now);
                        return Outcome.SUCCESS;
                    }
                    if (scannedAll && frontier >= n && cleanup && pillarTop == null && p.onGround() && now % 20 == 0) {
                        // What is left may lie in a room nobody has seen yet. One goes to look, and nobody else needs to.
                        var dark = members.stream().anyMatch(m -> m.child instanceof Worker.RoomLook) ? null : unseenRoom(p.blockPosition());
                        if (dark != null) {
                            child = new RoomLook(dark);
                            reason = child.detail();
                            return Outcome.RUNNING;
                        }
                        lastRounds(now);
                    }
                    if (scannedAll && frontier >= n && cleanup && outstanding.stream().allMatch(claimedFix::contains)
                            && scaffold.stream().allMatch(claimedFix::contains)) {
                        if (offTop(p)) return Outcome.RUNNING;
                        // Somebody without any work may still stand in a room when the last door goes in.
                        if (!askedIn) {
                            askedIn = true;
                            cameIn |= lockedIn(p);
                            if (!cameIn && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
                        }
                        // With a room left to look into somebody does that first, or is at it.
                        if (cameIn && (unseenRoom(p.blockPosition()) == null || members.stream().anyMatch(m -> m.child instanceof Worker.RoomLook))) {
                            if (p.onGround() && (child = door(p, null)) == null && !lockedIn(p)) cameIn = false;
                            return Outcome.RUNNING;
                        }
                        if (members.stream().allMatch(m -> m == this || m.job == null && m.pillarTop == null && (m.child == null || m.atThePit()) && (!m.cameIn || m.ended))
                                && swept() && finalSnowChecks == 0 && unseenRoom(p.blockPosition()) == null) {
                            if (comeOut.waits(now, () -> anybodyShutIn(now))) {
                                reason = "waiting for a mate to come out of the house";
                                return Outcome.RUNNING;
                            }
                            if (limbsWait(p, now)) {
                                reason = "waiting for the last limb of a tree";
                                return Outcome.RUNNING;
                            }
                            if (firstDown(p, now)) return Outcome.RUNNING;
                            if (kilnsWait(now)) {
                                reason = "waiting for the last furnace";
                                return Outcome.RUNNING;
                            }
                            inspected = true;
                            reason = abandoned.isEmpty() ? "finished " + n + "/" + n + " targets and removed temporary blocks" : leftover();
                            return Outcome.SUCCESS;
                        }
                        reason = "waiting for scaffold cleanup";
                        return Outcome.RUNNING;
                    }
                    reason = blocker == null ? "waiting for the next course" : blocker;
                    if (now < outBy && pillarTop == null && p.onGround()) {
                        outBy = exits = 0;
                        if (leave(p, null)) return Outcome.RUNNING;
                    }
                    if (idle % 20 == 10 && ashore(p, now)) return Outcome.RUNNING;
                    // Nobody waits at the bottom of a hole, where the next course would close over them.
                    if (pillarTop == null && p.onGround() && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
                    // Waiting inside unbuilt work or on a temporary block keeps teammates from finishing it, and waiting beside a
                    // furnace keeps them from the stones that everybody waits for.
                    if (pillarTop == null && p.onGround() && ++asideWait % 40 == 1 && (inTheWay(p.blockPosition()) || crowdsKiln(p.blockPosition()))) {
                        boolean work = inTheWay(p.blockPosition());
                        var aside = aside(p, this::crowdsKiln);
                        if (aside == null && work) aside = aside(p);
                        if (aside != null) {
                            heading = null;
                            child = stepAside(p, aside);
                            reason = "stepping out of the work";
                            return Outcome.RUNNING;
                        }
                        if (work && offWall(p)) return Outcome.RUNNING;
                    }
                    if (mend == null && idle % 40 == 20 && pillarTop == null && p.onGround()
                            && (softenBank(p, SchematicSupply.held(p)) || plantTimber(p, SchematicSupply.held(p), now))) return Outcome.RUNNING;
                    // Free the remaining stances for the workers finishing a tight room.
                    if (openWork <= members.size() && scaffold.isEmpty() && pillarTop == null && p.onGround()
                            && asideWait % 40 == 20 && leave(p, null)) {
                        reason = "leaving before the door closes";
                        return Outcome.RUNNING;
                    }
                    // Without work and without a way down, the material in this pack is lost to the others.
                    if (idle >= 60 && offHouse(p, now)) return Outcome.RUNNING;
                    if (idle >= (few() ? 20 : 60)) retryAll(now);
                    // Supplies and natural growth can take days. Keep the order and retry
                    // cheaply while allowing volunteers to return to their own work.
                    if (++idle > 120) settle = 9;
                    return Outcome.RUNNING;
                }
                idle = 0;
            }
            return work(p);
        }

        private CrewBalance.State state(int now) {
            return CrewBalance.state(now, turn, worked, child != null && fetching);
        }

        private boolean carryingOutstanding(EntityPlayerMPFake p) {
            if (frontier >= n) return false;
            for (var id : SchematicSupply.held(p).keySet()) {
                int needed = remaining.getOrDefault(id, 0);
                if (needed > 0 && cover(id).atHand() < needed) return true;
            }
            return false;
        }

        private final Map<BlockPos, Integer> stuckDoors = new HashMap<>();
        private int nextDoor;
        /** Came in through a shut door and leaves by one when the work is done. Three tries, then whoever fetches people out of
         * finished houses does it. */
        private boolean cameIn, askedIn;
        private int stuckInside;

        /** With the house built, the work can lie behind a door that is shut, and no walk opens one. This is the way through
         * it, or null where no door helps. Without a place it leads out into the yard. */
        private SiteExit door(EntityPlayerMPFake p, BlockPos pos) {
            if (openWork > 0 || pillarTop != null || !p.onGround()) return null;
            int now = level.getServer().getTickCount();
            var way = doorRooms().toward(cell(p.blockPosition()), pos == null ? null : cell(pos), standsOpen(),
                    c -> stuckDoors.getOrDefault(new BlockPos(c.x(), c.y(), c.z()), 0) > now);
            if (way == null) return null;
            var foot = new BlockPos(way.door().x(), way.door().y(), way.door().z());
            Olympus.LOG.info("event=schematic_door agent={} door={} from={} for={}", agent.alias(), foot.toShortString(),
                    p.blockPosition().toShortString(), pos == null ? "the yard" : pos.toShortString());
            return SiteExit.through(tasks.claims(), foot, new BlockPos(way.from().x(), way.from().y(), way.from().z()),
                    new BlockPos(way.to().x(), way.to().y(), way.to().z()), beside -> footing(p, beside));
        }

        /** Whether a shut door lies between here and the yard, also one that got stuck a moment ago. */
        private boolean lockedIn(EntityPlayerMPFake p) {
            return doorRooms().toward(cell(p.blockPosition()), null, standsOpen(), c -> false) != null;
        }

        /** Under the roof of the house without a way out that is open. */
        private boolean closedIn(int now) {
            if (ended || body == null || !body.isAlive() || body.level() != level || away(body.blockPosition()) > 0) return false;
            boolean covered = false;
            for (var over = body.blockPosition().above(2); !covered && over.getY() < origin.getY() + plan.height(); over = over.above()) covered = finished(over);
            return covered && (lockedIn(body) || pits.confined(body, now) || pits.shutHouse(body) != null);
        }

        /** The doors that are open and stay so. One look at each of the crew. */
        private java.util.function.Predicate<SchematicRoute.Cell> standsOpen() {
            var passing = new HashSet<SchematicRoute.Cell>();
            for (var m : members) if (m != this && !m.ended && m.child instanceof SiteExit exit) passing.add(cell(exit.door));
            return DoorRooms.lasting(SchematicBuild.this::opens, passing);
        }

        private int nextCall;

        /**
         * No house waits for somebody's way. An errand ends in the house once every way out is shut, since no plain walk opens a
         * door, and anywhere once nothing is left to do. Any other way ends ten seconds after that. Whoever stands between the
         * walls still comes out first. One look a second, and never in the middle of a click or with a furnace on the ground.
         */
        private boolean calledOff(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            if (now < nextCall || job != null || openWork > 0 || frontier < n || pillarTop != null || !p.onGround()
                    || child == climb || child instanceof SiteExit || child instanceof HouseWalk) return false;
            nextCall = now + 20;
            boolean errand = child instanceof KilnClear || child instanceof SiteErrand, inside = away(p.blockPosition()) == 0 && lockedIn(p);
            if (!(errand && inside) && !(nothingLeft(p.blockPosition(), now) && (errand || now - restSince > 200)) || !child.yieldForRetreat(p)) return false;
            var way = child;
            child = null;
            way.stop(p);
            Olympus.LOG.info("event=schematic_called_off agent={} at={} inside={} way=\"{}\"", agent.alias(), p.blockPosition().toShortString(), inside, way.detail());
            if (errand) after(p, way, Outcome.FAILED);
            else {
                heading = null;
                nextCall = now + 200;
            }
            if (inside) {
                cameIn = true;
                // By the door on the side of the furnace. This one may be the only one with a pickaxe.
                child = door(p, way instanceof KilnClear kiln ? kiln.at() : null);
            }
            return true;
        }

        /** One that did not open, or had something in the way, is left alone for half a minute. On the way out it is tried
         * again soon. */
        private void passed(SiteExit door, Outcome outcome) {
            if (outcome == Outcome.SUCCESS) {
                cameIn = true;
                stuckInside = 0;
                return;
            }
            if (cameIn && job == null && ++stuckInside >= 3) cameIn = false;
            stuckDoors.put(door.door, level.getServer().getTickCount() + (cameIn && job == null ? 40 : 600));
            Olympus.LOG.info("event=schematic_door_failed agent={} door={} detail=\"{}\"", agent.alias(), door.door.toShortString(), door.detail());
        }

        /** The way out of a hole for a builder that has to go somewhere else, or null on open ground. Work that is in
         * reach from the bottom comes first, since only a walk or a wait leads here. The hole is off limits afterwards. */
        private Skill climbOut(EntityPlayerMPFake p, BlockPos goal) {
            int now = level.getServer().getTickCount();
            if (now < retryClimb || !inSite(p.blockPosition())) return null;
            var room = pits.room(p, now, false);
            if (room.open() && !(fruitless >= FRUITLESS && shallow(p, room))) {
                trapped = null;
                var house = goal == null ? outOfHouse(p, now) : null;
                if (house != null) return house;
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

        private int nextHouse;

        /** More places than a hole has and still no way out on foot, as with a bank, snow or a mate's earth before every opening.
         * One of the crew digs away what lies before the opening with the least of it, and that lets everybody out. Without such
         * an opening, and with nobody outside, a piece of the wall comes out and goes back in from the yard. */
        private Skill outOfHouse(EntityPlayerMPFake p, int now) {
            if (now < nextHouse || pillarTop != null || !p.onGround() || away(p.blockPosition()) > 0) return null;
            nextHouse = now + 100;
            var house = pits.shutHouse(p);
            if (house == null || members.stream().anyMatch(m -> m != this && !m.ended && m.body != null && m.climb != null && m.child == m.climb
                    && house.touches(cell(m.body.blockPosition())))) return null;
            var natural = new WayOut(p, false);
            var rules = new WayOut(p, true);
            boolean alone = members.stream().allMatch(m -> m.ended || m.body == null || away(m.body.blockPosition()) == 0);
            var mouth = ShutHouse.mouth(ground(), house, c -> mayDig(p, natural, c), c -> alone && laid(c) && mayDig(p, rules, c));
            Olympus.LOG.info("event=schematic_shut_house agent={} at={} places={} mouth={} digs={} wall={}", agent.alias(), p.blockPosition().toShortString(),
                    house.cells().size(), mouth == null ? "-" : pos(mouth.at()).toShortString(), mouth == null ? 0 : mouth.digs(), mouth != null && mouth.wall());
            if (mouth == null) return null;
            var path = route(p, pos(mouth.at()), ROUTE_EXPANSIONS);
            var places = new HashSet<BlockPos>();
            for (var at : house.cells()) places.add(pos(at));
            reason = "digging a way out of the house";
            climbBegan = now;
            trapped = house;
            return climb = new HoleExit(tasks.claims(), mouth.wall() ? rules : natural, null).room(SitePocket.ROOM)
                    .from(path.size() > 1 ? new Follow(path) : hop(p, pos(mouth.at())), places);
        }

        private boolean mayDig(EntityPlayerMPFake p, WayOut rules, SchematicRoute.Cell c) {
            return sight.known(pos(c)) && rules.mayCut(p, pos(c), level.getBlockState(pos(c)));
        }

        /** A plain block of the wall. It is no loss to take it out and lay it again. */
        private boolean laid(SchematicRoute.Cell c) {
            var state = level.getBlockState(pos(c));
            return finished(pos(c)) && !state.hasBlockEntity() && state.isCollisionShapeFullBlock(level, pos(c));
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

        /** Whoever is about to leave the house on foot, and has no known way out of the room yet. Out of the door it goes by what
         * the crew sees from there: a walk to a place farther off only waits before a ditch. */
        private boolean outFirst(EntityPlayerMPFake p, int now) {
            if (pillarTop != null || !p.onGround() || away(p.blockPosition()) > 0 || p.getBlockY() > origin.getY() + 1) return false;
            if ((child = climbOut(p, null)) == null) return lookOut(p, now);
            heading = null;
            return true;
        }

        /** Up on a bank beside the plot nothing can be laid, and nobody has seen a way down. Goes on to a side with level ground, or
         * round to the far one. A crew once stood up there for 3,000 ticks. Once in five seconds. */
        private boolean otherSide(EntityPlayerMPFake p, int now) {
            var below = p.blockPosition().below();
            if (now < nextSide || pillarTop != null || !p.onGround() || p.getBlockY() <= origin.getY() + 3 || away(below) == 0
                    || scaffold.contains(below) || targetAt(below) >= 0) return false;
            nextSide = now + 100;
            boolean seen = levelSide(p) != null;
            if (!seen) side = pos(sides.across(cell(p.blockPosition())));
            var walk = new Walk(side, 2).timberReturn(p.blockPosition(), tasks.claims());
            child = seen ? walk : walk.overland(descent);
            heading = null;
            fruitless = stuckDefers = 0;
            reason = "going round to another side of the site";
            Olympus.LOG.info("event=schematic_other_side agent={} from={} to={} seen={}", agent.alias(), p.blockPosition().toShortString(),
                    side.toShortString(), seen);
            return true;
        }

        /** Another side of the plot where the crew has seen ground at the height of the floor, or null. Eight places with three cells
         * and three rays each at most. */
        private BlockPos levelSide(EntityPlayerMPFake p) {
            if (sides == null) sides = new SiteSides(origin.getX(), origin.getZ(), origin.getX() + plan.width() - 1, origin.getZ() + plan.length() - 1, origin.getY());
            var at = sides.level(cell(p.blockPosition()), place -> level(p, pos(place)),
                    place -> (int) members.stream().filter(m -> m != this && !m.ended && pos(place).equals(m.side)).count());
            return side = at == null ? null : pos(at);
        }

        /** Somebody can stand there, a block over or under this height at most, as far as the crew has seen or this builder sees.
         * The first one at the edge of a bank finds out for all others. */
        private boolean level(EntityPlayerMPFake p, BlockPos feet) {
            var ground = ground();
            for (int dy : new int[]{0, 1, -1}) {
                var at = feet.above(dy);
                if (levelGround.contains(at) || !Double.isNaN(ground.stand(cell(at)))) return true;
                var hit = Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, -0.05, 0));
                if (Sight.hits(hit, at.below()) && hit.getDirection() == Direction.UP) return levelGround.add(at);
            }
            return false;
        }

        /** The floor ends at a ditch nobody has looked into, before the only door for example, and unseen that counts as
         * open ground. Go there and lean over. */
        private boolean lookOut(EntityPlayerMPFake p, int now) {
            return p.getBlockY() <= origin.getY() + 1 && inSite(p.blockPosition()) && lookOver(p, pits.unseen(p, now), now);
        }

        /** No known way leads there. Whoever put up the walls from inside has not seen the ground before the door. */
        private boolean lookOutside(EntityPlayerMPFake p, int now) {
            if (now < retryOutside || pillarTop != null || !p.onGround() || away(p.blockPosition()) > 0 || p.getBlockY() > origin.getY() + 1) return false;
            retryOutside = now + 20;
            return lookOver(p, pits.outside(p), now);
        }

        private boolean lookOver(EntityPlayerMPFake p, BlockPos[] look, int now) {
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

        private int nextKiln, lockedIn, leftUntil, nextPit;
        private BlockPos leftTo;

        /** A free mate right beside it goes first, for five seconds. After that anybody does. */
        private boolean leftToMate(EntityPlayerMPFake p, BlockPos kiln, int now) {
            if (!kiln.equals(leftTo)) {
                leftTo = kiln;
                leftUntil = now + 100;
            }
            if (now >= leftUntil) return false;
            double near = Math.min(6 * 6, kiln.distSqr(p.blockPosition()));
            return members.stream().anyMatch(m -> m != this && !m.ended && m.body != null && m.job == null && m.child == null && m.pillarTop == null
                    && kiln.distSqr(m.body.blockPosition()) < near && FieldKilns.able(m.body));
        }

        /** Nothing is left to smelt: a worker without a block to lay takes a cold furnace of the site along. One try a second. */
        private boolean clearsKiln(EntityPlayerMPFake p, int now) {
            if (now < nextKiln || !scannedAll || pillarTop != null || !p.onGround()) return false;
            nextKiln = now + 20;
            // The finished house has waited long enough for it, see kilnsWait.
            if (!smelted() || frontier >= n && kilnsBy != 0 && now >= kilnsBy) return false;
            // The house is finished and its door shut. A plain walk opens none, so a crew that waited in its rooms never got there.
            var stand = tasks.claims().kilns.due(tasks, p, SchematicBuild.this, hearth);
            if (stand == null || leftToMate(p, stand.at(), now)) return false;
            exits = 0;
            if (leave(p, null)) return true;
            if (away(p.blockPosition()) == 0) {
                // Somebody was still in the hall when the doors went in. Those open, and close again behind whoever goes out.
                if (now < lockedIn) return false;
                lockedIn = now + 1200;
                child = HouseWalk.out(new HomeStores.Building(plan.name, origin, origin.offset(plan.width() - 1, plan.height() - 1, plan.length() - 1)), sight, tasks.claims());
                reason = child.detail();
                return true;
            }
            child = tasks.claims().kilns.strike(tasks, p, SchematicBuild.this, hearth);
            if (child == null) return false;
            reason = child.detail();
            return true;
        }

        /** Out at the stairs to the stone, only to close them. No house waits for that: seven stood about for 494 ticks until one was back
         * from there. Whoever has time closes the pit after the house, see {@link PitLoad#idle}. */
        private boolean atThePit() {
            return child instanceof PitLoad pit && pit.covering() && body != null && away(body.blockPosition()) > MARGIN;
        }

        /** The stairs to the stone are closed as soon as nobody needs any more of it. One goes, with what the lid takes in the pack.
         * With nothing else to do for the house any more that is left for later. */
        private boolean closesPit(EntityPlayerMPFake p, int now) {
            if (now < nextPit || !scannedAll || pillarTop != null || !p.onGround() || p.level() != level || nothingLeft(p.blockPosition(), now)) return false;
            nextPit = now + 40;
            var middle = origin.offset(plan.width() / 2, 0, plan.length() / 2);
            var pit = tasks.claims().pits.left(p.getUUID(), middle, middle::equals, now);
            if (pit == null || PitLoad.lid(p, pit) == null || away(p.blockPosition()) == 0 || supply().owed("cobblestone")
                    || members.stream().anyMatch(m -> m.child instanceof PitLoad)) return false;
            child = PitLoad.cover(p, tasks.claims(), middle, pit);
            reason = "closing the stone pit";
            return true;
        }

        /** Nobody leaves the crew up on the walls, where no walk of its own leads down. For a minute at most, with one try every
         * two seconds. Whoever is still up there then is asked again as an outsider, see {@link #wayDown}. */
        private boolean firstDown(EntityPlayerMPFake p, int now) {
            if (p.getBlockY() <= origin.getY() + 2 || away(p.blockPosition()) > 0) { downSince = 0; return false; }
            if (downSince == 0) downSince = now;
            if (now - downSince > 1_200) return false;
            if (now >= nextDown) {
                nextDown = now + 40;
                if (!leftUp(p, 3)) return false;
                exits = 0;
                if (leave(p, null) || offHouse(p, now)) return true;
                // On its own block in a shaft it sees nothing of the ground. The wall beside it is the place to step off from.
                var brink = pits.ledge(p, RIM).stream().filter(at -> at.getY() > p.getBlockY() && edge(at) != null && available(p, at)
                        && !Place.occupied(p, at)).findFirst().orElse(null);
                if (brink != null) {
                    heading = null;
                    child = hop(p, brink);
                    reason = "stepping up to find a way down";
                    return true;
                }
            }
            reason = "looking for a way down before leaving";
            return true;
        }

        /** Up on the house, the own pillar gone, and more than four blocks down on every side. Without soil there is no other way
         * back, and the whole crew waits for what this builder carries. A deep step costs up to six of twenty health. Every five
         * seconds at most: one walk over the places up here, three routes and four edges. */
        private boolean offHouse(EntityPlayerMPFake p, int now) {
            var here = p.blockPosition();
            if (here.getY() <= origin.getY() + 3) leapt.clear();
            if (now < retryDrop || pillarTop != null || !p.onGround() || here.getY() <= origin.getY() + 3) return false;
            retryDrop = now + 100;
            if (!leftUp(p)) return false;
            exits = 0;
            if (leave(p, null)) return true;
            var off = offRoof(p, now);
            if (off == null) return false;
            if (off instanceof ShelfDescent) fruitless = stuckDefers = 0;
            heading = null;
            child = off;
            reason = off instanceof ShelfDescent ? "stepping off the house" : "looking for a lower edge";
            return true;
        }

        /** Over the edge, or first to where the roof is lowest. Null where neither is possible. For whoever is {@link #leftUp}. */
        private Skill offRoof(EntityPlayerMPFake p, int now) {
            var here = p.blockPosition();
            retryDrop = now + 100;
            var leap = leap(p, leapt);
            if (leap == null) {
                // Too high from here. The eaves lie lower than the ridge.
                var low = SiteSteps.area(ground(), cell(here), p.getY(), false, aloft()).stream().filter(at -> at.y() < here.getY())
                        .min(java.util.Comparator.<SchematicRoute.Cell>comparingInt(at -> at.y()).thenComparingInt(at -> Math.abs(at.x() - here.getX()) + Math.abs(at.z() - here.getZ()))).orElse(null);
                var path = low == null ? List.<SchematicRoute.Step>of() : route(p, new BlockPos(low.x(), low.y(), low.z()), ROUTE_EXPANSIONS);
                if (path.size() < 2) return null;
                retryDrop = now;
                return new Follow(path);
            }
            Olympus.LOG.info("event=schematic_off_house agent={} from={} to={} hp={}", agent.alias(), here.toShortString(),
                    leap.landing().toShortString(), p.getHealth());
            return leap;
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

        /** Down to the rock for so many stones. A shaft may not lead through the yard, and from its middle every one does: first out of it. */
        private Skill shaft(EntityPlayerMPFake p, int stones) {
            var out = tasks.claims().inYard(p.blockPosition()) ? SchematicSupply.away(p, origin, upper(), 14) : null;
            return out != null ? out : new Procure(tasks, agent, "cobblestone", stones, new MineTrail(), null);
        }

        /** From the pit of the crew or bare rock. Only where neither leads to any stone does somebody look for a mine far out. */
        private Skill stone(EntityPlayerMPFake p, int load, int held, int now) {
            var trip = new StoneTrip(tasks.claims(), origin.offset(plan.width() / 2, 0, plan.length() / 2), load, () -> supply().owed("cobblestone"),
                    new PitPick(tasks));
            return empties.wait(EmptyTrips.goal(trip), now) == 0 ? trip : shaft(p, held);
        }

        /** Every search for this site comes to an end, and a trip for whole loads keeps its eyes open. */
        private void limited(EntityPlayerMPFake p, Skill step, boolean quick) {
            along = List.of();
            if (step instanceof Procure dig) dig.within(MaterialTrip.PATIENCE, p.getBlockY());
            if (!(step instanceof MaterialTrip trip)) return;
            trip.assignGrove(p);
            trip.until(this::back);
            if (child instanceof SiteErrand ? !Trim.structure(remaining) : sourcing != null && Trim.late(sourcing)) trip.dressing();
            if (!quick) trip.also(wayside(p, trip.item()));
        }

        /** On the ground of the site, with a way to the house. */
        private boolean back(EntityPlayerMPFake p) {
            return pillarTop == null && p.level() == level && away(p.blockPosition()) <= MARGIN
                    && SiteBack.there(yard(level.getServer().getTickCount()).over(ground()), cell(p.blockPosition()), p.getY(), cell(origin),
                    cell(origin.offset(plan.width() - 1, plan.height(), plan.length() - 1)), MARGIN);
        }

        /** Until when this worker looks for no furnace from inside the house. */
        private int shutIn;

        /** The way to a furnace round the house or out of it, over ground that the crew knows. One search. */
        private final KilnWay.Yard walls = new KilnWay.Yard() {
            /** Up on the roof the eaves count, too. */
            @Override public boolean inside(BlockPos feet) {
                int x = feet.getX() - origin.getX(), z = feet.getZ() - origin.getZ(), eaves = feet.getY() > origin.getY() + 2 ? 1 : 0;
                return x >= -eaves && z >= -eaves && x < plan.width() + eaves && z < plan.length() + eaves;
            }

            @Override public Skill way(EntityPlayerMPFake p, BlockPos side) {
                if (pillarTop != null || !p.onGround()
                        || !KilnSides.across(cell(p.blockPosition()), cell(side), cell(origin), plan.width(), plan.length())) return null;
                for (var at : KilnSides.rim(cell(side), cell(origin), plan.width(), plan.length(), MARGIN)) {
                    if (!standable(p, pos(at)) || inTheWay(pos(at))) continue;
                    var path = route(p, pos(at), ROUTE_EXPANSIONS);
                    return path.size() > 1 ? new Follow(path) : null;
                }
                return null;
            }

            @Override public void shut(EntityPlayerMPFake p) { shutIn = level.getServer().getTickCount() + 200; }
        };

        /** Whether this worker can set out for a furnace. Somebody outside takes it while this one looks for a way down. */
        private boolean toKiln(EntityPlayerMPFake p, Skill step) {
            if (step instanceof RowWalk row) row.from(walls);
            if (!(step instanceof KilnVisit visit)) return true;
            if (level.getServer().getTickCount() < shutIn && walls.inside(p.blockPosition())) {
                visit.stop(p);
                return false;
            }
            visit.from(walls);
            return true;
        }

        private final SiteErrand.Needs needs = new SiteErrand.Needs() {
            @Override public boolean needs(String item) { return remaining.getOrDefault(item, 0) > 0; }
            @Override public int smelting(String product) { return supply().smelting(product); }
            @Override public SiteKiln.Row kilns() { return row(); }

            @Override public Skill approve(EntityPlayerMPFake p, Skill step, int count) {
                int now = level.getServer().getTickCount(), load = Math.clamp(count, SupplyPlan.LEAST, SupplyPlan.PACK);
                if (!toKiln(p, step)) return null;
                // An errand digs for what it went for. Nobody opens an iron mine on the way to sixteen stones.
                // The stonecutter is worth its ingot when it saves a whole stack.
                if (step instanceof Procure dig && child instanceof SiteErrand own && !dig.wants().getFirst().item().equals(own.load().item())
                        && Stonecutting.lacks(p, own.load().item(), own.load().count(), SchematicSupply.held(p)) == null) return null;
                // Out of fuel between two furnaces. The errand ends here, and the next one asks the crew before anybody walks to the grove.
                if (child instanceof SiteErrand own && own.load().work() == SupplyPlan.Work.SMELT && own.worked()
                        && (step instanceof Gather || step instanceof MaterialTrip)) return null;
                if (count > 0 && step instanceof RockFaces rock && !rock.slate())
                    step = stone(p, load, SchematicSupply.held(p).getOrDefault("cobblestone", 0) + Math.min(64, load), now);
                String goal = EmptyTrips.goal(step, p.blockPosition());
                if (step instanceof Gather && SchematicBuild.this.wait(step, goal, Worker.this, p.blockPosition(), now) > 0) {
                    step = SchematicSupply.wood(tasks, agent, p, Math.max(4, Math.min(load, SupplyPlan.LEAST)), origin, upper());
                    goal = EmptyTrips.goal(step, p.blockPosition());
                }
                boolean shut = step instanceof MaterialTrip && now < shutUntil && shutAt.closerThan(p.blockPosition(), 8);
                if (goal != null && (shut || empties.wait(goal, now) > 0)) return null;
                limited(p, step, child instanceof SiteErrand own && own.load().quick());
                return step;
            }

            @Override public void begun(EntityPlayerMPFake p, Skill step) {
                sought = step;
                soughtFor = EmptyTrips.goal(step, p.blockPosition());
                if (step instanceof SchematicSupply.Bench bench) benched(bench.spot());
            }

            @Override public boolean pick(EntityPlayerMPFake p) {
                return FieldTools.level(p, "pickaxe") < 1 && ToolWood.logs(SchematicSupply.held(p), false) == 0 && picksDue(level.getServer().getTickCount()) > 0;
            }

            @Override public boolean axe(EntityPlayerMPFake p, int logs) { return axeDue(p) && LoadTools.axe(p, logs); }

            @Override public void report(EntityPlayerMPFake p, Skill step, Outcome outcome) {
                Worker.this.report(p, step, outcome);
                tables(step);
            }
        };

        /** Blocks of the climb that there was no earth for. */
        private int unpaid;
        private final LastPieces offered = new LastPieces();
        /** Since when this one has stones for the fire and no wood, while others on the site have some. */
        private int coldSince = -1;
        /** Since when it asks for wood out of the plenty on the site instead of walking to the trees. */
        private int darkSince = -1;
        /** It has asked for the wood that goes along on this trip, whether it got some or not. */
        private boolean kindled;
        /** This errand is for raw material that the crew lacked when it set out. */
        private boolean owing;
        /** It has brought wood for this house before. */
        private boolean felled;
        /** When a mate's boards for a pickaxe were first asked for in vain, or -1. */
        private int nextPick, begged = -1;
        /** It has made a wooden pickaxe and is about to go for stone with it. */
        private int kitUntil;

        /**
         * Nobody brings a stone without a pickaxe, so the first three logs are one before they are boards in the wall. Whoever has
         * them makes it, also with what a mate beside has. True when that takes care of this turn.
         */
        private boolean pickFirst(EntityPlayerMPFake p, int now) {
            if (!scannedAll || frontier >= n || now < nextPick || pillarTop != null || !p.onGround() || !Protection.permits(p, p.blockPosition())
                    || benchless.getOrDefault(ToolWood.PICK, 0) > now || FieldTools.level(p, "pickaxe") >= 1
                    // Whoever has just found no bench lets the others try first.
                    || shunned.getOrDefault(ToolWood.PICK, 0) > now) return false;
            var held = SchematicSupply.held(p);
            // A full look for a bench only with something in the pack to go with it.
            if (held.keySet().stream().noneMatch(item -> ToolWood.worth(item) > 0) || picksDue(now) == 0 || !ToolWood.early(rockDue)) return false;
            nextPick = now + 20;
            boolean bench = Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
            int boards = ToolWood.boards(held, bench);
            if (boards > 0 && (ToolWood.way(held, bench, packs(true, now), packs(false, now)) != ToolWood.Way.GIFT || !toolWood(p, held, boards))) return false;
            release(job);
            job = null;
            fetching = false;
            sourcing = null;
            if (boards > 0) return true;
            if (!stationed(p, ToolWood.PICK) && (firstDown(p, now) || outFirst(p, now))) return true;
            outings = idle = 0;
            heading = null;
            Olympus.LOG.info("event=pick_first agent={} rock={} heads={}", agent.alias(), rockDue, rockHeads);
            child = new SiteErrand(tasks, agent, new SupplyPlan.Load(SupplyPlan.Work.CRAFT, ToolWood.PICK, 1), recipes, hearth, upper(), needs);
            owing = false;
            reason = "the first pickaxe";
            return true;
        }

        /** The packs of the others at the site. @param free only of those who can make a pickaxe now: without one, on the ground and with nothing to lay */
        private List<Map<String, Integer>> packs(boolean free, int now) {
            var packs = new ArrayList<Map<String, Integer>>();
            for (var m : members) if (m != this && !m.ended && m.body != null && m.body.isAlive() && away(m.body.blockPosition()) <= CrewStock.YARD
                    && (!free || m.job == null && m.child == null && m.pillarTop == null && m.body.onGround() && FieldTools.level(m.body, "pickaxe") < 1
                    && m.shunned.getOrDefault(ToolWood.PICK, 0) <= now))
                packs.add(SchematicSupply.held(m.body));
            return packs;
        }

        /** It has boards from a mate for an axe until then. They are not for the wall. */
        private int axeUntil;
        /** Asked for them on this way out. */
        private boolean axed;

        /** It has no axe, and nobody waits for the pickaxe that this pack could pay for. */
        private boolean axeDue(EntityPlayerMPFake p) {
            return FieldTools.level(p, "axe") < 1 && (FieldTools.level(p, "pickaxe") >= 1 || picksDue(level.getServer().getTickCount()) == 0);
        }

        /** The boards for an axe out of a pack close by, for a long load of logs. Never those that the wall takes right now. */
        private boolean axeAlong(EntityPlayerMPFake p, Map<String, Integer> held, SupplyPlan.Load load, SupplyPlan supply, int now) {
            if (!axeDue(p) || !ToolWood.axePays(load.count(), held, true, true) || Workshop.visible(p, Blocks.CRAFTING_TABLE) == null) return false;
            int boards = ToolWood.boards(held, true);
            if (boards == 0 || !wood(p, boards, supply::spares)) return false;
            axeUntil = now + ToolWood.HOLD;
            return true;
        }

        /** What this one lays or gives away of a pack. The bench and the sticks for a pickaxe of stone go along to the rock. */
        private Map<String, Integer> loose(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            if (now < axeUntil && FieldTools.level(p, "axe") < 1) held = ToolWood.withoutAxe(held);
            return now < kitUntil && FieldTools.level(p, "pickaxe") == 1 ? ToolWood.withoutKit(held) : held;
        }

        /** The three logs for it are in the pack of the one who has the most of them, and stay out of the wall for a while. */
        private boolean keepsLogs(Map<String, Integer> held, int now) {
            int mine = ToolWood.logs(held);
            if (mine == 0 || picksDue(now) == 0 || keptSince < 0 || now - keptSince > ToolWood.HOLD) return false;
            for (var m : members) {
                if (m == this || m.ended || m.body == null || away(m.body.blockPosition()) > CrewStock.YARD) continue;
                int logs = ToolWood.logs(SchematicSupply.held(m.body));
                if (logs > mine || logs == mine && m.agent.alias().compareTo(agent.alias()) < 0) return false;
            }
            return true;
        }

        /** Somebody out for wood goes on until it has enough for the pickaxe that nobody has. */
        private boolean woodForPick(EntityPlayerMPFake p, SiteErrand errand, int now) {
            return HouseEnvelope.log(errand.load().item()) && ToolWood.logs(SchematicSupply.held(p), false) > 0 && picksDue(now) > 0;
        }

        /** Ticks without a new block after which whoever has some stones brings them. */
        private static final int STILL = 200;

        private int holdUntil, nextWarm;

        /** A second with whatever there is to clear or to lay, and no trip. The same question comes again after that. */
        private boolean hold(int now, String why) {
            release(job);
            job = null;
            fetching = false;
            sourcing = null;
            nextErrand = holdUntil = now + 20;
            reason = why;
            return true;
        }

        /**
         * Somebody on the site has stones and no wood for the fire, and this one is about to leave with some to spare. It may have been at the
         * bench when it was asked, so it can be asked once more, once in {@link SupplyPlan#PATIENCE} ticks. One pass over the crew.
         */
        private boolean warms(EntityPlayerMPFake p, int now) {
            if (now < nextWarm) return false;
            var cold = members.stream().filter(m -> m != this && !m.ended && m.body != null && m.coldSince >= 0 && now - m.coldSince <= SupplyPlan.PATIENCE
                    && m.body.distanceTo(p) <= CrewStock.YARD).findFirst().orElse(null);
            if (cold == null) return false;
            var pack = SchematicSupply.held(p);
            var wood = pack.keySet().stream().filter(item -> (item.endsWith("_planks") || CraftPlan.logFamily(item) != null) && SiteKiln.spare(pack, item) > 0).toList();
            if (wood.isEmpty()) return false;
            nextWarm = now + SupplyPlan.PATIENCE;
            wood.forEach(item -> closed.remove(CrewGift.pair(p, item)));
            cold.nextAsk = now;
            return true;
        }

        /** Why this one does not go for a load now, or null when nothing is against it. */
        private String refusal(EntityPlayerMPFake p, SupplyPlan.Load next, boolean kilns, int now) {
            if (shunned.getOrDefault(next.item(), 0) > now) return "left alone for " + (shunned.get(next.item()) - now);
            if (supplyRetry.getOrDefault(next.item(), 0) > now) return "the crew found none, again in " + (supplyRetry.get(next.item()) - now);
            if (!spares.free(next.item(), agent.alias(), now) && elsewhere(this, next.item())) return "one is being made already";
            return switch (next.work()) {
                case CRAFT -> benchless.getOrDefault(next.item(), 0) <= now ? null : "no bench";
                case SMELT -> kilns && SiteKiln.handles(next.item()) ? null : "no furnace";
                case GATHER -> !Farm.ready(p) ? "not fit for a trip" : p.getInventory().getFreeSlot() < 0 ? "the pack is full"
                        : NetherMaterial.source(next.item()) != null || StudioHarvest.supports(next.item()) ? "another way leads to it"
                        : empties.wait(next.item(), now) > 0 ? "an empty trip, again in " + empties.wait(next.item(), now) : null;
            };
        }

        /**
         * With nothing in the pack for an open cell: a whole load for the site by its own plan, instead of a trip for this
         * one cell. True when that takes care of this turn. Without anything left to bring, the cell's own way goes on.
         */
        private boolean errand(EntityPlayerMPFake p, int now) {
            if (!scannedAll || frontier >= n || now < nextErrand || offered.stays(now) || !Protection.permits(p, p.blockPosition())) return false;
            var pack = SchematicSupply.held(p);
            var held = loose(p, keepsLogs(pack, now) ? ToolWood.spare(pack) : pack, now);
            if (job != null && (job.kind() != Kind.PLACE || job.item().equals("dirt") || funded(p, held, job.item())
                    || SchematicSupply.readyCraft(job.item(), held))) return false;
            if (now < holdUntil) {
                release(job);
                job = null;
                return true;
            }
            // The third of three comes a second later and has a third of the house in the pack. Nobody saws logs for that before.
            if (gathering(now)) {
                release(job);
                job = null;
                // Whoever stands in a hole uses that time to get out. The others lay the floor over it meanwhile.
                if (pillarTop == null && p.onGround() && (child = climbOut(p, null)) != null) return true;
                settle = 10;
                reason = "waiting for the rest of the crew";
                return true;
            }
            if (glance(p, now)) return true;
            if (now != plannedAt) plans = 0;
            plannedAt = now;
            if (++plans > PLANS) {
                release(job);
                job = null;
                reason = "looking up what the house needs next";
                return true;
            }
            var loads = tasks.claims().loads;
            var home = SiteKiln.cell(hearth);
            var ripe = loads.ripe(home, null, SiteKiln.cell(p.blockPosition()), now);
            // A furnace that is free, or one more out of the pack. Nobody sets out for rock with the sand for the fire in the pack.
            boolean kilns = loads.free(home, SiteKiln.cell(p.blockPosition()), now) != null
                    || held.containsKey("furnace") && loads.count(home, now) < kilns();
            var supply = supply();
            if (now - hurried >= 20) {
                hurried = now;
                loads.hurry(home, supply.hurry(Map.of("stone", loads.holding(home, "stone"), "glass", loads.holding(home, "glass"))));
            }
            // One has the sand and another one the furnace. It is handed over, so that the fire burns before the next walk. Whoever has the
            // stones for one makes it. At a lodge of the 25th one of them stood nine hundred ticks for two that never came, with thirty-six.
            boolean bare = !kilns && pillarTop == null && p.onGround() && loads.count(home, now) < kilns() && supply.burns(held);
            int pays = bare ? supply.own(held) : 0;
            int own = Math.max(benchless.getOrDefault("furnace", 0), shunned.getOrDefault("furnace", 0)) <= now ? pays : 0;
            // What is in the pack for the fire burns before anybody digs for more. At two lodges of the 25th the first stones went back to the
            // pit, and the first fire came 1,500 ticks later. A bench that finds no place may keep a pack from it for a while and no longer.
            if (pays == 0) unlit = -1;
            else if (unlit < 0) unlit = now;
            boolean first = kilns ? supply.burns(held) : pays > 0 && now - unlit <= SupplyPlan.PATIENCE;
            stony = supply.burnt("cobblestone") > 0;
            // The wood comes first. Until somebody has brought that, another furnace may be empty.
            if (bare && own == 0 && (!SiteKiln.fuelled(held) && fuelFrom(p, Math.min(64, SiteKiln.raw(held))) || ask(p, "furnace", 1, true))) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
            }
            java.util.function.Predicate<SupplyPlan.Load> open = next -> refusal(p, next, kilns, now) == null;
            var load = ripe != null && ripe.product() != null && shunned.getOrDefault(ripe.product(), 0) <= now ? new SupplyPlan.Load(SupplyPlan.Work.SMELT, ripe.product(), 0) : null;
            if (load == null && first) {
                load = supply.fire(held, open);
                if (load == null && !kilns && own == 0) return hold(now, "waiting for a place for the furnace");
            }
            // Those with a pickaxe go for stone first, as many as there is rock for. Anybody can fell a tree.
            if (load == null && own == 0 && FieldTools.level(p, "pickaxe") >= 1) {
                picksDue(now);
                if (members.stream().filter(m -> m != this && !m.ended && m.body != null && m.child instanceof SiteErrand other
                        && ToolWood.rock(other.load().item()) && FieldTools.level(m.body, "pickaxe") >= 1).count() < Math.max(1, rockHeads))
                    load = supply.next(held, open.and(next -> ToolWood.rock(next.item())));
            }
            if (load == null) load = supply.next(held, open);
            // What is ready in the fire has cost its walk and its wait already. It comes before every other way.
            var stores = load != null && load.work() == SupplyPlan.Work.SMELT && load.count() == 0 ? null : stores(p, now);
            if (load == null && stores == null) {
                if (pillarTop == null && p.onGround() && supply.rest(held) instanceof Map.Entry<String, Integer> rest && joins(p, rest.getKey(), rest.getValue())) {
                    release(job);
                    job = null;
                    fetching = false;
                    sourcing = null;
                    return true;
                }
                nextErrand = now + 40;
                if (now >= nextRefusal && supply.next(held, next -> true) instanceof SupplyPlan.Load refused) {
                    nextRefusal = now + 400;
                    Olympus.LOG.info("event=schematic_errand_refused agent={} work={} item={} count={} why=\"{}\"", agent.alias(), refused.work(), refused.item(), refused.count(), refusal(p, refused, kilns, now));
                }
                return false;
            }
            // Those who dig rock find the coal for all, and those who fell trees have wood to spare. Both are handed over
            // before anybody walks to the grove for the six boards under one furnace.
            boolean cold = stores == null && load.work() == SupplyPlan.Work.SMELT && load.count() > 0 && !SiteKiln.fuelled(held);
            if (cold && pillarTop == null && p.onGround() && fuelFrom(p, Math.min(64, load.count()))) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
            }
            if (SiteKiln.fuelled(held) || SiteKiln.raw(held) == 0) darkSince = -1;
            if (cold && stocked(supply, now)) {
                // Something at the bench meanwhile, or whatever there is to lay, and the stones stay in the pack.
                load = supply.next(held, open.and(next -> next.work() == SupplyPlan.Work.CRAFT));
                if (load == null) {
                    nextErrand = now + 40;
                    return false;
                }
                cold = false;
            }
            if (!cold) coldSince = -1;
            else if (darkSince < 0 && !wood(p, Math.min(64, load.count()), CrewStock.YARD).isEmpty()) {
                // They have it and just cannot come. A moment of other work is shorter than the way to the grove and back.
                if (coldSince < 0) coldSince = now;
                if (now - coldSince <= SupplyPlan.PATIENCE) return hold(now, "waiting for wood for the fire");
            }
            // While the wall waits for the fire one tree is enough.
            if (cold && (loads.hurried(home, load.item()) ? supply.tree(Math.ceilDiv(SmeltPlan.boards(Math.min(64, load.count())), 4)) : supply.kindling(Math.min(64, load.count()))) instanceof SupplyPlan.Load wood && shunned.getOrDefault(wood.item(), 0) <= now
                    && supplyRetry.getOrDefault(wood.item(), 0) <= now && empties.wait(wood.item(), now) == 0 && p.getInventory().getFreeSlot() >= 0) load = wood;
            // One has the copper and another one the ingot for the stonecutter, which gets several times as many stairs out of it.
            String part = load != null && load.work() == SupplyPlan.Work.CRAFT ? Stonecutting.lacks(p, load.item(), load.count(), held) : null;
            if (part != null && pillarTop == null && p.onGround() && ask(p, part, part.equals("stone") ? 3 : 1)) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
            }
            // Rock is for whoever has a pickaxe or the wood for one. All others bring something else.
            if (stores == null && load.work() == SupplyPlan.Work.GATHER && ToolWood.rock(load.item()) && FieldTools.level(p, "pickaxe") < 1) {
                var rest = supply.next(held, open.and(next -> !ToolWood.rock(next.item())));
                // The last few stones are worth no head of their own, but without any pickaxe nobody ever brings them.
                boolean due = picksDue(now) > 0 || members.stream().noneMatch(m -> !m.ended && m.body != null && FieldTools.level(m.body, "pickaxe") >= 1);
                boolean bench = Workshop.visible(p, Blocks.CRAFTING_TABLE) != null;
                load = rest;
                // With enough others at the rock somebody joins them only when there is nothing else to do.
                if (due || rest == null) switch (ToolWood.way(pack, bench, packs(true, now), packs(false, now))) {
                    case MAKE -> { if (Math.max(benchless.getOrDefault(ToolWood.PICK, 0), shunned.getOrDefault(ToolWood.PICK, 0)) <= now) load = new SupplyPlan.Load(SupplyPlan.Work.CRAFT, ToolWood.PICK, 1); }
                    case MATE -> begged = -1;
                    case GIFT -> {
                        if (pillarTop == null && p.onGround() && toolWood(p, pack, ToolWood.boards(pack, bench))) {
                            begged = -1;
                            release(job);
                            job = null;
                            fetching = false;
                            sourcing = null;
                            return true;
                        }
                        if (begged < 0) begged = now;
                        // Nobody gets to the boards of a mate on the roof.
                        if (due && rest == null && now - begged > SupplyPlan.PATIENCE) load = tree(supply, pack, bench, now);
                    }
                    case TREE -> { if (due && tree(supply, pack, bench, now) instanceof SupplyPlan.Load wood) load = wood; }
                }
                if (load == null) {
                    nextErrand = now + 40;
                    return false;
                }
            }
            if ((stores != null || load.work() == SupplyPlan.Work.GATHER) && warms(p, now)) return hold(now, "wood for the fire of a mate");
            if ((stores != null || load.work() == SupplyPlan.Work.GATHER) && leavesLast(p, held, supply, now)) {
                release(job);
                job = null;
                return false;
            }
            // Blocks for the wall in the pack are laid before anybody goes for more. Only who finds no place for them goes.
            if ((stores != null || load.work() == SupplyPlan.Work.GATHER) && idle < LINGER && staysFor(held, supply, now)) {
                if (job != null) shunned.put(job.item(), now + LINGER);
                release(job);
                job = null;
                nextErrand = now + 20;
                return false;
            }
            release(job);
            job = null;
            // Down from the column first, then out of the house. The same load is still due by then.
            if (pillarTop != null || !p.onGround()) return false;
            // The way to the grove and back is long, but the wall has nothing yet. Three logs now are worth more than a stack later.
            if (stores == null && !felled && lowCourse()) load = SupplyPlan.first(load);
            boolean here = stores == null && load.work() == SupplyPlan.Work.CRAFT
                    && (SchematicSupply.onSite(tasks, p, load.item(), load.count()) != null || stationed(p, load.item()));
            // Nor from the top of a wall or out of a closed shaft. No walk leads anywhere from up there.
            if (!here && (firstDown(p, now) || outFirst(p, now))) return true;
            // The wood for the fire goes along to the rock. Later on those who have some may be out in the woods with it.
            if (stores == null && load.work() == SupplyPlan.Work.GATHER && !kindled) {
                kindled = true;
                if (fuelAlong(p, held, load, supply)) {
                    fetching = false;
                    sourcing = null;
                    return true;
                }
            }
            if (stores == null && load.work() == SupplyPlan.Work.GATHER && !axed && "axe".equals(LoadTools.kind(load.item()))) {
                axed = true;
                if (axeAlong(p, held, load, supply, now)) {
                    fetching = false;
                    sourcing = null;
                    return true;
                }
            }
            if (stores != null) {
                if (++outings <= 3 && leave(p, "cobblestone")) return true;
                outings = idle = 0;
                heading = null;
                child = stores;
                reason = "fetching blocks from the crew's house";
                return true;
            }
            if (!here && ++outings <= 3
                    && (load.work() == SupplyPlan.Work.CRAFT && borrow(p, load.item()) || leave(p, load.work() == SupplyPlan.Work.GATHER || load.count() == 0 ? "cobblestone" : "brick"))) return true;
            outings = idle = 0;
            heading = null;
            if (load.work() != SupplyPlan.Work.SMELT && elsewhere(this, load.item())) spares.order(load.item(), agent.alias(), now);
            child = new SiteErrand(tasks, agent, load, recipes, hearth, upper(), needs);
            owing = load.work() == SupplyPlan.Work.GATHER && supply.owed(load.item());
            reason = "a load of " + load.item();
            return true;
        }

        /**
         * This builder's share of the blocks that lie in a house of the crew and that nobody has or brings yet, in the order
         * in which the site needs them. A person fills the pack there instead of digging for the same blocks once more.
         */
        private HouseTrip stores(EntityPlayerMPFake p, int now) {
            var ready = lying(now);
            if (ready.isEmpty()) return null;
            var order = new LinkedHashMap<String, Integer>();
            for (int k = frontier, left = WINDOW; k < n && left > 0; k++) {
                int t = plan.order[k];
                if (done.get(t)) continue;
                left--;
                var target = plan.targets.get(t);
                if (ready.containsKey(target.item())) order.merge(target.item(), target.units(), Integer::sum);
            }
            int crew = 0;
            for (var m : members) {
                if (m.ended || m.body == null || relieved.contains(m.agent.alias())) continue;
                crew++;
                SchematicSupply.held(m.body).forEach((item, count) -> order.computeIfPresent(item, (id, open) -> open - count));
                if (m.child instanceof HouseTrip trip) order.replaceAll((item, open) -> open - trip.due(item));
            }
            var share = new LinkedHashMap<String, Integer>();
            int stacks = 0;
            for (var e : order.entrySet()) {
                int open = Math.min(e.getValue(), ready.get(e.getKey()));
                if (open <= 0 || stacks >= HouseTrip.LOAD) continue;
                int due = Math.min(open, Math.max(SupplyPlan.HANDFUL, Math.ceilDiv(open, Math.max(1, crew))));
                due = Math.min(due, 64 * (HouseTrip.LOAD - stacks));
                stacks += Math.ceilDiv(due, 64);
                share.put(e.getKey(), due);
            }
            return tasks.homes.fetch(agent, p, tasks, share, lots);
        }

        /** One tree for a pickaxe and for the house, or null when nobody finds one at the moment. */
        private SupplyPlan.Load tree(SupplyPlan supply, Map<String, Integer> pack, boolean bench, int now) {
            var wood = supply.tree(ToolWood.logs(pack, bench));
            return wood == null || shunned.getOrDefault(wood.item(), 0) > now || supplyRetry.getOrDefault(wood.item(), 0) > now
                    || empties.wait(wood.item(), now) > 0 ? null : wood;
        }

        /** Boards or logs of any kind for a pickaxe, from whoever has the most of them. Goes through the packs of the crew once. */
        private boolean toolWood(EntityPlayerMPFake p, Map<String, Integer> own, int least) {
            // With some more of it the pit makes a better one.
            int whole = ToolWood.kit(own);
            return whole > least && wood(p, whole) || wood(p, least);
        }

        private boolean wood(EntityPlayerMPFake p, int boards) { return wood(p, boards, (item, count) -> true); }

        private boolean wood(EntityPlayerMPFake p, int boards, java.util.function.BiPredicate<String, Integer> spares) {
            var kinds = new HashMap<String, Integer>();
            for (var m : members) if (m != this && !m.ended && m.body != null) for (var e : SchematicSupply.held(m.body).entrySet()) {
                int worth = e.getValue() * ToolWood.worth(e.getKey());
                if (worth >= boards && worth > 0 && spares.test(e.getKey(), Math.ceilDiv(boards, ToolWood.worth(e.getKey())))) kinds.merge(e.getKey(), worth, Math::max);
            }
            return kinds.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                    .limit(4).anyMatch(e -> ask(p, e.getKey(), Math.ceilDiv(boards, ToolWood.worth(e.getKey())), true));
        }

        /** Coal for so many pieces out of a pack on the site, or else boards or logs. */
        private boolean fuelFrom(EntityPlayerMPFake p, int pieces) {
            if (ask(p, "coal", Math.ceilDiv(pieces, SmeltPlan.LEAST))) return true;
            return wood(p, pieces, CrewStock.NEAR).stream().limit(8).anyMatch(e -> ask(p, e.getKey(), e.getValue(), true));
        }

        /** Fuel for what this one is about to fetch, from somebody close by. Never what the wall takes right now. */
        private boolean fuelAlong(EntityPlayerMPFake p, Map<String, Integer> held, SupplyPlan.Load load, SupplyPlan supply) {
            int pieces = SiteKiln.unlit(held, load.item(), load.count(), supply.burnt(load.item()));
            return pieces > 0 && (ask(p, "coal", Math.ceilDiv(pieces, SmeltPlan.LEAST))
                    || wood(p, pieces, CrewStock.YARD).stream().limit(8).filter(e -> supply.spares(e.getKey(), e.getValue())).anyMatch(e -> ask(p, e.getKey(), e.getValue(), true)));
        }

        /**
         * The packs on the site hold wood in plenty, and those who have it just cannot come at the moment. At a lodge of the 25th somebody
         * with 68 stones walked 900 ticks for eleven logs while the others had 270 boards. Asking again takes less, up to a limit.
         */
        private boolean stocked(SupplyPlan supply, int now) {
            if (supply.firewood() < SupplyPlan.PLENTY) return false;
            if (darkSince < 0) darkSince = now;
            return now - darkSince <= SupplyPlan.STOCKED;
        }

        /** Boards and logs that a mate within so many blocks can spare for the fire, each with what to ask for. */
        private List<Map.Entry<String, Integer>> wood(EntityPlayerMPFake p, int pieces, double reach) {
            var kinds = new HashMap<String, Integer>();
            for (var m : members) if (m != this && !m.ended && m.body != null && m.body.distanceTo(p) <= reach) {
                var pack = SchematicSupply.held(m.body);
                for (var item : pack.keySet()) if (item.endsWith("_planks") || CraftPlan.logFamily(item) != null) kinds.merge(item, SiteKiln.spare(pack, item), Math::max);
            }
            return SiteKiln.wood(kinds, pieces);
        }

        /**
         * Nobody has seen any of the cells that are still open, as after a restart. Then what they ask for may stand already, and
         * one of the crew goes to look before anybody leaves for more of it.
         * True when that takes care of this turn, also for those who wait for the one that looks.
         */
        private boolean glance(EntityPlayerMPFake p, int now) {
            if (now < nextGlance || pillarTop != null || !p.onGround()) return false;
            var dark = darkest(p.blockPosition(), now);
            if (dark == null) return false;
            release(job);
            job = null;
            reason = "looking whether the block at " + dark.toShortString() + " stands already";
            nextErrand = now + 20;
            if (members.stream().anyMatch(m -> !m.ended && m.job == null && m.child instanceof RoundWalk)) return true;
            Olympus.LOG.info("event=schematic_glance agent={} at={}", agent.alias(), dark.toShortString());
            glanced = dark;
            child = floorLook(dark);
            return true;
        }

        /** The nearest carriers only, two or three of them, and no more once there is something to lay. All others fill their packs. */
        private boolean calledFor(EntityPlayerMPFake p, SiteErrand errand) {
            if (!errand.out() || errand.called() || stats.gap() <= SupplyPlan.PATIENCE || errand.brought(p) < SupplyPlan.FEW) return false;
            int called = 0;
            for (var m : members) {
                if (m == this || m.ended || m.body == null || !(m.child instanceof SiteErrand other) || !other.out()) continue;
                if (other.called() && ++called >= Math.clamp(members.size() / 3, 1, 3)) return false;
                if (!other.called() && other.load().item().equals(errand.load().item()) && other.brought(m.body) >= SupplyPlan.FEW
                        && away(m.body.blockPosition()) < away(p.blockPosition())) return false;
            }
            return supply().calls(errand.load().item());
        }

        /** The wall stands still for the stones that somebody has in the pack down there, or it has not seen any yet. */
        private boolean stoneFor(EntityPlayerMPFake p, SiteErrand errand) {
            int brought = errand.brought(p);
            if (!errand.out() || errand.called() || !errand.load().item().equals("cobblestone") || brought < SupplyPlan.FEW) return false;
            boolean still = stats.gap() > STILL;
            return (still || !stoned) && SupplyPlan.enough(supply().lacks("cobblestone"), brought, still, !stoned);
        }

        /** This pack pays for blocks that can be laid now, more than the others here who have them will get to at once. */
        private boolean staysFor(Map<String, Integer> held, SupplyPlan supply, int now) {
            int mine = supply.layable(held), others = 0;
            if (mine == 0) return false;
            for (var m : members) if (m != this && !m.ended && m.body != null && !(m.child instanceof SiteErrand) && away(m.body.blockPosition()) <= CrewStock.YARD
                    && now - m.lastTurn <= CrewStock.QUIET && supply.layable(SchematicSupply.held(m.body)) > 0) others++;
            return mine > REACHED * others;
        }

        private void tables(Skill step) {
            if (step instanceof Workshop.BenchJob bench && bench.left() != null
                    && level.getBlockState(bench.left()).is(Blocks.CRAFTING_TABLE)) benched(bench.left());
            // Recorded before it was placed. A teammate may have struck the still empty cell off the list since.
            if (step instanceof SchematicSupply.Bench bench && level.getBlockState(bench.spot()).is(Blocks.CRAFTING_TABLE))
                benched(bench.spot());
        }

        private Outcome delivered(SiteErrand errand, Outcome outcome) {
            int now = level.getServer().getTickCount();
            String item = errand.load().item();
            Olympus.LOG.info("event=schematic_errand agent={} work={} item={} count={} quick={} brought={} ticks={} called={} result={} ended=\"{}\" detail=\"{}\"", agent.alias(),
                    errand.load().work(), item, errand.load().count(), errand.load().quick(), body == null ? 0 : errand.brought(body), errand.ticks(now),
                    errand.called(), outcome, errand.ended(), errand.detail());
            if (errand.load().work() == SupplyPlan.Work.GATHER) {
                pace.load(item, body == null ? 0 : errand.brought(body), errand.ticks(now));
                kindled = axed = false;
            }
            if (HouseEnvelope.log(item) && errand.worked()) felled = true;
            stoned |= item.equals("cobblestone") && body != null && errand.brought(body) > 0;
            if (errand.madePick()) kitUntil = now + ToolWood.HOLD;
            if (body != null && errand.worked() && holds(body, item)) spares.made(CrewGift.pair(body, item), now);
            else spares.over(item, agent.alias());
            if (outcome == Outcome.FAILED && errand.load().work() == SupplyPlan.Work.GATHER) shunned.put(item, now + 400);
            else if (errand.worked()) gained = now;
            else if (errand.load().work() == SupplyPlan.Work.CRAFT) {
                // From where it stands there is no way to a bench. Another one may stand better, but not this very moment.
                shunned.put(item, now + 400);
                benchless.put(item, now + 100);
            } else shunned.put(item, now + 100);
            reason = errand.detail();
            return Outcome.RUNNING;
        }

        private Outcome after(EntityPlayerMPFake p, Skill step, Outcome outcome) {
            if (step instanceof SiteErrand errand) return delivered(errand, outcome);
            if (step instanceof KilnClear || step instanceof PitLoad) { reason = step.detail(); return Outcome.RUNNING; }
            if (step instanceof SiteExit door) {
                passed(door, outcome);
                stances = null;
                attempts = 0;
                if (outcome == Outcome.FAILED) defer(p, 160, "cannot get through the door: " + door.detail());
                return Outcome.RUNNING;
            }
            if (step instanceof HouseTrip trip) {
                int now = level.getServer().getTickCount();
                Olympus.LOG.info("event=schematic_stores agent={} brought={} result={} detail=\"{}\"", agent.alias(), trip.moved(), outcome, trip.detail());
                lyingAt = -1;
                if (!trip.moved().isEmpty()) gained = now;
                // A box that a teammate has emptied a moment ago is nothing special. The second time in a row the site makes its own.
                trip.moved().keySet().forEach(strikes::remove);
                for (var item : trip.lacking()) if (!trip.moved().containsKey(item) && strikes.merge(item, 1, Integer::sum) >= 2) {
                    strikes.remove(item);
                    dry.put(item, now + 600);
                }
                reason = trip.detail();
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
            if (laidAhead && outcome == Outcome.SUCCESS && pending == null && p.blockPosition().equals(post)) {
                // At the place, with its first block laid before it got here. The others follow in their order.
                if (job != null) release(job);
                job = null;
                laidAhead = false;
                heading = null;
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
                    // Not that column again for a minute, whoever plans next.
                    if (pillar.blocked != null) {
                        int until = level.getServer().getTickCount();
                        if (refused.size() > 256) refused.values().removeIf(end -> end <= until);
                        refused.put(pillar.blocked, until + 1200);
                        if (SchematicBuild.this.yard != null) SchematicBuild.this.yard.changed(pillar.blocked.getX(), pillar.blocked.getY(), pillar.blocked.getZ());
                    }
                    if (job != null && pillar.blocked != null && boarding) {
                        // The way onto the roof is planned again, from another foot.
                        release(job);
                        job = null;
                        boarding = false;
                    // A teammate's block over the column says nothing about the next one. The same block, another way up.
                    } else if (job != null && pillar.blocked != null && ++attempts <= 4) {
                        stances = null;
                        columns = null;
                        cursor = columnCursor = 0;
                        triedHere = false;
                        pending = null;
                        aim = null;
                    } else if (job != null) defer(p, 200, "cannot climb for " + job.pos().toShortString() + ": " + pillar.detail());
                    return Outcome.RUNNING;
                }
                if (pillar.down) { pillarTop = pillarBase = null; descending = false; }
                else if (pillar.landing != null && available(p, pillar.landing)) {
                    child = new Hop(pillar.landing);
                    reason = "stepping onto the foundation";
                } else if (looking) { settle = 30; looking = false; }
                else if (boarding && job != null) {
                    // Its own blocks have changed the place, which lifted the ban set before the climb. Without this one
                    // a builder that finds nothing to lay up here climbs the same column for ever.
                    if (pillarTop != null) stations.poor(pillarTop, level.getServer().getTickCount());
                    release(job);
                    job = null;
                    settle = 10;
                }
                boarding = false;
                return Outcome.RUNNING;
            }
            if (job == null) {
                if (step instanceof RoundWalk && glanced != null) {
                    if (outcome == Outcome.FAILED) noView(agent, glanced, level.getServer().getTickCount());
                    else misses = 0;
                    glanced = null;
                }
                return Outcome.RUNNING;
            }
            if (step instanceof Survey) {
                // Plan the same block again with what has been seen, and from the new place.
                stances = null;
                columns = null;
                cursor = columnCursor = climbs = 0;
                triedHere = false;
                aim = null;
                return Outcome.RUNNING;
            }
            if (step instanceof RoundWalk) {
                if (outcome == Outcome.FAILED) {
                    defer(p, 40, "no view of floor at " + job.pos().toShortString());
                    enterFoundation(p);
                }
                return Outcome.RUNNING;
            }
            if (fetching) {
                fetching = false;
                if (outcome == Outcome.SUCCESS && sourcing != null) {
                    int now = level.getServer().getTickCount();
                    // A step that worked: planks for the bench, a load of sand, the block itself. A failed one changes nothing.
                    after.put(sourcing, now);
                    gained = now;
                    if (holds(p, sourcing)) served.put(sourcing, now);
                    if (step.skillName().equals("share")) nextAsk = now;
                }
                if (step.skillName().equals("share") && taking != null) {
                    if (taking.broke()) lose(taking.donor(), taking.item(), level.getServer().getTickCount());
                    else if (outcome == Outcome.SUCCESS) spares.moves(taking.pair());
                } else if (outcome == Outcome.FAILED && sourcing != null) spares.over(sourcing, agent.alias());
                report(p, step, outcome);
                if (!reclaim()) {
                    // Laid by somebody else. What it brought goes into another cell.
                    if (outcome == Outcome.FAILED && sourcing != null) shunned.merge(sourcing, level.getServer().getTickCount() + 1200, Math::max);
                    reason = step.detail();
                    job = null;
                    drop();
                    return outcome == Outcome.FAILED && (p.level() != level || away(p.blockPosition()) > 32) ? Outcome.FAILED : Outcome.RUNNING;
                }
                if (step instanceof QuartzTrip trip && outcome == Outcome.FAILED) {
                    reason = step.detail();
                    blocker = trip.item() + " · " + reason;
                    shunned.merge(sourcing, level.getServer().getTickCount() + 1200, Math::max);
                    // Share a fruitless survey. Another worker may still have portal supplies
                    // when the trip failed before departure, so only delay proven empty runs.
                    if (trip.surveyed() && p.level() == level)
                        supplyRetry.put(trip.item(), level.getServer().getTickCount() + 1200);
                    Olympus.LOG.info("event=schematic_quartz_failed agent={} reason={}", agent.alias(), reason);
                    drop();
                    return p.level() == level ? Outcome.RUNNING : Outcome.FAILED;
                }
                // A portable workbench left standing, for example after a failed craft, is the crew's to take down.
                tables(step);
                if (outcome == Outcome.FAILED && ++supplies % 5 == 1)
                    Olympus.LOG.info("event=schematic_supply_failed agent={} job={} step=\"{}\" tries={}", agent.alias(),
                            job.pos().toShortString(), step.detail(), supplies);
                // No earth beside the site. This builder stays there and takes up something that needs none.
                if (step instanceof EarthLoad) barren = outcome == Outcome.FAILED;
                if (step instanceof EarthLoad && outcome == Outcome.FAILED) {
                    // Somebody is asked first. Only then is it left to the others.
                    shunned.put("dirt", level.getServer().getTickCount() + 40);
                    noEarthUntil = level.getServer().getTickCount() + 600;
                    defer(p, 100, "no earth beside the site");
                    return Outcome.RUNNING;
                }
                // Three fruitless searches mean this worker's surroundings are bare. Teammates may hold
                // the inputs already, so hand the target back instead of wandering further.
                if (away(p.blockPosition()) > 16 && p.level() == level
                        && (step instanceof Procure || step instanceof RockFaces || step instanceof StoneTrip || step instanceof Gather)) {
                    // A remote mining or timber job may end far from its launch.
                    // Walk its cargo back before claiming further placements.
                    if (outcome == Outcome.FAILED && sourcing != null)
                        shunned.merge(sourcing, level.getServer().getTickCount() + 400, Math::max);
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
                        shunned.merge(sourcing, level.getServer().getTickCount() + 400, Math::max);
                        defer(p, 100, "no way out to fetch " + sourcing);
                        return Outcome.RUNNING;
                    }
                }
                scouted = outcome != Outcome.FAILED ? 0 : step instanceof MaterialTrip || step instanceof SlateTrip ? 3
                        : step instanceof Gather ? scouted + 1 : 0;
                if (scouted >= 3 && job.kind() == Kind.PLACE && sourcing != null) {
                    shunned.merge(sourcing, level.getServer().getTickCount() + 1200, Math::max);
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
                        if (!done.get(job.target())) openWindows.set(targetAt(job.pos()));
                        resting.clear(job.target());
                        parked.clear(job.target());
                        parkedUntil[job.target()] = 0;
                        Olympus.LOG.info("event=schematic_reglaze agent={} at={}",agent.alias(),job.pos().toShortString());
                    } else avoid.put(job.pos(), level.getServer().getTickCount() + 200);
                    drop();
                    return Outcome.RUNNING;
                }
                if (outcome == Outcome.SUCCESS) {
                    if (job.kind() == Kind.FILL || (job.kind() == Kind.REMOVE || job.kind() == Kind.CLEAR) && cut.position().equals(job.pos().above())) {
                        // Only the snow or the grass is gone. The job itself is still to be done.
                        again();
                        return Outcome.RUNNING;
                    }
                    if (job.kind() == Kind.SWEEP) indoorSnow.remove(job.pos());
                    if (job.kind() == Kind.CLEAR) {
                        nextStroke = level.getServer().getTickCount() + cut.rest();
                        spoil.cut(cut.broken(), job.pos());
                        stats.dug(p.getMainHandItem().is(ItemTags.SHOVELS));
                        if (cut.broken() != null) groundTime.dug(GroundTime.of(cut.broken()));
                    }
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
                        toolSince.remove(job.pos());
                        if (hiddenTops.uncovered(job.pos())) {
                            fixWait.remove(job.pos().above());
                            for (var m : members) m.avoid.remove(job.pos().above());
                        }
                        stir(job.pos());
                    }
                    claimedFix.remove(job.pos());
                    job = null;
                } else {
                    reason = step.detail();
                    // A view of the block can still miss under the actual crosshair.
                    // Move to another stance before spending the next break attempt.
                    failedCutFrom = p.blockPosition().immutable();
                    if (++attempts > 3) {
                        if (job.kind() == Kind.CLEAR && !timber.contains(job.pos()) || job.kind() == Kind.REMOVE) {
                            blocker = "cannot clear " + job.pos().toShortString() + ": " + step.detail();
                            if (TreeRest.grown(level.getBlockState(job.pos()))) avoid.put(job.pos(), level.getServer().getTickCount() + 1200);
                            claimedFix.remove(job.pos());
                            // A temporary block stays on the list until it is really broken. Someone may be standing on it.
                            if (job.kind() == Kind.REMOVE) postponeRemoval(job.pos(), 400);
                            else {
                                // Nor is the site clear before what stood in its way is gone.
                                avoid.put(job.pos(), level.getServer().getTickCount() + 400);
                                clearLater(job.pos(), step.detail());
                            }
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
            if (outcome == Outcome.FAILED && heading != null && !changed && step instanceof Follow follow && follow.shortcut) {
                // Somebody in the way, or a footing the yard misjudged. The navigator looks for itself.
                var walk = new Hop(heading);
                walk.rest = follow.rest;
                child = walk;
                return Outcome.RUNNING;
            }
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
                if (route.size() <= 1 && (handOver(p, heading) || lookOutside(p, level.getServer().getTickCount()))) return Outcome.RUNNING;
            }
            if (outcome == Outcome.FAILED) {
                if (heading != null) unreachable.put(heading, level.getServer().getTickCount() + (changed ? 20 : frontier >= n || few() ? 200 : 1200));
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
            // Whoever comes to rest in the cell can click meanwhile.
            settle = outcome == Outcome.SUCCESS && (step instanceof Hop hop && hop.rest > 0 || step instanceof Follow follow && follow.rest > 0) ? 0 : 2;
            return Outcome.RUNNING;
        }

        /** The walk is over as soon as the body will come to rest so near the middle of the cell. */
        private static void rest(Skill walk, double near) {
            if (walk instanceof Hop hop) hop.rest = near;
            else if (walk instanceof Follow follow) follow.rest = near;
        }

        /** One of the last blocks, and somebody without work is clearly nearer: that one gets the first look at it. One
         * distance for each of the crew and no search for a way, see {@link NearestHand}. */
        private boolean leavesToNearest(EntityPlayerMPFake p, int now) {
            if (job.kind() != Kind.PLACE || !few() || !lastHands.may(job.target(), now)) return false;
            var pos = job.pos();
            var item = plan.targets.get(job.target()).item();
            double[] far = new double[members.size()];
            for (int i = 0; i < far.length; i++) far[i] = members.get(i) == this ? Double.NaN : members.get(i).blocksTo(pos, job.target(), item, now);
            int who = NearestHand.of(pillarTop != null && inReach(p, pos) ? NearestHand.IN_REACH : blocks(p, pos, now), far);
            if (who < 0) return false;
            Olympus.LOG.info("event=schematic_left agent={} to={} at={} blocks={} instead={}", agent.alias(), members.get(who).agent.alias(),
                    pos.toShortString(), NearestHand.shown(far[who]), NearestHand.shown(blocks(p, pos, now)));
            lastHands.leave(job.target(), members.get(who), now);
            // The block stays marked as taken, only the place to stand is given up.
            stations.leave(members.indexOf(this), section);
            section = new int[0];
            job = null;
            directAim = null;
            directColumn = null;
            directBlock = null;
            return true;
        }

        /** How far this builder has to go for a block that a mate has found, or NaN if it is not for this one. */
        private double blocksTo(BlockPos pos, int t, String item, int now) {
            if (body == null || ended || !body.isAlive() || relieved.contains(agent.alias()) || avoids(pos, now) || missedTargets.containsKey(t)
                    || carried(body, SchematicSupply.held(body), item) == null) return Double.NaN;
            if (pillarTop != null) return !descending && !fetching && inReach(body, pos) ? NearestHand.IN_REACH : Double.NaN;
            // Has looked since the last block was laid, and found no place for this one.
            return idle() && child == null && nowhere != confirmed ? blocks(body, pos, now) : Double.NaN;
        }

        /** On foot as far as the last look round has shown it from here, or else straight. NaN if no way leads there. */
        private double blocks(EntityPlayerMPFake p, BlockPos pos, int now) {
            double straight = Math.sqrt(pos.distSqr(p.blockPosition()));
            var here = reach == null || now >= reachUntil ? null : reach.to(p.getBlockX(), p.getBlockY(), p.getBlockZ());
            if (here == null || here.ticks() > 0) return straight;
            double way = reach.blocks(pos.getX(), pos.getZ());
            return Double.isNaN(way) ? reach.whole() ? Double.NaN : straight : Math.max(way, straight);
        }

        private static boolean inReach(EntityPlayerMPFake p, BlockPos pos) {
            return p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) < SchematicPlace.REACH * SchematicPlace.REACH;
        }

        /** Shut in, and the block to take down is outside. A mate without work who knows a way there gets it at once. Alone
         * this builder would first look out of every window. At most two routes, and only after a walk has failed. */
        private boolean handOver(EntityPlayerMPFake p, BlockPos feet) {
            if (job.kind() != Kind.REMOVE && job.kind() != Kind.CLEAR || pillarTop != null) return false;
            var pos = job.pos();
            int now = level.getServer().getTickCount();
            if (members.stream().filter(m -> m != this && m.idle() && !m.avoids(pos, now))
                    .sorted(Comparator.comparingDouble(m -> m.body.distanceToSqr(Vec3.atCenterOf(pos)))).limit(2)
                    .noneMatch(m -> m.body.blockPosition().equals(feet) || route(m.body, feet, ROUTE_EXPANSIONS).size() > 1)) return false;
            pass(pos, 400);
            return true;
        }

        /** Under way for the tool for a temporary block that is gone by now. */
        private boolean takenDown() {
            return lent && fetching && job != null && job.kind() == Kind.REMOVE && !outstanding.contains(job.pos()) && !scaffold.contains(job.pos());
        }

        /** Under way for a block of the plan. */
        private boolean forBlock() { return fetching && job != null && job.kind() == Kind.PLACE; }

        private double distance(EntityPlayerMPFake p) { return p.level() == level ? away(p.blockPosition()) : Double.POSITIVE_INFINITY; }

        /** Far out for a block that stands by now. No reason for the others to wait with the scaffold, also while the way back takes long. */
        private boolean outForNothing() { return body != null && TripCall.of(frontier >= n, forBlock(), () -> true, distance(body)) == TripCall.LEAVE; }

        /** What this one is at, in a word. */
        private String doing() {
            return body == null || ended ? "gone" : fetching ? "fetch" : child != null ? child.skillName() : job != null ? "at_" + job.kind().name().toLowerCase(java.util.Locale.ROOT)
                    : pillarTop != null ? "on_pillar" : section.length > 0 ? "section" : "idle";
        }

        private boolean idle() {
            return job == null && !ended && pillarTop == null && body != null && body.isAlive() && body.onGround()
                    && !relieved.contains(agent.alias());
        }

        /** Give this block back for a mate to take, and keep off it so long. */
        private void pass(BlockPos pos, int ticks) {
            Olympus.LOG.info("event=schematic_passed agent={} at={}", agent.alias(), pos.toShortString());
            avoid.put(pos, level.getServer().getTickCount() + ticks);
            release(job);
            job = null;
            heading = null;
            reason = "leaving a block to somebody nearer";
        }

        private void postponeRemoval(BlockPos pos, int ticks) {
            int now = level.getServer().getTickCount();
            // Keep the failed worker away, but let a teammate approach from the other side.
            // With the house done nothing else is left to do, and all of them may have failed at a way that is open now.
            if (members.size() > 1) avoid.put(pos, now + (openWork == 0 || few() ? 160 : 1200));
            fixWait.put(pos, now + (members.size() > 1 ? Math.min(ticks, 20) : ticks));
        }

        /** A porch roof or the top of a wall with a deep fall beside it: walking up and down there is no new place. */
        private boolean ledge(EntityPlayerMPFake p, BlockPos before) {
            return before != null && p.onGround() && p.getBlockY() >= origin.getY() + 2 && pits.ledge(p, RIM).contains(before);
        }

        /** Ticks in a row without work and without a step, after which a builder looks whether it is shut in. */
        private static final int WAITED = 40;

        /**
         * Nobody lays a floor under ground. Which rule keeps this builder from digging it out instead? For the log only: ten cells looked
         * up, those that somebody of the crew has seen, and one line in a hundred ticks.
         */
        private void floorGivenUp(EntityPlayerMPFake p, String reason) {
            int now = level.getServer().getTickCount();
            BlockPos top = null;
            boolean dark = false;
            for (int up = 0; up < 10; up++) {
                var at = job.pos().above(up);
                if (!sight.known(at)) {
                    dark |= up < 3;
                    continue;
                }
                var state = level.getBlockState(at);
                if (state.is(BlockTags.BASE_STONE_OVERWORLD) || GroundTime.of(state) != GroundTime.Stuff.PLANT
                        && SiteGround.natural(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath())) top = at;
            }
            var why = new ArrayList<String>();
            if (top == null) why.add(dark ? "unseen" : "bare");
            else {
                if (claimedFix.contains(top)) why.add("claimed");
                else if (!obstructions.contains(top)) why.add("unlisted");
                if (top.getY() < groundCut(now).lowest()) why.add("layer");
                // Not avoids(), which starts the turn for a tool.
                if (avoid.getOrDefault(top, 0) > now) why.add("avoided");
                if (lacksTool(p, top)) why.add("tool");
                if (pillarTop != null) why.add("pillar");
                if (hauls(this, p, now)) why.add("enough");
                if (why.isEmpty()) why.add("open");
            }
            groundTime.floorGivenUp(why.getFirst());
            buriedUnder = top;
            buriedJob = job;
            if (now < nextBuried) return;
            nextBuried = now + 100;
            Olympus.LOG.info("event=schematic_floor_given_up agent={} from={} at={} ground={} why={} {} reason=\"{}\"", agent.alias(), p.blockPosition().toShortString(),
                    job.pos().toShortString(), top == null ? "-" : top.toShortString(), why, diggers(now), reason);
        }

        private static final String NO_WAY = "no way up to ", TAKEN = "somebody stands at the foot of the climb",
                NO_FOOT = "no way to the foot of the climb";

        private void defer(EntityPlayerMPFake p, int ticks, String why) {
            if (job == null) return;
            gaveUp = true;
            int refused = stats.deferred(job.pos(), why);
            if (RefusedCell.told(refused)) Olympus.LOG.info("event=schematic_cell_refused at={} times={} kind={} agent={} from={} {} reason=\"{}\"",
                    job.pos().toShortString(), refused, job.kind(), agent.alias(), p.blockPosition().toShortString(),
                    RefusedCell.look(job.pos(), sight::known, level::getBlockState), why);
            var here = p.blockPosition();
            if (!here.equals(stuckAt)) {
                if (!ledge(p, stuckAt)) stuckDefers = peeks = 0;
                stuckAt = here.immutable();
            }
            stuckDefers++;
            fruitless++;
            if (job.kind() == Kind.PLACE && plan.targets.get(job.target()).y() == 0 && !obstructions.isEmpty()) floorGivenUp(p, why);
            if (job.kind() == Kind.PLACE) {
                missed(job.target());
                missedTargets.merge(job.target(), 1, Integer::sum);
                if (mend == null && tries[job.target()] >= 4 && sealedWindows.size() < 16
                        && why.startsWith("no reachable click") && job.want() != null
                        && (job.item().endsWith("_log") || job.item().endsWith("_stem"))
                        && job.want().getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y
                        && finished(job.pos().above())) {
                    int glass = targetAt(job.pos().below());
                    if (glass >= 0 && done.get(glass) && plan.targets.get(glass).item().equals("glass")
                            && (paidHere.get(glass) || restoredGlass.get(glass))) sealedWindows.add(job.pos().below());
                }
                leftSince.remove(job.target());
                // A failed approach from the upstairs room says nothing
                // about the same click from another worker's roof pillar.
                // The search looked at every footing around the cell, so without a click there the next one finds nothing, either.
                boolean rest = why.startsWith("no reachable click") && ticks >= 200;
                if (rest) {
                    ticks = NearbyWork.pause(tries[job.target()]);
                    resting.set(job.target());
                }
                untried.set(job.target(), rest && Arrays.stream(section).noneMatch(t -> t == job.target()));
                // A body in the cell is in the way of everybody.
                // With hardly anything else to do the next one tries at once: he comes from another side.
                boolean few = few(), alternate = (few || !rest) && !why.startsWith(ROOM) && members.size() > 1 && (few || tries[job.target()] >= 2 || why.startsWith(NO_WAY)) && ticks >= 200
                        && members.stream().anyMatch(m -> m != this && m.body != null && !m.ended
                        && !relieved.contains(m.agent.alias()) && m.body.isAlive() && carriesForPlacement(m.body, job.item()));
                if (alternate) avoid.put(job.pos(), level.getServer().getTickCount() + LastBlocks.rest(ticks, few));
                park(job.target(), alternate ? 20 : LastBlocks.rest(ticks, few), why);
            } else {
                claimedFix.remove(job.pos());
                boolean steps = job.kind() == Kind.TEMP && job.target() < 0 && job.temp() < 0;
                if (job.temp() >= 0) {
                    // Something stands there already, such as rising ground. That is face enough, and not ours to take down.
                    if (closest == ClickStats.Miss.TAKEN) tempPlaced.set(job.temp());
                    // Otherwise the whole crew would come back to this one support for ever.
                    else {
                        missed(job.target());
                        park(job.target(), LastBlocks.rest(why.startsWith("no reachable click") ? NearbyWork.pause(tries[job.target()]) : ticks, few()), why);
                    }
                }
                // A face we never managed to place used no material. Preserve the support
                // budget and try a different side once the room or upper floor opens.
                if (job.kind() == Kind.TEMP && job.temp() < 0 && helperOf.remove(job.pos(), job.target()))
                    helpers[job.target()]--;
                if (job.kind() == Kind.REMOVE) {
                    // Somebody at the foot of the climb goes away again. No way there at all is another matter.
                    if (afield(job.pos()) && why.startsWith("cannot reach") && !why.endsWith(TAKEN) && field.missed(job.pos())) leaveInField(job.pos());
                    else postponeRemoval(job.pos(), ticks);
                } else if (members.size() > 1 || TreeRest.grown(level.getBlockState(job.pos())))
                    avoid.put(job.pos(), level.getServer().getTickCount() + (job.kind() == Kind.FILL || steps ? 200 : frontier >= n || few() ? 160 : 1200));
                // Alone, too, there is other work while one block is out of reach.
                else if (job.kind() == Kind.CLEAR) avoid.put(job.pos(), level.getServer().getTickCount() + 200);
                if (job.kind() == Kind.CLEAR) {
                    groundTime.gaveUp(job.pos().equals(groundAt) ? groundTicks : 0);
                    // One limb nobody can get at must not keep the crew. It is not in the way of the plan.
                    if (limbs.getOrDefault(job.pos(), Integer.MAX_VALUE) <= level.getServer().getTickCount()) leaveLimb(p, job.pos(), why);
                    else clearLater(job.pos(), why);
                }
                if (job.kind() == Kind.FILL) {
                    // One hole nobody can close must not hold up the house. The floor above spans it.
                    fillTries.merge(job.pos(), FoundationWork.miss(job.pos().getX() - here.getX(), job.pos().getY() - here.getY(),
                            job.pos().getZ() - here.getZ()), Integer::sum);
                    if (!given(job.pos())) fills.addLast(job.pos());
                    else {
                        footing.remove(job.pos());
                        Olympus.LOG.info("event=schematic_fill_skipped at={} reason=\"{}\"", job.pos().toShortString(), why);
                    }
                }
                // While the house still waits for a block, the line about it names that one and not a step in the yard.
                if (openWork == 0 || blocker == null) blocker = why;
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

        /** Where this builder can get to, from its last look round, and until when that counts. */
        private SiteWays reach;
        private int reachUntil;

        /** Up on a roof, on a ledge or in a corner with no way to this block, it is for the others. A builder that takes it keeps
         * it from them and can only give it back in the end, and then the cell rests for everybody. With no work it looks for
         * a way out instead. */
        private boolean cutOff(BlockPos pos, BlockPos here, int now) {
            if (reach == null || now >= reachUntil || !reach.whole() || pillarTop != null || reach.to(here.getX(), here.getY(), here.getZ()) == null) return false;
            return reach.places() <= LEDGE && members.stream().anyMatch(m -> m != this && !m.ended && (m.reach == null || m.reach.places() > LEDGE))
                    || !reach.near(pos.getX(), pos.getY(), pos.getZ());
        }

        /**
         * No good place to stand was found for this block a moment ago, with all that this builder carries. While teammates
         * still find some, it is left to them: a stair on the far eaves is not laid from the ridge, and every try in vain lets
         * the block rest for everybody. A crew that finds no place any more goes back to trying one block after the other.
         */
        private boolean patient(int now) {
            return nowhere == confirmed && now - stations.found() < Math.min(100, 20 * (members.size() - 1));
        }

        private long adoptedColumn = Long.MIN_VALUE;
        private int adoptAgain;

        /** Up on a pillar of the crew's that nobody counts as his any more, after a walk back that failed for example. Whoever
         * stands on it takes it down. Otherwise it stays, and the last door waits for it. The same column once in 200 ticks:
         * one that cannot be cut now can't be cut in the next tick either. */
        private void adopt(EntityPlayerMPFake p) {
            var here = p.blockPosition();
            int now = level.getServer().getTickCount();
            long column = BlockPos.asLong(here.getX(), 0, here.getZ());
            if (pillarTop != null || descending || !p.onGround() || !scaffold.contains(here.below()) || claimedFix.contains(here.below())
                    || column == adoptedColumn && now < adoptAgain || members.stream().anyMatch(m -> m != this
                    && m.pillarTop != null && m.pillarTop.getX() == here.getX() && m.pillarTop.getZ() == here.getZ())) return;
            adoptedColumn = column;
            adoptAgain = now + 200;
            pillarTop = here;
            pillarBase = pillarFoot(here);
            returns = 0;
        }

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
            boolean steep = Math.abs(feet.getY() - p.getBlockY()) > 1;
            // Around a corner of the house the navigator thinks for a second or more, three cells a tick. The yard is known.
            if (!steep && p.onGround() && !YardStride.open(ground(), cell(feet), p.getX(), p.getY(), p.getZ())) {
                var path = route(p, feet, CORNER_EXPANSIONS);
                if (SchematicRoute.safeDescent(path) && !pitted(path)) {
                    var follow = new Follow(path);
                    follow.shortcut = true;
                    return follow;
                }
            }
            if (steep && p.onGround()) {
                var path = route(p, feet, ROUTE_EXPANSIONS);
                // On top of a wall with a shaft behind it, the last-resort drop on the open side is better than the shaft.
                if (path.size() > 1 && (feet.getY() > p.getY() || SchematicRoute.safeDescent(path)
                        || p.getHealth() >= 12 && shaftBeside(p) && !pitted(path)))
                    return new Follow(path);
                // Nobody has seen the ground out there yet. The walker would take the only lower place it sees, the shaft.
                boolean stranded = feet.getY() < p.getY() && path.size() <= 1 && leftUp(p);
                if (stranded && shaftNear(p))
                    return leap(p, leapt) instanceof ShelfDescent leap && p.getBlockY() - leap.landing().getY() <= 5 ? leap : new NoWay();
                // A long walk would go to and fro up here for good.
                if (stranded && feet.distSqr(p.blockPosition()) > 16 * 16) {
                    int now = level.getServer().getTickCount();
                    var off = now < retryDrop ? null : offRoof(p, now);
                    return off == null ? new NoWay() : off;
                }
            }
            if (feet.distSqr(p.blockPosition()) > 16 * 16) return new Walk(feet, 0.22).surfaceTrip(p.blockPosition()).nearing(200);
            return new Hop(feet);
        }

        private boolean pitted(List<SchematicRoute.Step> path) {
            int now = level.getServer().getTickCount();
            return path.stream().anyMatch(at -> pits.pit(new BlockPos(at.feet().x(), at.feet().y(), at.feet().z()), now));
        }

        private boolean shaftBeside(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            // Its own column stands in the shaft.
            return shaftBeside(p.blockPosition(), now) || scaffold.contains(p.blockPosition().below()) && pits.pit(pillarFoot(p.blockPosition()), now);
        }

        private boolean shaftBeside(BlockPos feet, int now) {
            for (var side : Direction.Plane.HORIZONTAL) for (int down = 1; down <= 4; down++) {
                var foot = feet.relative(side).below(down);
                if (!passable(foot)) break;
                if (passable(foot.below())) continue;
                if (pits.pit(foot, now)) return true;
                break;
            }
            return false;
        }

        /** The same for the whole top of the wall, as far as this builder can walk along it. */
        private boolean shaftNear(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            return shaftBeside(p) || pits.ledge(p, RIM).stream().anyMatch(at -> shaftBeside(at, now));
        }

        private BlockPos pillarFoot(BlockPos feet) {
            while (scaffold.contains(feet.below())) feet = feet.below();
            return feet;
        }

        /** A temporary face within reach whose block stands goes at once, and its own cell is open again for whoever stands
         * here. Later the eaves close round it, and somebody has to climb up once more for a single block of earth. One look at
         * each face of the site, of which there are hardly ever more than ten. */
        private Job unface(EntityPlayerMPFake p, int now) {
            if (helperOf.isEmpty() || !p.onGround()) return null;
            for (var face : helperOf.entrySet()) {
                var pos = face.getKey();
                if (!done.get(face.getValue()) || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now || avoids(pos, now)
                        || !atHand(p, pos) || standsOn(p, pos) != null) continue;
                claimedFix.add(pos);
                return new Job(Kind.REMOVE, -1, -1, pos, null, null);
            }
            return null;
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
            var held = loose(p, SchematicSupply.held(p), now);
            try {
                var planned = next(p, held, now, budget);
                if (planned != null) return planned;
                // The global order may not include this side of a large plot for
                // hundreds of cells. Look locally even outside its current window.
                var cell = new BlockPos.MutableBlockPos();
                for (var offset : NEAREST.get(eyeHeight)) {
                    if (budget[0] <= 0) break;
                    cell.setWithOffset(feet, offset);
                    int t = targetAt(cell);
                    if (t < 0 || done.get(t) || busy.get(t) || !sight.known(cell)) continue;
                    var target = plan.targets.get(t);
                    if (target.mode() != Mode.PLACE || !held.containsKey(target.item()) || !ready(t, now)
                            || avoid.getOrDefault(cell, 0) > now || !at(target).equals(cell)
                            || p.getBoundingBox().intersects(new AABB(cell))) continue;
                    if (!p.isWithinBlockInteractionRange(cell, 0) || !level.getBlockState(cell).canBeReplaced() || Place.occupied(p, cell)) continue;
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
                return null;
            } finally {
                searchLeft -= start - Math.max(0, budget[0]);
            }
        }

        /**
         * The feet are on the way and the hand is free: one block that comes into reach goes in, from the middle of a step or of
         * a jump up a pillar. One click in two ticks as always, and no more than {@link WorkInPassing#RAYS} rays.
         */
        private boolean passing(EntityPlayerMPFake p, int now) {
            if (cleanup || !scannedAll || frontier >= n || fetching || looking || p.level() != level || !hand.ready(now)
                    || away(p.blockPosition()) > 5 || !Follow.healthy(p)) return false;
            java.util.function.Predicate<BlockPos> way;
            if (child instanceof Follow follow) way = cell -> follow.crosses(p, cell);
            else if (child instanceof Hop hop) way = cell -> hop.crosses(p, cell);
            else if (child instanceof SchematicPillar pillar && pillar.idleHand())
                way = cell -> cell.getX() == pillar.top.getX() && cell.getZ() == pillar.top.getZ() && cell.getY() >= pillar.base.getY();
            else return false;
            int[] budget = {take(WorkInPassing.RAYS)};
            if (passedBy.size() > 256) passedBy.values().removeIf(until -> until <= now);
            try {
                var held = loose(p, SchematicSupply.held(p), now);
                if (job != null && job.kind() == Kind.PLACE && inPassing(p, held, job.target(), way, true, budget, now)) return true;
                for (int t : section) {
                    if (budget[0] <= 0) return false;
                    if (inPassing(p, held, t, way, true, budget, now)) return true;
                }
                int eyeHeight = Math.clamp(BlockPos.containing(p.getEyePosition()).getY() - p.getBlockY(), 0, 2);
                var cell = new BlockPos.MutableBlockPos();
                for (var offset : NEAREST.get(eyeHeight)) {
                    if (budget[0] <= 0 || offset.distSqr(BlockPos.ZERO) > 36) break;
                    cell.setWithOffset(p.blockPosition(), offset);
                    int t = targetAt(cell);
                    if (t >= 0 && inPassing(p, held, t, way, false, budget, now)) return true;
                }
                return false;
            } finally {
                searchLeft += Math.max(0, budget[0]);
            }
        }

        private boolean inPassing(EntityPlayerMPFake p, Map<String, Integer> held, int t, java.util.function.Predicate<BlockPos> way,
                                  boolean planned, int[] budget, int now) {
            var target = plan.targets.get(t);
            var pos = at(target);
            boolean own = job != null && job.kind() == Kind.PLACE && job.target() == t;
            if (done.get(t) || busy.get(t) && !own || target.mode() != Mode.PLACE || !sight.known(pos)
                    || !p.isWithinBlockInteractionRange(pos, 0) || passedBy.getOrDefault(t, 0) > now) return false;
            var item = carried(p, held, target.item());
            int slot = item == null ? -1 : slot(p, item);
            if (slot < 0 || !planned && stations.others(members.indexOf(this), t, now) || avoid.getOrDefault(pos, 0) > now) return false;
            if (own) busy.clear(t);
            boolean open = ready(t, now, planned) && (beneath[t] < 0 || done.get(beneath[t]));
            if (own) busy.set(t);
            var state = level.getBlockState(pos);
            if (!open || !floatsNot(t) || !state.canBeReplaced() || drifted(target, pos) || way.test(pos) || p.getBoundingBox().intersects(new AABB(pos))
                    || Place.occupied(p, pos)) return false;
            if (target.y() == 0 && plan.grounded && state.isAir()) {
                if (!sight.known(pos.below())) return false;
                foundation(pos);
                if (footing.contains(pos.below())) return false;
            }
            var want = item.equals(target.item()) ? want(target) : SchematicPlan.bark(plan.state(target), item);
            float course = p.getYRot(), tilt = p.getXRot();
            var hit = SchematicPlace.passing(p, pos, want, p.getInventory().getItem(slot), budget);
            if (hit == null || shutsIn(p, pos, want) != null || walls(pos, t) || !tasks.claims().acquire(p, pos, this)) {
                passedBy.put(t, now + WorkInPassing.AGAIN);
                return false;
            }
            try {
                var result = SchematicPlace.click(p, pos, want, slot, hit);
                eyes.turned(p, course, tilt, now);
                if (result != SchematicPlace.Click.MISSED) hand.clicked(now);
                if (result != SchematicPlace.Click.PLACED) {
                    // Whatever has become of it is for a builder who stands before it.
                    passedBy.put(t, now + 40);
                    return result != SchematicPlace.Click.MISSED;
                }
                placements++;
                stats.passed();
                paidHere.set(t);
                sight.learn(pos);
                tasks.storage().laid(p, pos, StudioDesigns.title(plan.name));
                if (complete(target, level.getBlockState(pos))) {
                    markDone(t);
                    served.put(target.item(), now);
                    spares.moves(CrewGift.pair(p, target.item()));
                    after.remove(target.item());
                    stuckDefers = fruitless = 0;
                }
                return true;
            } finally {
                tasks.claims().release(this);
            }
        }

        /** Whether a block here takes the last way to click from an open one beside it. Out of its turn nobody lays that. */
        private boolean walls(BlockPos pos, int t) {
            for (var side : Direction.values()) {
                int beside = targetAt(pos.relative(side));
                if (beside >= 0 && beside != t && !done.get(beside) && shutIn(pos.relative(side), pos)) return true;
            }
            return false;
        }

        /** The block of the present job was laid on the way. On to the next one of the same place, or nothing is left to go there for. */
        private boolean passedOut(EntityPlayerMPFake p) {
            if (job == null || job.kind() != Kind.PLACE || !done.get(job.target())) return false;
            boolean station = boarding || post != null && (post.equals(heading) || pending != null && post.equals(pending[1]) || post.equals(pillarTop));
            int now = level.getServer().getTickCount();
            if (station) for (int t : section) {
                var target = plan.targets.get(t);
                if (done.get(t) || busy.get(t) || missing[t] > 0) continue;
                var item = carried(p, SchematicSupply.held(p), target.item());
                if (item == null || !ready(t, now, true)) continue;
                busy.set(t);
                job = new Job(Kind.PLACE, t, -1, at(target), item.equals(target.item()) ? want(target) : SchematicPlan.bark(plan.state(target), item), item);
                aim = null;
                laidAhead = true;
                return false;
            }
            // Not in the middle of a jump.
            if (!p.onGround()) return false;
            child.stop(p);
            eyes.done();
            if (child instanceof SchematicPillar) {
                if (scaffold.contains(p.blockPosition().below())) pillarTop = p.blockPosition();
                else pillarTop = pillarBase = null;
            }
            child = null;
            job = null;
            aim = null;
            heading = null;
            pending = null;
            laidAhead = false;
            return true;
        }

        /** The next block from where this builder stands, in the order worked out for this place. */
        private Job next(EntityPlayerMPFake p, Map<String, Integer> held, int now, int[] budget) {
            if (post == null || !post.equals(p.blockPosition())) return null;
            // A cell that gave no click comes last from now on, or it would eat up the search before every other block.
            for (boolean again : new boolean[]{false, true}) {
                if (again && (missedHere.isEmpty() || missedProgress == confirmed)) return null;
                for (int t : section) {
                    // Put off for a mate underneath, say. Asked for again in the next tick it would hold up every block after it.
                    if (missedHere.contains(t) != again || done.get(t) || busy.get(t) || avoid.getOrDefault(at(plan.targets.get(t)), 0) > now
                            || !ready(t, now, true) || !floatsNot(t)) continue;
                    if (budget[0] <= 0) return null;
                    var found = lay(p, held, t, post, budget);
                    if (found != null) return found;
                    missedHere.add(t);
                    missedProgress = confirmed;
                }
            }
            return null;
        }

        /** Something stands beside this cell that a click could hit. */
        private boolean floatsNot(int t) {
            var pos = at(plan.targets.get(t));
            int sides = entrySides[plan.targets.get(t).entry()];
            for (var side : Direction.values()) if ((sides >> side.ordinal() & 1) != 0) {
                var beside = pos.relative(side);
                if (sight.known(beside) && !scaffold.contains(beside) && !level.getBlockState(beside).canBeReplaced()) return true;
            }
            return false;
        }

        private Job lay(EntityPlayerMPFake p, Map<String, Integer> held, int t, BlockPos feet, int[] budget) {
            var target = plan.targets.get(t);
            var item = carried(p, held, target.item());
            int slot = item == null ? -1 : slot(p, item);
            if (slot < 0) return null;
            var pos = at(target);
            var want = item.equals(target.item()) ? want(target) : SchematicPlan.bark(plan.state(target), item);
            // The next course appears only when the eye rises over the one before. Look there on purpose, not by chance.
            if (!sight.known(pos)) {
                budget[0] -= 4;
                if (!sight.peek(p, pos)) return null;
            }
            if (!level.getBlockState(pos).canBeReplaced() || Place.occupied(p, pos)) return null;
            var hit = SchematicPlace.plan(p, feet, pos, want, p.getInventory().getItem(slot), budget);
            if (hit == null) return null;
            busy.set(t);
            directAim = hit;
            return new Job(Kind.PLACE, t, -1, pos, want, item);
        }

        /** Choose where to stand next and the first block to lay there, see {@link StationPlan}. Null leaves the choice to
         * the search for a single block: a planned temporary face, material to fetch, a corner no plan explains. */
        private Job station(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            comeDown = waitTurn = boarding = false;
            if (!p.onGround() || frontier >= n || away(p.blockPosition()) > MARGIN + 2) return null;
            if (nowhere == confirmed && now < retryStation) { comeDown = pillarTop != null; return null; }
            if (!stations.turn(now)) { waitTurn = true; return null; }
            long began = System.nanoTime();
            try {
                return place(p, held, now);
            } finally {
                stats.searched(System.nanoTime() - began);
            }
        }

        private Job place(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            var end = SiteIdle.End.SHUT;
            int who = members.indexOf(this);
            var here = p.blockPosition();
            adopt(p);
            // The sweep of the surroundings never goes straight up. Without a look overhead a pillar ends for no reason.
            if (pillarTop != null) for (int rise = 2; rise <= 4 && sight.peek(p, here.above(rise)); rise++) { }
            stations.leave(who, section);
            section = new int[0];
            missedHere.clear();
            boolean own = pillarTop != null && pillarBase != null, up = own && here.equals(pillarTop);
            boolean spent = here.equals(checkedFeet) && checkedProgress == confirmed && now < retryDirect;
            int top = Math.min(origin.getY() + topRow(now), origin.getY() + plan.height() - 1);
            int spare = 0;
            for (int height = 12; height > 0 && spare == 0; height--) if (scaffoldFor(p, held, height) != null) spare = height;
            var body = new StationPlan.Body(here.getX(), here.getY(), here.getZ(), spent);
            var min = cell(origin.offset(-MARGIN, -3, -MARGIN));
            var max = cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1));
            var memo = yard(now);
            var ground = memo.over(ground());
            var ways = own ? SiteWays.perched(ground, cell(here), p.getY(), cell(pillarBase), cell(pillarTop), spare, min, max)
                    : SiteWays.walking(ground, house(memo), cell(here), p.getY(), spare, min, max);
            reach = ways;
            reachUntil = now + 200;
            for (boolean free : new boolean[]{false, true}) {
                var site = view(this, p, held, ways, now, free);
                var middle = nearestOpen(site, here);
                if (middle == null) continue;
                // The present surroundings first. With nothing open there it is the nearest open block that counts.
                if (middle.distManhattan(here) < 9) middle = here;
                int[] lo = {Math.max(origin.getX(), middle.getX() - 9), origin.getY(), Math.max(origin.getZ(), middle.getZ() - 9)};
                int[] hi = {Math.min(origin.getX() + plan.width() - 1, middle.getX() + 9), top, Math.min(origin.getZ() + plan.length() - 1, middle.getZ() + 9)};
                if (lo[0] > hi[0] || lo[2] > hi[2]) continue;
                boolean elsewhere = false;
                end = SiteIdle.End.NO_PLACE;
                for (var s : StationPlan.find(site, body, lo, hi, 6)) {
                    var feet = new BlockPos(s.x(), s.y(), s.z());
                    var base = feet.atY(s.base());
                    if (end == SiteIdle.End.NO_PLACE) end = SiteIdle.End.POOR;
                    if (stations.isPoor(feet, now)) continue;
                    if (end == SiteIdle.End.POOR) end = SiteIdle.End.BARRED;
                    boolean stays = base.equals(here);
                    var way = ways.to(base.getX(), base.getY(), base.getZ());
                    // Down first. The way to the next place is planned from the ground.
                    if (way.down()) { elsewhere = true; break; }
                    if (way.board() != null) {
                        var climb = climbAboard(p, held, s, way.board(), now);
                        if (climb != null) return climb;
                        continue;
                    }
                    if (!stays && (!available(p, base) || s.height() > 0 && coversGarden(base) || pit(base))) continue;
                    var block = s.height() == 0 ? null : scaffoldFor(p, held, s.height(), up && stays ? here.getY() - pillarBase.getY() : 0);
                    if (s.height() > 0 && (block == null || !Protection.permits(p, feet) || !Protection.permits(p, feet.above()))) continue;
                    int[] budget = {take(160)};
                    if (budget[0] <= 0) { waitTurn = true; return null; }
                    Job first = null;
                    int looks = 0;
                    for (int t : s.cells()) {
                        if (++looks > 6 || budget[0] <= 0) break;
                        if (ready(t, now, true) && floatsNot(t) && (first = lay(p, held, t, feet, budget)) != null) break;
                    }
                    searchLeft += Math.max(0, budget[0]);
                    if (first == null) {
                        end = SiteIdle.End.NO_CLICK;
                        stations.poor(feet, now);
                        if (!up || !stays || s.height() == 0 || (first = unseen(p, held, s, now)) == null) continue;
                    }
                    idling.searched(SiteIdle.End.FOUND);
                    post = feet;
                    section = s.cells();
                    stations.keep(who, section, now + 200 + (int) s.ticks() + 12 * section.length);
                    stats.station(section.length, held.entrySet().stream().mapToInt(e -> Math.min(e.getValue(), Math.max(0, remaining.getOrDefault(e.getKey(), 0)))).sum());
                    stations.found(now);
                    if (s.height() > 0) { directColumn = new BlockPos[]{base, feet}; directBlock = block; }
                    return first;
                }
                if (elsewhere) break;
            }
            idling.searched(end);
            // From a pillar nothing else is planned. The next choice is made on the ground.
            comeDown = own;
            if (!own) {
                nowhere = confirmed;
                retryStation = now + 40;
            }
            return null;
        }

        /** The next course over the edge of the wall cannot be seen from this step of the pillar. The step on which it is laid
         * shows it, and the click is planned up there. Climbing down for that would cost a whole pillar. */
        private Job unseen(EntityPlayerMPFake p, Map<String, Integer> held, StationPlan.Station s, int now) {
            for (int t : s.cells()) {
                var target = plan.targets.get(t);
                if (sight.known(at(target)) || !ready(t, now, true) || !floatsNot(t)) continue;
                var item = carried(p, held, target.item());
                if (item == null) continue;
                busy.set(t);
                directAim = null;
                return new Job(Kind.PLACE, t, -1, at(target), item.equals(target.item()) ? want(target) : SchematicPlan.bark(plan.state(target), item), item);
            }
            return null;
        }

        /** One pillar beside the house, to step off onto a wall or a roof. What can be laid up there is worked out from the
         * top, when the builder sees it. */
        private Job climbAboard(EntityPlayerMPFake p, Map<String, Integer> held, StationPlan.Station s, SchematicRoute.Cell[] board, int now) {
            var foot = new BlockPos(board[0].x(), board[0].y(), board[0].z());
            var top = foot.atY(board[1].y());
            int height = top.getY() - foot.getY();
            var block = scaffoldFor(p, held, height);
            if (block == null || stations.isPoor(top, now) || !foot.equals(p.blockPosition()) && !available(p, foot) || coversGarden(foot) || pit(foot)
                    || !Protection.permits(p, top) || !Protection.permits(p, top.above())) return null;
            for (int t : s.cells()) {
                if (!ready(t, now)) continue;
                var target = plan.targets.get(t);
                var item = carried(p, held, target.item());
                if (item == null) continue;
                // If nothing comes of it, not from the same column again before something has changed there.
                stations.poor(top, now);
                section = s.cells();
                stations.keep(members.indexOf(this), section, now + 400);
                busy.set(t);
                directAim = null;
                directColumn = new BlockPos[]{foot, top};
                directBlock = block;
                boarding = true;
                return new Job(Kind.PLACE, t, -1, at(target), item.equals(target.item()) ? want(target) : SchematicPlan.bark(plan.state(target), item), item);
            }
            return null;
        }

        /** The nearest open block that may be laid now. Goes through the courses in progress, never more than the window. */
        private BlockPos nearestOpen(StationPlan.Site site, BlockPos here) {
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            for (int k = frontier, open = 0; k < n && open < window; k++) {
                int t = plan.order[k];
                if (done.get(t)) continue;
                open++;
                var pos = at(plan.targets.get(t));
                double s = pos.distSqr(here);
                if (s >= score || site.open(pos.getX(), pos.getY(), pos.getZ()) != t || site.waits(t)) continue;
                score = s;
                best = pos;
            }
            return best;
        }

        private void confirm(Target target) {
            markDone(job.target());
            served.put(target.item(), level.getServer().getTickCount());
            if (body != null) spares.moves(CrewGift.pair(body, target.item()));
            after.remove(target.item());
            stuckDefers = fruitless = 0;
            if (volunteer && ++contributions % 64 == 1)
                Olympus.LOG.info("event=schematic_contribution agent={} paid={} item={} at={}",
                        agent.alias(), contributions, target.item(), job.pos().toShortString());
            job = null;
        }

        /** Where to look for a drift or for leaves on the ground: the middle of the layer, then near its four sides. Between finished
         * blocks the rim hides the middle, while the far side still shows over it. The same points as the cut itself, never more than
         * five rays. */
        private List<Vec3> layerPoints(BlockPos pos) {
            var shape = level.getBlockState(pos).getShape(level, pos);
            var middle = shape.isEmpty() ? Vec3.atBottomCenterOf(pos).add(0, .06, 0) : shape.bounds().getCenter().add(Vec3.atLowerCornerOf(pos));
            var points = new ArrayList<Vec3>(List.of(middle));
            for (var side : Direction.Plane.HORIZONTAL) points.add(middle.add(side.getUnitVec3().scale(.45)));
            return points;
        }

        /** The middle of the block or its top is in sight. On flat ground only the tops show, except of what lies at the feet. */
        private boolean exposed(EntityPlayerMPFake p, BlockPos pos) { return shows(p, pos) || SchematicSupply.seesTop(p, pos); }

        /** A layer on the ground is far below the middle of its cell, and a look at the middle goes over it. */
        private boolean shows(EntityPlayerMPFake p, BlockPos pos) {
            return LooseCover.flat(level.getBlockState(pos)) ? layerPoints(pos).stream().anyMatch(at -> Sight.hits(Sight.ray(p, at), pos)) : Sight.sees(p, pos);
        }

        /** Whatever lies on this block takes the click that is meant for it: snow, a tuft, leaves, a flower, a carpet. Never a piece of the house. */
        private boolean covered(EntityPlayerMPFake p, BlockPos pos) {
            var top = pos.above();
            int piece = targetAt(top);
            return sight.known(top) && Protection.permits(p, top) && LooseCover.on(level.getBlockState(top)) && (piece < 0 || !done.get(piece));
        }

        /** The block to clear cannot be seen from this eye. */
        private boolean hidden(EntityPlayerMPFake p, Vec3 eye, BlockPos pos) {
            if (!LooseCover.flat(level.getBlockState(pos))) {
                if (!veiled(SchematicPlace.ray(p, eye, Vec3.atCenterOf(pos)), pos)) return false;
                var above = SchematicPlace.ray(p, eye, SchematicSupply.top(pos));
                return above == null || !above.getBlockPos().equals(pos);
            }
            return layerPoints(pos).stream().noneMatch(at -> {
                var hit = SchematicPlace.ray(p, eye, at);
                return hit != null && hit.getBlockPos().equals(pos);
            });
        }

        private Outcome clearSnow(EntityPlayerMPFake p, BlockPos pos) {
            if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0)
                    && !p.blockPosition().equals(failedCutFrom)
                    && shows(p, pos)) {
                child = new SchematicBreak(tasks.claims(), pos).snowOnly();
                reason = "clearing snow at " + pos.toShortString();
            } else if (job.kind() != Kind.SWEEP || frontier >= n) return approach(p, pos, null);
            else drop();
            return Outcome.RUNNING;
        }

        private Outcome work(EntityPlayerMPFake p) {
            var pos = job.pos();
            if (job.kind() == Kind.SWEEP) {
                if (level.getBlockState(pos).is(Blocks.SNOW)) return clearSnow(p, pos);
                indoorSnow.remove(pos);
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
                if (job.kind() == Kind.REMOVE && (inside >= 0 && done.get(inside) || buried(pos) || field.left(pos)
                        || !level.getBlockState(pos).isAir() && !ownStep(pos, level.getBlockState(pos)))) {
                    outstanding.remove(pos);
                    scaffold.remove(pos);
                    helperOf.remove(pos);
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (level.getBlockState(pos).isAir() || job.kind() == Kind.CLEAR && inside >= 0
                        && (done.get(inside) || complete(plan.targets.get(inside), level.getBlockState(pos)))) {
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
                if (job.kind() == Kind.CLEAR && level.getBlockState(pos).is(Blocks.SNOW)) return clearSnow(p, pos);
                if (p.onGround() && lacksTool(p, pos)) return equip(p, pos);
                // Down in a ditch only the top of an old block shows, and nothing of it under a layer of snow. Sweep that first.
                if (job.kind() == Kind.REMOVE && FoundationWork.remains(pos.getY(), origin.getY()) && passable(pos.above())
                        && level.getBlockState(pos.above()).is(Blocks.SNOW) && targetAt(pos.above()) < 0
                        && Protection.permits(p, pos.above())) return clearSnow(p, pos.above());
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
                // Somebody may have stepped onto it since it was chosen. Whoever idles there makes room by themselves.
                var stands = job.kind() == Kind.REMOVE ? standsOn(p, pos) : null;
                if (stands != null) {
                    reason = "waiting for " + stands.getScoreboardName() + " to step off " + pos.toShortString();
                    int now = level.getServer().getTickCount();
                    fixWait.put(pos, now + 60);
                    if (stays.over(cell(pos), stands.getUUID(), now)) leaveTo(pos);
                    claimedFix.remove(pos);
                    job = null;
                    return Outcome.RUNNING;
                }
                if (p.onGround() && !p.blockPosition().equals(failedCutFrom)
                        && p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) <= SchematicPlace.REACH
                        && p.isWithinBlockInteractionRange(pos, 0) && exposed(p, pos)
                        && !pos.equals(p.blockPosition().below())) {
                    var cut = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount())).after(nextStroke);
                    child = job.kind() == Kind.CLEAR && SiteSpoil.light(level.getBlockState(pos)) ? cut.onward() : cut;
                    return Outcome.RUNNING;
                }
                // In the middle of a mound nothing but the top shows, and every click there ends at the snow or the grass on it.
                if (job.kind() == Kind.CLEAR && covered(p, pos)) return clearSnow(p, pos.above());
                return approach(p, pos, null);
            }
            if (job.kind() == Kind.PLACE) {
                var target = plan.targets.get(job.target());
                // An unseen part of a large floor has no known standing places.
                // Approach it on foot once instead of parking every cell on the far side.
                // What a teammate has seen in there does not show the way round the walls, either.
                if (target.y() == 0 && pillarTop == null && !surveyedFloor && p.onGround()
                        && Math.abs(p.getBlockY() - pos.getY()) <= 2 && holds(p, job.item())
                        && !p.isWithinBlockInteractionRange(pos, 0)) {
                    surveyedFloor = true;
                    if (!sight.known(pos) || !sight.known(pos.below()) || walled(p.blockPosition(), pos)) {
                        child = floorLook(pos);
                        reason = "walking over to inspect the next floor";
                        return Outcome.RUNNING;
                    }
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
                        return axe < 0 ? fetch(p, "wooden_axe") : finishClick(p, pos, axe, true);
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
                String click = actual.is(plan.state(target).getBlock()) && target.mode() == Mode.PLACE
                        && SchematicPlace.progress(job.want(), actual) == SchematicRules.Progress.COMPLETE ? toggle(target, actual) : null;
                if (click != null) {
                    String tool = SchematicRules.tool(click);
                    int held = tool == null ? -1 : FieldTools.best(p, tool);
                    return tool != null && held < 0 ? fetch(p, "wooden_" + tool) : finishClick(p, pos, held, false);
                }
                if (!actual.isAir() && !actual.canBeReplaced() && SchematicPlace.progress(job.want(), actual) == SchematicRules.Progress.NONE
                        && !(target.mode() == Mode.WATERLOG || target.mode() == Mode.POT && actual.is(Blocks.FLOWER_POT)
                        || soilReady(target, actual))) {
                    // Something else is in the cell. Break it with real tools before placing.
                    if (p.onGround() && lacksTool(p, pos)) return equip(p, pos);
                    if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0) && exposed(p, pos)) {
                        child = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount()));
                        return Outcome.RUNNING;
                    }
                    return covered(p, pos) ? clearSnow(p, pos.above()) : approach(p, pos, null);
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
            // No block goes into a drift, not even earth.
            if ((job.kind() == Kind.FILL || job.kind() == Kind.TEMP) && level.getBlockState(pos).is(Blocks.SNOW)
                    && level.getBlockState(pos).getValue(BlockStateProperties.LAYERS) > 1) return clearSnow(p, pos);
            // Double grass in a hollow. Its upper half takes every click from above.
            if (job.kind() == Kind.FILL && level.getBlockState(pos).hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && covered(p, pos))
                return clearSnow(p, pos.above());
            String item = itemFor(p);
            if (item == null) return Outcome.RUNNING;
            if (!holds(p, item)) {
                // Another builder can finish a partially paid stack, such as the second
                // half of a double slab, without spending boards on an extra recipe.
                if (job.kind() == Kind.PLACE && (plan.targets.get(job.target()).mode() == Mode.POT
                        && level.getBlockState(pos).is(Blocks.FLOWER_POT)
                        || SchematicPlace.progress(job.want(), level.getBlockState(pos)) == SchematicRules.Progress.PARTIAL)
                        && cover(item).atHand() > 0) {
                    sight.learn(pos);
                    drop();
                    return Outcome.RUNNING;
                }
                return fetch(p, item);
            }
            // Out here the worker takes enough soil for the next holes too, even a few steps further on. A trip for every
            // single block takes most of a shift.
            if (job.kind() == Kind.FILL && "dirt".equals(sourcing) && supplies < SOIL && pillarTop == null && p.onGround()
                    && SchematicSupply.held(p).getOrDefault("dirt", 0) <= Math.min(SOIL - 1, fills.size())
                    && SchematicSupply.next(tasks, agent, p, item, 1, supplies, recipes, origin, upper()) instanceof Skill more) {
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
                // Nobody walks to a click that has gone meanwhile. The search goes on with the next footing.
                if (aim != null && !SchematicPlace.holds(p, aim)) aim = null;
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
            // Earth to stand on is no earth of the drawing. That may all be laid while the climb still needs some.
            boolean footing = item.equals("dirt") && !"dirt".equals(job.item());
            // Somebody has just been round the site for it. The others are asked, and nobody goes round once more.
            barren |= footing && level.getServer().getTickCount() < noEarthUntil;
            boolean last = footing && job.kind() == Kind.PLACE && LastPieces.awaited(pieces(p, plan.targets.get(job.target()).item()));
            if (last && offers(plan.targets.get(job.target()).item())) return Outcome.RUNNING;
            int left = footing ? 1 : remaining.getOrDefault(item, 1);
            if (item.equals("dirt") && job.kind() == Kind.PLACE && plan.targets.get(job.target()).item().equals("grass_block"))
                left = Math.max(left, remaining.getOrDefault("grass_block", 1));
            int crew = (int) Math.max(1, members.stream().filter(m -> m.body != null && m.body.isAlive()
                    && !relieved.contains(m.agent.alias())).count());
            boolean maker = SchematicSupply.readyCraft(item, SchematicSupply.held(p));
            int reserved = maker && !footing && sooner(item, job.pos(), level.getServer().getTickCount()) ? 0 : cover(item).counts(maker);
            if (job.kind() == Kind.PLACE && !footing && remaining.containsKey(item) && reserved >= left) {
                reason = "waiting for " + item + ", " + reserved + " with the others";
                drop();
                settle = 9;
                return Outcome.RUNNING;
            }
            int due = Math.max(1, Math.min(64, Math.min(Math.ceilDiv(left, crew), left - reserved)));
            if (FieldMaterials.source(item)) {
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
            // Whoever has the material for it in the pack makes all that is still open in one visit to the bench. The others
            // get their share of it, and nobody else could have made it out of that pack.
            if (maker) due = Math.max(due, Math.clamp(left - reserved, 1, 64));
            // Check coverage and the worker's own grid before planning an exit. A worker on
            // the upper floor can often pay for the next course from the same stance.
            int now = level.getServer().getTickCount();
            var local = SchematicSupply.onSite(tasks, p, item, due);
            if (local == null) {
                // Whoever is stuck up on the house comes down first. Nobody gets up there to hand them anything.
                if (!stationed(p, item) && (borrow(p, item) || leave(p, item) || offHouse(p, now) || firstDown(p, now) || outFirst(p, now))) return Outcome.RUNNING;
                if (now >= nextStorage && Prospect.packHeavy(p) && pillarTop == null && p.onGround()
                        && !SchematicSupply.packedCraft(p, item, due)) {
                    nextStorage = now + 200;
                    var space = tasks.mineStore.construction(agent, p, tasks, due().keySet());
                    if (space != null) {
                        child = space;
                        kiln = null;
                        fetching = true;
                        reason = "making room for " + item;
                        return Outcome.RUNNING;
                    }
                }
            }
            if (local == null && !item.equals("dirt") && ask(p, item, Math.max(due, left - reserved))) return Outcome.RUNNING;
            // Whoever has the rest of it is up on a pillar just now. A trip takes far longer, and the tools for one may cost the last
            // log of the house.
            if (local == null && job.kind() == Kind.PLACE && !footing && remaining.containsKey(item) && CrewStock.soon(hands(item), left)) {
                shunned.put(item, now + 40);
                reason = "waiting for " + item + " from whoever has it";
                drop();
                return Outcome.RUNNING;
            }
            // Two rests that make a brick together are quicker than the next fire. While something burns, its load comes on top anyway.
            if (local == null && SmeltPlan.product(item) instanceof SmeltPlan.Product burnt && SiteKiln.smelting(tasks.claims(), hearth, item, now) == 0
                    && tasks.claims().loads.ripe(SiteKiln.cell(hearth), burnt.id(), SiteKiln.cell(p.blockPosition()), now) == null && joins(p, burnt.id(), burnt.in())) return Outcome.RUNNING;
            // One piece too many costs some boards, and a house that waits for the one in the loft is never finished. One makes it.
            if (job.kind() == Kind.PLACE && !footing && elsewhere(this, item)) {
                if (!spares.free(item, agent.alias(), now) || local == null && makesIt(item, now)) {
                    shunned.put(item, now + 40);
                    reason = "leaving a spare " + item + " to one of the others";
                    drop();
                    return Outcome.RUNNING;
                }
                // The boards for it are here as well, only not in one pack.
                var cut = local == null ? CustomSupply.Cut.price(item, 1) : null;
                int boards = cut == null ? 0 : cut.boards() + 4 - SchematicSupply.held(p).getOrDefault(cut.input(), 0);
                if (boards > 0) {
                    nextAsk = Math.min(nextAsk, now);
                    if (ask(p, cut.input(), boards)) return Outcome.RUNNING;
                }
                spares.order(item, agent.alias(), now);
            }
            after.putIfAbsent(item, now);
            sourcing = item;
            sourcingDue = due;
            // Glass and stone burn in furnaces that a worker fills and leaves.
            int burning = SiteKiln.smelting(tasks.claims(), hearth, item, now);
            kiln = local != null ? null : SiteKiln.step(tasks, agent, p, hearth, item, left, reserved - burning, SiteKiln.burning(tasks.claims(), hearth, item, now), supplies,
                    raw -> Math.max(0, CrewStock.raw(hands(raw)) + SiteKiln.smelting(tasks.claims(), hearth, raw, now) - remaining.getOrDefault(raw, 0)),
                    needs::needs, needs.kilns());
            if (kiln != null && !toKiln(p, kiln.skill())) kiln = SiteKiln.Step.LATER;
            boolean burns = SiteKiln.burns(tasks.claims(), hearth, kiln, now);
            if (kiln == SiteKiln.Step.LATER) {
                shunned.put(item, now + 100);
                drop();
                return Outcome.RUNNING;
            }
            if (kiln != null) sourcingDue = kiln.due();
            // Wood for the fire alone. Somebody here mostly has coal or boards to spare. If not, one goes to the trees for all,
            // unless that one has been away for too long.
            if (kiln != null && SiteWood.trip(kiln.skill())) {
                if (fuelFrom(p, Math.min(64, kiln.due()))) return Outcome.RUNNING;
                if (stocked(supply(), now) || members.stream().anyMatch(m -> m != this && !m.ended && m.fetching && m.kiln != null && m.child == m.kiln.skill()
                        && SiteWood.trip(m.child) && !m.overdue())) {
                    shunned.put(item, now + 100);
                    reason = "waiting for wood for the fire";
                    drop();
                    return Outcome.RUNNING;
                }
            }
            var skill = local != null ? local : kiln != null && kiln.skill() != null ? kiln.skill()
                    : item.equals("dirt") ? earthLoad(p, due, last)
                    : SchematicSupply.next(tasks, agent, p, kiln == null ? item : kiln.gather(), kiln == null ? due : kiln.count(),
                            supplies, recipes, origin, upper());
            // Earth lies a short walk outside almost any yard, and that is quicker than two who have to meet. Only where the
            // last load has found none somebody else's pack is closer.
            if (item.equals("dirt") && skill == null && ask(p, item, CrewStock.COLUMN)) return Outcome.RUNNING;
            if (item.equals("dirt") && local == null && barren) {
                barren = false;
                if (ask(p, item, CrewStock.COLUMN)) return Outcome.RUNNING;
                shunned.put("dirt", now + 400);
                defer(p, 100, "no earth beside the site and none with the others");
                return Outcome.RUNNING;
            }
            // Neither does anybody dig for stone that somebody else has left over from a furnace.
            if (!burns && skill instanceof RockFaces rock && !rock.slate() && ask(p, "cobblestone", RockFaces.load(due))) return Outcome.RUNNING;
            // Sand for sandstone may be all over the crew, in packs too small for one craft each.
            if (!burns && skill instanceof MaterialTrip trip && !trip.item().endsWith("_log")) {
                String loose = trip.item().equals(item) ? FieldMaterials.substitute(item) : trip.item();
                if (ask(p, loose, 4 * due)) return Outcome.RUNNING;
                // Its owner is at the bench with it just now. That is worth a moment before a walk of a thousand blocks.
                if (hands(loose).stream().anyMatch(h -> h.able() && !h.out() && h.quiet() <= CrewStock.QUIET && h.away() <= CrewStock.YARD && h.held() >= 4)
                        && now - waiting.computeIfAbsent(loose, k -> now) <= CrewStock.HOLD) {
                    shunned.put(item, now + 40);
                    drop();
                    return Outcome.RUNNING;
                }
            }
            if (skill instanceof RockFaces rock && !rock.slate()) skill = stone(p, RockFaces.load(due), RockFaces.load(due), now);
            String goal = EmptyTrips.goal(skill, p.blockPosition());
            // A bare spot is no reason to wait. There may be a grove just out of sight of it.
            boolean wood = skill instanceof Gather && SchematicBuild.this.wait(skill, goal, this, p.blockPosition(), now) > 0;
            if (wood) {
                skill = SchematicSupply.wood(tasks, agent, p, 4, origin, upper());
                goal = EmptyTrips.goal(skill);
            }
            boolean shut = skill instanceof MaterialTrip && now < shutUntil && shutAt.closerThan(p.blockPosition(), 8);
            if (goal != null && (shut || empties.wait(goal, now) > 0)) {
                shunned.put(item, now + (shut ? 400 : Math.min(400, empties.wait(goal, now))));
                reason = "nobody has found " + goal + " for " + item;
                drop();
                return Outcome.RUNNING;
            }
            if (skill == null) {
                shunned.put(item, now + 400);
                return lacking(p, item);
            }
            // The iron that somebody carries is closer than any in the ground.
            if (skill instanceof Procure dig && ask(p, dig.wants().getFirst().item(), dig.wants().getFirst().count())) return Outcome.RUNNING;
            if (spared(item, skill)) {
                shunned.put(item, now + 400);
                reason = "leaving " + item + " for later";
                drop();
                return Outcome.RUNNING;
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
            if (skill instanceof QuartzTrip one) {
                // Not for this one cell: everything the rest of the bill needs from the Nether, shared among as many as that keeps busy.
                skill = NetherErrand.trip(tasks, agent, p, one.load(), remaining, members.stream().filter(m -> !m.ended && m.body != null && m.body.isAlive()
                                && m.body.level() == level && !(m.child instanceof QuartzTrip)).map(m -> m.body).toList(),
                        members.stream().filter(m -> m != this && !m.ended && m.child instanceof QuartzTrip).map(m -> ((QuartzTrip) m.child).load()).toList(),
                        crew, recipes);
                if (skill == null) {
                    shunned.put(item, now + 400);
                    drop();
                    return Outcome.RUNNING;
                }
            }
            if (sought(skill) instanceof String raw) {
                // A brick and a flower pot can both send a builder looking for clay.
                // Reserve by raw input and keep a crew at the site for local work.
                // Somebody who has found nothing for a long time does not keep a second one from trying another direction.
                var out = scouting();
                for (var m : members) if (!m.ended && m.child instanceof MaterialTrip trip && m.overdue()) out.remove(trip.item());
                // One scout can monopolize a whole species even with a grove in sight.
                // For a bulk order, let one other worker claim a nearby trunk. Keep
                // at least one worker on site and never send a second scout.
                boolean nearby = crew >= 3 && out.contains(raw) && raw.endsWith("_log")
                        && (item.equals(raw) && left - reserved >= 4
                            || item.equals(StudioTimber.species(raw) + "_planks") && left - reserved >= 16)
                        && members.stream().noneMatch(m -> !m.ended && m.child instanceof Gather) && empties.wait(EmptyTrips.near("a tree in sight", p.blockPosition()), now) == 0;
                if (nearby && supplyRetry.getOrDefault(raw, 0) <= now) {
                    skill = Gather.localTree(tasks.claims(), p.blockPosition(), StudioTimber.species(raw));
                // Somebody out for the logs of the house does not bring any for a chest, so one more may go.
                } else if (supplyRetry.getOrDefault(raw, 0) > now || shunned.getOrDefault(raw, 0) > now
                        || !(skill instanceof QuartzTrip) && java.util.Collections.frequency(out, raw) > (wood ? 1 : 0)
                        || out.size() >= Math.max(1, crew / 2)) {
                    // A busy scout is not a failed search. Recheck soon after the load returns.
                    shunned.put(item, now + (raw.endsWith("_log") ? 40 : 400));
                    drop();
                    return Outcome.RUNNING;
                }
            }
            // There is enough of it already, only nobody gets it laid. If its holders are the trouble one more load helps.
            // If the cells are it does not, so the next one waits longer each time.
            if (job.kind() == Kind.PLACE && remaining.containsKey(item) && !mayFetchMore(item, now) && CrewStock.stock(hands(item)) >= left) {
                empties.empty("more " + item, now, false);
                more = item;
                moreUntil = now + CrewStock.TRIP;
            }
            if (skill instanceof SchematicSupply.Bench bench) benched(bench.spot());
            limited(p, skill, false);
            reason = "fetching " + item;
            fetching = true;
            supplies++;
            sought = skill;
            soughtFor = EmptyTrips.goal(skill, p.blockPosition());
            child = skill;
            return Outcome.RUNNING;
        }

        /**
         * Shears for a tuft or iron for a lamp mean a mine. Nobody goes down for that as long as the house itself has open
         * blocks. Afterwards one of the crew does, unless somebody has shears already: that one cuts it all.
         */
        private boolean spared(String item, Skill skill) {
            if (!Trim.late(item) || !(skill instanceof Procure)) return false;
            return Trim.structure(remaining) || members.stream().anyMatch(m -> m != this && !m.ended && m.body != null && m.body.isAlive()
                    && (m.fetching && m.child instanceof Procure || !Trim.forged(item) && StudioHarvest.shears(m.body) >= 0));
        }

        /** From down in a gully or a hole beside the plot hardly anything is in reach, and up in the yard most of it needs no climb at
         * all. So the builder goes up before it goes for earth, once in half a minute. On the low side of a slope it fetches some after. */
        private Outcome earthToClimb(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            if (job.kind() == Kind.PLACE) noClimbs.put(job.target(), new NoClimb(unpaid, now + 400));
            if (p.getBlockY() >= origin.getY() - 2 || pillarTop != null || !p.onGround() || now < nextUp) return fetch(p, "dirt");
            nextUp = now + 600;
            again();
            if ((child = climbOut(p, null)) != null) return Outcome.RUNNING;
            child = new Walk(arrival(p.blockPosition()), 4).timberReturn(p.blockPosition(), tasks.claims());
            reason = "walking to the site";
            return Outcome.RUNNING;
        }

        /** A log or two become planks to climb on, by hand and on the spot. */
        private boolean saws(EntityPlayerMPFake p, ClimbSteps.Climb climb) {
            // Whoever has done so again and again for one block does not get up there that way.
            var saw = supplies > 6 ? null : SchematicSupply.onSite(tasks, p, climb.planks(), climb.cut());
            if (saw == null) return false;
            Olympus.LOG.info("event=schematic_climb_planks agent={} at={} height={} planks={}", agent.alias(), job.pos().toShortString(), unpaid, climb.cut());
            reason = "cutting planks to climb on";
            sourcing = climb.planks();
            sourcingDue = climb.cut();
            kiln = null;
            fetching = true;
            supplies++;
            sought = saw;
            soughtFor = EmptyTrips.goal(saw, p.blockPosition());
            child = saw;
            return true;
        }

        /** What lies of an item in this pack and in the others at the site. Goes through the packs of the crew once. */
        private LastPieces.Count pieces(EntityPlayerMPFake p, String item) {
            int others = 0;
            for (var m : members) if (m != this && !m.ended && m.body != null && away(m.body.blockPosition()) <= CrewStock.YARD)
                others += SchematicSupply.held(m.body).getOrDefault(item, 0);
            return new LastPieces.Count(SchematicSupply.held(p).getOrDefault(item, 0), remaining.getOrDefault(item, 0), others);
        }

        /** The wall could go on with something that only this pack has, beside what goes to somebody else. One plan, and the packs of the crew once for each open kind in it. */
        private boolean awaited(EntityPlayerMPFake p, String given) {
            return supply().lays(SchematicSupply.held(p)).stream().anyMatch(item -> !item.equals(given) && LastPieces.awaited(pieces(p, item)));
        }

        /** Nobody walks off with the last pieces of a kind that is open now. The others get them for the asking first. Looks at the open kinds in one pack. */
        private boolean leavesLast(EntityPlayerMPFake p, Map<String, Integer> held, SupplyPlan supply, int now) {
            for (String item : supply.lays(held)) if (LastPieces.last(pieces(p, item)) && offered.offer(item, now)) {
                Olympus.LOG.info("event=schematic_offer agent={} item={} climb=-1", agent.alias(), item);
                reason = "keeping the last of " + item + " at the site";
                return true;
            }
            return false;
        }

        /** Stay with the last pieces when somebody here has earth for the climb and nothing to lay. True when that takes care of this turn. */
        private boolean offers(String item) {
            int now = level.getServer().getTickCount();
            if (members.stream().noneMatch(m -> m != this && !m.ended && m.body != null && m.body.isAlive() && m.job == null && m.child == null && m.pillarTop == null
                    && m.body.onGround() && away(m.body.blockPosition()) <= CrewStock.YARD && climbOn(m.body, SchematicSupply.held(m.body), null, unpaid, 0, item) != null)
                    || !offered.offer(item, now)) return false;
            shunned.put(item, now + LastPieces.OFFER);
            Olympus.LOG.info("event=schematic_offer agent={} item={} climb={}", agent.alias(), item, unpaid);
            reason = "keeping the last of " + item + " for somebody with earth";
            drop();
            return true;
        }

        /** Earth for the tallest climb at this house, on top of what the plan itself needs. It comes back with the pillar. */
        private Skill earthLoad(EntityPlayerMPFake p, int due, boolean last) {
            int held = p.getInventory().countItem(Items.DIRT);
            int load = Math.clamp(plan.height() + 2, SOIL, 2 * SOIL) + Math.min(SOIL, remaining.getOrDefault("dirt", 0));
            // The wall waits for what is in this pack. Then it is this climb and not the tallest one.
            if (last) load = Math.min(load, unpaid + 1 + remaining.getOrDefault("dirt", 0));
            load = Math.min(64, Math.max(held < load ? load : held + SOIL / 2, due));
            // Digging takes a free slot, also with a part of a stack in the pack.
            return held >= load || p.getInventory().getFreeSlot() < 0 ? null : new EarthLoad(tasks, origin, upper(), load, earth);
        }

        private StationNeed need(EntityPlayerMPFake p, String item) {
            var held = SchematicSupply.held(p);
            var ready = SchematicRecipes.stocked(item, held);
            var need = StationNeed.of(item, held, ready != null && ready.table());
            // For glass and stone SiteKiln knows which furnace of the site is free, and walks there itself.
            return need == StationNeed.FURNACE && SiteKiln.handles(item) ? StationNeed.NONE : need;
        }

        /** The furnace or table for this item stands right here, and nobody else uses it. */
        private boolean stationed(EntityPlayerMPFake p, String item) {
            var need = need(p, item);
            return need != StationNeed.NONE && !Prospect.packHeavy(p) && p.onGround()
                    && Workshop.visible(p, need == StationNeed.FURNACE ? Blocks.FURNACE : Blocks.CRAFTING_TABLE,
                    at -> Workshop.free(tasks.claims(), p, at, need == StationNeed.FURNACE)) != null;
        }

        /** Over to a station of the crews' own by the yard route, which knows the way round the walls and into the house. The
         * nearest two are tried, with four routes each. */
        private boolean borrow(EntityPlayerMPFake p, String item) {
            var need = need(p, item);
            if (need == StationNeed.NONE || pillarTop != null || !p.onGround() || ++borrowed > 3) return false;
            boolean furnace = need == StationNeed.FURNACE;
            for (var at : Workshop.known(tasks.claims(), p, furnace, true).limit(2).toList()) for (var side : Direction.Plane.HORIZONTAL) {
                var stand = at.relative(side);
                if (!standable(p, stand) || inTheWay(stand)) continue;
                var path = route(p, stand, ROUTE_EXPANSIONS);
                if (path.size() <= 1) continue;
                heading = null;
                child = new Follow(path);
                reason = "walking to the crew's " + (furnace ? "furnace" : "crafting table") + " for " + item;
                Olympus.LOG.info("event=workshop_shared agent={} item={} at={}", agent.alias(),
                        furnace ? "furnace" : "crafting_table", at.toShortString());
                return true;
            }
            return false;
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

        /** What the rest of the crew carries, makes or brings of this material, as far as one can count on it. */
        private CrewStock.Cover cover(String item) {
            var cover = CrewStock.cover(hands(item));
            // What burns in the furnaces of the site needs nobody any more.
            int burning = SiteKiln.smelting(tasks.claims(), hearth, item, level.getServer().getTickCount());
            return new CrewStock.Cover(cover.atHand() + burning, cover.coming());
        }

        private boolean mayFetchMore(String item, int now) { return item.equals(more) && now < moreUntil; }

        /**
         * At the end whoever can make one of the last pieces does not wait long for the one in another pack. Up on the roof beside the
         * block not at all: it is two ticks of work there. One came down with the wood in the pack, because a mate on the ground had a
         * plank, and both took their pillars down and climbed up again.
         */
        private boolean sooner(String item, BlockPos pos, int now) {
            boolean up = body != null && body.getBlockY() > origin.getY() + 2 && body.getBlockY() >= pos.getY() - 2;
            return few() && (up || now - waiting.getOrDefault(item, now) > SparePieces.SOONER) && elsewhere(this, item) && spares.free(item, agent.alias(), now)
                    && members.stream().noneMatch(m -> m != this && m.body != null && holds(m.body, item) && atIt(m, item) && counts(m, item, now));
        }

        /** Somebody with nothing to do has what it takes for this in the pack. */
        private boolean makesIt(String item, int now) {
            return members.stream().anyMatch(m -> m != this && m.idle() && m.child == null && m.shunned.getOrDefault(item, 0) <= now
                    && away(m.body.blockPosition()) <= CrewStock.YARD && spares.free(item, m.agent.alias(), now)
                    && SchematicSupply.readyCraft(item, SchematicSupply.held(m.body)));
        }

        /** The rest of the crew and this material, straight from their packs. Bounded by the crew and its 36 slots each. */
        private List<CrewStock.Hand<Worker>> hands(String item) {
            var found = new ArrayList<CrewStock.Hand<Worker>>();
            int now = level.getServer().getTickCount();
            String raw = SchematicRules.unstripped(item);
            // Somebody is out for more of what the crew only fails to lay. For all others there is enough of it.
            boolean enough = empties.wait("more " + item, now) > 0 && !mayFetchMore(item, now);
            for (var m : members) {
                if (m == this || m.body == null) continue;
                var held = m.loose(m.body, SchematicSupply.held(m.body), now);
                int have = held.getOrDefault(item, 0);
                if (raw != null && held.containsKey(raw) && FieldTools.best(m.body, "axe") >= 0) have += held.get(raw);
                // A click that the server has not confirmed yet has left the pack already.
                if (m.job != null && m.job.kind() == Kind.PLACE && m.job.item().equals(item)
                        && paidHere.get(m.job.target()) && !done.get(m.job.target())) have++;
                var errand = m.child instanceof SiteErrand load && load.load().item().equals(item) ? load : null;
                boolean trip = m.child instanceof MaterialTrip || m.child instanceof SlateTrip || m.child instanceof QuartzTrip
                        || m.child instanceof HouseTrip || m.child instanceof SiteErrand load && load.out();
                int brings = m.child instanceof HouseTrip store ? store.due(item) : 0;
                // The first block in the pack does not release the rest of a run or a trip. Between two steps of one
                // with nothing made yet the worker is still at it.
                // Raw material for a furnace counts as that and not as what comes out.
                boolean ore = m.fetching && m.kiln != null && item.equals(m.kiln.gather());
                boolean busy = ore || errand != null || brings > 0 || m.job != null && item.equals(m.sourcing) && (m.fetching || have == 0);
                int due = !busy ? 0 : brings > 0 ? have + brings : errand != null ? have + (now - errand.gained() <= SupplyPlan.PATIENCE ? errand.open(m.body) : 0)
                        : ore ? m.kiln.count() : m.child instanceof SchematicCraft craft ? Math.max(have, craft.outputCount(item))
                        : m.child instanceof StonecutterCut cut ? Math.max(have, cut.outputCount(item))
                        // On the way to a furnace, whatever is in the pack already.
                        : m.child instanceof KilnVisit ? have + m.sourcingDue : m.sourcingDue;
                boolean lost = spares.lost(CrewGift.pair(m.body, item)) && !counts(m, item, now);
                found.add(new CrewStock.Hand<>(m, !m.ended && !m.stuck() && !m.stranded(now) && !lost && m.body.isAlive() && m.body.level() == level && !relieved.contains(m.agent.alias()),
                        away(m.body.blockPosition()), now - m.lastTurn, trip, have,
                        m.offered.offers(item, now) ? CrewStock.HOLD + 1 : enough ? 0 : now - Math.max(waiting.getOrDefault(item, now), m.served.getOrDefault(item, 0)),
                        CrewStock.Promise.of(busy, trip || away(m.body.blockPosition()) > CrewStock.YARD), due,
                        now - (errand != null ? errand.gained() : m.after.getOrDefault(ore ? m.sourcing : item, now))));
            }
            return found;
        }

        /** Other crews close by, for a material their own house has no use for. */
        private List<CrewStock.Hand<Worker>> neighbours(String item) {
            var found = new ArrayList<CrewStock.Hand<Worker>>();
            if (CrewStock.personal(item) || item.equals("dirt")) return found;
            int now = level.getServer().getTickCount();
            for (var site : tasks.claims().sites()) if (site != SchematicBuild.this && site instanceof SchematicBuild other && other.active()
                    && other.level == level && other.members.stream().anyMatch(m -> m.body != null && SchematicBuild.holds(m.body, item))
                    && !CrewStock.uses(item, other.remaining, recipes)) for (var m : other.members) {
                if (m.body == null) continue;
                found.add(new CrewStock.Hand<>(m, !m.ended && !m.stuck() && !m.stranded(now) && m.body.isAlive() && m.body.level() == level && !other.relieved.contains(m.agent.alias()),
                        away(m.body.blockPosition()), now - m.lastTurn, m.child instanceof MaterialTrip || m.child instanceof SlateTrip || m.child instanceof QuartzTrip,
                        SchematicSupply.held(m.body).getOrDefault(item, 0), Integer.MAX_VALUE, CrewStock.Promise.NONE, 0, 0));
            }
            return found;
        }

        /** It has been asked already, or brings or gets something else. Seven of twelve who did not react at a lodge of the 25th were at that. */
        private boolean meets() { return asked != null || giving != null && giving.open() || taking != null && taking.open(); }

        /** The last one who was asked. After somebody who never stirred the next one may have a hand free, and nothing has gone round yet. */
        private void answered(int now) {
            // Whoever had its hands full may be free in a moment.
            if (taking.failed()) closed.merge(taking.pair(), taking.ended() + (taking.ignored() ? CrewStock.NO_WAY : CrewStock.CLOSED), Math::max);
            if (taking.ignored() && ignored < CrewGift.IGNORED) {
                ignored++;
                nextAsk = now;
                if (!taking.spared()) passes.computeIfPresent(taking.item(), (item, times) -> times - 1);
            } else ignored = 0;
            taking = null;
        }

        /** Before anybody sets out for a material: does somebody have it who gets nowhere with it? Then it is brought here. */
        private boolean ask(EntityPlayerMPFake p, String item, int need) { return ask(p, item, need, item.equals("coal")); }

        /** @param fire for the furnaces and not for the wall. Whoever has more than its own fire takes gives some of it at once. */
        private boolean ask(EntityPlayerMPFake p, String item, int need, boolean fire) { return ask(p, item, need, fire, 0); }

        /**
         * One has two stones and another one the other two, and a brick takes four out of one pack. At a cottage of the 25th the last brick
         * waited 450 ticks for four more out of the fire. Whoever comes first gets what the other one has, all of it.
         * @param whole pieces for one turn at the bench
         */
        private boolean joins(EntityPlayerMPFake p, String item, int whole) {
            // What the wall takes as it is gets laid by whoever has it.
            return remaining.getOrDefault(item, 0) <= 0 && ask(p, item, whole, false, whole);
        }

        /** @param whole only from somebody whose pack makes this one pay for so many pieces, or 0 */
        private boolean ask(EntityPlayerMPFake p, String item, int need, boolean fire, int whole) {
            int now = level.getServer().getTickCount();
            if (taking != null) answered(now);
            if (item.isEmpty() || now < nextAsk || pillarTop != null || !p.onGround() || !Protection.permits(p, p.blockPosition())
                    || !fire && remaining.getOrDefault(item, 0) > 0 && passes.getOrDefault(item, 0) >= CrewStock.PASSES || p.getInventory().getFreeSlot() < 0) return false;
            var hands = new ArrayList<CrewStock.Hand<Worker>>();
            boolean planned = remaining.getOrDefault(item, 0) > 0;
            int mine = whole > 0 ? SchematicSupply.held(p).getOrDefault(item, 0) : 0;
            for (var hand : hands(item)) {
                if (hand.who().meets() || closed.getOrDefault(CrewGift.pair(hand.who().body, item), 0) > now || hand.who().child instanceof SchematicPillar) continue;
                // A pickaxe that is due at the rock does not go round among those who clear the ground.
                if (item.endsWith("_pickaxe") && digs(hand.who(), hand.who().body, now)) continue;
                if (whole > 0 && !CrewStock.joins(mine, hand.held(), whole)) continue;
                // Earth and raw material are nobody's next block, but whoever has just come back with some goes on with it.
                // What is on the bill stays with whoever is laying it.
                var pack = SchematicSupply.held(hand.who().body);
                // Stones that the wall takes as they are keep no furnace in the pack.
                if (!stony) pack.remove("cobblestone");
                int spare = fire ? SiteKiln.spare(pack, item) : SCAFFOLD.contains(item) ? hand.held() - CrewStock.COLUMN : hand.held();
                boolean free = !planned && hand.who().sourcing == null;
                hands.add(new CrewStock.Hand<>(hand.who(), hand.able(), hand.away(), hand.quiet(), hand.out(), spare,
                        fire || whole > 0 ? CrewStock.HOLD + 1 : free ? now - hand.who().gained : hand.idle(), hand.promise(), hand.promised(), hand.since()));
            }
            var donor = CrewStock.donor(hands, need, CrewStock.YARD, hand -> arrives(hand.who(), p, item, now));
            if (donor == null && whole == 0) {
                for (var hand : neighbours(item)) if (!hand.who().meets() && closed.getOrDefault(CrewGift.pair(hand.who().body, item), 0) <= now) hands.add(hand);
                hands.removeIf(hand -> closed.getOrDefault(CrewGift.pair(hand.who().body, item), 0) > now);
                donor = CrewStock.donor(hands, need, CrewStock.NEAR, hand -> arrives(hand.who(), p, item, now));
            }
            if (donor == null) return false;
            if (CrewGift.crowded(p, donor.who().body, p.getX(), p.getY(), p.getZ())) {
                var room = ++moves <= 3 ? clearing(p, donor.who().body) : null;
                if (room != null) {
                    heading = null;
                    child = hop(p, room);
                    reason = "making room to take " + item;
                    return true;
                }
                moves = 0;
                nextAsk = now + 400;
                return false;
            }
            moves = 0;
            nextAsk = now + 400;
            if (!fire) passes.merge(item, 1, Integer::sum);
            var gift = new CrewGift(donor.who().body, p, item, Math.min(donor.held(), Math.min(64, need)), fire);
            gifts.asked(gift::result);
            donor.who().asked = gift;
            taking = gift;
            after.put(item, now);
            sourcing = item;
            sourcingDue = Math.min(donor.held(), need);
            fetching = true;
            child = gift.receive();
            reason = "waiting for " + item + " from " + donor.who().agent.alias();
            return true;
        }

        /**
         * Somebody on another floor or on the roof only comes if the crew knows a way from there, or from the foot of its
         * own pillar. One route search, and none for the same two and the same item for the next 400 ticks.
         */
        private boolean arrives(Worker holder, EntityPlayerMPFake p, String item, int now) {
            var from = holder.pillarBase != null ? holder.pillarBase : holder.body.blockPosition();
            if (Math.abs(from.getY() - p.getBlockY()) <= CrewStock.STEP) return true;
            if (route(from, p.blockPosition(), ROUTE_EXPANSIONS).size() > 1) return true;
            closed.merge(CrewGift.pair(holder.body, item), now + CrewStock.NO_WAY, Math::max);
            lose(holder.body, item, now);
            Olympus.LOG.info("event=crew_gift_refused donor={} recipient={} item={} from={} to={} reason=\"no known way\"",
                    holder.agent.alias(), agent.alias(), item, from.toShortString(), p.blockPosition().toShortString());
            return false;
        }

        /** The nearest known footing beside the plot with nobody else around it, or null. Looks at the yard once. */
        private BlockPos clearing(EntityPlayerMPFake p, EntityPlayerMPFake donor) {
            BlockPos best = null;
            double score = Double.MAX_VALUE;
            for (int x = -MARGIN; x < plan.width() + MARGIN; x++) for (int z = -MARGIN; z < plan.length() + MARGIN; z++) {
                if (x >= -1 && z >= -1 && x <= plan.width() && z <= plan.length()) continue;
                for (int dy = 1; dy >= -1; dy--) {
                    var cell = origin.offset(x, dy, z);
                    double s = cell.distSqr(p.blockPosition());
                    if (s >= score || !available(p, cell) || inTheWay(cell) || !Protection.permits(p, cell)
                            || CrewGift.crowded(p, donor, x + origin.getX() + 0.5, cell.getY(), z + origin.getZ() + 0.5)) continue;
                    best = cell;
                    score = s;
                }
            }
            return best;
        }

        /** It got one of what it is asked for laid meanwhile. Then it goes on with it. */
        private boolean keepsAsked(int now) {
            boolean mine = remaining.getOrDefault(asked.item(), 0) > 0 && !asked.item().equals("dirt");
            return CrewStock.keeps(mine, asked.spared() || offered.offers(asked.item(), now), now - Math.max(waiting.getOrDefault(asked.item(), now), served.getOrDefault(asked.item(), 0)));
        }

        /**
         * On the way to a job or looking for earth, with nothing begun: what somebody close by stands and waits for goes over first.
         * Not when the wall waits for something in this pack, and nobody who is asked for earth stops looking for it. One plan for each gift at the most.
         */
        private boolean turnsRound(EntityPlayerMPFake p) {
            if (asked == null || asked == turned || pillarTop != null || !p.onGround() || child == climb || !asked.open()
                    || !(child instanceof EarthLoad ? !asked.item().equals("dirt") : child instanceof Follow || child instanceof Hop || child instanceof Walk)) return false;
            int now = level.getServer().getTickCount();
            double away = p.distanceTo(asked.recipient()), left = child instanceof EarthLoad ? -1 : heading == null ? 0 : Math.sqrt(p.distanceToSqr(Vec3.atBottomCenterOf(heading)));
            if (!CrewGift.turns(away, left, now - turnedAt) || keepsAsked(now)) return false;
            turned = asked;
            if (awaited(p, asked.item()) || !child.yieldForRetreat(p)) return false;
            turnedAt = now;
            Olympus.LOG.info("event=crew_gift_turn donor={} recipient={} item={} away={} left={} way=\"{}\"", agent.alias(), asked.recipient().getScoreboardName(),
                    asked.item(), Math.round(away), Math.round(left), child.detail());
            return true;
        }

        /** Between two jobs: bring what somebody has asked for. Null once there is nothing to bring. */
        private Outcome handOver(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            if (keepsAsked(now)) asked.cancel("in use again");
            if (!asked.open()) {
                asked = null;
                return null;
            }
            turned = asked;
            asked.heard();
            if (!p.onGround()) return Outcome.RUNNING;
            drop();
            if (pillarTop != null) return descend(p);
            // From the roof or a room the known way to the yard comes first.
            if (p.getBlockY() > origin.getY() + 1) {
                exits = 0;
                if (leave(p, null) || offHouse(p, now)) return Outcome.RUNNING;
            }
            if (offered.offers(asked.item(), now)) offered.over();
            String item = asked.item();
            child = asked.give(to -> before(p, to), () -> awaited(p, item));
            giving = asked;
            asked = null;
            reason = child.detail();
            return Outcome.RUNNING;
        }

        private Outcome walkTo(EntityPlayerMPFake p, BlockPos stance) {
            // A higher ridge is accessible only when the crew knows a route up and back to the pillar.
            if (pillarTop != null && Math.abs(stance.getY() - pillarTop.getY()) > 1) {
                if (stance.getY() < pillarTop.getY() && !stance.equals(post) || route(stance, pillarTop, 600).size() <= 1) return descend(p);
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
            rest(child, YardStride.REST);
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
                rest(child, YardStride.COLUMN);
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
            // A pillar that grows with the wall keeps its foot, or half of it would be left standing.
            if (pillarBase == null || !pending[0].equals(pillarTop)) pillarBase = pending[0];
            pillarTop = pending[1];
            own(pending[0], pendingSteps);
            child = SchematicPillar.up(tasks.claims(), scaffold, pending[0], pending[1], pendingSteps).with(hand);
            pending = null;
            return Outcome.RUNNING;
        }

        /** A wall can hide a nearby foundation. End the walk as soon as a click can be planned. */
        private RoundWalk floorLook(BlockPos pos) {
            return new RoundWalk(yard(), yard().shows(pos, finished(pos.above()) && !sight.known(pos)), pos, p -> {
                if (job != null && job.target() >= 0 && done.get(job.target())) return true;
                if (!p.isWithinBlockInteractionRange(pos, 0)) return false;
                var budget = new int[]{take(2)};
                return observed(p, pos, budget) && (!level.getBlockState(pos).isAir() || observed(p, pos.below(), budget));
            });
        }

        /** From the yard: the house stands between here and the cell. */
        private boolean walled(BlockPos here, BlockPos pos) {
            if (away(here) == 0) return false;
            var way = FloorWay.way(plan.width(), plan.length(), yard().spot(here), yard().shows(pos, false), SchematicBuild.this::column, Set.of());
            return way.size() > 1 && !FloorWay.straight(way.getFirst(), way.getLast(), SchematicBuild.this::column, Set.of());
        }

        /** Goes to see a room before the crew calls the house finished, by known ground and at most eight stretches of it. */
        private final class RoomLook implements Skill {
            private final BlockPos pos;
            private Skill leg;
            private int ticks, settle, legs, rounds;
            private boolean last;

            RoomLook(BlockPos pos) { this.pos = pos; }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                // Nobody stops halfway through a door.
                if (!(leg instanceof SiteExit) && (sight.known(pos) || observed(p, pos, new int[]{take(1)}))) return seen(p);
                // Not in the middle of a jump. In water nobody ever stands, so ten seconds later it ends all the same.
                if (++ticks > 1200 && (p.onGround() || ticks > 1400)) return shut(p);
                if (leg != null) {
                    var outcome = leg.tick(p);
                    if (outcome == Outcome.RUNNING) return Outcome.RUNNING;
                    leg.stop(p);
                    if (leg instanceof SiteExit door) passed(door, outcome);
                    leg = null;
                    settle = 60;
                }
                // The sweep needs about this long to go round once.
                if (settle > 0) { settle--; return Outcome.RUNNING; }
                if (!p.onGround()) return Outcome.RUNNING;
                if (last || legs++ == 8) return shut(p);
                if ((leg = door(p, pos)) != null) return Outcome.RUNNING;
                var way = way(p);
                var sure = SchematicScout.sure(ground(), way);
                var behind = SchematicScout.behindDoor(drawing, way);
                if (sure.size() > 1) leg = new Follow(sure);
                // The next stride has not been seen yet. The sweep gets there while the worker stands still.
                else if (behind == null && rounds++ < 2) settle = 60;
                else {
                    // Only a door is in the way that stands open or did not open. The surface navigator goes through an open
                    // one. Or it may know another way.
                    last = behind == null;
                    leg = new Walk(behind == null ? pos : new BlockPos(behind.x(), behind.y(), behind.z()), 1.2);
                }
                return Outcome.RUNNING;
            }

            private final SchematicScout.Drawing drawing = new SchematicScout.Drawing() {
                private BlockPos at(SchematicRoute.Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }
                private BlockState drawn(SchematicRoute.Cell c) {
                    int t = targetAt(at(c));
                    return t < 0 ? Blocks.AIR.defaultBlockState() : plan.state(plan.targets.get(t));
                }
                @Override public boolean seen(SchematicRoute.Cell c) { return sight.known(at(c)); }
                @Override public boolean within(SchematicRoute.Cell c) { return away(at(c)) == 0 && c.y() >= origin.getY(); }
                @Override public boolean door(SchematicRoute.Cell c) { return drawn(c).is(BlockTags.WOODEN_DOORS); }
                @Override public boolean gate(SchematicRoute.Cell c) { return drawn(c).is(BlockTags.FENCE_GATES); }
                @Override public boolean solid(SchematicRoute.Cell c) { return !door(c) && !gate(c) && !drawn(c).getCollisionShape(level, at(c)).isEmpty(); }
            };

            private List<SchematicRoute.Step> way(EntityPlayerMPFake p) {
                var low = origin.offset(-MARGIN, 0, -MARGIN).atY(Math.min(origin.getY() - 3, p.getBlockY() - 1));
                return SchematicRoute.find(new SchematicScout(ground(), drawing, origin.getY()), cell(p.blockPosition()), p.getY(), cell(pos), cell(low),
                        cell(origin.offset(plan.width() + MARGIN - 1, plan.height() + 1, plan.length() + MARGIN - 1)), ROUTE_EXPANSIONS);
            }

            /** Snow and stray blocks in there are found by the next pass over the site. */
            private Outcome seen(EntityPlayerMPFake p) {
                stop(p);
                finalSnowChecks = Math.max(finalSnowChecks, plan.indoorAir.length + unseen.size() / RESCAN_PER_TICK * 32 + 32);
                return Outcome.SUCCESS;
            }

            /** No way in from here. The cells beside it have none either. */
            private Outcome shut(EntityPlayerMPFake p) {
                stop(p);
                for (var near : BlockPos.betweenClosed(pos.offset(-2, -1, -2), pos.offset(2, 1, 2))) shut.add(near.immutable());
                dead++;
                Olympus.LOG.info("event=schematic_room_unseen agent={} at={}", agent.alias(), pos.toShortString());
                return Outcome.FAILED;
            }

            @Override public String detail() { return "looking into the room at " + pos.toShortString(); }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return leg == null || leg.yieldForRetreat(p); }
            @Override public void stop(EntityPlayerMPFake p) { if (leg != null) leg.stop(p); }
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
                var climb = climbOn(p, held, pillarTop, rise, existing, job.item());
                if (climb == null || !climb.ready()) break;
                var steps = climb.steps();
                // Keep the original base for the return trip. Every new step
                // still needs its own jump, claim, real click and payment.
                own(pillarTop, steps);
                child = SchematicPillar.up(tasks.claims(), scaffold, pillarTop, top, steps).with(hand);
                pillarTop = top;
                aim = found;
                stances = null;
                return true;
            }
            return false;
        }

        /** The columns beside a block, those first whose top shows it wherever one comes to stand up there. The look from the
         * very middle often passes an edge by a finger's breadth, and then the climb was for nothing. Four rays for each of
         * the columns within reach at most, once for each climb. */
        private List<BlockPos[]> clearest(EntityPlayerMPFake p, BlockPos pos) {
            var clear = new ArrayList<BlockPos[]>();
            var rest = new ArrayList<BlockPos[]>();
            var middle = Vec3.atCenterOf(pos);
            for (var column : columns(p, pos)) {
                var eye = SchematicPlace.eye(level, column[1]);
                boolean sure = eye.distanceTo(middle) <= SchematicPlace.REACH - 0.3;
                for (int k = 0; k < 4 && sure; k++) {
                    var hit = SchematicPlace.ray(p, eye.add((k & 1) == 0 ? 0.2 : -0.2, 0, (k & 2) == 0 ? 0.2 : -0.2), middle);
                    sure = hit != null && hit.getBlockPos().equals(pos);
                }
                (sure ? clear : rest).add(column);
            }
            clear.addAll(rest);
            return clear;
        }

        /** No footing sees a block to break. Pillar up beside it with spare scaffold, as for a placement. With nothing in the
         * pack to climb with, dig earth for it first. */
        private boolean pillarTo(EntityPlayerMPFake p, BlockPos pos) {
            noClimb = "";
            if (pillarTop != null || pos.getY() <= p.getBlockY() && pos.getY() == origin.getY()) return false;
            var held = SchematicSupply.held(p);
            int taken = 0, cutOff = 0, hidden = 0;
            for (var column : clearest(p, pos)) {
                if (crowded(column[0]) || Place.occupied(p, column[0])) { taken++; continue; }
                if (!reachable(column[0]) || pit(column[0])) { cutOff++; continue; }
                var eye = SchematicPlace.eye(level, column[1]);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                if (hidden(p, eye, pos) || cutPillars.blind(pos, column[1])) { hidden++; continue; }
                int height = column[1].getY() - column[0].getY();
                var climb = climbOn(p, held, column[0], height, 0, job.item());
                if (climb != null && !climb.ready() && saws(p, climb)) return true;
                var steps = climb == null || !climb.ready() ? null : climb.steps();
                String logs = steps == null && TreeRest.grown(level.getBlockState(pos)) ? timberFor(held, height) : null;
                if (logs != null) steps = Collections.nCopies(height, logs);
                if (steps == null) {
                    unpaid = height;
                    noClimb = "has " + held.getOrDefault("dirt", 0) + " earth for a climb of " + height;
                    // For a block of the house that waits behind this one, or for a support left up at the roof.
                    if (job.kind() != Kind.PLACE && job.kind() != Kind.REMOVE) return false;
                    fetch(p, "dirt");
                    return true;
                }
                pending = column;
                pendingSteps = steps;
                cutPillars.climb(pos);
                return true;
            }
            // The state that came closest to a climb tells most.
            noClimb = taken > 0 ? TAKEN : cutOff > 0 ? NO_FOOT
                    : hidden > 0 ? "hidden from every climb" : "no free column known";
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
            if (claimedFix.contains(leaf) || avoid.getOrDefault(leaf, 0) > level.getServer().getTickCount()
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

        /** Whether the crew knows a way there on foot. */
        private boolean connected(EntityPlayerMPFake p, BlockPos feet) {
            return p.blockPosition().equals(feet) || route(p, feet, 600).size() > 1;
        }

        /**
         * No pillar beside this block is known. The air up there may simply be unseen: look up at it from here, then from
         * the other sides of the house. At most four looks a job, and none where everything round the block is known.
         */
        private boolean gaze(EntityPlayerMPFake p, BlockPos pos) {
            if (looks + gazes >= 4 || pillarTop != null || !p.onGround() || pos.getY() < origin.getY() + 2) return false;
            var unseen = SupportPlan.unseen(ground(), cell(pos), origin.getY());
            if (unseen.isEmpty()) return false;
            BlockPos from = null;
            if (gazes++ > 0) {
                var spot = SupportPlan.lookout(unseen, cell(pos), cell(p.blockPosition()), cell(origin),
                        cell(origin.offset(plan.width() - 1, 0, plan.length() - 1)), 4);
                if (spot == null) return false;
                from = new BlockPos(spot.x(), spot.y(), spot.z());
            }
            child = new Survey(p, pos, from);
            reason = "looking for a place to climb to " + pos.toShortString();
            return true;
        }

        /** Walk round the house if need be, then look up at the air round one block. */
        private final class Survey implements Skill {
            private final BlockPos pos;
            private final Walk walk;
            private final Set<SchematicRoute.Cell> tried = new HashSet<>();
            private final int limit;
            private boolean there;
            private int ticks, looks, airborne;

            Survey(EntityPlayerMPFake p, BlockPos pos, BlockPos from) {
                this.pos = pos;
                there = from == null;
                // On a slope the ground out there lies over the floor or under it. At a lodge of the 25th that place was three to five blocks
                // down in the hill, and more than half of the time of these walks went round it in vain.
                walk = there ? null : level(p, from) ? new Walk(from, 2.5) : new Walk(from, 2.5).overland(new Downhill());
                limit = there ? 0 : 60 + (int) (Math.sqrt(p.blockPosition().distSqr(from)) * 14);
            }

            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (!there) {
                    var result = walk.tick(p);
                    if (result == Outcome.RUNNING && ++ticks <= limit) return result;
                    walk.stop(p);
                    there = true;
                }
                // Whoever floats in water comes to no rest. Ten seconds, then somebody else may look.
                if (!p.onGround()) return ++airborne > 200 ? Outcome.SUCCESS : Outcome.RUNNING;
                // Three columns of seven rays a tick, each of the 56 columns a few times at most.
                for (int i = 0; i < 3; i++) {
                    var next = SupportPlan.unseen(ground(), cell(pos), origin.getY()).stream().filter(c -> !tried.contains(c)).findFirst().orElse(null);
                    if (next == null || ++looks > 90) return Outcome.SUCCESS;
                    tried.add(next);
                    sight.glance(p, new BlockPos(next.x(), next.y() - 1, next.z()));
                }
                return Outcome.RUNNING;
            }

            @Override public String detail() { return "looking for a place to climb to " + pos.toShortString(); }
            @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return there || walk.yieldForRetreat(p); }
            @Override public void stop(EntityPlayerMPFake p) { if (walk != null) walk.stop(p); }
        }

        /** Generic approach for clearing: any stance that sees the block. */
        private Outcome approach(EntityPlayerMPFake p, BlockPos pos, String unused) {
            var climbing = pillarStep(p);
            if (climbing != null) return climbing;
            int now = level.getServer().getTickCount();
            if (job != cutJob) { cutJob = job; cutSince = now; }
            // Whatever goes wrong on the way: nobody keeps a block from the others for longer than a minute.
            if (now - cutSince > CutPillars.HOLD && p.onGround()) {
                defer(p, 600, "cannot reach " + pos.toShortString() + " in a minute");
                return Outcome.RUNNING;
            }
            if (now >= nextDoor) {
                child = door(p, pos);
                if (child == null) nextDoor = now + 20;
                else {
                    heading = null;
                    reason = child.detail();
                    return Outcome.RUNNING;
                }
            }
            boolean shaft = false;
            // Somebody has come to rest beside it meanwhile.
            if (stances == null && job.kind() == Kind.REMOVE && pillarTop == null && nearer(this, pos, now)) {
                pass(pos, 60);
                return Outcome.RUNNING;
            }
            if (stances == null) { stances = known(p, stances(p, pos), feet -> feet); cursor = climbs = 0; veil = null; }
            while (cursor < stances.size()) {
                var feet = stances.get(cursor++);
                if (feet.equals(failedCutFrom) || feet.below().equals(pos) || !available(p, feet)) continue;
                if (job.kind() == Kind.REMOVE && pos.getY() < origin.getY() + 2 && pits.strands(feet, feet.getY(), pos)) continue;
                // Nobody walks up onto a crown, a roof or a wall. Take a known way up, or climb beside it.
                if (feet.getY() > p.getBlockY() + 1 && pillarTop == null && (climbs > 3 || !connected(p, feet))) {
                    climbs++;
                    continue;
                }
                var eye = SchematicPlace.eye(level, feet);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                if (hidden(p, eye, pos) || hole(p, feet)) continue;
                // A step left in a closed shaft is not worth getting shut in again.
                if (job.kind() == Kind.REMOVE && pits.trap(p, feet, level.getServer().getTickCount())) { shaft = true; continue; }
                if (++attempts > 12) break;
                if (noReturn(p, feet)) return Outcome.RUNNING;
                heading = feet;
                child = hop(p, feet);
                return Outcome.RUNNING;
            }
            // Nothing from up here. Come down first, as for a block to lay, and then look for a footing or a place to climb.
            if (pillarTop != null && cutPillars.again(pos, pillarTop)) {
                stances = null;
                attempts = 0;
                return descend(p);
            }
            noClimb = "no footing after twelve tries";
            if (attempts <= 12 && (pillarTo(p, pos) || gaze(p, pos))) return Outcome.RUNNING;
            if (timber.contains(pos) && veil != null && part(veil) || steps(p)) return Outcome.RUNNING;
            // Nobody goes down into a ditch for one board either.
            if ((shaft || job.kind() == Kind.REMOVE && frontier >= n && FoundationWork.remains(pos.getY(), origin.getY()))
                    && fillTries.merge(pos, 1, Integer::sum) >= FILL_TRIES) {
                Olympus.LOG.info("event=schematic_step_left agent={} at={}", agent.alias(), pos.toShortString());
                abandoned.put(pos, true);
                outstanding.remove(pos);
                scaffold.remove(pos);
                helperOf.remove(pos);
                release(job);
                job = null;
                return Outcome.RUNNING;
            }
            // Not from up on a pillar for other work, and not while only the way there is closed. Those pass by themselves.
            if (job.kind() == Kind.REMOVE && scaffold.contains(pos) && pillarTop == null && !noClimb.equals(TAKEN) && !noClimb.equals(NO_FOOT))
                hiddenTops.missed(pos, scaffold);
            // With the house done there is nothing else to do meanwhile, and the others move about.
            defer(p, frontier >= n || few() ? 160 : 600, "cannot reach " + pos.toShortString() + (noClimb.isEmpty() ? "" : ": " + noClimb));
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
                defer(p, roomAt(p, job.pos(), level.getServer().getTickCount()), ROOM + job.pos().toShortString());
                return Outcome.RUNNING;
            }
            // Nothing that stands gives this state, whatever the footing. The temporary face comes first, without a search in vain.
            if (target != null && target.mode() == Mode.PLACE && facing(job.target(), level.getServer().getTickCount()) == ASKEW && helper(p))
                return Outcome.RUNNING;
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
                    stances = known(p, stances(p, job.pos()), feet -> feet);
                    cursor = climbs = 0;
                    lofty = null;
                }
                int standing = p.blockPosition().getY();
                while (cursor < stances.size() && budget[0] > 0) {
                    var feet = stances.get(cursor);
                    if (feet.equals(missedFrom) || !available(p, feet)) { cursor++; continue; }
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
                    columns = ground ? new ArrayList<>() : known(p, columns(p, job.pos()), column -> column[0]);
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
                    var climb = climbOn(p, held, column[0], height, 0, job.item());
                    unpaid = height;
                    if (climb != null && !climb.ready() && saws(p, climb)) return Outcome.RUNNING;
                    if (climb == null || !climb.ready()) return earthToClimb(p);
                    aim = found;
                    pending = column;
                    pendingSteps = climb.steps();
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
                        var climb = climbOn(p, held, across[0], height, 0, job.item());
                        unpaid = height;
                        if (climb != null && !climb.ready() && saws(p, climb)) return Outcome.RUNNING;
                        if (climb == null || !climb.ready()) return earthToClimb(p);
                        // Revisiting the same view will not uncover a new route until the build changes.
                        if (lookout) observedAt[job.target()] = confirmed;
                        aim = null;
                        stances = null;
                        cursor = 0;
                        pending = across;
                        pendingSteps = climb.steps();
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
            if (lookUnder(p)) return Outcome.RUNNING;
            if (target != null && sunk(job.target())) { drop(); return Outcome.RUNNING; }
            var dark = dark();
            // Without a face no footing helps. With one, the other side of the wall may: a door turns with the builder.
            if (target != null && facing(job.target(), level.getServer().getTickCount()) == FACED && lookRound(p, dark)) return Outcome.RUNNING;
            if (job.kind() != Kind.TEMP && steps(p) || job.kind() == Kind.PLACE && helper(p)) return Outcome.RUNNING;
            if (job.kind() == Kind.PLACE && tries[job.target()] % 8 == 0)
                Olympus.LOG.info("event=schematic_no_click agent={} at={} from={} stances={} columns={}", agent.alias(),
                        job.pos().toShortString(), p.blockPosition().toShortString(), stances == null ? 0 : stances.size(),
                        columns == null ? 0 : columns.size());
            // Early in a survey the crew may not yet have seen headroom for
            // even one pillar. Let the first landing retry a nearby wall cell
            // before the crew builds past it and has to climb a second time.
            boolean surveying = columns != null && columns.isEmpty() && p.isWithinBlockInteractionRange(job.pos(), 0);
            var cause = !dark.isEmpty() && closest.ordinal() <= ClickStats.Miss.FAR.ordinal() ? ClickStats.Miss.UNSEEN : closest;
            // A resumed order starts without having seen any ground. The first walk past shows it, so ask again soon.
            boolean early = cause == ClickStats.Miss.UNSEEN && stances != null && stances.isEmpty() && columns != null && columns.isEmpty();
            int retry = target == null || tries[job.target()] >= (early ? NearbyWork.PATIENCE - 1 : 1) ? 300
                    : target.y() == 0 || surveying ? 20 : early ? 60 : 300;
            // There is a click, only this builder knows no way up to it. That is no miss for the others.
            if (lofty != null) defer(p, 300, NO_WAY + lofty.toShortString() + " to lay " + job.pos().toShortString());
            else defer(p, retry, "no reachable click for " + job.pos().toShortString() + ": " + cause.words);
            return Outcome.RUNNING;
        }

        /**
         * No click because nobody has had a proper look. A gap in the ground is judged from beside it, not from across the
         * yard. A tile over ground that nobody has seen is first looked at from where a look gets under the wall.
         */
        private boolean lookUnder(EntityPlayerMPFake p) {
            var pos = job.pos();
            if (pillarTop != null || !p.onGround() || Math.abs(p.getBlockY() - origin.getY()) > 2) return false;
            if (job.kind() == Kind.FILL) {
                if (surveyedFloor || p.isWithinBlockInteractionRange(pos, 0)) return false;
                surveyedFloor = true;
                child = floorLook(pos.atY(origin.getY()));
                reason = "walking over to a gap under the floor";
                again();
                return true;
            }
            var below = pos.below();
            if (job.kind() != Kind.PLACE || !plan.grounded || pos.getY() != origin.getY() || !passable(pos) || sight.known(below) || ++peers > 3) return false;
            if (!sight.peek(p, below)) {
                var feet = groundwork.vantage(stances(p, pos).stream().filter(at -> !at.equals(p.blockPosition()) && available(p, at)
                        && !hole(p, at)).limit(FoundationWork.STANCES).map(SchematicBuild::cell).toList(), SchematicPlace.EYE, 5, cell(below));
                if (feet == null) return false;
                child = hop(p, pos(feet));
                reason = "looking under the wall at " + pos.toShortString();
                again();
                return true;
            }
            foundation(pos);
            if (footing.contains(below)) drop();
            else again();
            return true;
        }

        /** Search once more, with what has been seen since. */
        private void again() {
            stances = null;
            columns = null;
            cursor = columnCursor = climbs = boards = 0;
            triedHere = false;
            aim = null;
        }

        private List<BlockPos> dark() {
            return job.kind() != Kind.PLACE || job.pos().getY() <= origin.getY() ? List.of()
                    : ClickSurvey.dark(cell(job.pos()), origin.getY() - 1, c -> sight.known(new BlockPos(c.x(), c.y(), c.z())),
                    c -> passable(new BlockPos(c.x(), c.y(), c.z()))).stream().map(c -> new BlockPos(c.x(), c.y(), c.z())).toList();
        }

        private List<FloorWay.Spot> wayTo(EntityPlayerMPFake p, FloorWay.Goal goal) {
            return FloorWay.way(plan.width(), plan.length(), yard().spot(p.blockPosition()), goal, SchematicBuild.this::column, Set.of());
        }

        /** Whether a block of the house stands before the eyes of somebody on its ground floor. */
        private boolean opaque(int x, int z) { return stands(origin.offset(x, 2, z)); }

        /** What nobody has seen is no footing, and from here it stays unseen. Go round to that side with the block in hand
         * and look before giving it up. Two walks for one job at most, and one to each place in half a minute. */
        private boolean lookRound(EntityPlayerMPFake p, List<BlockPos> dark) {
            if (dark.isEmpty() || pillarTop != null || !p.onGround() || looks >= 2) return false;
            // From the bottom of a ditch before the door it shows nothing. The way out of there comes first.
            // This is about the ground floor. From a roof one sees over the walls, and of a huge site nobody knows the ways.
            boolean indoors = away(p.blockPosition()) == 0 && p.getBlockY() <= origin.getY() + 1 && FloorWay.answers(plan.width(), plan.length());
            if (p.getBlockY() < origin.getY() && !pits.room(p, level.getServer().getTickCount(), false).open()) return false;
            var beside = yard().shows(job.pos(), false);
            // Indoors nothing shows of the ground behind a finished wall, only what lies past a gap or a low one.
            var unseen = dark.stream().map(at -> yard().spot(at)).distinct().toList();
            FloorWay.Goal goal = indoors ? at -> beside.at(at) && unseen.stream().anyMatch(to -> FloorWay.looks(at, to, this::opaque)) : beside;
            var place = job.pos();
            var inside = indoors ? wayTo(p, goal) : List.<FloorWay.Spot>of();
            // A low cell shows from the floor or the lawn beside it, which may be indoors. The upper ones show from the yard.
            if (looks > 0 || job.pos().getY() > origin.getY() + 3 || indoors && inside.isEmpty()) {
                var view = survey.view(cell(job.pos().subtract(origin)), cell(p.blockPosition().subtract(origin)), level.getServer().getTickCount());
                if (view == null) return false;
                place = origin.offset(view.x(), view.y(), view.z());
                var spot = new FloorWay.Spot(view.x(), view.z());
                goal = at -> Math.abs(at.x() - spot.x()) <= 1 && Math.abs(at.z() - spot.z()) <= 1;
                if (indoors) {
                    // The ground behind the door first. A walk to a place out there waits in the room as long as nobody has seen it.
                    boolean leaves = outFirst(p, level.getServer().getTickCount());
                    // Shut in, or a ditch before the door. Walking up and down in the room shows nothing new.
                    if (leaves || wayTo(p, goal).isEmpty()) {
                        survey.free(view);
                        return leaves;
                    }
                }
            } else if (indoors) {
                // Turning to each column behind the walls would take two seconds.
                var last = inside.getLast();
                dark = dark.stream().filter(at -> FloorWay.looks(last, yard().spot(at), this::opaque)).toList();
            }
            looks++;
            child = new ClickLook(new RoundWalk(yard(), goal, place, null, !indoors), job.pos(), sight, dark);
            reason = child.detail();
            heading = null;
            stances = null;
            columns = null;
            cursor = columnCursor = 0;
            triedHere = false;
            return true;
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
            var found = SchematicPlace.plan(p, feet, job.pos(), want, stack, budget);
            // Without rays left the same footing is tried again in the next tick. That is no answer.
            if (SchematicPlace.miss != ClickStats.Miss.RAYS && SchematicPlace.miss.ordinal() > closest.ordinal()) closest = SchematicPlace.miss;
            return found;
        }

        private Outcome click(EntityPlayerMPFake p, String item) {
            int now = level.getServer().getTickCount();
            if (!hand.ready(now)) return Outcome.RUNNING;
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
            if (target != null && target.y() == 0 && plan.grounded && target.mode() != Mode.BUCKET && level.getBlockState(pos).isAir()) {
                var below = pos.below();
                if (!sight.known(below)) {
                    var hit = Sight.soil(p, Vec3.atBottomCenterOf(pos).add(0, -0.02, 0));
                    if (hit != null && (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                            || hit.getBlockPos().equals(below))) sight.learn(below);
                    else if (lookUnder(p)) return Outcome.RUNNING;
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
                    hand.clicked(now);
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
                        hand.clicked(now);
                        placements++;
                        paidHere.set(job.target());
                    } else if (++missed > 6) defer(p, 300, "cannot use the tool at " + pos.toShortString());
                    return Outcome.RUNNING;
                }
                var result = SchematicPlace.click(p, pos, job.want(), s, aim);
                if (result != SchematicPlace.Click.MISSED) hand.clicked(now);
                switch (result) {
                    case PLACED -> {
                        placements++;
                        aim = null;
                        if (job.kind() == Kind.PLACE) {
                            paidHere.set(job.target());
                            tasks.storage().laid(p, pos, StudioDesigns.title(plan.name));
                            return Outcome.RUNNING;
                        }
                        if (job.kind() == Kind.FILL) {
                            footing.remove(pos);
                            stir(pos);
                        }
                        if (job.kind() == Kind.TEMP) {
                            if (job.temp() >= 0) {
                                tempPlaced.set(job.temp());
                                propOf.put(pos.immutable(), job.temp());
                            }
                            outstanding.add(pos.immutable());
                            stats.face();
                            stir(pos);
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
                        var kept = aim;
                        boolean crossing = SchematicPlace.miss == ClickStats.Miss.MATE;
                        aim = result == SchematicPlace.Click.MISSED && missed == 0 && target != null
                                && target.mode() == Mode.PLACE ? SchematicPlace.plan(p, p.blockPosition(),
                                pos, job.want(), p.getInventory().getItem(s), new int[]{take(96)}) : null;
                        // Whoever walks through the line has passed sooner than another footing is found.
                        if (aim == null && crossing && ++passing <= 10) {
                            aim = kept;
                            return Outcome.RUNNING;
                        }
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
            reason = "waiting for " + inside.getScoreboardName() + " to come out from under " + pos.toShortString();
            drop();
            return Outcome.RUNNING;
        }

        /** A placed block needs one more use. Only the next survey of its actual state can finish the job. */
        private Outcome finishClick(EntityPlayerMPFake p, BlockPos pos, int toolSlot, boolean strip) {
            if (!p.onGround() || !p.isWithinBlockInteractionRange(pos, 0)) return approach(p, pos, null);
            int now = level.getServer().getTickCount();
            if (!hand.ready(now)) return Outcome.RUNNING;
            if (++clicksLeft > 32) defer(p, 300, "could not adjust " + pos.toShortString());
            else if (tasks.claims().acquire(p, pos, this)) {
                try {
                    if (toolSlot >= 0 && !Craft.select(p, toolSlot)) return Outcome.RUNNING;
                    if (!SchematicPlace.toggle(p, pos, strip)) return approach(p, pos, null);
                    hand.clicked(now);
                } finally {
                    tasks.claims().release(this);
                }
            }
            return Outcome.RUNNING;
        }

        /** The property that one more use of the placed block would bring closer to the plan, or null. */
        private String toggle(Target target, BlockState actual) {
            var want = SchematicRules.State.parse(BlockStateParser.serialize(plan.state(target)));
            var have = SchematicRules.State.parse(BlockStateParser.serialize(actual));
            for (var e : want.properties().entrySet()) {
                if (SchematicRules.policy(want.id(), e.getKey()) != SchematicRules.Policy.CLICK) continue;
                String now = have.properties().get(e.getKey());
                if (now == null || now.equals(e.getValue())) continue;
                if (SchematicRules.clicks(want.id(), e.getKey(), now, e.getValue()) > 0) return e.getKey();
            }
            return null;
        }
    }

    private static boolean rests(EntityPlayerMPFake p, Vec3 middle, double near) {
        var v = p.getDeltaMovement();
        return p.onGround() && Math.abs(p.getY() - middle.y) < 0.05 && YardStride.rests(middle.x - p.getX(), middle.z - p.getZ(), v.x, v.z, near);
    }

    /** A short stance change on the navigator. Fails as soon as the navigator finds no way. */
    private final class Hop implements Skill {
        private final BlockPos feet;
        private final Navigator route = new Navigator();
        private int ticks, still, stall, limit;
        private Vec3 anchor;
        private boolean keys;
        /** Only to work from there. A click is aimed again from where the body comes to rest, and needs no middle of a cell. */
        private double rest;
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
            if (rest > 0 && rests(p, goal, rest)) return Outcome.SUCCESS;
            if (ticks == 1) lane = lane(p, y);
            if (lane != null) {
                var paced = !wide || ticks % 4 != 0 || YardStride.line(ground(), cell(feet), p.getX(), p.getY(), p.getZ()) ? lane.pace(p) : null;
                if (paced != null) return paced;
                lane = null;
            }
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

        /** The way there where it needs no search: the cell beside this one, or a clear line over level ground. */
        private Follow lane;
        private boolean wide;

        private Follow lane(EntityPlayerMPFake p, double y) {
            var here = cell(p.blockPosition());
            var to = cell(feet);
            double stands = ground().stand(here);
            if (!p.onGround() || here.equals(to) || !(Math.abs(stands - p.getY()) < 0.1) || stands - y > SchematicRoute.SAFE_DROP) return null;
            wide = Math.abs(to.x() - here.x()) + Math.abs(to.z() - here.z()) != 1;
            if (wide && (Math.abs(y - p.getY()) > 0.1 || !YardStride.line(ground(), to, p.getX(), p.getY(), p.getZ()))) return null;
            var follow = new Follow(List.of(new SchematicRoute.Step(here, stands, null), new SchematicRoute.Step(to, y, null)));
            follow.rest = rest;
            return follow;
        }

        private boolean stopped(EntityPlayerMPFake p) {
            return p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2;
        }

        /** Whether a block there would stand in the way. */
        boolean crosses(EntityPlayerMPFake p, BlockPos at) {
            return at.equals(feet) || at.equals(feet.above())
                    || WorkInPassing.crosses(p.getX(), p.getY(), p.getZ(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, cell(at));
        }

        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { stop(p); return true; }
        @Override public void stop(EntityPlayerMPFake p) { Foothold.brokenOff(p, "a step to " + feet.toShortString()); route.stop(p); Survival.inputs(p).setForward(0).setStrafing(0); }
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

    /** From up there nothing the crew knows leads down to that place. Better no step than one into a shaft. */
    private static final class NoWay implements Skill {
        @Override public Outcome tick(EntityPlayerMPFake p) { return Outcome.FAILED; }
        @Override public String detail() { return "no known way down from here"; }
        @Override public void stop(EntityPlayerMPFake p) {}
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
        /** As for a hop. */
        private double rest;
        /** In place of the navigator's own way, which stays the second choice. */
        private boolean shortcut;
        private String detail = "following the yard route";

        Follow(List<SchematicRoute.Step> steps) { this.steps = steps; }

        /** Whether a block there would stand in the way. */
        boolean crosses(EntityPlayerMPFake p, BlockPos at) {
            if (WorkInPassing.crosses(steps, index, cell(at))) return true;
            var end = steps.get(Math.max(index, far));
            return WorkInPassing.crosses(p.getX(), p.getY(), p.getZ(), end.feet().x() + 0.5, end.y(), end.feet().z() + 0.5, cell(at));
        }

        /** The end of the present straight stretch, chosen once where it begins. */
        private int far;
        private boolean single;

        /** Walks with its own keys, see {@link YardPace}. After a stall the navigator goes on. */
        private boolean swift = true;

        /** Over footing the crew knows, without a stop at a corner, a step or an edge. Null leaves this tick to the navigator. */
        private Outcome pace(EntityPlayerMPFake p) {
            if (!swift || !healthy(p) || !YardPace.plain(p)) return null;
            var yard = ground();
            if (p.onGround()) {
                // A body at full speed may come down a step or two farther on.
                for (int i = Math.min(index + 2, steps.size() - 1); i > index; i--) {
                    var at = steps.get(i);
                    if (at.ladder() != null || at.feet().x() != p.getBlockX() || at.feet().z() != p.getBlockZ() || Math.abs(at.y() - p.getY()) > 0.1
                            || steps.get(i - 1).ladder() != null) continue;
                    if (i > far || steps.get(i - 1).y() - at.y() > 0.6) turn(i, i);
                    break;
                }
                if (far < index) far = YardStride.reach(yard, steps, index, p.getX(), p.getY(), p.getZ());
                if (far < steps.size() - 1 && near(p, steps.get(far), 0.4)) {
                    turn(far + 1, 0);
                    far = YardStride.reach(yard, steps, index, p.getX(), p.getY(), p.getZ());
                } else if (far < steps.size() - 1 && near(p, steps.get(far), 2.5)) {
                    // Round the corner as soon as the line past it is clear.
                    far = YardStride.reach(yard, steps, far, p.getX(), p.getY(), p.getZ());
                }
            } else far = Math.max(far, index);
            if (steps.get(index).ladder() != null) { far = index; return null; }
            for (int i = index; i <= far; i++) {
                var feet = new BlockPos(steps.get(i).feet().x(), steps.get(i).feet().y(), steps.get(i).feet().z());
                if (SchematicRoute.intact(yard, steps.get(i - 1), steps.get(i)) && Protection.canWalk(p, feet) && Protection.canWalk(p, feet.above())) continue;
                if (i == index || !p.onGround()) return null;
                far = i - 1;
            }
            var step = steps.get(far);
            boolean last = far == steps.size() - 1;
            var goal = new Vec3(step.feet().x() + 0.5, step.y(), step.feet().z() + 0.5);
            var gap = goal.subtract(p.position());
            if (last && rest > 0 && rests(p, goal, rest)) return Outcome.SUCCESS;
            if (last && p.onGround() && gap.horizontalDistance() < 0.2 && Math.abs(gap.y) < 0.3 && p.getDeltaMovement().horizontalDistance() < 0.03) {
                Survival.inputs(p).setForward(0).setStrafing(0);
                return ++still >= 2 ? Outcome.SUCCESS : Outcome.RUNNING;
            }
            still = 0;
            if (anchor == null || p.position().distanceToSqr(anchor) > 0.0025) { anchor = p.position(); stall = 0; } else stall++;
            ticks++;
            if (p.onGround() && (stall > 10 || ticks > 40 + 10 * (far - index))) {
                swift = false;
                ticks = stall = 0;
                Survival.inputs(p).setForward(0).setStrafing(0);
                return null;
            }
            HoleWatch.wants(p, goal);
            var from = steps.get(far - 1);
            double ax = step.feet().x() - from.feet().x(), az = step.feet().z() - from.feet().z(), size = Math.hypot(ax, az);
            if (far == index && size > 0.5 && (!p.onGround() || gap.y < -0.6)) {
                boolean onward = !last && steps.get(far + 1).ladder() == null && steps.get(far + 1).y() == step.y()
                        && steps.get(far + 1).feet().x() - step.feet().x() == ax && steps.get(far + 1).feet().z() - step.feet().z() == az;
                YardPace.down(p, goal, ax / size, az / size, onward ? 1.2 : 0.25);
            } else if (gap.y > 0.6) YardPace.up(p, goal);
            else YardPace.level(p, goal, last);
            return Outcome.RUNNING;
        }

        private boolean near(EntityPlayerMPFake p, SchematicRoute.Step step, double near) {
            return Math.abs(step.y() - p.getY()) < 0.3 && Math.hypot(step.feet().x() + 0.5 - p.getX(), step.feet().z() + 0.5 - p.getZ()) < near;
        }

        private void turn(int next, int end) {
            index = next;
            far = end;
            ticks = stall = 0;
            anchor = null;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var paced = pace(p);
            if (paced != null) return paced;
            if (far < index) far = single || !p.onGround() ? index
                    : YardStride.reach(ground(), steps, index, p.getX(), p.getY(), p.getZ());
            if (far > index) return stride(p);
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
            if (last && rest > 0 && rests(p, goal, rest)) return Outcome.SUCCESS;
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

        /** A level stretch goes in one line, at a run where there is room. What the navigator refuses goes step by step. */
        private Outcome stride(EntityPlayerMPFake p) {
            boolean last = far == steps.size() - 1;
            var end = steps.get(far);
            var goal = new Vec3(end.feet().x() + 0.5, end.y(), end.feet().z() + 0.5);
            var yard = ground();
            for (int i = index; i <= far; i++) {
                var feet = new BlockPos(steps.get(i).feet().x(), steps.get(i).feet().y(), steps.get(i).feet().z());
                if (!SchematicRoute.intact(yard, steps.get(i - 1), steps.get(i)) || !Protection.canWalk(p, feet)
                        || !Protection.canWalk(p, feet.above())) return singly(p);
            }
            if (++ticks > 40 + 10 * (far - index)) return singly(p);
            var gap = goal.subtract(p.position());
            if (last && rest > 0 && rests(p, goal, rest)) return Outcome.SUCCESS;
            route.onward(!last);
            var result = !last && p.onGround() && gap.horizontalDistance() < 0.4 ? Navigator.Result.ARRIVED : route.leg(p, goal, true);
            if (result == Navigator.Result.ARRIVED) {
                if (last) return p.getDeltaMovement().horizontalDistance() < 0.03 && ++still >= 2 ? Outcome.SUCCESS : Outcome.RUNNING;
                index = far;
                return advance(p);
            }
            still = 0;
            if (anchor == null || p.position().distanceToSqr(anchor) > 0.0025) { anchor = p.position(); stall = 0; }
            return result == Navigator.Result.WALKING && ++stall <= 10 ? Outcome.RUNNING : singly(p);
        }

        /** On from the cell under the feet. Off the route altogether it takes a new one. */
        private Outcome singly(EntityPlayerMPFake p) {
            single = true;
            route.stop(p);
            for (int i = far; i >= index - 1; i--) if (steps.get(i).feet().equals(cell(p.blockPosition()))) {
                index = Math.min(i, steps.size() - 2);
                far = index + 1;
                return advance(p);
            }
            changed = true;
            detail = "left the yard route at " + p.blockPosition().toShortString();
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
        @Override public void stop(EntityPlayerMPFake p) { Foothold.brokenOff(p, "a way of " + steps.size() + " steps"); route.stop(p); Survival.inputs(p).setForward(0).setStrafing(0); }
    }

    /** Pillar up by jumping and placing beneath the feet, or come down by breaking the block underfoot. */
    static final class SchematicPillar implements Skill {
        private final Claims claims;
        private final Set<BlockPos> scaffold;
        private final java.util.function.Predicate<BlockPos> finished;
        private final java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds;
        private final BlockPos base, top;
        /** What the pillar is laid of, from the foot up. */
        private final List<String> steps;
        final boolean down;
        /** The same hand lays other blocks on the way up. */
        private ClickPace hand;
        private int air, ticks, centering;
        private boolean escape;
        private BlockPos landing;
        private BlockPos launch;
        /** The cell that takes no block or leaves no headroom, although it was free when the column was chosen. */
        private BlockPos blocked;

        /** A block goes straight into thin snow or short grass, as for any player. */
        static boolean replaceable(BlockState state) {
            return state.isAir() || state.is(Blocks.SHORT_GRASS) && state.canBeReplaced()
                    || state.is(Blocks.SNOW) && state.getValue(BlockStateProperties.LAYERS) == 1;
        }

        /** Room for the foot of a pillar. In winter that is a yard full of snow: a block takes the place of one layer, and a
         * drift that a player still walks over is cleared first. */
        static boolean footing(BlockState state) {
            return replaceable(state) || state.is(Blocks.SNOW) && state.getValue(BlockStateProperties.LAYERS) <= 5;
        }
        private SchematicBreak cut;
        private BlockPos cutting;
        private String detail;
        /** Enough for one more pillar and the way up a wall. */
        private static final int SPARE_EARTH = 16;

        private SchematicPillar(Claims claims, Set<BlockPos> scaffold, BlockPos base, BlockPos top, List<String> steps, boolean down,
                                java.util.function.Predicate<BlockPos> finished, java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds) {
            this.holds = holds;
            this.claims = claims;
            this.scaffold = scaffold;
            this.finished = finished;
            this.base = base;
            this.top = top;
            this.steps = steps;
            this.down = down;
            detail = down ? "climbing down" : "pillaring up";
        }

        static SchematicPillar up(Claims claims, Set<BlockPos> scaffold, BlockPos base, BlockPos top, List<String> steps) {
            return new SchematicPillar(claims, scaffold, base, top, steps, false, cell -> false, (p, cell) -> false);
        }

        SchematicPillar with(ClickPace hand) {
            this.hand = hand;
            return this;
        }

        static SchematicPillar escape(Claims claims, Set<BlockPos> scaffold, BlockPos base, String block) {
            var step = up(claims, scaffold, base, base.above(), List.of(block));
            step.escape = true;
            return step;
        }

        /** @param holds whether the block under this player keeps them out of a hole. It stays for the crew to build over */
        static SchematicPillar down(Claims claims, Set<BlockPos> scaffold, BlockPos base, java.util.function.Predicate<BlockPos> finished,
                                    java.util.function.BiPredicate<EntityPlayerMPFake, BlockPos> holds) {
            return new SchematicPillar(claims, scaffold, base, null, List.of(), true, finished, holds);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 2400 || !p.isAlive() || p.isInLiquid()) return fail("unsafe pillar");
            return down ? descend(p) : climb(p);
        }

        /** Going up, before the jump and until just before the next block goes under the feet. One hand does both. */
        boolean idleHand() { return climbs() && hand != null && air <= 2; }
        boolean climbs() { return !down && !escape && cut == null; }

        private String block(BlockPos cell) { return steps.get(Math.clamp(cell.getY() - base.getY(), 0, steps.size() - 1)); }

        private Outcome climb(EntityPlayerMPFake p) {
            if (cut != null) {
                var outcome = cut.tick(p);
                if (outcome == Outcome.RUNNING) return outcome;
                cut.stop(p);
                cut = null;
                if (outcome == Outcome.FAILED) return fail("snow at the foot of the pillar");
            }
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
                if (!shared && !YardStride.takeoff(gap.x, gap.z, p.getDeltaMovement().x, p.getDeltaMovement().z)) {
                    if (++centering > 24 || !Follow.healthy(p)) return fail("cannot settle on the column");
                    Navigator.steer(p, gap, gap.horizontalDistance() > 0.18);
                    return Outcome.RUNNING;
                }
                centering = 0;
                Survival.inputs(p).setForward(0).setStrafing(0);
                var head = feet.above(2);
                if (!p.level().getBlockState(head).getCollisionShape(p.level(), head).isEmpty()
                        || !Protection.permits(p, head)) return blocked(p, head, "no headroom");
                var ground = p.level().getBlockState(feet);
                if (!footing(ground) || !Protection.permits(p, feet)) return blocked(p, feet, "obstructed scaffold cell");
                if (slot(p, block(feet)) < 0) return fail("missing scaffold material");
                if (ground.is(Blocks.SNOW) && ground.getValue(BlockStateProperties.LAYERS) > 1) {
                    cut = new SchematicBreak(claims, feet).snowOnly();
                    return Outcome.RUNNING;
                }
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
            if (!footing(state) || !Protection.permits(p, cell)) return fail("scaffold cell changed");
            int slot = slot(p, block(cell));
            if (slot < 0 || !Craft.select(p, slot)) return fail("no " + block(cell) + " for the pillar");
            // In a shared pocket the ray to the middle crosses the other worker.
            // Aim straight down through our own side of the gap instead.
            var point = escape ? new Vec3(p.getX(), cell.getY() - 0.02, p.getZ())
                    : Vec3.atBottomCenterOf(cell).add(0, -0.02, 0);
            var hit = state.isAir() ? null : Sight.aim(p, cell, point);
            if (hit == null) hit = Sight.aim(p, cell.below(), point);
            if (hit == null || hit.getDirection() != Direction.UP
                    || SchematicPlace.predict(p, p.getMainHandItem(), hit, cell) == null) return Outcome.RUNNING;
            int now = p.level().getServer().getTickCount();
            if (hand != null && !hand.ready(now)) return Outcome.RUNNING;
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
                if (hand != null) hand.clicked(now);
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
                boolean landed = false;
                if (p.level().getBlockState(cutting).isAir()) {
                    Survival.inputs(p).setForward(0).setStrafing(0);
                    if (!p.onGround()) return Outcome.RUNNING;
                    // In the tick of the break the body can still count as standing on the block that has just gone.
                    var step = p.blockPosition().below();
                    // With earth to spare nobody waits half a second at the foot for the last block to be picked up.
                    landed = !step.equals(cutting) && scaffold.contains(step)
                            || cut.broken() != null && cut.broken().is(Blocks.DIRT) && p.getInventory().countItem(Items.DIRT) >= SPARE_EARTH;
                }
                var outcome = landed ? Outcome.SUCCESS : cut.tick(p);
                if (outcome == Outcome.RUNNING) return outcome;
                cut.stop(p);
                var below = cut;
                cut = null;
                // The block stays on the list until it is gone. A receipt written meanwhile still names it.
                if (p.level().getBlockState(cutting).isAir()) scaffold.remove(cutting);
                if (outcome == Outcome.FAILED) return fail(below.detail());
                // Landed on the next step. The swing at it starts in the same moment.
                if (!landed) return Outcome.RUNNING;
            }
            if (!p.onGround()) return Outcome.RUNNING;
            var under = p.blockPosition().below();
            if (!scaffold.contains(under) || holds.test(p, under)) return Outcome.SUCCESS;
            // Finished work under the feet, a planned block placed where a pillar once stood, stays.
            if (finished.test(under)) {
                scaffold.remove(under);
                return Outcome.SUCCESS;
            }
            cutting = under.immutable();
            cut = new SchematicBreak(claims, under);
            detail = "taking down the pillar at " + under.toShortString();
            if (cut.tick(p) != Outcome.FAILED) return Outcome.RUNNING;
            detail = cut.detail();
            cut.stop(p);
            cut = null;
            return Outcome.FAILED;
        }

        private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
        /** Names what is in the way, and where. */
        private Outcome blocked(EntityPlayerMPFake p, BlockPos cell, String reason) {
            blocked = cell.immutable();
            return fail(reason + ", " + BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(cell).getBlock()).getPath()
                    + " at " + cell.toShortString());
        }
        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return p.onGround(); }
        @Override public void stop(EntityPlayerMPFake p) {
            if (cut != null) {
                cut.stop(p);
                // An interrupted cut leaves the block standing and on the list, so the crew takes it down.
                if (p.level().getBlockState(cutting).isAir()) scaffold.remove(cutting);
                cut = null;
            }
            Survival.inputs(p).start(ActionType.JUMP, null);
            Survival.inputs(p).setForward(0).setStrafing(0);
            claims.release(this);
        }
    }

    Map<String, Integer> due() { return SchematicPlan.sorted(remaining); }
    int prefilled() { return prefilled; }

    /** What the site can use now, for {@link CrewBalance}. Reads one window of the plan and the packs of the crew. */
    CrewBalance.Site need() {
        int now = level == null ? 0 : level.getServer().getTickCount();
        var held = new HashMap<String, Integer>();
        var hands = new HashMap<CrewBalance.State, Integer>();
        for (var m : members) {
            // Until the survey is over only those at the site count. Somebody nearby may begin it.
            if (m.ended || relieved.contains(m.agent.alias()) || !scannedAll && (m.body == null || away(m.body.blockPosition()) > 16)) continue;
            var state = m.state(now);
            hands.merge(state, 1, Integer::sum);
            if (state != CrewBalance.State.GONE && m.body != null && m.body.isAlive()) SchematicSupply.held(m.body).forEach((item, count) -> held.merge(item, count, Integer::sum));
        }
        var open = new HashMap<String, Integer>();
        if (scannedAll && !cleanup) {
            int other = obstructions.size() + fills.size();
            if (other > 0) open.put("", other);
            for (int k = frontier, left = window; k < n && left > 0; k++) {
                int t = plan.order[k];
                if (done.get(t)) continue;
                left--;
                if (ready(t, now)) open.merge(Objects.requireNonNullElse(plan.targets.get(t).item(), ""), 1, Integer::sum);
            }
        }
        for (var item : open.keySet()) {
            int due = remaining.getOrDefault(item, 0);
            if (item.isEmpty() || held.getOrDefault(item, 0) >= due) continue;
            // What the crew can craft or strip on the spot is as good as there.
            String raw = SchematicRules.unstripped(item);
            if (raw != null && held.containsKey(raw)) held.merge(item, held.get(raw), Integer::sum);
            else if (SchematicSupply.readyCraft(item, held)) held.put(item, due);
        }
        return new CrewBalance.Site(width() * depth(), MAX_WORKERS, open, new HashMap<>(remaining), held, hands, now < quietUntil, trips(now));
    }

    private int tripsAt = -20, trips;

    /** Loads that a house somebody waits for still lacks as raw material. Worked out once a second. */
    private int trips(int now) {
        if (!awaited || !scannedAll || cleanup || frontier >= n) return 0;
        if (now - tripsAt >= 20) {
            tripsAt = now;
            trips = CrewBalance.trips(supply().gather());
        }
        return trips;
    }

    List<CrewBalance.Helper<Agent>> helpers(int site) {
        int now = level == null ? 0 : level.getServer().getTickCount();
        return members.stream().filter(m -> m.volunteer && !m.ended && m.body != null && m.body.isAlive())
                .map(m -> new CrewBalance.Helper<>(m.agent, site, m.state(now), m.called, SchematicSupply.held(m.body))).toList();
    }

    /** Another site waits for what this helper carries. The block in hand comes first, and then the way down. */
    void call(Agent agent) {
        for (var m : members) if (m.volunteer && !m.ended && !m.called && m.agent.equals(agent)) {
            m.called = true;
            Olympus.LOG.info("event=schematic_call agent={} from={}", agent.alias(), plan.name);
        }
    }

    Set<BlockPos> pillars() { return scaffold; }
    SiteStats stats() { return stats; }
    /** Offsets of the plan cells that are not built yet, with the block each one waits for. */
    List<String> open(int most) {
        var found = new ArrayList<String>();
        for (int t = done.nextClearBit(0); t < n && found.size() < most; t = done.nextClearBit(t + 1)) {
            var target = plan.targets.get(t);
            found.add(target.x() + "," + target.y() + "," + target.z() + "=" + target.item());
        }
        return found;
    }
    /** Counts for the log what bars the open cells while builders stand about. Every two seconds, no more than 512 cells. */
    private void barred(int now) {
        var idle = members.stream().filter(m -> !m.ended && !m.lent && m.body != null && m.job == null && m.child == null && m.repair == null).toList();
        if (idle.isEmpty()) return;
        idling.look();
        int top = topRow(now);
        var items = new HashSet<String>();
        for (int k = frontier, open = 0; k < n && open < 512; k++) {
            int t = plan.order[k];
            if (done.get(t)) continue;
            open++;
            items.add(plan.targets.get(t).item());
            idling.cell(plan.targets.get(t).item(), bar(t, top, now));
        }
        for (var m : idle) {
            var held = SchematicSupply.held(m.body);
            idling.hand(m.waitTurn, items.stream().filter(item -> carried(m.body, held, item) != null).toList());
        }
    }

    private SiteIdle.Bar bar(int t, int top, int now) {
        int below = beneath[t];
        if (busy.get(t)) return SiteIdle.Bar.BUSY;
        if (missing[t] > 0) return SiteIdle.Bar.NEEDS;
        if (!ready(t, now)) return below >= 0 && !done.get(below) ? SiteIdle.Bar.BELOW
                : parked.get(t) && now < parkedUntil[t] ? SiteIdle.Bar.RESTS : SiteIdle.Bar.LATER;
        if (propped(t, now)) return SiteIdle.Bar.PROP;
        if (facing(t, now) != FACED) return SiteIdle.Bar.BARE;
        return plan.targets.get(t).y() > top ? SiteIdle.Bar.HIGH : stations.others(-1, t, now) ? SiteIdle.Bar.TAKEN : SiteIdle.Bar.OPEN;
    }

    /** What keeps each open block from being laid, for the log of a scene. */
    List<String> held(int most) {
        int now = level == null ? 0 : level.getServer().getTickCount();
        var found = new ArrayList<String>();
        for (int t = done.nextClearBit(0); t < n && found.size() < most; t = done.nextClearBit(t + 1)) {
            var target = plan.targets.get(t);
            int k = t, below = beneath[t];
            var who = members.stream().filter(m -> m.job != null && m.job.target() == k).map(m -> m.agent.alias() + ":" + m.job.kind()).toList();
            found.add(target.x() + "," + target.y() + "," + target.z() + "=" + (busy.get(t) ? "busy" : missing[t] > 0 ? "needs" + missing[t]
                    : plan.stage[t] >= SchematicOrder.CLOSING && openWork > 0 && !sideDoor(t, now) ? "door" : below >= 0 && !done.get(below) && !ready(t, now) ? "below"
                    : parked.get(t) && now < parkedUntil[t] ? (resting.get(t) ? "rests" : "parked") : ready(t, now) ? "ready" : "held")
                    + (propped(t, now) ? "+props" : "") + (scannedAll && facing(t, now) != FACED ? facing(t, now) == ASKEW ? "+askew" : "+bare" : "") + (tries[t] > 0 ? "+tries" + tries[t] : "") + (who.isEmpty() ? "" : who));
        }
        return found;
    }

    /** What each open block waits for just now and what its builder or the one with the piece does, for the log of a scene. */
    Map<String, String> waits(int most) {
        int now = level == null ? 0 : level.getServer().getTickCount(), top = level == null ? 0 : topRow(now);
        var found = new LinkedHashMap<String, String>();
        var packs = new LinkedHashMap<Worker, Map<String, Integer>>();
        for (var m : members) if (!m.ended && m.body != null) packs.put(m, SchematicSupply.held(m.body));
        boolean hands = packs.keySet().stream().anyMatch(m -> m.doing().equals("idle"));
        var holders = new HashMap<String, List<Worker>>();
        for (int t = done.nextClearBit(0); level != null && t < n && found.size() < most; t = done.nextClearBit(t + 1)) {
            int block = t;
            var target = plan.targets.get(t);
            var bar = bar(t, top, now);
            String why = bar.name().toLowerCase(java.util.Locale.ROOT);
            var with = holders.computeIfAbsent(target.item(), item -> packs.keySet().stream().filter(m -> carried(m.body, packs.get(m), item) != null).toList());
            if (bar == SiteIdle.Bar.BUSY || bar == SiteIdle.Bar.TAKEN) {
                var who = members.stream().filter(m -> !m.ended && (m.job != null && m.job.kind() == Kind.PLACE && m.job.target() == block
                        || bar == SiteIdle.Bar.TAKEN && Arrays.stream(m.section).anyMatch(cell -> cell == block))).findFirst().orElse(null);
                why += who == null ? "/nobody" : "/" + who.doing() + (packs.containsKey(who) && carried(who.body, packs.get(who), target.item()) == null ? "/without" : "");
            } else if (bar == SiteIdle.Bar.OPEN) {
                var free = with.stream().filter(m -> m.doing().equals("idle")).toList();
                why += with.isEmpty() ? "/none_has" : !free.isEmpty() ? free.stream().allMatch(m -> m.waitTurn) ? "/idle_has_turn" : "/idle_has"
                        : (hands ? "/idle_without_" : "/all_at_work_") + with.getFirst().doing();
            }
            // Whether the piece is on this side of the house at all.
            if (bar == SiteIdle.Bar.BUSY || bar == SiteIdle.Bar.TAKEN || bar == SiteIdle.Bar.OPEN)
                why += with.isEmpty() ? "+no_piece" : with.stream().allMatch(m -> m.body.blockPosition().distSqr(at(target)) > 12 * 12) ? "+piece_far" : "";
            found.put(target.x() + "," + target.y() + "," + target.z() + "=" + target.item(), why);
        }
        return found;
    }

    /** Who has the most of this item, how much there is in all packs and what that one is at, for the log of a scene. */
    String biggestPack(String item) {
        Worker most = null;
        int best = 0, all = 0;
        for (var m : members) if (!m.ended && m.body != null) {
            int have = SchematicSupply.held(m.body).getOrDefault(item, 0);
            all += have;
            if (have > best) { best = have; most = m; }
        }
        return most == null ? "nobody" : most.agent.alias() + ":" + best + " of " + all + " " + most.doing();
    }

    /** Temporary blocks that stand, as offsets from the corner of the plan, and why each one is not taken down yet. */
    List<String> standing(int most) {
        int now = level == null ? 0 : level.getServer().getTickCount();
        var all = new LinkedHashSet<>(outstanding);
        all.addAll(scaffold);
        return all.stream().limit(most).map(pos -> pos.subtract(origin).toShortString().replace(" ", "") + (claimedFix.contains(pos) ? "=claimed" : carries(pos) ? "=carries"
                : fixWait.getOrDefault(pos, 0) > now ? "=waits" + (fixWait.get(pos) - now) : "") + (helperOf.containsKey(pos) ? "=face" : outstanding.contains(pos) ? "=prop" : "")
                + "=avoided" + members.stream().filter(m -> m.avoid.getOrDefault(pos, 0) > now).count()).toList();
    }

    /** What each worker of the site is doing now. */
    List<String> actions() {
        return members.stream().map(m -> m.agent.alias() + (m.body == null ? "" : "@" + m.body.blockPosition().toShortString().replace(" ", ""))
                + "[" + (m.child == null ? "-" : m.child.skillName()) + "] " + m.reason).toList();
    }
}
