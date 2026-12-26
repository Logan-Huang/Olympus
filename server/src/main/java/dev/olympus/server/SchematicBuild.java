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
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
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
    private final YardFiring yardFiring = new YardFiring();
    /** Names the site to its furnaces. */
    private final BlockPos hearth;
    private final List<String> workers;
    private final List<Worker> members = new ArrayList<>();
    private final SpruceNursery nursery = new SpruceNursery();
    private final Set<String> relieved = new HashSet<>();
    private final int n;
    private final BitSet exterior;
    private final BitSet done, busy, parked, attempted;
    /** Pending placements in construction order. Skip long stretches of restored receipts on a return. */
    private final BitSet openRanks = new BitSet(), trimRanks = new BitSet();
    // A rescan may observe the placement before its owner ticks again.
    private final BitSet paidHere = new BitSet();
    private final BitSet restoredCovers = new BitSet();
    private final BitSet floorCaps = new BitSet();
    private record SideAccess(int cover, int above, int rim, int base) {}
    private final Map<Integer, SideAccess> sideAccess = new HashMap<>();
    private record WallAccess(int beam, int rim, List<Integer> supports) {}
    private final Map<Integer, WallAccess> wallAccess = new HashMap<>();
    private final Map<Integer, Integer> sideFor = new HashMap<>();
    private final Set<BlockPos> sealedWindows = new LinkedHashSet<>();
    private final BitSet openWindows = new BitSet();
    private final BitSet restoredChests = new BitSet();
    private final boolean resumed;
    private final int[] missing, tries, parkedUntil, helpers, observedAt, facesDue;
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
    /** Since when a target has been left to a teammate who has the block in the pack. */
    private final Map<Integer, Integer> leftSince = new HashMap<>();
    private final int[][] dependents;
    /** The unbuilt target directly below each target that must come first, or -1. A block never caps an open cell. */
    private final int[] beneath;
    /** Potential shaft mouths, indexed once from planned blocks only. */
    private final List<Integer> bankLayers = new ArrayList<>();
    private final int[] cellTarget;
    private final Map<String, Integer> remaining = new HashMap<>();
    /** Existing dirt pays only the material part of an open till, never its receipt. */
    private final List<Integer> tillTargets = new ArrayList<>();
    private final Set<Integer> suppliedSoil = new HashSet<>();
    private int tillCursor;
    /** A supply failure delays procurement only. Someone arriving with the exact item can still install it. */
    private final Map<String, Integer> supplyRetry = new HashMap<>();
    /** Since when open work for an item has been left to those who have it, and hand-overs since the last block of it. */
    private final Map<String, Integer> waiting = new HashMap<>(), passes = new HashMap<>();
    private final EmptyTrips empties = new EmptyTrips();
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
    private static final int LAWN_LINK = -2;
    private final LinkedHashSet<Integer> growing = new LinkedHashSet<>();
    private final Set<Integer> isolated = new HashSet<>();
    private final Set<BlockPos> grassBridges = new HashSet<>();
    private BlockPos bridgeDue;
    private int nextGrassCheck;
    private final LinkedHashSet<BlockPos> outstanding = new LinkedHashSet<>();
    /** Those of them that the receipt named after a restart. */
    private final Set<BlockPos> restored = new HashSet<>();
    /** Temporary faces and the target each one serves. A face comes down once its target is built. */
    private final Map<BlockPos, Integer> helperOf = new HashMap<>();
    private final SiteStats stats = new SiteStats();
    /** Paid dirt steps in open bank targets. The scaffold ledger alone does not identify their material. */
    private final Set<BlockPos> escapeSoil = new HashSet<>();
    private final Set<BlockPos> scaffold = new HashSet<>() {
        @Override public boolean add(BlockPos pos) {
            boolean fresh = super.add(pos);
            if (fresh) { stats.raised(); altered(pos); }
            return fresh;
        }
        @Override public boolean remove(Object pos) {
            boolean gone = super.remove(pos);
            if (gone) {
                escapeSoil.remove(pos);
                stats.lowered();
            }
            if (gone && yard != null && pos instanceof BlockPos at) yard.changed(at.getX(), at.getY(), at.getZ());
            return gone;
        }
    };
    private final ArrayDeque<BlockPos> obstructions = new ArrayDeque<>();
    private final Set<BlockPos> indoorSnow = new LinkedHashSet<>();
    private int weatherCursor, finalSnowChecks, reviewed;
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
    });
    /** Footing on top of the walls round a shaft, and no more than that. */
    private static final int RIM = 12;
    /** Places up on a house that are looked over for a way down. */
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
        faces = new byte[n];
        helpers = new int[n];
        for (int t = 0; t < n; t++) if (plan.stage[t] < SchematicOrder.CLOSING) {
            openWork++;
            if (plan.targets.get(t).mode() == Mode.PLACE) ranksFor(t).set(plan.rank[t]);
        }
        window = Math.max(384, 96 * crew.size());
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
        // A surveyed Studio site specifies the exact cut, fill and untouched
        // cells. Never skip its low cuts or add an unreviewed second bank.
        exterior = (plan.name.startsWith("Studio-") && !plan.name.startsWith("Studio-Site-")) || AstraHouse.authored(plan.name)
                ? SiteGround.exterior(plan.width(), plan.length(), cellTarget) : new BitSet();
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
            if (mend == null && floorOffset() > 0 && target.y() == floorOffset() + 1 && b >= 0
                    && target.mode() == Mode.PLACE && plan.deps[b].length == 0
                    && NearbyWork.floorTile(target.item()) && NearbyWork.floorTile(plan.targets.get(b).item()))
                floorCaps.set(t);
            if (soil(b) && soil(t)) bankLayers.add(t);
            if (target.mode() == Mode.TILL) tillTargets.add(t);
        }
        for (int cap = floorCaps.nextSetBit(0); cap >= 0; cap = floorCaps.nextSetBit(cap + 1)) planSideAccess(cap);
        for (int cap = floorCaps.nextSetBit(0); cap >= 0; cap = floorCaps.nextSetBit(cap + 1)) planWallAccess(cap);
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
                if (p.size() == 4 && p.get(3) == SchematicArchive.GRASS_BRIDGE) {
                    grassBridges.add(pos);
                    continue;
                }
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
    // Keep every target and receipt relative to the bottom of the cut.
    // Travel, including workers coming back from mining, aims at the house.
    private int floorOffset() { return plan.model.sections() == null ? plan.model.ground() : 0; }
    private int floorY() { return origin.getY() + floorOffset(); }
    @Override BlockPos rally() { return origin.offset((width()-1)/2, floorOffset(), (depth()-1)/2); }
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
        return !paused && checked() && clean() ? "built" : "stopped";
    }

    private boolean checked() {
        return scannedAll && cleanup && frontier == n && finalSnowChecks == 0
                && (mend != null || reviewed == n) && done.cardinality() == n;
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
        escapeSoil.clear();
        indoorSnow.clear();
        obstructions.removeAll(open.keySet());
        abandoned.putAll(open);
        Olympus.LOG.info("event=schematic_left name={} count={} at={}", plan.name, abandoned.size(),
                abandoned.keySet().stream().limit(8).map(BlockPos::toShortString).toList());
    }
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
        if (unfound != null) return unfound;
        if (blocker != null) return blocker;
        if (!isolated.isEmpty()) return "isolated lawn needs a grass block or Silk Touch";
        return !growing.isEmpty() && growing.size() == n - done.cardinality() ? "waiting for grass to spread" : null;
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
                + done.cardinality() + "/" + n + " placements" + (!abandoned.isEmpty() ? " | " + leftover() : left > 0 && obstacle() != null ? " | " + obstacle() : "");
    }

    LiveSnapshot.Project snapshot() {
        var roster = new ArrayList<>(workers);
        roster.removeAll(relieved);
        for (var member : members) if (member.volunteer && !member.ended) roster.add(member.agent.alias());
        var needs = materialsDue();
        int lawn = needs.getOrDefault("grass_block", 0);
        if (lawn > 0) {
            needs.remove("grass_block");
            if (!isolated.isEmpty()) needs.put("grass_block", isolated.size());
            int soil = lawn - growing.size() + (bridgeDue == null ? 0 : 1);
            if (soil > 0) needs.merge("dirt", soil, Integer::sum);
        }
        var due = SchematicPlan.sorted(needs);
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

    enum TripOrder {
        CONTINUE, RECALL, FINISH;

        static TripOrder check(boolean expedition, String sourcing, Map<String, Integer> remaining, boolean complete) {
            if (!expedition && sourcing == null) return CONTINUE;
            if (complete) return FINISH;
            // An expedition supplies the entire bill, including stairs and slabs even after the last post.
            // Only a placement fetch answers to one finished item, which may differ from the raw input.
            if (!expedition && remaining.getOrDefault(sourcing, 1) <= 0) return RECALL;
            return CONTINUE;
        }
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
                if (done.get(t) || waitingGrass(t)) continue;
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
        boolean verified = checked() && members.stream().anyMatch(m -> m.agent.equals(agent) && m.inspected)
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

    private int dirtDue() { return remaining.getOrDefault("dirt", 0) - suppliedSoil.size(); }

    /** Reusable pillar stock plus the dirt still needed by the plan. */
    int earthReserve() {
        return Math.clamp(plan.height() + 2, SOIL, 2 * SOIL) + Math.min(SOIL, dirtDue());
    }

    private Map<String, Integer> materialsDue() {
        var due = new HashMap<>(remaining);
        if (!suppliedSoil.isEmpty()) due.put("dirt", dirtDue());
        return due;
    }

    private boolean noteSoil(int t, BlockState seen) {
        var target = plan.targets.get(t);
        boolean ready = seen != null && soilReady(target, seen);
        if (target.mode() == Mode.TILL && !done.get(t)) {
            if (ready) suppliedSoil.add(t);
            // Keep credit between the hoe click and verification of the farmland.
            else if (seen == null || !seen.is(Blocks.FARMLAND)) suppliedSoil.remove(t);
        }
        return ready;
    }

    private BlockState observedBlock(BlockPos pos) {
        return sight.known(pos) && level.isLoaded(pos) ? level.getBlockState(pos) : null;
    }

    /** A previously surveyed field can change while nobody has a hoe. One small sample per crew tick. */
    void reviewSoil(java.util.function.Function<BlockPos, BlockState> observed) {
        for (int i = 0; i < Math.min(8, tillTargets.size()); i++) {
            if (tillCursor == tillTargets.size()) tillCursor = 0;
            int t = tillTargets.get(tillCursor++);
            if (!done.get(t)) noteSoil(t, observed.apply(at(plan.targets.get(t))));
        }
    }

    /** The target is finished in the world, allowing neighbor-derived properties and growth. */
    private boolean complete(Target t, BlockState actual) {
        var target = plan.state(t);
        if (t.mode() == Mode.BUCKET) return actual.getFluidState().isSource() && actual.getFluidState().getType() == target.getFluidState().getType()
                && actual.getBlock() instanceof LiquidBlock;
        if (t.mode() == Mode.WATERLOG) return actual.hasProperty(BlockStateProperties.WATERLOGGED) && actual.getValue(BlockStateProperties.WATERLOGGED);
        if (actual.isAir()) return false;
        // The separate water target depends on this physical block. A dry base can
        // release the bucket job, but the wet target still has to pass in its own right.
        if (plan.entry(t).waterlogged() && actual.hasProperty(BlockStateProperties.WATERLOGGED)
                && !actual.getValue(BlockStateProperties.WATERLOGGED))
            target = target.setValue(BlockStateProperties.WATERLOGGED, false);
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
            var reopened = reopenReport(now);
            if (reopened != null) Olympus.LOG.info("event=schematic_reopened fingerprint={} origin={},{},{} {}",
                    plan.fingerprint, origin.getX(), origin.getY(), origin.getZ(), reopened);
            // A crew that is clearing up takes along what others left on its ground.
            if (now % 100 == 0 || frontier >= n) Workshop.handOver(level, frontier >= n ? 0 : Workshop.ABANDONED, this::inSite, this::benched);
            if (!ground.isEmpty() && now % 20 == 0) groundwork(now);
            if (!scannedAll) scan();
            else rescan();
            if (!tillTargets.isEmpty()) reviewSoil(this::observedBlock);
            if (!cleanup || frontier < n || !swept()) reviewed = 0;
            else if (mend == null && reviewed < n) {
                var changed = checkTargets(this::observedBlock);
                if (changed != null) {
                    altered(changed);
                    stir(changed);
                    Olympus.LOG.info("event=schematic_recheck name={} reopened={}", plan.name, changed.toShortString());
                }
            }
            if (!growing.isEmpty() && now >= nextGrassCheck) inspectLawn(p, now);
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

    /** After cleanup, recheck receipts once per crew tick, including the plants and water
     * that may have changed since the first survey. A missing observation cannot certify a block. */
    BlockPos checkTargets(java.util.function.Function<BlockPos, BlockState> observed) {
        int end = Math.min(n, reviewed + 128);
        while (reviewed < end) {
            int t = reviewed;
            var target = plan.targets.get(t);
            var pos = at(target);
            var actual = observed.apply(pos);
            if (actual == null) {
                suppliedSoil.remove(t);
                break;
            }
            if (!complete(target, actual)) {
                reopen(t);
                if (target.mode() == Mode.TILL) noteSoil(t, actual);
                return pos;
            }
            reviewed++;
        }
        return null;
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
                if (done.get(t) && (floorCaps.get(t) || sideFor.containsKey(t)
                        || plan.targets.get(t).item().equals("glass"))) restoredCovers.set(t);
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
        if (t >= 0 && plan.targets.get(t).mode() == Mode.TILL && !level.isLoaded(pos)) return false;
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
            if (target.item().equals("grass_block") && actual.is(Blocks.DIRT)) {
                growing.add(t);
                return true;
            }
            if (noteSoil(t, actual) || target.mode() == Mode.POT && actual.is(Blocks.FLOWER_POT)) return true;
            if (y == 0 && target.mode() != Mode.BUCKET && actual.isAir() && !sight.known(pos.below())) return false;
            if (!actual.isAir() && !actual.canBeReplaced() && !wallRepair(t) && SchematicPlace.progress(want(target), actual)
                    == SchematicRules.Progress.NONE && actual.getFluidState().isEmpty()) obstruct(pos, actual);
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

    private void obstruct(BlockPos pos, BlockState actual) {
        // A step of the crew's own from before a restart is no obstruction. Nothing waits for it: whoever builds in its cell
        // takes it out first, and otherwise it goes at the end with the rest.
        if (outstanding.contains(pos) && ownStep(pos, actual)) return;
        obstructions.add(pos);
        if (TreeRest.wood(actual)) timber.add(pos);
    }

    /** Of a kind the crew climbs on or works at. Something else in the cell of a step has been put there since by somebody else. */
    private boolean ownStep(BlockPos pos, BlockState actual) {
        if (grassBridges.contains(pos)) return actual.is(Blocks.DIRT) || actual.is(Blocks.GRASS_BLOCK);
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
     * other cells that are really open, only one that asks for what none of those takes and the crew has too little of: the
     * walls of a house that lacks its last tiles. A crew went off for a hundred boards for them, and they stood.
     */
    private BlockPos darkest(BlockPos here, int now) {
        var open = new HashSet<String>();
        var dark = new HashMap<String, BlockPos>();
        var due = new HashMap<String, Integer>();
        for (int k = frontier, left = window; k < n && left > 0; k++) {
            if (done.get(plan.order[k])) continue;
            left--;
            var target = plan.targets.get(plan.order[k]);
            var pos = at(target);
            if (sight.known(pos)) {
                // One that stands is marked by the next pass over the site.
                if (!complete(target, level.getBlockState(pos))) open.add(target.item());
                continue;
            }
            due.merge(target.item(), target.units(), Integer::sum);
            if (pos.getY() - origin.getY() > SchematicPlace.REACH || blind.getOrDefault(pos, 0) > now) continue;
            dark.merge(target.item(), pos, (one, other) -> other.distSqr(here) < one.distSqr(here) ? other : one);
        }
        if (!open.isEmpty()) {
            dark.keySet().removeAll(open);
            if (!dark.isEmpty()) for (var m : members) if (!m.ended && m.body != null) SchematicSupply.held(m.body).forEach((item, count) -> due.computeIfPresent(item, (id, left) -> left - count));
            dark.keySet().removeIf(item -> due.get(item) <= 0);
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

    /** Something changed beside these cells. Whoever missed one of them has a new reason to try. 26 cells. */
    private void stir(BlockPos pos) {
        int now = level.getServer().getTickCount();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            int t = targetAt(pos.offset(dx, dy, dz));
            if (t < 0 || !resting.get(t)) continue;
            resting.clear(t);
            for (var m : members) m.missedTargets.remove(t);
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

    /** Whether somebody stands more than three blocks up on the house and nothing the crew knows leads down from there. One
     * walk over at most 240 places. With more than that around it, it is not on a ledge. */
    private boolean leftUp(EntityPlayerMPFake p) { return leftUp(p, 4); }

    private boolean leftUp(EntityPlayerMPFake p, int least) {
        if (p.getBlockY() < floorY() + least) return false;
        var up = SiteSteps.area(ground(), cell(p.blockPosition()), p.getY(), false, ALOFT);
        return up.size() < ALOFT && up.stream().noneMatch(at -> at.y() <= floorY() + 1);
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
        if (here.getY() <= floorY() + 3) guest.leapt.clear();
        if (leftUp(p)) return leap(p, guest.leapt);
        return guest.asked ? new Walk(HouseEdge.outside(here, origin, plan.width(), plan.length(), guest.walks++), HouseEdge.NEAR) : null;
    }

    /** One step off the edge, only where the floor may be as far as the crew has seen, and never twice onto the same place
     * before all of them have had their turn. */
    private ShelfDescent leap(EntityPlayerMPFake p, Set<BlockPos> tried) {
        var not = HouseEdge.wrong(p.blockPosition(), c -> sight.known(c) && !passable(c), this::passable);
        not.addAll(tried);
        var leap = ShelfDescent.offHouse(p, not);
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

    /** Whoever has the block in the pack and nothing else to do lays it, before somebody without one asks for it and before
     * somebody climbs up from the ground. For a while only: that one may have a reason not to. One look at each of the crew. */
    private boolean leaves(EntityPlayerMPFake p, List<Free> free, int t, BlockPos pos, String item, boolean paid, int now) {
        for (var m : free) if (m.held.getOrDefault(item, 0) > 0 && !m.who.avoids(pos, now) && NearbyWork.leaves(paid, pos.getY(),
                p.getBlockY(), m.who.body.getBlockY(), m.who.missedTargets.getOrDefault(t, 0)))
            return now - leftSince.computeIfAbsent(t, k -> now) <= CrewStock.HOLD;
        return false;
    }

    /** Once the dirt is in place, the remaining work needs a usable hoe. An inbound builder
     * can take the cell on arrival, but cannot reserve it indefinitely by restarting the walk. */
    enum Tilling {
        USE, WAIT, FETCH;

        static boolean available(Skill child, Skill approach, int away, int quiet) {
            return quiet <= CrewStock.QUIET && (child == null ? away <= CrewStock.YARD
                    : child == approach && away <= CrewStock.NEAR);
        }

        static boolean equipped(Iterable<ItemStack> pack) {
            for (var stack : pack) if (stack.is(ItemTags.HOES) && usableGardenTool(stack)) return true;
            return false;
        }

        /** A short walk toward the crop can finish outside a fence. A path at the
         * foot of the garden steps is a better bearing, never proof of a route. */
        record Entrance(BlockPos path, Direction along, Direction inward) {
            BlockPos landing() { return path.relative(along); }
            BlockPos corner() { return landing().relative(inward); }
            BlockPos head() { return corner().relative(along).above(2); }
        }

        static Entrance entrance(BlockPos bed, java.util.function.Function<BlockPos, BlockState> observed) {
            for (var out : Direction.Plane.HORIZONTAL) {
                var row = observed.apply(bed.relative(out));
                if (row == null || !row.is(Blocks.FARMLAND)) continue;
                var edge = bed.relative(out, 2);
                var fence = observed.apply(edge.above());
                if (fence == null || !(fence.getBlock() instanceof FenceBlock)) continue;
                // Only the ends of this row within four columns, in either direction.
                for (int d = 1; d <= 4; d++) for (var side : List.of(out.getClockWise(), out.getCounterClockWise())) {
                    var path = edge.relative(side, d);
                    var ground = observed.apply(path);
                    if (ground == null || !ground.is(Blocks.DIRT_PATH)) continue;
                    var inward = out.getOpposite();
                    var step = observed.apply(path.relative(inward).above());
                    if (step != null && step.getBlock() instanceof StairBlock && step.getFluidState().isEmpty()
                            && step.getValue(BlockStateProperties.HALF) == Half.BOTTOM
                            && step.getValue(BlockStateProperties.HORIZONTAL_FACING) == inward)
                        return new Entrance(path, side.getOpposite(), inward);
                }
            }
            return null;
        }

        /** A body standing on dirt blocks the hoe above the target cell. Keep the same job
         * briefly while it passes, without spending the normal failed-click budget. */
        static boolean waitForRoom(int waited, BlockPos soil, BlockHitResult face,
                                   java.util.function.Predicate<BlockPos> occupied) {
            return waited < 40 && Sight.hits(face, soil) && face.getDirection() == Direction.UP
                    && occupied.test(soil.above());
        }

        static Tilling choose(boolean equipped, boolean other, Map<Integer, Integer> since, int t, int now) {
            if (equipped) return USE;
            return other && now - since.computeIfAbsent(t, k -> now) < CrewStock.HOLD ? WAIT : FETCH;
        }
    }

    private List<Worker> availableTillers(Worker worker, int now) {
        return members.stream().filter(m -> m == worker || m.body != null && m.body.isAlive() && m.body.level() == level
                && !m.ended && !m.lent && !m.fetching && !m.called && m.job == null && m.repair == null && m.pillarTop == null
                && !relieved.contains(m.agent.alias())
                && Tilling.available(m.child, m.siteApproach, away(m.body.blockPosition()), now - m.lastTurn))
                .filter(m -> Tilling.equipped(m.body.getInventory().getNonEquipmentItems())).toList();
    }

    private boolean waitingGrass(int t) {
        return growing.contains(t) && !isolated.contains(t);
    }

    private boolean lawnGap(EntityPlayerMPFake p, BlockPos pos) {
        return sight.known(pos) && sight.known(pos.above()) && inSite(pos) && level.isLoaded(pos)
                && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && targetAt(pos) < 0 && targetAt(pos.above()) < 0 && !footing.contains(pos)
                && !tasks.claims().inYard(pos, this) && (area().contains(Vec3.atCenterOf(pos)) || !tasks.claims().building(pos))
                && Protection.permits(p, pos);
    }

    private GrassRoute.Cell soil(EntityPlayerMPFake p, BlockPos pos) {
        if (!inSite(pos) || !level.isLoaded(pos) || !sight.known(pos)) return GrassRoute.Cell.UNKNOWN;
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.DIRT) && !state.is(Blocks.GRASS_BLOCK) && !state.isAir()) return GrassRoute.Cell.BLOCKED;
        var above = pos.above();
        if (!sight.known(above)) return GrassRoute.Cell.UNKNOWN;
        var cover = level.getBlockState(above);
        if (!cover.getFluidState().isEmpty() || cover.isSolidRender()) return GrassRoute.Cell.BLOCKED;
        // Sky light is the potential in daytime. Never order Silk Touch just because night fell.
        int light = Math.max(level.getBrightness(net.minecraft.world.level.LightLayer.SKY, above),
                level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, above));
        if (light < 9) return GrassRoute.Cell.BLOCKED;
        if (state.is(Blocks.GRASS_BLOCK)) return GrassRoute.Cell.GRASS;
        if (state.is(Blocks.DIRT)) return GrassRoute.Cell.SOIL;
        return !laid(pos) && lawnGap(p, pos) ? GrassRoute.Cell.GAP : GrassRoute.Cell.BLOCKED;
    }

    // One shared survey, never a worker waiting on random ticks or a timeout that assumes a lawn is isolated.
    private void inspectLawn(EntityPlayerMPFake p, int now) {
        nextGrassCheck = now + 10;
        int t = growing.removeFirst();
        var target = plan.targets.get(t);
        var pos = at(target);
        growing.add(t);
        if (busy.get(t) || !level.isLoaded(pos) || !sight.known(pos)) return;
        var actual = level.getBlockState(pos);
        if (complete(target, actual)) {
            markDone(t);
            return;
        }
        if (!actual.is(Blocks.DIRT)) {
            growing.remove(t);
            isolated.remove(t);
            return;
        }
        if (members.stream().anyMatch(m -> !m.ended && m.job != null && m.job.temp() == LAWN_LINK)) return;
        // Recheck older observations on every pass. A builder may now have a different line of sight.
        int[] rays = {8};
        var route = GrassRoute.find(pos, near -> {
            if (rays[0] > 0 && !sight.known(near)) {
                rays[0]--;
                sight.peek(p, near);
            }
            if (rays[0] > 0 && sight.known(near) && !sight.known(near.above())) {
                rays[0]--;
                sight.peek(p, near.above());
            }
            return soil(p, near);
        });
        if (route.status() == GrassRoute.Status.ISOLATED) {
            isolated.add(t);
        } else {
            isolated.remove(t);
            if (route.status() == GrassRoute.Status.BRIDGE && bridgeDue == null) bridgeDue = route.next();
        }
    }

    private void markDone(int t) {
        if (done.get(t)) return;
        suppliedSoil.remove(t);
        growing.remove(t);
        isolated.remove(t);
        if (growing.isEmpty()) bridgeDue = null;
        leftSince.remove(t);
        standing.remove(at(plan.targets.get(t)));
        boolean paid = paidHere.get(t);
        if (!paid) prefilled++;
        done.set(t);
        ranksFor(t).clear(plan.rank[t]);
        var cell = at(plan.targets.get(t));
        if (!openWindows.isEmpty()) {
            int glass = targetAt(cell.below());
            if (glass >= 0) openWindows.clear(glass);
        }
        if (sight != null) sight.learn(cell);
        altered(cell);
        if (plan.stage[t] < SchematicOrder.CLOSING) openWork--;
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
    private int mustered;
    private static final int MUSTER = 100;

    /** How the receipt was challenged. A damage report alone does not identify what caused the damage. */
    private enum ReopenSource { DAMAGE, SUPPORT, RECHECK, DEPENDENT, EXIT, LIFT, REGLAZE, BANK }
    private static final int REOPEN_SAMPLE = 12;
    private int reopenedCount, nextReopenReport;
    private final StringBuilder reopenedCells = new StringBuilder();

    private void noteReopen(Target target, ReopenSource source, boolean paid) {
        if (mend != null || ++reopenedCount > REOPEN_SAMPLE) return;
        if (reopenedCount > 1) reopenedCells.append(' ');
        String block = BuiltInRegistries.BLOCK.getKey(plan.state(target).getBlock()).getPath();
        reopenedCells.append(source).append('@').append(target.x()).append(',').append(target.y()).append(',')
                .append(target.z()).append('=').append(block);
        if (!block.equals(target.item())) reopenedCells.append('/').append(target.item());
        reopenedCells.append(paid ? "(paid)" : "(prefilled)");
    }

    /** Drain at most once a second per working site. Keep the count even when a large loss fills the sample. */
    String reopenReport(int now) {
        if (reopenedCount == 0 || now < nextReopenReport) return null;
        String line = "count=" + reopenedCount + " omitted=" + Math.max(0, reopenedCount - REOPEN_SAMPLE)
                + " cells=\"" + reopenedCells + "\"";
        reopenedCount = 0;
        reopenedCells.setLength(0);
        nextReopenReport = now + 20;
        return line;
    }

    /** A block somebody took out on the way out of a hole. A finished one is placed again and earth under the floor is
     * filled again, by whoever comes past next. */
    private void takenOut(BlockPos pos, ReopenSource source) {
        scaffold.remove(pos);
        outstanding.remove(pos);
        int t = targetAt(pos);
        reopen(t, source);
        var floor = pos.atY(origin.getY());
        int above = pos.getY() < origin.getY() ? targetAt(floor) : -1;
        if (above >= 0 && !done.get(above) && plan.targets.get(above).mode() != Mode.BUCKET) foundation(floor);
    }

    private void reopen(int t) { reopen(t, ReopenSource.RECHECK); }

    private void reopen(int t, ReopenSource source) {
        suppliedSoil.remove(t);
        if (t >= 0 && done.get(t)) {
            var target = plan.targets.get(t);
            done.clear(t);
            noteReopen(target, source, paidHere.get(t));
            restoredCovers.clear(t);
            if (paidHere.get(t)) confirmed--;
            else prefilled--;
            paidHere.clear(t);
            // Its supports count again, also one that had to make way for it.
            for (int k : tempsFor.getOrDefault(t, NO_TEMPS)) tempSpent.clear(k);
            if (plan.stage[t] < SchematicOrder.CLOSING) {
                openWork++;
                if (target.mode() == Mode.PLACE) ranksFor(t).set(plan.rank[t]);
            }
            remaining.merge(target.item(), target.units(), Integer::sum);
            if (target.mode() == Mode.POT) remaining.merge(plan.entry(target).extra(), 1, Integer::sum);
            for (int d : dependents[t]) {
                missing[d]++;
                var dependent = plan.targets.get(d);
                // A trampled plot loses its crop. Queue both now so the soil can be
                // replanted before it dries out while waiting for another cleanup pass.
                if (dependent.mode() == Mode.WATERLOG || mend == null && target.mode() == Mode.TILL
                        && plan.state(dependent).getBlock() instanceof CropBlock
                        && at(dependent).equals(at(target).above())) reopen(d, ReopenSource.DEPENDENT);
            }
            frontier = Math.min(frontier, plan.rank[t]);
            cleanup = false;
            reviewed = 0;
            lastRecord = Math.min(lastRecord, confirmed);
        }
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
        lost(gone, ReopenSource.SUPPORT);
        return missing[t] > 0;
    }

    /** Unfinished sites receive missing cells from the repair ledger. Recheck each before reopening it. */
    void lost(Collection<BlockPos> cells) { lost(cells, ReopenSource.DAMAGE); }

    private void lost(Collection<BlockPos> cells, ReopenSource source) {
        if (!scannedAll || !active()) return;
        for (var pos : cells) {
            int t = targetAt(pos);
            if (suppliedSoil.contains(t)) noteSoil(t, observedBlock(pos));
            if (t < 0 || !done.get(t)) continue;
            var target = plan.targets.get(t);
            var actual = target.mode() == Mode.TILL ? observedBlock(pos) : level.getBlockState(pos);
            if (actual == null || complete(target, actual)) continue;
            takenOut(pos, source);
            if (target.mode() == Mode.TILL) noteSoil(t, actual);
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
            return free(pos) && !finished(pos) && !outstanding.contains(pos) && !scaffold.contains(pos);
        }

        @Override public boolean maySpend(ItemStack stack) {
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            return (SCAFFOLD.contains(id) || stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS))
                    && (anything() || body.getInventory().countItem(stack.getItem())
                    // What was cut on the way does not belong to the plan.
                    > Math.min(held.getOrDefault(id, 0), Math.max(0, remaining.getOrDefault(id, 0))));
        }

        @Override public void cut(BlockPos pos, BlockState was) { takenOut(pos, ReopenSource.EXIT); }

        @Override public void placed(BlockPos pos) {
            // Steps filling a shaft in the untouched subsoil become ground.
            // Removing them later would send builders back down the same hole.
            // Explicit air, foundation targets and surface steps still reconcile.
            int y = pos.getY() - origin.getY();
            if (y >= 0 && y < floorOffset() && away(pos) == 0
                    && plan.model.cells()[plan.model.index(pos.getX() - origin.getX(), y, pos.getZ() - origin.getZ())] < 0) return;
            raised(pos);
        }
    }

    /** A block under the feet of somebody who climbed out of a hole here. */
    private void raised(BlockPos pos) {
        if (plan.grounded && pos.getY() < origin.getY()) {
            if (footing.remove(pos)) fills.remove(pos);
            return;
        }
        var step = level.getBlockState(pos);
        if (scaffold.add(pos.immutable()) && step.is(Blocks.DIRT) && soil(targetAt(pos))) escapeSoil.add(pos.immutable());
        if (!SCAFFOLD.contains(BuiltInRegistries.BLOCK.getKey(step.getBlock()).getPath())) timberSteps.add(pos.immutable());
    }

    @Override boolean stepped(BlockPos pos) {
        if (!active() || away(pos) > CrewStock.YARD || Math.abs(pos.getY() - origin.getY()) > plan.height() + CrewStock.YARD) return false;
        raised(pos);
        return true;
    }

    /** Cells of a repair that nobody has to fill any more. */
    void waive(java.util.function.Predicate<BlockPos> settled) {
        for (int t = 0; t < n; t++) if (!done.get(t) && !mend.given(plan.targets.get(t).cell()) && settled.test(at(plan.targets.get(t)))) markDone(t);
    }

    private List<Integer> temporaryAt(BlockPos p) {
        if (grassBridges.contains(p)) return List.of(p.getX(), p.getY(), p.getZ(), SchematicArchive.GRASS_BRIDGE);
        if (benches.contains(p)) return List.of(p.getX(), p.getY(), p.getZ(), SchematicArchive.BENCH);
        return List.of(p.getX(), p.getY(), p.getZ());
    }

    /** Every block of the crew's own that still has to come down. */
    List<List<Integer>> temporary() {
        var temps = new ArrayList<List<Integer>>();
        for (var p : outstanding) temps.add(temporaryAt(p));
        for (var p : scaffold) temps.add(List.of(p.getX(), p.getY(), p.getZ()));
        abandoned.forEach((p, own) -> { if (own) temps.add(temporaryAt(p)); });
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
        boolean complete = last && checked() && temps.isEmpty() && clean();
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

    private boolean soil(int t) {
        return t >= 0 && floorOffset() > 0 && plan.targets.get(t).y() <= floorOffset()
                && plan.targets.get(t).mode() == Mode.PLACE && plan.state(plan.targets.get(t)).is(Blocks.DIRT);
    }

    /** @param planned for a builder that works out where to stand first, see {@link #untried} */
    private boolean ready(int t, int now, boolean planned) {
        if (done.get(t) || busy.get(t) || missing[t] > 0 || openWindows.get(t) || waitingGrass(t)) return false;
        // The house floor of a surveyed site is not layer zero. A wall over an old cap
        // can close the only entrance just as surely as replacing the cap too early.
        if (coversGap(t) || planned && wallAccess.containsKey(t) && sideBlocked(t)) return false;
        // Serialize the two placements so the second worker predicts against a real first half.
        if (!plan.chestPairs.isEmpty()) {
            var half = plan.chestPairs.get(plan.targets.get(t).cell());
            if (half != null && busy.get(cellTarget[half.mate()])) return false;
        }
        var table = carpetAfterTable.get(t);
        if (table != null && !done.get(table)) return false;
        if (plan.stage[t] >= SchematicOrder.CLOSING && openWork > growing.size()) return false;
        // One repeated miss needn't hold a whole column, but a roof cap would seal the last
        // click face of its unfinished ridge block. Leave the top open until that block is paid.
        int below = beneath[t];
        // A missed click is never a reason to roof over a hole in the bank.
        // Also keep a new lift within two courses of adjacent planned soil.
        if (floorOffset() > 0 && plan.targets.get(t).y() <= floorOffset() + 1) {
            int plane = plan.width() * plan.length();
            int cell = plan.targets.get(t).cell() - plane;
            // A restored column can have several intact blocks over a gap.
            // Keep the entire opening until the deepest missing cell is paid.
            for (int depth = 0; cell >= 0 && depth <= BankFill.LIMIT; depth++, cell -= plane) {
                int base = cellTarget[cell];
                if (!soil(base)) break;
                if (!done.get(base)) return false;
            }
        }
        if (soil(t)) {
            var lower = at(plan.targets.get(t)).below(2);
            for (var side : Direction.Plane.HORIZONTAL) {
                int beside = targetAt(lower.relative(side));
                if (soil(beside) && !done.get(beside) && soil(targetAt(lower.relative(side).above()))) return false;
            }
        }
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
        if (scaffold.contains(pos) || claimedFix.contains(pos)
                || target.y() == 0 && (footing.contains(pos.below()) || groundwork.seals(cell(pos)))) return false;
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

    /** Somebody is at the first face of this row of logs already. One is enough, the row goes on from there to both sides.
     * No more than 64 cells. */
    private boolean begun(int t) {
        var want = plan.state(plan.targets.get(t));
        if (!want.hasProperty(BlockStateProperties.AXIS)) return false;
        for (var side : Direction.values()) if (side.getAxis() == want.getValue(BlockStateProperties.AXIS)) {
            var cell = at(plan.targets.get(t));
            for (int i = 0; i < 32; i++) {
                cell = cell.relative(side);
                if (claimedFix.contains(cell) || helperOf.containsKey(cell)) return true;
                int beside = targetAt(cell);
                if (beside < 0 || done.get(beside) || plan.state(plan.targets.get(beside)) != want) break;
                if (busy.get(beside)) return true;
            }
        }
        return false;
    }

    private int nextFace;

    /** A row of logs that waits for its first face holds up all that lies on it. Somebody near sees to that before anything
     * else. One look over the open window every forty ticks for the whole crew. */
    private int firstFace(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
        if (now < nextFace || scaffoldFor(p, held, 1) == null) return -1;
        nextFace = now + 40;
        int best = -1, top = topRow(now), open = 0;
        double score = 24 * 24;
        for (int k = frontier; k < n && open < window; k++) {
            int t = plan.order[k];
            if (done.get(t) || waitingGrass(t)) continue;
            open++;
            var target = plan.targets.get(t);
            double far = at(target).distSqr(p.blockPosition());
            if (far >= score || target.y() > top || target.y() == 0 || busy.get(t) || tempsFor.containsKey(t)
                    || !funded(p, held, target.item())
                    || !plan.state(target).hasProperty(BlockStateProperties.AXIS) || !ready(t, now) || facing(t, now) != ASKEW || begun(t)) continue;
            score = far;
            best = t;
        }
        return best;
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
    private Job spentProp(Worker worker, EntityPlayerMPFake p, Map<String, Integer> held, BlockPos here, int now) {
        propOf.keySet().removeIf(pos -> !outstanding.contains(pos));
        for (var prop : propOf.entrySet()) {
            var pos = prop.getKey();
            if (pos.distSqr(here) > 100 || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoids(pos, now) || worker.cutOff(pos, here, now)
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

    private void park(int t, int ticks, String reason) {
        busy.clear(t);
        parked.set(t);
        parkedUntil[t] = level.getServer().getTickCount() + ticks;
        if (reason != null) blocker = reason;
    }

    /** Pauses after a miss keep a crew at the work it can do. With everybody waiting they only hold up the last blocks. */
    private void retryAll(int now) {
        if (now < nextRetry || frontier >= n || members.stream().anyMatch(m -> m.body != null && !m.ended && !m.lent && !(m.child instanceof MaterialTrip)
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

    private enum Kind { PLACE, CLEAR, FILL, TEMP, REMOVE, SWEEP, REGLAZE, LIFT }
    private record Job(Kind kind, int target, int temp, BlockPos pos, BlockState want, String item) {}

    /** A post, stair or table may already stand on a recorded cover. Keep it intact. Pick
     * one adjacent, two-tile column with clear space overhead and no supported fittings.
     * Derive the same order from the drawing after a stop, including a half-open column. */
    private void planSideAccess(int cover) {
        var tile = at(plan.targets.get(cover));
        int above = targetAt(tile.above()), lower = targetAt(tile.below());
        if (above < 0 || !plan.targets.get(lower).item().equals("mossy_cobblestone")) return;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = tile.relative(dir);
            int rim = targetAt(side), base = targetAt(side.below());
            if (rim < 0 || !floorCaps.get(rim) || targetAt(side.above()) >= 0 || sideFor.containsKey(rim)
                    || !plan.targets.get(base).item().equals("cobblestone")
                    || dependents[rim].length != 0 || dependents[base].length != 0) continue;
            sideAccess.put(lower, new SideAccess(cover, above, rim, base));
            sideFor.put(rim, lower);
            sideFor.put(base, lower);
            return;
        }
    }

    /** A missing wall block one course above grade, under an existing horizontal beam.
     * Only the one plain floor tile facing into the room may move. A two-cut opening takes precedence. */
    private void planWallAccess(int t) {
        var gap = plan.targets.get(t);
        if (!gap.item().equals("mossy_cobblestone") || sideFor.containsKey(t)) return;
        var pos = at(gap);
        int beam = targetAt(pos.above());
        if (beam < 0 || !plan.targets.get(beam).item().endsWith("_log")) return;
        var axis = plan.state(plan.targets.get(beam)).getOptionalValue(BlockStateProperties.AXIS).orElse(Direction.Axis.Y);
        if (axis == Direction.Axis.Y) return;
        int rim = -1;
        var supports = new ArrayList<Integer>();
        for (var dir : Direction.Plane.HORIZONTAL) {
            int next = targetAt(pos.relative(dir));
            if (next < 0) return;
            if (plan.state(plan.targets.get(next)).is(Blocks.COBBLESTONE)) supports.add(next);
            else if (rim < 0 && dir.getAxis() != axis && plainFloor(next)) rim = next;
            else return;
        }
        if (rim < 0 || sideFor.containsKey(rim) || dependents[rim].length != 0 || plan.deps[rim].length != 0) return;
        var tile = at(plan.targets.get(rim));
        if (targetAt(tile.above()) >= 0) return;
        for (var below : List.of(pos.below(), tile.below())) {
            int base = targetAt(below);
            if (base < 0 || !plan.state(plan.targets.get(base)).is(Blocks.COBBLESTONE)) return;
            supports.add(base);
        }
        // The opening must be one block deep with solid sides. No exposed container, shaft or fluid.
        for (var dir : Direction.Plane.HORIZONTAL) {
            int next = targetAt(tile.relative(dir));
            if (next == t) continue;
            if (next < 0 || !plainFloor(next) && !plan.state(plan.targets.get(next)).is(Blocks.COBBLESTONE)) return;
            supports.add(next);
        }
        wallAccess.put(t, new WallAccess(beam, rim, List.copyOf(supports)));
        sideFor.put(rim, t);
    }

    private boolean plainFloor(int t) {
        var tile = plan.targets.get(t);
        return tile.mode() == Mode.PLACE && (tile.item().endsWith("_planks") || tile.item().equals("stone_bricks"));
    }

    /** A different block found in either opening after a restart is not ours to clear. */
    private boolean wallRepair(int t) {
        if (wallAccess.isEmpty()) return false;
        var wall = wallAccess.get(sideFor.getOrDefault(t, t));
        return wall != null && (done.get(wall.beam()) || attempted.get(wall.beam()));
    }

    private boolean covered(int t) {
        var wall = wallAccess.get(t);
        if (wall != null) return !done.get(t) && done.get(wall.beam());
        var side = sideAccess.get(t);
        return side != null && !done.get(t) && done.get(side.cover()) && done.get(side.above());
    }

    /** Never start by removing a receipt-backed rim over an unrecorded base. */
    int liftTile(int t) {
        if (covered(t)) {
            var wall = wallAccess.get(t);
            if (wall != null) {
                if (!recordedTile(wall.rim()) || busy.get(wall.beam())) return -1;
                for (int support : wall.supports()) if (!done.get(support) || busy.get(support)) return -1;
                return wall.rim();
            }
            var side = sideAccess.get(t);
            if (!recordedTile(side.base())) return -1;
            if (!done.get(side.rim())) return side.base();
            return recordedTile(side.rim()) ? side.rim() : -1;
        }
        var pos = at(plan.targets.get(t)).above();
        int above = targetAt(pos.above()), cap = targetAt(pos);
        if (above >= 0 && done.get(above)) return -1;
        return cap >= 0 && floorCaps.get(cap) && recordedTile(cap) ? cap : -1;
    }

    private boolean recordedTile(int t) {
        return done.get(t) && !busy.get(t) && (paidHere.get(t) || restoredCovers.get(t));
    }

    /** A failed reservation says nothing about the opening. Even a temporarily busy
     * tile (ineligible for liftTile) still blocks the cut. Use receipts only here. */
    private boolean sideBlocked(int t) {
        if (!covered(t)) return false;
        var wall = wallAccess.get(t);
        if (wall != null) return done.get(wall.rim());
        var side = sideAccess.get(t);
        return done.get(side.rim()) || done.get(side.base());
    }

    Job afterLift(int t, Job next) {
        if (next != null) return next;
        if (sideBlocked(t) || liftTile(t) >= 0) return null;
        var lower = plan.targets.get(t);
        return new Job(Kind.PLACE, t, -1, at(lower), want(lower), lower.item());
    }

    /** Keep the worker at the cut to recover the tile before an errand for its raw ingredients. */
    Job restoreWall(int t, int now) {
        var wall = wallAccess.get(t);
        if (wall == null || !done.get(t) || !done.get(wall.beam()) || busy.get(wall.beam())) return null;
        for (int support : wall.supports()) if (!done.get(support) || busy.get(support)) return null;
        int rim = wall.rim();
        if (!ready(rim, now)) return null;
        var tile = plan.targets.get(rim);
        busy.set(rim);
        return new Job(Kind.PLACE, rim, -1, at(tile), want(tile), tile.item());
    }

    boolean coversGap(int t) {
        if (floorCaps.isEmpty()) return false;
        var opening = sideFor.get(t);
        if (opening != null && covered(opening)) return true;
        var target = plan.targets.get(t);
        int cap = target.y() == floorOffset() + 2 ? targetAt(at(target).below()) : t;
        return cap >= 0 && floorCaps.get(cap) && !done.get(targetAt(at(plan.targets.get(cap)).below()));
    }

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
                || worker.avoid.getOrDefault(pos, 0) > now || !p.isAlive() || !p.onGround()
                || p.blockPosition().below().equals(pos) || p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))
                > SchematicPlace.REACH * SchematicPlace.REACH) return false;
        return Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos);
    }

    /** So few places to stand are a ledge or a hole, not a building site. */
    private static final int LEDGE = 8;

    /** A vertical shutter can share the worker's head cell. It is never a new
     * stance. Leave it only along its face, on the same witnessed, dry floor. */
    static List<SchematicRoute.Step> shutterStep(BlockPos here, AABB body, BlockState head, Direction along,
                                                SchematicRoute.Ground ground) {
        if (head == null || !(head.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock)
                || !head.getValue(BlockStateProperties.OPEN) || hazard(head) || !along.getAxis().isHorizontal()
                || head.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis() == along.getAxis()
                || body.minY != here.getY() || body.minX < here.getX() || body.maxX > here.getX() + 1
                || body.minZ < here.getZ() || body.maxZ > here.getZ() + 1) return List.of();
        var next = here.relative(along);
        var sweep = body.expandTowards(next.getX() + 0.5 - body.getCenter().x, 0, next.getZ() + 0.5 - body.getCenter().z);
        var shutter = head.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, here.above());
        if (shutter.isEmpty() || sweep.intersects(shutter.bounds().move(here.above()))) return List.of();
        var from = new SchematicRoute.Step(cell(here), body.minY, null);
        var to = new SchematicRoute.Step(cell(next), body.minY, null);
        return ground.known(cell(here.above())) && ground.clear(from.feet()) && ground.floor(from.feet())
                && ground.floor(to.feet()) && SchematicRoute.intact(ground, from, to) ? List.of(from, to) : List.of();
    }

    /** A failed garden walk is a separate approach to the same wrong-facing stair.
     * Count it only for the lookout decision, never for parking or reassigning work. */
    static int lookoutMisses(int deferred, ClickStats.Miss closest, boolean blockedGarden, boolean turnedAgain) {
        if (!blockedGarden || closest != ClickStats.Miss.STATE) return deferred;
        // On the first claim require a second wrong-facing prediction after the failed walk.
        return deferred == 1 || deferred == 0 && turnedAgain ? 2 : deferred;
    }

    // The garden walk used the first look without reaching an inset. Newly
    // witnessed footing can still use the second look, never another garden walk.
    static boolean maySurveyInset(int looks, boolean blockedGarden) {
        return looks == 0 || looks == 1 && blockedGarden;
    }

    /** When the only known shots would turn the stair round, the garden steps
     * can show the other side. Use the two shoulders of the ordinary inset
     * search. A remembered path is a bearing, never permission to stand there. */
    static Tilling.Entrance eaveEntrance(BlockPos here, BlockPos roof, BlockState want, int grade,
            ClickStats.Miss miss, java.util.function.Function<BlockPos, BlockState> observed) {
        if (miss != ClickStats.Miss.STATE || !(want.getBlock() instanceof StairBlock)
                || want.getValue(BlockStateProperties.HALF) != Half.BOTTOM
                || roof.getY() <= grade + 2 || roof.getY() > grade + 5 || here.getY() < grade || here.getY() > grade + 2
                || !here.closerThan(roof, 9)) return null;
        var look = want.getValue(BlockStateProperties.HORIZONTAL_FACING);
        if (Vec3.atLowerCornerOf(here.subtract(roof)).dot(look.getUnitVec3()) <= 0) return null;
        var bed = roof.atY(grade).relative(look.getOpposite(), 2);
        for (var side : List.of(look.getClockWise(), look.getCounterClockWise())) {
            var entry = Tilling.entrance(bed.relative(side), observed);
            if (entry != null && entry.inward() == look && here.closerThan(entry.path(), 12)) return entry;
        }
        // When posts flank a gap, check the next planted column toward the steps.
        // Keep the original four-column limit. Only the observed path is a goal.
        var edge = bed.relative(look.getOpposite(), 2);
        var post = observed.apply(edge.above());
        if (post == null || !(post.getBlock() instanceof FenceBlock) || !post.getFluidState().isEmpty()) return null;
        for (var side : List.of(look.getClockWise(), look.getCounterClockWise())) {
            var near = edge.relative(side);
            var row = observed.apply(near.relative(look));
            if (row == null || !row.is(Blocks.FARMLAND)) continue;
            var end = observed.apply(near.relative(side).above());
            if (end == null || !(end.getBlock() instanceof FenceBlock) || !end.getFluidState().isEmpty()) continue;
            var entry = Tilling.entrance(bed.relative(side, 2), observed);
            if (entry != null && entry.inward() == look && entry.along() == side.getOpposite()
                    && near.distManhattan(entry.path()) <= 4 && here.closerThan(entry.path(), 12)) return entry;
        }
        return null;
    }

    /** Only the finishing action on an observed soil block can try the farm walk. */
    static boolean tillSurvey(Target target, int grade, BlockState observed, boolean hasHoe) {
        return hasHoe && target != null && target.mode() == Mode.TILL && target.y() == grade
                && observed != null && soilReady(target, observed);
    }

    /** A receipt remembers the lawn, not the walk down to it. From the upper yard a complete
     * search of observed footing can end before the slope. Let a funded repair try the usual
     * survey while the air above the missing tile is still unknown. */
    boolean surveyBank(int t, BlockPos here, Map<String, Integer> held, SiteWays reach) {
        var target = plan.targets.get(t);
        if (target.mode() != Mode.PLACE || !target.item().equals("grass_block") || target.y() <= 0
                || target.y() >= floorOffset() || isolated.contains(t) || held.getOrDefault("dirt", 0) < 1
                || reach.places() <= LEDGE || away(here) > MARGIN
                || here.getY() < floorY() || here.getY() > floorY() + 2) return false;
        var pos = at(target);
        return here.closerThan(pos, 48) && sight.known(pos) && !sight.known(pos.above());
    }

    /** The walk search can exhaust the observed porch without seeing round its corner.
     * Let a builder on the working floor survey a nearby directional course it carries
     * while headroom on the placement side is still unknown. The normal stance search,
     * walk and click still have to succeed. */
    boolean surveyInset(int t, BlockPos here, Map<String, Integer> held, SiteWays reach) {
        var target = plan.targets.get(t);
        int look = entryLook[target.entry()], rise = target.y() - floorOffset();
        if (target.mode() != Mode.PLACE || look < 0 || rise <= 2 || rise > 5
                || held.getOrDefault(target.item(), 0) < target.units() || reach.places() <= LEDGE
                || !atSiteFloor(here) || !here.closerThan(at(target), 9)) return false;
        var back = Direction.values()[look].getOpposite();
        var head = at(target).atY(floorY() + 2);
        // The first two rows of ClickSurvey.inset, including either shoulder on a partial block.
        for (int row = 2; row <= 3; row++) for (int side = -1; side <= 1; side++)
            if (!sight.known(head.relative(back, row).relative(back.getClockWise(), side))) return true;
        return false;
    }

    /** More of the same pillar stands on it. From the top down, or the last blocks hang in the air where nobody gets to. */
    private boolean carries(BlockPos pos) { return scaffold.contains(pos.above()); }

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
        // Clear the site top down, nearest first within the highest open layer.
        if (!obstructions.isEmpty()) {
            BlockPos best = treetop(worker, here, now);
            double score = Double.MAX_VALUE;
            int checked = 0;
            int top = obstructions.peekFirst().getY();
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
                    timber.remove(best);
                    return null;
                }
                claimedFix.add(best);
                return new Job(Kind.CLEAR, -1, -1, best, null, null);
            }
            if (obstructions.stream().allMatch(claimedFix::contains)) return null;
        }
        var held = SchematicSupply.held(p);
        if (bridgeDue != null && !claimedFix.contains(bridgeDue) && !worker.avoids(bridgeDue, now)
                && worker.permittedJob(bridgeDue) && lawnGap(p, bridgeDue)) {
            var pos = bridgeDue;
            bridgeDue = null;
            claimedFix.add(pos);
            return new Job(Kind.TEMP, -1, LAWN_LINK, pos, Blocks.DIRT.defaultBlockState(), "dirt");
        }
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
            return null;
        }
        var lid = unseal(worker, p, here, now);
        if (lid != null) return lid;
        // A temporary face whose target is built, then a pillar nobody stands on. Both block footing and walkways.
        for (var face : helperOf.entrySet()) {
            var pos = face.getKey();
            int lent = face.getValue();
            // One in the next cell of a row goes as well when nobody could use it. That cell and what hangs on it are waiting.
            boolean idle = targetAt(pos) >= 0 && parked.get(lent) && !busy.get(lent);
            if (!done.get(lent) && !idle && !lid(lent, pos) || claimedFix.contains(pos) || fixWait.getOrDefault(pos, 0) > now
                    || worker.avoids(pos, now) || worker.cutOff(pos, here, now)
                    || pos.distSqr(here) > 100) continue;
            claimedFix.add(pos);
            return new Job(Kind.REMOVE, -1, -1, pos, null, null);
        }
        var prop = spentProp(worker, p, held, here, now);
        if (prop != null) return prop;
        BlockPos orphan = null;
        for (var pos : scaffold) {
            if (claimedFix.contains(pos) || carries(pos) || fixWait.getOrDefault(pos, 0) > now || worker.avoids(pos, now)
                    || pos.distSqr(here) > 64 || worker.cutOff(pos, here, now) || members.stream().anyMatch(m ->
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
        if (due >= 0) {
            var target = plan.targets.get(due);
            busy.set(due);
            return new Job(Kind.PLACE, due, -1, at(target), want(target), target.item());
        }
        var before = worker.reach;
        var placed = worker.station(p, held, now);
        if (placed != null || worker.comeDown || worker.waitTurn) return placed;
        int best = -1;
        double score = Double.MAX_VALUE;
        int funded = 0, unfunded = 0;
        boolean sow = !held.containsKey("grass_block");
        int strip = Math.max(1, Math.ceilDiv(plan.width(), members.size()));
        int lane = members.indexOf(worker);
        var reserved = new HashMap<String, CrewStock.Cover>();
        int[] crowd = new int[plan.height() / SchematicOrder.BAND + 1];
        for (var m : members) if (m != worker && m.job != null && m.job.target() >= 0)
            crowd[plan.targets.get(m.job.target()).y() / SchematicOrder.BAND]++;
        var free = free(worker);
        List<Worker> tillers = null;
        int bestPriority = -1, bestBand = Integer.MAX_VALUE, floating = -1;
        double floatingScore = Double.MAX_VALUE;
        boolean portalKit = held.containsKey("diamond_pickaxe") || held.containsKey("netherite_pickaxe")
                || held.getOrDefault("diamond", 0) >= 3 || held.getOrDefault("obsidian", 0) >= PortalFrame.OBSIDIAN;
        var possible = new HashMap<String, Boolean>();
        for (int k = frontier, open = 0, trims = 0; k < n && open < window && funded < 96; k++) {
            int t = plan.order[k];
            if (done.get(t) || waitingGrass(t) || parked.get(t) && now < parkedUntil[t]) continue;
            var target = plan.targets.get(t);
            boolean craft = possible.computeIfAbsent(target.item(), key -> SchematicSupply.readyCraft(key, held));
            boolean pausedItem = !craft && supplyRetry.getOrDefault(target.item(), 0) > now && !funded(p, held, target.item());
            if (pausedItem && target.mode() != Mode.TILL) continue;
            // A garden that nobody has a flower for yet must not hide the walls behind it.
            boolean late = !craft && Trim.late(target.item()) && !funded(p, held, target.item());
            if (!late) open++;
            else if (++trims > window) continue;
            if (!ready(t, now)) continue;
            var pos = at(target);
            boolean survey = worker.cutOff(pos, here, now);
            if (survey && (best >= 0 || !p.onGround() || !surveyInset(t, here, held, worker.reach)
                    && !surveyBank(t, here, held, worker.reach))) continue;
            Tilling till = null;
            if (target.mode() == Mode.TILL && noteSoil(t, observedBlock(pos))) {
                // Inspect each pack at most once per selection, even for a field of many tiles.
                if (tillers == null) tillers = availableTillers(worker, now);
                // As in fetch(), allow the rest of the crew its first inventory sample before claiming the cell.
                if (tillers.isEmpty() && ticks() < 20 && members.stream().anyMatch(m -> !m.ended && m.body == null)) continue;
                till = Tilling.choose(tillers.contains(worker), tillers.stream().anyMatch(m -> m != worker
                        && m.missedTargets.getOrDefault(t, 0) < 2 && !m.avoids(pos, now)), leftSince, t, now);
                if (till == Tilling.WAIT) continue;
            } else if (pausedItem) continue;
            // Without a face there is nothing to click. Such a block waits for its neighbor, or for its temporary support.
            byte face = facing(t, now);
            if (face != FACED) {
                if (survey) continue;
                double far = pos.distSqr(here) + 100 * tries[t] + (tempsFor.containsKey(t) || face == ASKEW ? 0 : 1e9);
                if (far < floatingScore && !worker.avoids(pos, now) && !begun(t)) { floatingScore = far; floating = t; }
                continue;
            }
            String next = till == null ? target.item() : plan.entry(target).extra();
            boolean lawn = next.equals("grass_block") && sow && !isolated.contains(t);
            if (lawn) {
                if (sight.known(pos) && level.getBlockState(pos).is(Blocks.DIRT)) {
                    growing.add(t);
                    continue;
                }
                next = "dirt";
            }
            if (target.mode() == Mode.POT && sight.known(pos) && level.getBlockState(pos).is(Blocks.FLOWER_POT))
                next = plan.entry(target).extra();
            final String needed = next;
            boolean stocked = till == null ? funded(p, held, needed) : till == Tilling.USE;
            if (stocked && target.mode() == Mode.PLACE && !drifted(target, pos) && worker.patient(now)) continue;
            // Avoid crafting for a failed upper course until other work has had a turn.
            boolean accessible = target.y() < SchematicOrder.BAND || tries[t] == 0 || worker.pillarTop != null;
            boolean nether = SchematicSupply.nether(needed);
            boolean steel = needed.equals("iron_chain") || needed.equals("lantern") || StudioHarvest.sheared(needed);
            boolean equipped = nether && portalKit || steel && (held.containsKey("shears") && StudioHarvest.sheared(needed)
                    || held.getOrDefault("raw_iron", 0) + held.getOrDefault("iron_ingot", 0) >= 2);
            int priority = NearbyWork.priority(stocked, craft && needed.equals(target.item()), equipped, accessible);
            int band = NearbyWork.band(target.y(), tries[t], priority >= 2);
            // Behind every other band, but still better than nothing to do.
            if (NearbyWork.crowded(crowd[target.y() / SchematicOrder.BAND], members.size())) band += plan.height();
            if (late || survey) band += NearbyWork.LAST;
            if (band > bestBand || band == bestBand && priority < bestPriority || !stocked && !craft && !equipped && ++unfunded > 96) continue;
            if (stocked && !lawn) funded++;
            if (worker.avoids(pos, now) || stocked && stations.others(worker.stationOwner, t, now)) continue;
            if (members.stream().anyMatch(m -> m != worker && m.job != null && !m.lent && m.job.pos().distManhattan(pos) <= 1)) continue;
            if (till == null && leaves(p, free, t, pos, needed, stocked || craft, now)) continue;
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
                int retry = worker.shunned.getOrDefault(needed, 0);
                if (retry > now) {
                    // This candidate already passed the dependency and click-face checks.
                    worker.supplyWait.skipped(needed, retry, now);
                    continue;
                }
                // Reserve quantities, not entire materials. One remote block should
                // never suppress crafting hundreds of stairs from stone at the site.
                if (till == null && reserved.computeIfAbsent(needed, worker::cover).missing(remaining.getOrDefault(needed, 1), craft) == 0) {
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
            fill = fill(worker, held, here, now, true);
            if (fill != null) return fill;
        }
        // One fresh, exhausted station search. Even temporary supports and fills go first.
        boolean surveyBed = best < 0 && worker.reach != before;
        if (surveyBed) best = worker.distantBed(p, held, now);
        if (best < 0) {
            if (blocker == null && parked.cardinality() == 0 && members.stream().allMatch(m -> m == worker || m.job == null))
                blocker = "waiting for supports";
            return null;
        }
        var lower = plan.targets.get(best);
        if (!floorCaps.isEmpty() && (lower.y() == floorOffset() || wallAccess.containsKey(best)) && worker.pillarTop == null
                && held.getOrDefault(lower.item(), 0) >= lower.units()) {
            var lift = worker.lift(p, best);
            if (lift != null) return lift;
            if (sideBlocked(best)) {
                park(best, 40, "waiting for the side opening at " + at(lower).toShortString());
                return null;
            }
        }
        var temps = tempsFor.get(best);
        // The ordering has no terrain. A surveyed hillside already offers
        // support at the surface. Never try to pillar from inside the hill
        // when a worker has seen a suitable face on the real target.
        if (temps != null && floorOffset() > 0 && facing(best, now) == FACED) temps = null;
        if (temps != null) for (int k : temps) {
            var temp = plan.temps.get(k);
            var pos = origin.offset(temp.x(), temp.y(), temp.z());
            if (floorOffset() > 0 && temp.y() < floorOffset()
                    && plan.model.cells()[plan.model.index(temp.x(), temp.y(), temp.z())] < 0) continue;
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
        if (surveyBed) worker.approachBed(p, at(target), now);
        if (target.item().equals("grass_block") && sow && !isolated.contains(best))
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
                && !worker.avoids(pos, now)).map(SchematicBuild::cell).toList(), cell(here), origin.getY(),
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

    /** Cells that are looked at for what could be laid at once, cells ahead whose material comes before the rest of the
     * building, and plans worked out in one tick. */
    private static final int NOW = 64, SOON = 24, PLANS = 4, WINDOW = 1024;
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

    /** Furnaces that the whole order is worth. */
    private int kilns() { return SmeltPlan.kilns(SmeltPlan.pieces(remaining), (int) members.stream().filter(m -> !m.ended).count()); }

    /** A sand carrier with no way to start the fire. Leave even partial fuel and
     * recorded withdrawals to SiteKiln, which checks the actual batch and menu. */
    static boolean waitForGlassFuel(SupplyPlan.Load load, Map<String, Integer> held, boolean fieldReady, StorageLedger ledger) {
        if (fieldReady || load.work() != SupplyPlan.Work.SMELT || load.count() <= 0 || !load.item().equals("glass")
                || held.containsKey("furnace") || SiteKiln.fuelled(held)
                || held.keySet().stream().anyMatch(id -> id.endsWith("_planks"))) return false;
        return ledger.entries().stream().noneMatch(box -> box.credited().containsKey("coal") || box.credited().containsKey("glass"));
    }

    /** What the crew should bring next, by what everybody carries, burns and is out for at this moment. Earth is dug beside the site. */
    private SupplyPlan supply() { return supply(false); }

    private boolean wallCutter(int now) {
        return remaining.getOrDefault(Stonecutting.WALL, 0) == 1 && supplyRetry.getOrDefault(Stonecutting.WALL, 0) <= now
                && members.stream().anyMatch(m -> m.seesCutter(now));
    }

    private SupplyPlan supply(boolean cuttingWall) {
        int now = level.getServer().getTickCount(), top = topRow(now);
        var next = new HashMap<String, Integer>();
        var soon = new HashMap<String, Integer>();
        for (int k = frontier, left = Math.max(192, SOON * members.size()), faced = 0; k < n && left > 0; k++) {
            int t = plan.order[k];
            if (done.get(t) || waitingGrass(t)) continue;
            left--;
            var target = plan.targets.get(t);
            soon.merge(target.item(), target.units(), Integer::sum);
            if (faced < NOW && target.y() <= top && (floorOffset() > 0 || !tempsFor.containsKey(t))
                    && ready(t, now) && facing(t, now) == FACED) {
                faced++;
                next.merge(target.item(), target.units(), Integer::sum);
            }
        }
        var all = new HashMap<>(remaining);
        all.values().removeIf(count -> count <= 0);
        // The fallback trip prices packs alone. Omit just the active cut from this
        // errand estimate, without giving the crew a wall or changing the receipt.
        if (cuttingWall) for (var bill : List.of(next, soon, all)) bill.remove(Stonecutting.WALL);
        // What dresses the house waits until everything is there that holds it up.
        boolean structure = Trim.structure(remaining);
        for (var bill : List.of(next, soon, all)) bill.keySet().removeIf(item -> item.equals("dirt") || item.equals("grass_block") || structure && Trim.late(item));
        Map<String, Integer> here = new HashMap<>(), packs = new HashMap<>(), back = new HashMap<>(), coming = new HashMap<>(), quick = new HashMap<>(), out = new HashMap<>();
        int crew = 0, runners = 0;
        for (var m : members) {
            if (m.ended || m.body == null || !m.body.isAlive() || relieved.contains(m.agent.alias())) continue;
            crew++;
            var errand = m.child instanceof SiteErrand load ? load : null;
            // Nobody counts on the stones of somebody who is digging for iron seven hundred blocks from here.
            if (errand == null && m.fetching && away(m.body.blockPosition()) > FAR && !(m.child instanceof MaterialTrip trip && trip.homebound())) {
                if (m.sourcing != null) out.merge(m.sourcing, 1, Integer::sum);
                continue;
            }
            var pack = errand != null && errand.called() ? back : (errand == null || !errand.out()) && away(m.body.blockPosition()) <= CrewStock.YARD ? here : null;
            SchematicSupply.held(m.body).forEach((item, count) -> {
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
                // A newly dispatched worker may not have had its first turn yet.
                boolean startingClay = errand.gained() == 0 && now - m.lastTurn <= 1 && errand.load().item().equals("clay_ball")
                        && all.getOrDefault(Stonecutting.WALL, 0) == 1;
                int open = startingClay || now - errand.gained() <= SupplyPlan.PATIENCE ? errand.open(m.body) : 0;
                coming.merge(errand.load().item(), open, Integer::sum);
                if (errand.out() && errand.open(m.body) > 0) out.merge(errand.load().item(), 1, Integer::sum);
                if (errand.load().quick() && open > 0) runners++;
                if (errand.load().quick() && open > 0 || !errand.out()) quick.merge(errand.load().item(), open, Integer::sum);
            } else if (errand != null) {
                if (errand.load().count() > 0 && now - errand.gained() <= SupplyPlan.PATIENCE) out.merge(errand.load().item(), 1, Integer::sum);
            } else if (m.child instanceof MaterialTrip trip && trip == m.expedition && !trip.homebound()) {
                out.merge(trip.item(), 1, Integer::sum);
            } else if (m.child instanceof MaterialTrip trip && m.fetching && !trip.homebound()) {
                if (now - m.after.getOrDefault(m.sourcing, now) <= SupplyPlan.PATIENCE) coming.merge(trip.item(), m.sourcingDue, Integer::sum);
                out.merge(trip.item(), 1, Integer::sum);
            }
        }
        // Nobody makes what only has to be fetched from the house next door.
        for (var count : List.of(coming, quick)) lying(now).forEach((item, pieces) -> count.merge(item, pieces, Integer::sum));
        // A box or a bench takes any wood: the kind of the house or the kind that grows here. Not one that nobody finds just now.
        String wood = plan.bill.keySet().stream().map(item -> SchematicMaterials.raw(item, SchematicPlan.SOURCES)).filter(item -> item.endsWith("_log") && supplyRetry.getOrDefault(item, 0) <= now).min(Comparator.naturalOrder())
                .orElseGet(() -> SiteWood.log(tasks.claims().vision.forage, origin.getX(), origin.getZ(), now));
        for (var product : List.of("stone", "glass", "brick")) {
            int burning = tasks.claims().loads.holding(SiteKiln.cell(hearth), product);
            for (var count : List.of(here, packs)) count.merge(product, burning, Integer::sum);
        }
        var routes = tasks.routes(recipes);
        boolean cutter = Stonecutting.oneWall(all, routes) && wallCutter(now);
        // One existing site furnace suffices for the four pieces of the last cut.
        int ovens = cutter && all.size() == 1 ? 1 : kilns();
        var stock = new SupplyPlan.Stock(here, packs, back, coming, quick, runners, out,
                ovens - tasks.claims().loads.count(SiteKiln.cell(origin), now));
        return new SupplyPlan(next, soon, all, stock, crew, routes, wood, cutter);
    }

    /** The highest course anybody works on now: two bands over the lowest one with open blocks. Looked up once a tick. */
    private int topRow(int now) {
        if (topTick == now) return topRow;
        topTick = now;
        int lowest = Integer.MAX_VALUE;
        for (int k = frontier, open = 0; k < n && open < 128; k++) {
            int t = plan.order[k];
            if (done.get(t) || waitingGrass(t) || plan.stage[t] >= SchematicOrder.CLOSING) continue;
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
        int who = worker.stationOwner, top = topRow(now);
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
                if (t < 0 || done.get(t) || busy.get(t) || missing[t] > 0 || waitingGrass(t)) return -1;
                var target = plan.targets.get(t);
                if (target.mode() != Mode.PLACE || kind(target.item()) < 0
                        || tempsFor.containsKey(t) && (floorOffset() == 0 || facing(t, now) != FACED) || !free && stations.others(who, t, now)
                        || worker.avoid.getOrDefault(pos, 0) > now || !at(target).equals(pos) || drifted(target, pos)) return -1;
                int below = beneath[t];
                if (below < 0 || done.get(below) || passes(below, now)) return ready(t, now, true) ? t : -1;
                return parked.get(t) && now < parkedUntil[t] || plan.stage[t] >= SchematicOrder.CLOSING && openWork > growing.size()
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
        if (job.target() >= 0 && (job.kind() == Kind.PLACE || job.kind() == Kind.LIFT)) busy.clear(job.target());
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

            @Override public boolean planted(SchematicRoute.Cell soil) {
                var pos = new BlockPos(soil.x(), soil.y(), soil.z());
                return known(pos) && known(pos.above()) && level.getBlockState(pos).is(Blocks.FARMLAND)
                        && level.getBlockState(pos.above()).is(BlockTags.CROPS);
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
        if (grassBridges.contains(pos)) return false;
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

    /** One handoff to finish a single bench batch. Keep the largest holder, breaking ties in crew order.
     * Existing blocks reduce the grid run first. Once six exist, only those blocks may move. */
    record BrickBatch<T>(T receiver, T donor, String item, int count) {
        /** At the no-load decision only this worker's just-selected unpaid cell is provisional. */
        static <T> BrickBatch<T> request(T self, Map<T, Map<String, Integer>> packs, java.util.function.Predicate<T> claimed,
                                         Map<String, Integer> due, SupplyPlan supply) {
            var available = new LinkedHashMap<T, Map<String, Integer>>();
            for (var e : packs.entrySet()) {
                if (e.getKey() != self && claimed.test(e.getKey())) continue;
                if (e.getValue().containsKey("stonecutter")) return null;
                available.put(e.getKey(), e.getValue());
            }
            var batch = split(available, due, supply);
            return batch != null && batch.receiver() == self ? batch : null;
        }

        static <T> BrickBatch<T> split(Map<T, Map<String, Integer>> packs, Map<String, Integer> due, SupplyPlan supply) {
            int walls = due.getOrDefault("brick_wall", 0);
            var bench = SmeltPlan.product("brick_wall");
            if (walls <= 0 || walls > bench.out() || due.getOrDefault("bricks", 0) > 0) return null;
            int formed = 0, loose = 0;
            for (var pack : packs.values()) {
                if (pack.getOrDefault("brick_wall", 0) >= walls) return null;
                formed += pack.getOrDefault("bricks", 0);
                loose += pack.getOrDefault("brick", 0);
            }
            int each = SmeltPlan.product("bricks").in();
            int blocks = bench.in() / each;
            boolean grid = formed < blocks;
            String input = grid ? "brick" : "bricks";
            int need = grid ? (blocks - formed) * each : blocks;
            if (grid && loose - need < SmeltPlan.product("flower_pot").pieces(due.getOrDefault("flower_pot", 0))) return null;
            T receiver = null, donor = null;
            int most = 0, second = 0;
            for (var e : packs.entrySet()) {
                int held = e.getValue().getOrDefault(input, 0);
                if (held >= need) return null;
                if (held > most) {
                    donor = receiver;
                    second = most;
                    receiver = e.getKey();
                    most = held;
                } else if (held > second) {
                    donor = e.getKey();
                    second = held;
                }
            }
            if (most + second < need) return null;
            int output = grid ? blocks - formed : bench.out();
            // Quote only. The real recipe is selected afresh from the actual pack after pickup.
            var craft = supply.next(Map.of(input, need), load -> load.work() == SupplyPlan.Work.CRAFT
                    && load.item().equals(grid ? "bricks" : "brick_wall") && load.count() == output);
            return craft == null ? null : new BrickBatch<>(receiver, donor, input, need - most);
        }
    }

    /** At a settled wayside stop only. Count actual packs and kiln receipts, not open errands. */
    boolean needsKilnCargo(EntityPlayerMPFake p, MaterialTrip scout, String raw, int count) {
        if (!active() || cleanup || frontier >= n || p.level() != level || away(p.blockPosition()) > CrewStock.NEAR) return false;
        var worker = members.stream().filter(m -> m.body == p && !m.ended && m.expedition == scout && m.child == scout
                && !relieved.contains(m.agent.alias()) && tasks.assigned(m.agent, m)).findFirst().orElse(null);
        if (worker == null || !finishesBatch(raw, count)) return false;
        worker.kilnCargo = new YardFiring.Delivery(p, scout, raw, count, 0);
        return true;
    }

    private boolean finishesBatch(String raw, int count) {
        var held = new HashMap<String, Integer>();
        for (var m : members) {
            if (m.ended || m.body == null || !m.body.isAlive() || m.body.level() != level || relieved.contains(m.agent.alias())) continue;
            SchematicSupply.held(m.body).forEach((id, units) -> held.merge(id, units, Integer::sum));
        }
        String product = SmeltPlan.smelted(raw);
        held.merge(product, tasks.claims().loads.holding(SiteKiln.cell(hearth), product), Integer::sum);
        return YardFiring.closesBatch(raw, count, remaining, held);
    }

    /** Horizontal distance from a position to the footprint, zero inside it. */
    int away(BlockPos pos) {
        int dx = Math.max(0, Math.max(origin.getX() - pos.getX(), pos.getX() - (origin.getX() + plan.width() - 1)));
        int dz = Math.max(0, Math.max(origin.getZ() - pos.getZ(), pos.getZ() - (origin.getZ() + plan.length() - 1)));
        return Math.max(dx, dz);
    }

    /** A graded perimeter can be many blocks below the house. The old
     * three-block apron only makes sense on an ungraded plot. */
    BlockPos arrival(BlockPos from) {
        if (floorOffset() > 0) return rally().above();
        int x = Math.clamp(from.getX(), origin.getX() - 3, origin.getX() + plan.width() + 2);
        int z = Math.clamp(from.getZ(), origin.getZ() - 3, origin.getZ() + plan.length() + 2);
        return new BlockPos(x, floorY() + 1, z);
    }

    int approachRadius(BlockPos from, BlockPos target, boolean volunteer, int attempt) {
        // A distant helper can idle out one step beyond the local route bounds
        // on the three-block apron. Keep the wider fallback for blocked entries.
        if (!volunteer || attempt != 1 || away(from) <= CrewStock.YARD) return 4;
        return Math.min(4, MARGIN - away(target));
    }

    boolean atSiteFloor(BlockPos feet) {
        // The graded apron can reach floor height well before the house.
        // Handoff near the rally, leaving space for walls and other crew.
        return floorOffset() > 0 && away(feet) == 0 && feet.getY() >= floorY() && feet.getY() <= floorY() + 2
                && feet.atY(floorY()).distSqr(rally()) <= 6 * 6;
    }

    boolean needsApproach(BlockPos feet, int misses) {
        // A worker can legitimately be filling a bank or fetching supplies below
        // the house. Only return from that level after repeated failed jobs.
        return away(feet) > 10 || feet.getY() < origin.getY() - 5
                || misses >= FRUITLESS && feet.getY() < floorY() - 2;
    }

    /** A paid block can earn one adjacent click. The next confirmation must let maintenance in. */
    static final class CourseTurn {
        private int tick = -1;
        private BlockPos beside;
        private boolean extended;

        void arrived(int now) {
            tick = now;
            beside = null;
            extended = false;
        }

        void confirmed(int now, BlockPos paid) {
            tick = extended ? -1 : now;
            beside = paid;
            extended = false;
        }

        boolean due(int now) { return tick == now; }

        boolean eligible(BlockPos cell) { return beside == null || beside.distManhattan(cell) == 1; }

        boolean keep(boolean payable) {
            tick = -1;
            extended = payable && beside != null;
            return payable;
        }
    }

    /** A nearby course can earn one ordinary selection turn. Looking does not reserve the cell. */
    boolean arrivalCourse(CourseTurn turn, BlockPos feet, int now, int owner, Map<String, Integer> held,
                          java.util.function.IntPredicate clickable) {
        if (held.isEmpty()) return false;
        var cell = new BlockPos.MutableBlockPos();
        int looks = 0;
        for (var offset : NEAREST.get(1)) {
            if (offset.distSqr(BlockPos.ZERO) > 16) break;
            if (!turn.eligible(cell.setWithOffset(feet, offset))) continue;
            int t = targetAt(cell);
            if (t < 0 || done.get(t) || busy.get(t) || soil(t) || stations.others(owner, t, now)) continue;
            var target = plan.targets.get(t);
            if (target.mode() != Mode.PLACE || held.getOrDefault(target.item(), 0) < target.units()
                    || !ready(t, now)) continue;
            if (++looks > 4) break;
            if (clickable.test(t)) return true;
        }
        return false;
    }

    private BitSet ranksFor(int t) {
        return Trim.late(plan.targets.get(t).item()) ? trimRanks : openRanks;
    }

    /** A carrier in a low supply yard has no legal pillar bases on the house floor. Return before
     * its first search can park an upstairs block for the whole crew. Keep paid work below grade local. */
    boolean carriesCourse(Map<String, Integer> held, java.util.function.IntPredicate available) {
        // A large unfunded garden cannot use up the search budget for walls or eaves.
        for (var ranks : List.of(openRanks, trimRanks)) {
            int left = window;
            for (int k = ranks.nextSetBit(frontier); k >= 0 && left-- > 0; k = ranks.nextSetBit(k + 1)) {
                int t = plan.order[k];
                var target = plan.targets.get(t);
                if (held.getOrDefault(target.item(), 0) < target.units() || !available.test(t)) continue;
                return target.y() >= floorOffset();
            }
        }
        return false;
    }

    /** Before the seed can be placed, the worker carrying both items can already hoe its soil.
     * Keep the check local to dispatch. The normal selector still has to claim the job. */
    boolean carriesTilling(Map<String, Integer> held, Iterable<ItemStack> pack, int now,
                           Map<Integer, Integer> missed, java.util.function.Function<BlockPos, BlockState> observed) {
        return preparedTill(held, pack, now, missed, observed, t -> true) >= 0;
    }

    /** The seed and the hoe must pay for the same open bed. Share dispatch's bounded
     * search with the last-choice walk, which can use only the matching soil index. */
    private int preparedTill(Map<String, Integer> held, Iterable<ItemStack> pack, int now, Map<Integer, Integer> missed,
                             java.util.function.Function<BlockPos, BlockState> observed, java.util.function.IntPredicate eligible) {
        if (!active() || remaining.getOrDefault("wheat_seeds", 0) <= 0 || held.getOrDefault("wheat_seeds", 0) <= 0
                || !Tilling.equipped(pack)) return -1;
        var ranks = Trim.late("wheat_seeds") ? trimRanks : openRanks;
        int left = window, probes = 8;
        for (int k = ranks.nextSetBit(frontier); k >= 0 && left-- > 0 && probes > 0; k = ranks.nextSetBit(k + 1)) {
            int seed = plan.order[k];
            var crop = plan.targets.get(seed);
            if (!crop.item().equals("wheat_seeds") || crop.y() <= floorOffset() || busy.get(seed)
                    || parked.get(seed) && now < parkedUntil[seed] || missed.getOrDefault(seed, 0) >= 2) continue;
            var pos = at(crop).below();
            int t = targetAt(pos);
            if (t < 0 || plan.targets.get(t).mode() != Mode.TILL || missed.getOrDefault(t, 0) >= 2) continue;
            probes--;
            if (!ready(t, now) || !eligible.test(t) || members.stream().anyMatch(m -> m.job != null && !m.lent
                    && m.job.pos().distManhattan(pos) <= 1)) continue;
            var soil = observed.apply(pos);
            if (soil == null || !soilReady(plan.targets.get(t), soil)) continue;
            var above = observed.apply(pos.above());
            if (above != null && above.isAir()) return t;
        }
        return -1;
    }

    /** Beyond a short bed-edge turn, but still on the same surveyed grade. */
    int surveyTill(BlockPos here, SiteWays reach, Map<String, Integer> held, Iterable<ItemStack> pack, int now,
                   Map<Integer, Integer> missed, java.util.function.Function<BlockPos, BlockState> observed,
                   java.util.function.IntPredicate available) {
        if (floorOffset() <= 0 || away(here) != 0 || here.getY() < floorY() || here.getY() > floorY() + 2
                || !reach.whole() || reach.places() <= LEDGE) return -1;
        return preparedTill(held, pack, now, missed, observed, t -> {
            var target = plan.targets.get(t);
            var pos = at(target);
            return target.y() == floorOffset() && !here.closerThan(pos, 9) && here.closerThan(pos, 16) && available.test(t);
        });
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

    /** A high partial block underfoot can put a side click three across and one over
     * within reach even five cells down. The actual eye ray still decides. */
    static boolean candidateStance(int dx, int dy, int dz) {
        int lateral = dx * dx + dz * dz;
        return (lateral != 0 || dy < -1) && lateral <= (dy == -5 ? 10 : dy == 2 ? 13 : 18);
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
                if (!candidateStance(dx, dy, dz)) continue;
                var feet = target.offset(dx, dy, dz);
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
                            || refused.getOrDefault(c, 0) > level.getServer().getTickCount()) { clear = false; break; }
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
            int due = id.equals("dirt") ? dirtDue() : remaining.getOrDefault(id, 0);
            if (held.getOrDefault(id, 0) - Math.max(0, due) < height) continue;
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

    static boolean turnScoutAfterEscape(Skill skill, EntityPlayerMPFake p) {
        return skill instanceof Worker worker && worker.turnScoutAfterEscape(p);
    }

    /** Tasks ends a repeated escape before the walk can spend its own retry budget. */
    static void stuckApproach(Skill skill, int now, java.util.function.Supplier<Map<String, Integer>> pack) {
        if (skill instanceof Worker worker && worker.volunteer && !worker.ended
                && worker.siteApproach != null && worker.child == worker.siteApproach)
            worker.delayApproach(now, pack.get());
    }

    static boolean payGradeFirst(Skill skill, EntityPlayerMPFake p) {
        return skill instanceof Worker worker && (worker.gradeTurn(p) || worker.buildOnArrival(p));
    }

    static void patchGround(Skill skill, Skill fill) {
        var worker = (Worker) skill;
        worker.idle = 0;
        worker.repair = fill;
    }

    static boolean retryFloorFace(int floor, int y, String item, int misses) {
        return floor > 0 && (y == floor || y == floor + 1) && misses < NearbyWork.PATIENCE
                && NearbyWork.floorTile(item);
    }

    /** One worker's approach budget and last confirmed climb from the low yard. */
    final class YardReturns {
        private static final int WINDOW = 1_200;
        private int attempts, interruptions;
        private BlockPos from, last, previous;
        private int until, contributions;

        int begin(BlockPos from, boolean lowCarrier) {
            this.from = lowCarrier ? from.immutable() : null;
            return ++attempts;
        }

        Skill yielded(Skill active, Skill approach) {
            var resumed = Walk.resumedApproach(active, approach);
            // A discarded stair survey needs a fresh plan after retreat. Never
            // replay its checkpoint or forgive an earlier blocked walk.
            if (active == approach && active instanceof LoadedReturn && resumed == null
                    && attempts > 0 && interruptions < 3) {
                interruptions++;
                attempts--;
            }
            return resumed;
        }

        void reset() {
            attempts = interruptions = 0;
            from = null;
        }

        void arrived(int now, int paid) {
            previous = from != null && last != null && now < until && contributions == paid
                    && from.getY() == last.getY() && from.distManhattan(last) <= 1 ? last : null;
            last = from;
            contributions = paid;
            until = now + WINDOW;
            reset();
        }

        boolean repeats(BlockPos goal, String item, boolean required, int now, int paid) {
            if (required || item != null || previous == null || now >= until || contributions != paid) return false;
            if (previous.equals(last)) return goal.equals(last) || lateral(goal);
            // A changed stance upstairs can shift the nearest exit one cell along the apron.
            // Only extend along the line of two adjacent landings, never around a corner.
            return goal.getY() == last.getY()
                    && (previous.getX() == last.getX() ? goal.getX() == last.getX() : goal.getZ() == last.getZ())
                    && Math.min(goal.distManhattan(previous), goal.distManhattan(last)) <= 1;
        }

        // Two identical landings give no direction. Use the footprint only on
        // the straight parts of leave's two- or three-block outer strip.
        private boolean lateral(BlockPos goal) {
            if (last.getY() != goal.getY() || last.distManhattan(goal) != 1) return false;
            int distance = away(last);
            if (distance < 2 || distance > 3) return false;
            if (last.getZ() == goal.getZ()) {
                int x = Math.min(last.getX(), goal.getX()) - origin.getX();
                return x >= 0 && x + 1 < width();
            }
            int z = Math.min(last.getZ(), goal.getZ()) - origin.getZ();
            return z >= 0 && z + 1 < depth();
        }
    }

    private static final String TIMBER_TRIP = " · timber trip · ";

    /** Project the current scouting leg without changing the volunteer's saved goal. */
    static Civilization.Goal fieldGoal(Civilization.Goal goal, String state) {
        if (!state.startsWith("building ") || !goal.objective().equals("Help with the house")
                || goal.current() != 0 || goal.steps().size() < 2
                || !goal.steps().get(1).equals("Gather or craft missing supplies")) return goal;
        int phase = state.indexOf(" · ");
        if (phase < 0 || !state.startsWith(TIMBER_TRIP, phase)) return goal;
        String progress = state.substring(phase + TIMBER_TRIP.length());
        return progress.isBlank() ? goal : new Civilization.Goal(goal.objective(), goal.steps(), 1, progress, goal.waiting());
    }

    /** One access attempt per stalled stair material. A change in the bill starts a new course. */
    private final Map<String, StairAccess> stairAccess = new HashMap<>();

    static final class StairAccess {
        private int left, misses;
        private boolean failed;
        private String buyer;

        private void update(int remaining) {
            if (left == remaining) return;
            left = remaining;
            misses = 0;
            failed = false;
            buyer = null;
        }

        void missed(int remaining, ClickStats.Miss cause) {
            update(remaining);
            if (cause == ClickStats.Miss.STATE || cause == ClickStats.Miss.AWAY || cause == ClickStats.Miss.COVERED)
                misses++;
        }

        void handoffFailed(int remaining) {
            update(remaining);
            failed = true;
        }

        void bought(int remaining, String alias) {
            if (left == remaining && failed && misses >= 2) buyer = alias;
        }

        /** One requested unit buys a whole recipe at the table. Zero still allows a physical handoff. */
        <T> int request(int remaining, int due, List<CrewStock.Hand<T>> hands, java.util.function.Function<T, String> name) {
            update(remaining);
            if (!failed || misses < 2 || CrewStock.stock(hands) < remaining) return due;
            for (var hand : hands) if (buyer != null && buyer.equals(name.apply(hand.who()))
                    && CrewStock.stock(List.of(hand)) > 0) return 0;
            return 1;
        }
    }

    /** A personal fetch miss can explain an idle turn only if it ruled out supported work this turn. */
    static final class SupplyWait {
        private String item;
        private int until, skippedAt = -1;

        String released(String item, int until, float health) {
            this.item = item;
            this.until = until;
            skippedAt = -1;
            return detail(health);
        }

        void skipped(String needed, int retry, int now) {
            if (until == retry && needed.equals(item)) skippedAt = now;
        }

        String idle(String blocker, int now, float health) {
            if (skippedAt == now && now < until && (blocker == null || blocker.equals("waiting for supports")))
                return detail(health);
            return blocker == null ? "waiting for the next course" : blocker;
        }

        private String detail(float health) {
            // Mention only the health limit that rules out field work even on a full stomach.
            return "waiting to retry sourcing " + item + (SchematicSupply.fieldReady(health, 20, false)
                    ? "" : " · health too low for a field trip");
        }
    }

    private final class Worker implements Skill {
        private void delayApproach(int now, Map<String, Integer> held) {
            if (mend != null) return;
            // A distant load can be the only stock for a post or a cut such as the last pair of slabs.
            for (var item : held.keySet()) {
                if (CraftPlan.logFamily(item) != null || item.endsWith("_planks")) return;
                if (remaining.getOrDefault(item, 0) > 0
                        && SchematicMaterials.raw(item, SchematicPlan.SOURCES).endsWith("_log")) return;
            }
            SchematicBuild.this.approaches.failed(agent, now);
        }

        private boolean canLeaveSite(EntityPlayerMPFake p) {
            return canLeaveSite(p.blockPosition());
        }

        private boolean canLeaveSite(BlockPos feet) {
            return active() && !ended && repair == null && child == null && job == null && pillarTop == null
                    && nextExit == null && !descending && settle <= 0
                    && !scaffold.contains(feet.below()) && feet.getY() <= floorY() + 2;
        }

        private final Agent agent;
        private final int stationOwner = stations.join();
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
        private int lastGradeTurn = -1;
        private BlockPos checkedFeet;
        private boolean surveyedFloor, replanned;
        private int peers;
        private YardReach yard;
        private int yardAt;

        private List<BlockPos> stances;
        private List<BlockPos[]> columns;
        private int cursor, columnCursor, attempts, settle, idle, supplies, missed, clicksLeft, climbs;
        /** The last tick with a turn here, and the last one with something to do. */
        private int turn, worked;
        /** Wanted at another site. */
        private boolean called;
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
        private int contributions, clearances, descents;
        private final YardReturns yardReturns = new YardReturns();
        private Skill siteApproach;
        private final CourseTurn course = new CourseTurn();
        private Job paidJob;
        private Walk tillWalk;
        private Tilling.Entrance tillEntrance;
        private int tillUntil;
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
        private BlockPos belowSinceAt;
        private int belowSince;

        // Fetching or swapping jobs can reset the walk timer without ever
        // leaving a buried room. Only count time in the same small area.
        private boolean stuckBelow(EntityPlayerMPFake p, int now) {
            if (floorOffset() == 0 || p.getBlockY() >= floorY() || !inSite(p.blockPosition())) {
                belowSinceAt = null;
                return false;
            }
            if (belowSinceAt == null || belowSinceAt.distSqr(p.blockPosition()) > 9) {
                belowSinceAt = p.blockPosition();
                belowSince = now;
            }
            return now - belowSince >= 120;
        }
        private double paced;
        private int climbFailures, retryClimb, partWay, retryDrop, downSince, nextDown;
        /** Own misses by target since something changed there. */
        private final Map<Integer, Integer> missedTargets = new HashMap<>();
        /** Landings below the house that this builder has tried to step down to since it was last on the ground. */
        private final Set<BlockPos> leapt = new HashSet<>();
        /** A block that waits until this worker has stepped out, and how long it waits. */
        private static final String ROOM = "waiting for room at ";
        private BlockPos wayOut;
        /** A teammate has a block for the cell where this worker stands. */
        private BlockPos roomFor;
        private int roomUntil;
        private int wayOutUntil, nextSpared, outBy;
        private int returns, walkFailures;
        private EntityPlayerMPFake body;
        private BlockPos[] pending;
        private String pendingBlock;
        private boolean fetching, descending, triedHere, ended;
        private int nextErrand, outings;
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
        private YardFiring.Fuel yardFuel;
        private YardFiring.Delivery kilnCargo;
        /** Where it was when it could not get out for a trip, and until when there is no use in trying that again from there. */
        private MaterialTrip expedition;
        private int expeditionStart, nextExpedition, nextFieldMeal, nextYardFire;
        private KilnVisit yardVisit;
        private SiteKiln.YardLoad yardLoad;
        private final SeedCustody seedCustody = new SeedCustody();
        private final ExpeditionKit expeditionKit = new ExpeditionKit();
        private Skill unloadForTrip;
        private String shutItem;
        private BlockPos shutAt;
        private int shutUntil;
        /** The one item it may fetch although there is enough of it already, and until when. */
        private String more;
        private int moreUntil;
        /** When it last laid a block of an item or got one into the pack. */
        private final Map<String, Integer> served = new HashMap<>();
        /** Somebody has asked for what this worker carries. It goes over before its next job. */
        private CrewGift asked;
        /** The last hand-over to this worker, and until when a pair of holder and item is not worth another try. */
        private CrewGift taking;
        private final Map<String, Integer> closed = new HashMap<>();
        /** The last load of earth has found none to dig. */
        private boolean barren;
        /** Items this worker found no source for lately. A teammate holding the inputs takes those targets. */
        private final Map<String, Integer> shunned = new HashMap<>();
        private final SupplyWait supplyWait = new SupplyWait();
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
            var target = plan.targets.get(t);
            // A builder crossing the floor can briefly hide an existing click face.
            // Retry from another stance before building a support on top of the floor.
            if (retryFloorFace(floorOffset(), target.y(), target.item(), tries[t])) {
                var below = pos.below();
                if (!scaffold.contains(below) && !outstanding.contains(below) && level.isLoaded(below)
                        && (sight.known(below) || sight.peek(p, below))
                        && level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) return false;
            }
            var state = plan.state(target);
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
                    if (rowStep(c, state) && !busy.get(targetAt(c)) && loose(p, c)) return support(p, t, c);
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

        private int nextPlant, lastSpruceOffer = -1;

        private boolean spruceTurn(BlockPos feet, int now) {
            return now != lastSpruceOffer && now >= nextPlant && scannedAll && !cleanup && !called && !fetching && !lent
                    && asked == null && (taking == null || !taking.open()) && roomFor == null && !relieved.contains(agent.alias())
                    && canLeaveSite(feet) && feet.getY() >= floorY() - 2 && away(feet) <= 12
                    && remaining.getOrDefault("spruce_log", 0) + remaining.getOrDefault("spruce_planks", 0) / 4 >= 4;
        }

        // Only an actual nursery job gets the turn. Reuse the stock reserve, plot search,
        // crew cap and retry clock of ordinary planting. A failed search leaves hands free.
        private boolean offerSpruce(EntityPlayerMPFake p, int now) {
            if (!spruceTurn(p.blockPosition(), now) || p.level() != level || !p.onGround() || p.isUsingItem()
                    || !Farm.ready(p) || MealPolicy.low(p.getFoodData().getFoodLevel(), p.getHealth())) return false;
            lastSpruceOffer = now;
            // The worker visiting an existing root may never have owned its seed.
            int seeds = Farm.slot(p, Items.SPRUCE_SAPLING) < 0 ? 0 : Procure.stock(p, "spruce_sapling");
            if (seeds == 0 && !nursery.visitPending(now)) return false;
            boolean started = plantTimber(p, seeds == 0 ? Map.of() : Map.of("spruce_sapling", seeds), now);
            if (nextPlant > now) Olympus.LOG.info("event=site_spruce_attempt agent={} at={} seeds={} started={} retry={}",
                    agent.alias(), p.blockPosition().toShortString(), seeds, started, nextPlant - now);
            return started;
        }

        // A miss on a receipt must not postpone the next due visit. Start the longer
        // patch-search cooldown only when we can really spend a sapling.
        private boolean beginPlantSearch(String wood, Map<String, Integer> held, int now) {
            String seed = wood + "_sapling";
            if (held.getOrDefault(seed, 0) <= remaining.getOrDefault(seed, 0)
                    || remaining.getOrDefault(wood + "_log", 0) + remaining.getOrDefault(wood + "_planks", 0) / 4 < 4)
                return false;
            nextPlant = now + 240;
            return true;
        }

        private boolean plantTimber(EntityPlayerMPFake p, Map<String,Integer> held, int now) {
            int hunger = p.getFoodData().getFoodLevel();
            if (now >= nextPlant && hunger>=7 && p.getBlockY()<=floorY()+2
                    && members.stream().filter(m -> m.child instanceof SiteTimber).count()<3) {
                if (remaining.getOrDefault("spruce_log", 0) + remaining.getOrDefault("spruce_planks", 0) / 4 >= 4) {
                    var visit = SiteTimber.revisit(tasks.claims(), p, nursery, now);
                    if (visit != null) {
                        nextPlant = now + SpruceNursery.PAUSE;
                        child = visit;
                        return true;
                    }
                }
                for (var wood : List.of("oak", "birch", "spruce")) {
                    if (!beginPlantSearch(wood, held, now)) continue;
                    var trees = SiteTimber.find(tasks.claims(), p, wood, now, nursery);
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

        /** Waiting on top of a furnace, right beside it or on a temporary block keeps the others from taking it away. One look
         * every two seconds. */
        private boolean offTop(EntityPlayerMPFake p) {
            if (pillarTop != null || !p.onGround() || ++asideWait % 40 != 1) return false;
            boolean top = inTheWay(p.blockPosition()) || onKiln(p);
            if (!top && !crowdsKiln(p.blockPosition())) return false;
            var aside = aside(p, this::crowdsKiln);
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
            if (commissioned && !ended && expedition != null && child == expedition)
                return "building " + title + TIMBER_TRIP + expedition.detail();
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
            // A yielded walk already released its inputs. Keep this attempt and
            // measure progress afresh from the landing, excluding the retreat.
            var resumed = yardReturns.yielded(child, siteApproach);
            if (resumed != null) {
                judged = null;
                lastStep = null;
            } else if (child != null) child.stop(p);
            child = siteApproach = resumed;
            drop();
            return true;
        }

        @Override public void stop(EntityPlayerMPFake p) {
            ended = true;
            stations.leave(stationOwner, section);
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
                shutItem = trip.item();
                shutUntil = now + EmptyTrips.BRIEF;
            } else if (step instanceof MaterialTrip trip) {
                closed(trip.item(), now);
                // The next one goes to the next report or in the next direction.
                if (tasks.claims().vision.forage.lead(trip.item(), p.getBlockX(), p.getBlockZ(), origin.getX(), origin.getZ(), MaterialTrip.KNOWN, now) == null)
                    empties.again(goal, now, EmptyTrips.ROUND);
            } else if (step instanceof Procure dig) {
                if (dig.spent()) closed(dig.wants().getFirst().item(), now);
                empties.again(goal, now, 1);
            } else if (!(step instanceof Gather tree) || tree.bare() && tree.collected() == 0) empties.empty(goal, now, false);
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

        /**
         * What else the house needs and nobody has or brings, for a trip that passes by. Flowers count from the first day:
         * nobody sets out for them early, but whoever walks past them takes them along.
         */
        private Wayside wayside(EntityPlayerMPFake p, String main) {
            var held = new HashMap<String, Integer>();
            for (var m : members) {
                if (m.ended || m.body == null || !m.body.isAlive()) continue;
                var pack = SchematicSupply.held(m.body);
                pack.forEach((item, count) -> held.merge(item, count, Integer::sum));
                if (m == this) continue;
                // What somebody is out for, and what others on the way look out for already.
                if (m.child instanceof SiteErrand errand && errand.out()) {
                    held.merge(errand.load().item(), errand.open(m.body), Integer::sum);
                    errand.reserveWayside(held, pack);
                } else if (m.child instanceof MaterialTrip trip) trip.reserveWayside(held, pack);
            }
            var wants = wayside(main, held, tasks.claims().loads, item -> StudioHarvest.supports(item) ? StudioHarvest.slot(p, item) >= 0
                    : FieldMaterials.BANK.contains(item) || FieldTools.level(p, "pickaxe") >= 1);
            return wants.isEmpty() ? null : new Wayside(tasks.claims(), wants, origin, upper());
        }

        private List<WayWant> wayside(String main, Map<String, Integer> held, KilnLoads loads, java.util.function.Predicate<String> equipped) {
            var due = new HashMap<>(remaining);
            due.values().removeIf(count -> count <= 0);
            due.keySet().removeAll(List.of("dirt", "grass_block"));
            // Everything that a skill exists for: what nobody has seen yet may well stand beside this way.
            var inputs = held.getOrDefault(Stonecutting.WALL, 0) == 0 && wallCutter(lastTurn)
                    && Stonecutting.oneWall(due, tasks.routes(recipes)) ? Stonecutting.cutBill(due) : due;
            // Paid bricks still in this site's furnaces cover clay only in this trip's estimate.
            int bricks = loads.holding(SiteKiln.cell(hearth), "brick");
            if (bricks > 0) held.merge("brick", bricks, Integer::sum);
            var plan = SchematicMaterials.plan(inputs, held, recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
            return WayWant.of(plan.gather(), main, equipped);
        }

        /** Back from a trip. False if somebody has laid that cell meanwhile, or is at it. */
        private boolean reclaim() {
            if (!lent) return true;
            // drop() must not release a claim a different worker took during this trip.
            if (job == null || done.get(job.target()) || busy.get(job.target())) return false;
            lent = false;
            busy.set(job.target());
            return true;
        }

        private void drop() {
            paidJob = null;
            tillWalk = null;
            tillEntrance = null;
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

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var outcome = shift(p);
            if (outcome != Outcome.RUNNING) ended = true;
            // Arrival or a confirmed click can yield directly to an outside crater this tick.
            else if (job == null && child == null && repair == null) offerSpruce(p, lastTurn);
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
            int before = stats.ticks();
            stats.worked(turn, use, reason);
            if (stats.ticks() != before && stats.ticks() % REPORT == 0)
                Olympus.LOG.info("event=schematic_stats name={} done={}/{} {}", plan.name, done.cardinality(), n, stats.line(origin));
        }

        @Override public String skillName() {
            return child instanceof QuartzTrip ? "quartz" : Skill.super.skillName();
        }

        private Outcome shift(EntityPlayerMPFake p) {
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
                if (!(child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof SiteErrand || child instanceof HouseTrip) || away(p.blockPosition()) <= 16) pump(p);
                if (relieved.contains(agent.alias())) return Outcome.SUCCESS;
                if (child instanceof SiteErrand errand && errand.out() && frontier >= n) {
                    reason = "called back, the house has all its blocks";
                    return Outcome.SUCCESS;
                }
                // Nobody has laid a block for a while. What is in this pack helps the house more than a full load later.
                if (child instanceof SiteErrand errand && (lastTurn + p.getId()) % 20 == 0 && calledFor(p, errand)) {
                    errand.recall();
                    Olympus.LOG.info("event=schematic_errand_called agent={} item={} brought={} gap={}", agent.alias(), errand.load().item(),
                            errand.brought(p), stats.gap());
                }
                // Somebody else has come with it meanwhile, or with something it is made from.
                if (owing && child instanceof SiteErrand errand && errand.out() && !errand.called() && (lastTurn + p.getId()) % 100 == 0
                        && !supply().owed(errand.load().item())) {
                    errand.recall();
                    Olympus.LOG.info("event=schematic_errand_spare agent={} item={} brought={}", agent.alias(), errand.load().item(), errand.brought(p));
                }
                if (child instanceof MaterialTrip trip) {
                    var order = TripOrder.check(trip == expedition, sourcing, remaining, frontier >= n);
                    // The house stands. Nobody waits with the cleanup for somebody who still looks for a block of it.
                    if (order == TripOrder.FINISH) {
                        reason = "called back, the house has all its blocks";
                        return Outcome.SUCCESS;
                    }
                    if (order == TripOrder.RECALL) trip.recall();
                }
            }
            if (!lent && fetching && job != null && job.kind() == Kind.PLACE && (p.level() != level || away(p.blockPosition()) > CrewStock.YARD)
                    && (child instanceof MaterialTrip || child instanceof SlateTrip || child instanceof QuartzTrip || child instanceof Procure || child instanceof RockFaces)) {
                busy.clear(job.target());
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
                    && (child instanceof SchematicPillar ascent && !ascent.down && !ascent.top.equals(post) || walking && !fetching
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
            // Reaching the working surface is enough. Do not chase the
            // center through a wall, or cancel a separate haul or click.
            if (siteApproach != null && child != siteApproach) siteApproach = null;
            if (siteApproach != null && p.onGround() && !p.isInLiquid() && atSiteFloor(p.blockPosition())) {
                child.stop(p);
                child = siteApproach = null;
                yardReturns.arrived(lastTurn, contributions);
                fruitless = stuckDefers = 0;
                belowSinceAt = null;
                course.arrived(lastTurn);
                reason = "back at the house floor";
                Olympus.LOG.info("event=schematic_arrived agent={} at={}", agent.alias(), p.blockPosition().toShortString());
                return Outcome.RUNNING;
            }
            if (lastStep != null) paced += lastStep.subtract(p.position()).horizontalDistance();
            lastStep = p.position();
            // A gap in the floor or a dark corner close by gets a look in passing. Until then it may be a way out.
            if ((level.getServer().getTickCount() + p.getId()) % 20 == 10 && p.onGround() && pillarTop == null) {
                var corner = pits.unseen(p, level.getServer().getTickCount());
                if (corner != null && corner[1].closerThan(p.blockPosition(), 8)) sight.glance(p, corner[1]);
            }
            // At the start of every walk, and now and then on the way: the walls of a hole take a moment to look at.
            var leg = child instanceof SiteErrand errand ? errand.pacingLeg() : child;
            if (child != null && (leg != judged || (level.getServer().getTickCount() + p.getId()) % 20 == 0)) {
                int now = level.getServer().getTickCount();
                if (leg != judged) {
                    judged = leg;
                    paced = 0;
                    judgedFrom = p.blockPosition();
                }
                boolean going = p.onGround() && pillarTop == null && !(child instanceof SchematicPillar || child instanceof SchematicBreak
                        || child instanceof SchematicCraft || child instanceof StonecutterCut || child instanceof Peek
                        || child instanceof BankFill || child instanceof Follow || child == climb);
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
            // A pocket exit takes precedence. Do not hold the bed through the escape.
            if (tillWalk != null && child != tillWalk) drop();
            if (child != null) {
                if (child == tillWalk && lastTurn >= tillUntil) {
                    child.stop(p);
                    child = null;
                    return after(p, tillWalk, Outcome.FAILED);
                }
                if (child == stairLeg && !safeStairStep(p, stairLeg.steps)) {
                    child.stop(p);
                    child = stairLeg = null;
                    return Outcome.RUNNING;
                }
                boolean lifting = child instanceof SchematicBreak && job != null && job.kind() == Kind.LIFT;
                if (lifting && !level.getBlockState(job.pos()).isAir() && (!holds(p, job.item())
                        || !safeLift(p) || !clearAbove(p, job.pos()))) {
                    child.stop(p);
                    child = null;
                    defer(p, 200, "floor tile no longer safe to open at " + job.pos().toShortString());
                    return Outcome.RUNNING;
                }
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
                // Commit an opened floor in the cut tick, before the pickup walk or an interruption.
                if (lifting && level.getBlockState(job.pos()).isAir()) outcome = Outcome.SUCCESS;
                if (outcome == Outcome.RUNNING) return outcome;
                var step = child;
                child = null;
                step.stop(p);
                if (step == stairLeg) stairLeg = null;
                return after(p, step, outcome);
            }
            if (settle > 0 && settle-- > 0) return Outcome.RUNNING;
            if (asked != null) {
                yardFuel = null;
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
                if (fruitless >= FRUITLESS && pillarTop == null && (offWall(p) || offHouse(p, now))) return Outcome.RUNNING;
                // Two blocks put off from the same spot: it is the spot. Get out before going through the rest of the plan.
                if ((stuckDefers >= 2 || stuckBelow(p, now)) && pillarTop == null && p.onGround()
                        && (child = climbOut(p, null)) != null) return Outcome.RUNNING;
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
                        if (offWall(p) || leave(p, null, true) || offHouse(p, now)) return Outcome.RUNNING;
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
                if ((perched || stuckDefers >= 6 && p.getBlockY() >= floorY() + 4) && pillarTop == null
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
                if (members.size() >= 4 && now >= nextFieldMeal && pillarTop == null && !called
                        && !cleanup && scannedAll && away(p.blockPosition()) <= 12 && p.onGround()
                        && MealRequests.needs(p) && members.stream().noneMatch(m -> m.child instanceof FieldHelp)) {
                    nextFieldMeal = now + 200;
                    var meal = tasks.village.workerMeal(agent, p, tasks);
                    if (meal != null) {
                        child = meal;
                        reason = meal.detail();
                        return Outcome.RUNNING;
                    }
                }
                // A carried course can otherwise skip planting and start a new errand.
                if (offerSpruce(p, now)) return Outcome.RUNNING;
                boolean low = floorOffset() > 0 && p.getBlockY() < floorY() - 2;
                boolean carrier = scannedAll && !cleanup && pillarTop == null && p.onGround() && !called
                        && away(p.blockPosition()) <= 12 && (low || members.size() >= 3 && p.getBlockY() <= floorY() + 2
                                && now >= nextExpedition && idle < LINGER);
                if (carrier) {
                    var held = SchematicSupply.held(p);
                    carrier = carriesCourse(held, t -> ready(t, now, true)
                            && !avoids(at(plan.targets.get(t)), now) && facing(t, now) == FACED)
                            || carriesTilling(held, p.getInventory().getNonEquipmentItems(), now, missedTargets,
                                    pos -> sight.known(pos) && level.isLoaded(pos) && !avoids(pos, now) ? level.getBlockState(pos) : null);
                }
                if (!carrier && scannedAll && !cleanup && !called && !low && pillarTop == null && p.onGround()
                        && now >= nextPlant && away(p.blockPosition()) <= 12 && plantTimber(p, SchematicSupply.held(p), now))
                    return Outcome.RUNNING;
                if (kilnCargo != null) {
                    boolean staying = unloadCargo(p, now);
                    if (!staying || yardVisit != null) kilnCargo = null;
                    if (staying) return Outcome.RUNNING;
                }
                if (yardFuel != null) {
                    if (!carrier && keepingFuel(p, now)) {
                        reason = "keeping coal for the next furnace load";
                        settle = 9;
                        return Outcome.RUNNING;
                    }
                    yardFuel = null;
                }
                if (!carrier && firstWool(p, now)) return Outcome.RUNNING;
                if (!carrier && explore(p, now)) return Outcome.RUNNING;
                if (pillarTop == null && (needsApproach(p.blockPosition(), fruitless) || low && carrier)) {
                    if (!p.onGround()) return Outcome.RUNNING;
                    int attempt = yardReturns.begin(p.blockPosition(), low && carrier);
                    if (attempt > 3) {
                        SchematicBuild.this.approaches.failed(agent, now);
                        reason = "replanning the route to the yard";
                        return Outcome.FAILED;
                    }
                    var arrival = arrival(p.blockPosition());
                    Olympus.LOG.info("event=schematic_approach agent={} from={} to={} attempt={}", agent.alias(),
                            p.blockPosition().toShortString(), arrival.toShortString(), attempt);
                    int radius = approachRadius(p.blockPosition(), arrival, volunteer, attempt);
                    child = LoadedReturn.forSite(tasks, p, arrival, radius);
                    if (child == null) child = new Walk(arrival, radius).timberReturn(p.blockPosition(), tasks.claims());
                    siteApproach = child;
                    reason = "walking to the site";
                    return Outcome.RUNNING;
                }
                yardReturns.reset();
                if (called && p.onGround()) {
                    if (pillarTop != null) return descend(p);
                    if (leave(p, null) || firstDown(p, now)) return Outcome.RUNNING;
                    reason = "taking blocks to another site";
                    return Outcome.SUCCESS;
                }
                job = direct(p, now);
                if (job == null && bank(p, now)) return Outcome.RUNNING;
                if (job == null) job = select(this, p);
                if (job != null && stepsAhead(p)) return Outcome.RUNNING;
                exits = 0;
                if (!waitTurn && errand(p, now)) return Outcome.RUNNING;
                cursor = columnCursor = attempts = supplies = missed = sourcingDue = scouted = exits = boards = clicksLeft = 0;
                looks = passing = gazes = 0;
                blockedGarden = null;
                turnedAfterGarden = false;
                closest = ClickStats.Miss.NONE;
                borrowed = 0;
                failedCutFrom = null;
                lofty = null;
                looking = false;
                sourcing = null;
                triedHere = false;
                checkedFrom = missedFrom = null;
                surveyedFloor = replanned = false;
                peers = 0;
                pending = directColumn;
                pendingBlock = directBlock;
                aim = directAim;
                directAim = null;
                directColumn = null;
                stances = null;
                columns = null;
                if (tillWalk != null) {
                    idle = 0;
                    heading = null; // The crop is a bearing, never the requested landing.
                    tillUntil = now + CrewStock.HOLD;
                    child = tillWalk;
                    reason = "walking around to the planting bed";
                    return Outcome.RUNNING;
                }
                if (job == null) {
                    if (waitTurn) {
                        reason = "looking for the next place to stand";
                        return Outcome.RUNNING;
                    }
                    adopt(p);
                    if (pillarTop != null && !descending) return descend(p);
                    if (clearsKiln(p, now)) return Outcome.RUNNING;
                    // A parked click may outlast the idle timeout. A helper walking
                    // away with the last slab would send the crew to fell another tree.
                    if (volunteer && idle >= 120 && p.onGround() && !carryingOutstanding(p)) {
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
                        if (members.stream().allMatch(m -> m == this || m.job == null && m.pillarTop == null && m.child == null)
                                && swept() && checked() && unseenRoom(p.blockPosition()) == null) {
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
                    reason = supplyWait.idle(blocker, now, p.getHealth());
                    if (now < outBy && pillarTop == null && p.onGround()) {
                        outBy = exits = 0;
                        if (leave(p, null, true)) return Outcome.RUNNING;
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
                    if (mend == null && idle % 40 == 20 && pillarTop == null && p.onGround()
                            && (softenBank(p, SchematicSupply.held(p)) || plantTimber(p, SchematicSupply.held(p), now))) return Outcome.RUNNING;
                    // Free a tight room only for another builder here. The site reserves slots before arrival.
                    if (openWork <= members.size() && scaffold.isEmpty() && pillarTop == null && p.onGround()
                            && asideWait % 40 == 20
                            && members.stream().anyMatch(m -> m != this && !m.ended && !relieved.contains(m.agent.alias())
                                    && m.body != null && m.body.isAlive() && m.body.level() == level
                                    && away(m.body.blockPosition()) <= CrewStock.YARD && tasks.assigned(m.agent, m))
                            && leave(p, null)) {
                        reason = "leaving before the door closes";
                        return Outcome.RUNNING;
                    }
                    // Without work and without a way down, the material in this pack is lost to the others.
                    if (idle >= 60 && offHouse(p, now)) return Outcome.RUNNING;
                    if (idle >= 60 && surveyStairs(p, now)) return Outcome.RUNNING;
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

        private CrewBalance.State state(int now) {
            return CrewBalance.state(now, turn, worked, child != null && fetching);
        }

        private boolean turnScoutAfterEscape(EntityPlayerMPFake p) {
            return body == p && agent.id().equals(p.getUUID()) && level == p.level()
                    && active() && !ended && !relieved.contains(agent.alias()) && repair == null
                    && expedition != null && child == expedition && expeditionStart == 0
                    && expedition.turnAfterEscape(p);
        }

        // Only an idle worker still assigned to this build can take another field run.
        // Interrupted tasks keep their old worker and recent turn during the interruption.
        private boolean freeForRun(int now) {
            return body != null && body.level() == level && body.isAlive() && now - lastTurn <= 1
                    && tasks.assigned(agent, this) && canLeaveSite(body) && !cleanup && !called && !lent
                    && !fetching && !stuck() && pending == null && asked == null && roomFor == null
                    && (taking == null || !taking.open()) && !relieved.contains(agent.alias())
                    && body.onGround() && !body.isUsingItem() && body.getBlockY() >= floorY() - 2
                    && away(body.blockPosition()) <= 12 && SchematicSupply.fieldReady(body);
        }

        private boolean alternateRun(int now, String item, boolean wide) {
            if (!freeForRun(now)) return false;
            if (wide) return now >= nextExpedition && ExpeditionKit.ready(body, item, remaining);
            return now >= nextErrand && shunned.getOrDefault(item, 0) <= now && supplyRetry.getOrDefault(item, 0) <= now
                    && empties.wait(item, now) == 0 && Protection.permits(body, body.blockPosition())
                    && (!StudioHarvest.supports(item) || WayWant.passing(item) && StudioHarvest.slot(body, item) >= 0)
                    && !CaveAscent.underBank(body);
        }

        private SeedCustody.Others seedReport(String item, boolean wide, int now) {
            int seeds = 0, logs = 0, boards = 0;
            boolean peer = false;
            for (var m : members) {
                if (m == this || m.ended || m.body == null || !m.body.isAlive()
                        || m.body.level() != level || relieved.contains(m.agent.alias())) continue;
                var pack = SchematicSupply.held(m.body);
                seeds += pack.getOrDefault("spruce_sapling", 0);
                if (away(m.body.blockPosition()) <= CrewStock.YARD
                        || m.child instanceof MaterialTrip trip && trip.homebound()
                        || m.child instanceof SiteErrand errand && errand.called()) {
                    logs += pack.getOrDefault("spruce_log", 0);
                    boards += pack.getOrDefault("spruce_planks", 0);
                }
                if (!peer && !pack.containsKey("spruce_sapling") && m.alternateRun(now, item, wide)) peer = true;
            }
            return new SeedCustody.Others(seeds, logs, boards, peer);
        }

        // A failed planting search can leave the only sapling on a departing scout.
        // Prefer a paid local task, without idling the holder or throwing the seed.
        private boolean localForSeed(EntityPlayerMPFake p, int now, String item,
                                     Map<String,Integer> pack, SupplyPlan planHere) {
            if (!pack.containsKey("spruce_sapling")) return false;
            return seedCustody.tryLocal(now, freeForRun(now), remaining, pack,
                    () -> seedReport(item, planHere == null, now), () -> {
                if (bank(p, now)) return true;
                if (now < nextErrand) return false;
                if (planHere == null) {
                    if (now != plannedAt) plans = 0;
                    plannedAt = now;
                    if (++plans > PLANS) return false;
                }
                var local = (planHere != null ? planHere : supply()).next(pack,
                        next -> next.work() == SupplyPlan.Work.CRAFT && shunned.getOrDefault(next.item(), 0) <= now
                                && supplyRetry.getOrDefault(next.item(), 0) <= now && benchless.getOrDefault(next.item(), 0) <= now);
                if (local == null || SchematicSupply.onSite(tasks, p, local.item(), local.count(), local.quote()) == null)
                    return false;
                outings = idle = 0;
                heading = null;
                child = new SiteErrand(tasks, agent, local, recipes, hearth, upper(), needs);
                owing = false;
                reason = "making " + local.item() + " in the yard";
                return true;
            });
        }

        // A visit owns its furnace immediately. Until the menu records the load, don't quote it again.
        private boolean loadingAtYard(String product) {
            return members.stream().anyMatch(m -> !m.ended && m.yardVisit != null && m.child == m.yardVisit
                    && product.equals(m.yardLoad.charge().product()));
        }

        /** A scout returned specifically for this batch. Use a free oven or the end of a nearby paid fire
         * before assigning another gather. No claim while waiting, and no renewal after a failed visit. */
        private boolean unloadCargo(EntityPlayerMPFake p, int now) {
            if (!canLeaveSite(p) || called || cleanup || lent || fetching || yardFuel != null || frontier >= n
                    || p.level() != level || !p.onGround() || !SchematicSupply.fieldReady(p) || !tasks.assigned(agent, this)
                    || relieved.contains(agent.alias()) || away(p.blockPosition()) > CrewStock.YARD
                    || !Protection.permits(p, p.blockPosition())) return false;
            var pack = SchematicSupply.held(p);
            if (!kilnCargo.available(p, now, pack, remaining)) return false;
            var loads = tasks.claims().loads;
            var home = SiteKiln.cell(hearth);
            var here = SiteKiln.cell(p.blockPosition());
            var free = loads.free(home, here, now);
            var opening = free == null ? yardFiring.opening(loads, home, here, now) : null;
            if (free == null && opening == null || free != null && SiteKiln.pos(free.at).distSqr(p.blockPosition()) > 16
                    || !finishesBatch(kilnCargo.raw(), kilnCargo.count())) return false;
            int coal = kilnCargo.coal(SiteKiln.fuels(p), remaining);
            if (coal > 0) {
                if (now < nextAsk || p.getInventory().getFreeSlot() < 0 || remaining.getOrDefault("coal", 0) > 0
                        || YardFiring.Fuel.otherUses(remaining, recipes)) return false;
                for (var m : members) {
                    if (m == this || m.ended || m.called || m.lent || m.fetching || m.kilnCargo != null || m.child != null
                            || m.job != null || m.asked != null || m.taking != null && m.taking.open() || m.body == null
                            || !m.body.isAlive() || m.body.level() != level || !tasks.assigned(m.agent, m)
                            || away(m.body.blockPosition()) > CrewStock.YARD || !SchematicSupply.fieldReady(m.body)
                            || YardFiring.Fuel.spare(SchematicSupply.held(m.body), remaining) < coal) continue;
                    if (!ask(p, "coal", coal, true, m)) return false;
                    fetching = false;
                    sourcing = null;
                    sourcingDue = 0;
                    return true;
                }
                return false;
            }
            if (free != null) return fireBeforeTrip(p, now, pack, null);
            if (opening.ripe(now) && !loads.visited(opening.at)) {
                if (now < nextErrand || shunned.getOrDefault(opening.product(), 0) > now
                        || loads.ripe(home, opening.product(), here, now) != opening || p.getInventory().getFreeSlot() < 0) return false;
                var pickup = new SupplyPlan.Load(SupplyPlan.Work.SMELT, opening.product(), 0);
                child = new SiteErrand(tasks, agent, pickup, recipes, hearth, upper(), needs);
                reason = "collecting " + opening.product() + " before the next load";
                return true;
            }
            settle = 9;
            reason = "keeping a paid load by the furnace";
            return true;
        }

        /** Only a paid loader with real spare coal stays available. An inbound builder gets
         * a short start. After that require the actual raw-material errand or its returning pack. */
        private boolean keepingFuel(EntityPlayerMPFake p, int now) {
            if (!canLeaveSite(p) || called || cleanup || lent || frontier >= n || !p.onGround()
                    || !SchematicSupply.fieldReady(p) || away(p.blockPosition()) > CrewStock.YARD
                    || !Protection.permits(p, p.blockPosition())) return false;
            var pack = SchematicSupply.held(p);
            int pieces = yardFuel.pieces(tasks.claims().loads, SiteKiln.cell(hearth), now, remaining, pack);
            if (pieces == 0) return false;
            boolean assembling = false;
            for (var m : members) {
                if (m == this || m.ended || m.lent || m.called || m.stuck() || m.body == null || !m.body.isAlive()
                        || m.body.level() != level || now - m.lastTurn > CrewStock.QUIET || !tasks.assigned(m.agent, m)
                        || relieved.contains(m.agent.alias())) continue;
                var errand = m.child instanceof SiteErrand e ? e : null;
                boolean approach = m.siteApproach != null && m.child == m.siteApproach;
                boolean local = away(m.body.blockPosition()) <= CrewStock.YARD;
                boolean idleHere = local && m.child == null && m.job == null && m.asked == null && m.pillarTop == null
                        && now - m.lastTurn <= 1 && SchematicSupply.fieldReady(m.body);
                assembling |= yardFuel.assembling(m.agent.alias(), now, approach, idleHere, MUSTER);
                boolean returning = m.kilnCargo != null && m.kilnCargo.carrier() == m.body && m.expedition != null
                        && m.kilnCargo.scout() == m.expedition && m.child == m.expedition;
                var held = local || returning ? SchematicSupply.held(m.body) : Map.<String, Integer>of();
                boolean carrying = !SiteKiln.fuelled(held) && yardFuel.offer(pieces, remaining, pack, held) > 0;
                if (yardFuel.expecting(now, errand == null ? null : errand.load(), carrying)) return true;
            }
            return assembling;
        }

        /** A loaded chunk need not tick after the last player leaves. Keep just the first fit
         * carrier of the next load on local work while the previous one finishes. */
        private boolean tendingFire(int now, Map<String, Integer> pack) {
            var load = yardFiring.next(tasks.claims().loads, SiteKiln.cell(hearth), now, remaining, pack);
            if (load == null) return false;
            String raw = load.charge().raw();
            var at = SiteKiln.pos(load.kiln().at);
            for (var m : members) {
                if (m.ended || m.called || m.lent || relieved.contains(m.agent.alias()) || now - m.lastTurn > CrewStock.QUIET
                        || m.body == null || m.body.level() != level || !m.body.isAlive() || !SchematicSupply.fieldReady(m.body)
                        || m.body.blockPosition().distSqr(at) > 32 * 32) continue;
                if (m == this) return true;
                if (!m.fetching && (m.child == null || m.child instanceof SiteErrand e && !e.out())
                        && Procure.stock(m.body, raw) > remaining.getOrDefault(raw, 0)) return false;
            }
            return false;
        }

        /** Spend a ready load at the yard before taking it on a long timber search. No walk or fuel fetch here. */
        private boolean fireBeforeTrip(EntityPlayerMPFake p, int now, Map<String, Integer> pack, SiteKiln.YardLoad first) {
            if ((first == null && now < nextYardFire) || now < nextErrand || child != null || job != null || fetching
                    || p.level().dimension() != net.minecraft.world.level.Level.OVERWORLD
                    || pack.keySet().stream().noneMatch(id -> SmeltPlan.smelted(id) != null)) return false;
            var loads = tasks.claims().loads;
            var kiln = loads.free(SiteKiln.cell(hearth), SiteKiln.cell(p.blockPosition()), now);
            if (kiln == null) return false;
            var at = SiteKiln.pos(kiln.at);
            if (!tasks.claims().availableStation(p, at) || at.distSqr(p.blockPosition()) > 16
                    || p.getEyePosition().distanceToSqr(Vec3.atCenterOf(at)) > 4.3 * 4.3 || !p.isWithinBlockInteractionRange(at, 0)
                    || !Sight.sees(p, at) || !Protection.permits(p, at) || !FieldKilns.crews(p.level(), at)
                    || !p.level().getBlockState(at).is(Blocks.FURNACE)) return false;
            var fuels = SiteKiln.fuels(p);
            if (fuels.isEmpty()) return false;
            if (now != plannedAt) plans = 0;
            plannedAt = now;
            if (++plans > PLANS) return false;
            var charge = SiteKiln.readyCharge(supply(), pack, fuels, remaining,
                    id -> (first == null || first.distinct(kiln.at, id))
                            && shunned.getOrDefault(id, 0) <= now && supplyRetry.getOrDefault(id, 0) <= now
                            && !loadingAtYard(id) && members.stream().noneMatch(m -> !m.ended
                                    && m.child instanceof SiteErrand e && e.load().work() == SupplyPlan.Work.SMELT
                                    && id.equals(e.load().item())));
            if (charge == null || kilnCargo != null && (!charge.raw().equals(kilnCargo.raw()) || charge.count() != kilnCargo.count())) return false;
            nextYardFire = now + CrewStock.HOLD;
            yardLoad = new SiteKiln.YardLoad(kiln, charge, first != null);
            child = yardVisit = charge.start(tasks, kiln);
            heading = null;
            reason = "loading a furnace before heading out";
            return true;
        }

        private int nextFlock;

        /** A free hand can clip a witnessed flock before taking the only spare iron on a long trip. */
        private boolean firstWool(EntityPlayerMPFake p, int now) {
            if (remaining.getOrDefault("white_wool_stairs", 0) <= 0 || !scannedAll || frontier >= n
                    || now < nextFlock || now < nextErrand || !freeForRun(now) || !Protection.permits(p, p.blockPosition())
                    || shunned.getOrDefault("white_wool", 0) > now || supplyRetry.getOrDefault("white_wool", 0) > now
                    || empties.wait("white_wool", now) > 0 || now == plannedAt && plans >= PLANS) return false;
            nextFlock = now + 40;
            boolean equipped = StudioHarvest.shears(p) >= 0;
            if (!equipped && (p.getInventory().countItem(Items.IRON_INGOT) < 2 || shunned.getOrDefault("shears", 0) > now
                    || supplyRetry.getOrDefault("shears", 0) > now || benchless.getOrDefault("shears", 0) > now)) return false;
            for (var m : members) {
                if (m == this || m.ended || m.body == null || !m.body.isAlive() || m.body.level() != level) continue;
                if (m.child instanceof SiteErrand run && (run.load().item().equals("white_wool") || run.load().item().equals("shears"))
                        || m.child instanceof MaterialTrip trip && trip.item().equals("white_wool")
                        || !equipped && (m.child instanceof Craft && m.sourcing != null && (m.sourcing.startsWith("white_wool")
                                || m.sourcing.equals("vine") || m.sourcing.equals("mossy_cobblestone"))
                                || m.freeForRun(now) && StudioHarvest.shears(m.body) >= 0)) return false;
            }
            if (now != plannedAt) plans = 0;
            plannedAt = now;
            plans++;
            var held = SchematicSupply.held(p);
            var load = StudioWool.firstLoad(supply(), held, equipped, FieldKit.readyForShield(p),
                    count -> StudioWool.flock(p, tasks.claims(), tasks.settlement, count),
                    // Price the full iron debt like vineTool. A still unmapped timber source cannot spend this iron.
                    () -> tasks.routes(recipes).source("iron_ingot") && MossRecipes.shears(remaining, held,
                            SchematicMaterials.routes(recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS)) != null);
            if (load == null) return false;
            outings = idle = 0;
            heading = null;
            child = new SiteErrand(tasks, agent, load, recipes, hearth, upper(), needs);
            owing = true;
            reason = "gathering wool from the nearby flock";
            return true;
        }

        /** Do not hold a placement or wait for a specific wall to come up
         * while the house is short of an entire species. */
        private boolean explore(EntityPlayerMPFake p, int now) {
            if (now < nextExpedition || !scannedAll || cleanup || frontier >= n || called
                    || pillarTop != null || !p.onGround() || !Farm.ready(p) || p.level() != level
                    || p.getBlockY() > floorY() + 2 || away(p.blockPosition()) > 12
                    || p.getHealth() <= 12 || p.getFoodData().getFoodLevel() < 12) return false;
            nextExpedition = now + 60;
            if (members.size() < 3 || CaveAscent.underBank(p)) return false;
            var stock = new HashMap<String,Integer>();
            var expeditions = new ArrayList<String>();
            int crew = 0;
            for (var m : members) {
                if (m.ended || m.body == null || !m.body.isAlive() || m.body.level() != level || relieved.contains(m.agent.alias())) continue;
                // A worker committed to the next fuel handoff cannot cover a scout's local jobs.
                if (m.yardFuel == null || !m.yardFuel.open(now)) crew++;
                if (m.expedition != null && m.child == m.expedition && !m.expedition.homebound())
                    expeditions.add(m.expedition.item());
                // A pack beyond the yard is not available to the crew. Count it
                // only on a confirmed return leg, never after a failed trip.
                if (away(m.body.blockPosition()) > CrewStock.YARD
                        && !(m.child instanceof MaterialTrip trip && trip.homebound())
                        && !(m.child instanceof SiteErrand errand && errand.called())) continue;
                for (var stack : MenuActions.inventory(m.body))
                    if (stack.id().endsWith("_log") || stack.id().endsWith("_planks") || remaining.containsKey(stack.id()))
                        stock.merge(stack.id(), stack.count(), Integer::sum);
            }
            var inventory = SchematicSupply.held(p);
            if (SiteDispatch.keepsSlabStock(remaining, inventory)) return false;
            var load = TimberSearch.next(remaining, id -> stock.getOrDefault(id, 0), expeditions, crew,
                    scouting().size(), log -> inventory.getOrDefault(log, 0) == 0);
            if (load == null) return false;
            expeditionStart = Procure.stock(p, load.item());
            if (expeditionStart > 0) return false;
            if (fireBeforeTrip(p, now, inventory, null)) return true;
            if (tendingFire(now, inventory)) return false;
            // A skeleton can fill the last two slots with arrows and bones
            // hundreds of blocks from home. Bank spare rock before leaving.
            if (Prospect.packHeavy(p)) {
                if (now >= nextStorage && members.stream().noneMatch(m -> !m.ended && m.child != null && m.child == m.unloadForTrip)) {
                    nextStorage = now + 400;
                    unloadForTrip = tasks.mineStore.construction(agent, p, tasks, due().keySet());
                    if (unloadForTrip != null) {
                        child = unloadForTrip;
                        reason = "making room for " + load.item();
                        return true;
                    }
                }
                // A small crew may have no chest or better stocked scout.
                // Leave room for both the requested stack and a pickup.
                if (p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).limit(2).count() < 2)
                    return false;
            }
            if (localForSeed(p, now, load.item(), inventory, null)) return true;
            var kit = expeditionKit.before(tasks, p, now, inventory, remaining, recipes, () ->
                    members.stream().anyMatch(m -> m != this && m.volunteer && m.alternateRun(now, load.item(), true)));
            if (kit.defer()) return false;
            if (kit.preparation() != null) {
                child = kit.preparation();
                reason = child.detail();
                return true;
            }
            int occupied = 0;
            for (var other : members)
                if (!other.ended && other.child instanceof MaterialTrip scout && scout.item().equals(load.item()))
                    occupied |= 1 << scout.heading().get2DDataValue();
            // A paid placement can dispatch a scout before the next job resets its reservation.
            fetching = false;
            sourcing = null;
            sourcingDue = 0;
            expedition = MaterialTrip.expedition(tasks.claims(), p, load.item(), load.count(), origin, upper(), occupied);
            expedition.also(wayside(p, load.item()));
            // A dispatched expedition starts a new journey home, even if the search turns up empty.
            yardReturns.reset();
            child = expedition;
            heading = null;
            reason = expedition.detail();
            Olympus.LOG.info("event=field_departure agent={} item={} count={} heading={} range={} from={}", agent.alias(),
                    load.item(), load.count(), expedition.heading(), MaterialTrip.RANGE, p.blockPosition().toShortString());
            return true;
        }

        private boolean carryingOutstanding(EntityPlayerMPFake p) {
            if (frontier >= n) return false;
            for (var id : SchematicSupply.held(p).keySet()) {
                int needed = remaining.getOrDefault(id, 0);
                if (needed > 0 && cover(id).atHand() < needed) return true;
            }
            return false;
        }

        /** The way out of a hole for a builder that has to go somewhere else, or null on open ground. Work that is in
         * reach from the bottom comes first, since only a walk or a wait leads here. The hole is off limits afterwards. */
        private Skill climbOut(EntityPlayerMPFake p, BlockPos goal) {
            int now = level.getServer().getTickCount();
            if (now < retryClimb || !inSite(p.blockPosition())) return null;
            var room = pits.room(p, now, false);
            // A head-high chamber under a graded slope can have an unseen
            // edge or many walkable cells, yet no route to the surface.
            int floor = floorY();
            boolean buried = p.getBlockY() < floor && (fruitless >= FRUITLESS || stuckBelow(p, now)
                    || paced > PACES && judgedFrom != null && room.cells().contains(cell(judgedFrom)))
                    && CaveAscent.underBank(p);
            if (!buried && room.open() && !(fruitless >= FRUITLESS && shallow(p, room))) {
                trapped = null;
                climbFailures = 0;
                return null;
            }
            if (!buried && goal != null && room.cells().contains(cell(goal))) return null;
            pits.mark(room, now);
            // An ordinary walk goes by its own map. Tell it about shafts and pits, not about whole rooms.
            if (room.cells().size() <= 6) for (var at : room.cells()) HoleWatch.remember(p, new BlockPos(at.x(), at.y(), at.z()));
            if (trapped == null) Olympus.LOG.info("event=schematic_pocket agent={} at={} places={} goal={}", agent.alias(),
                    p.blockPosition().toShortString(), room.cells().size(), goal == null ? "-" : goal.toShortString());
            trapped = room;
            var ditch = buried ? null : beforeDoor(p, room);
            if (ditch == null) ditch = afterMate(p, room, now);
            if (ditch != null) return ditch;
            reason = buried ? "digging out from under the bank" : "climbing out of a hole";
            climbBegan = now;
            climb = new HoleExit(tasks.claims(), new WayOut(p, climbFailures > 0), goal == null ? null : Vec3.atCenterOf(goal))
                    .room(SitePocket.ROOM);
            if (buried) climb.underBank(floor);
            return climb;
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
            if (!p.onGround() || p.getHealth() < 10 || here.getY() <= floorY() + 1 || !unbuilt(here) || !pits.ledge(p, RIM).contains(here)) return false;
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

        private int nextKiln, lockedIn;

        /** Nothing is left to smelt: a worker without a block to lay takes a cold furnace of the site along. One try a second. */
        private boolean clearsKiln(EntityPlayerMPFake p, int now) {
            if (now < nextKiln || !scannedAll || pillarTop != null || !p.onGround()) return false;
            nextKiln = now + 20;
            if (!smelted()) return false;
            // The house is finished and its door shut. A plain walk opens none, so a crew that waited in its rooms never got there.
            if (tasks.claims().kilns.due(tasks, p, SchematicBuild.this, hearth) == null) return false;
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

        /** Nobody leaves the crew up on the walls, where no walk of its own leads down. For a minute at most, with one try every
         * two seconds. Whoever is still up there then is asked again as an outsider, see {@link #wayDown}. */
        private boolean firstDown(EntityPlayerMPFake p, int now) {
            if (p.getBlockY() <= floorY() + 2 || away(p.blockPosition()) > 0) { downSince = 0; return false; }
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
            if (here.getY() <= floorY() + 3) leapt.clear();
            if (now < retryDrop || pillarTop != null || !p.onGround() || here.getY() <= floorY() + 3) return false;
            retryDrop = now + 100;
            if (!leftUp(p)) return false;
            exits = 0;
            if (leave(p, null)) return true;
            var leap = leap(p, leapt);
            if (leap == null) return false;
            Olympus.LOG.info("event=schematic_off_house agent={} from={} to={} hp={}", agent.alias(), here.toShortString(),
                    leap.landing().toShortString(), p.getHealth());
            fruitless = stuckDefers = 0;
            heading = null;
            child = leap;
            reason = "stepping off the house";
            return true;
        }

        /** Level with the top of walls that fall away on the far side. The climb would look for a lower fall, further up
         * or back down in the shaft. The crew knows this ground, and its own drop starts from the wall. */
        private boolean overWalls(EntityPlayerMPFake p) {
            if (!p.onGround() || climb.start() == null || p.getBlockY() <= Math.max(climb.start().getY(), floorY() + 1)) return false;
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

        /** Every search for this site comes to an end, and a trip for whole loads keeps its eyes open. */
        private void limited(EntityPlayerMPFake p, Skill step, boolean quick) {
            if (step instanceof Procure dig) dig.within(MaterialTrip.PATIENCE, p.getBlockY());
            if (!(step instanceof MaterialTrip trip)) return;
            trip.assignGrove(p);
            if (child instanceof SiteErrand ? !Trim.structure(remaining) : sourcing != null && Trim.late(sourcing)) trip.dressing();
            if (!quick) trip.also(wayside(p, trip.item()));
        }

        private SiteErrand wallCut;
        private int wallUntil;
        private BlockPos seenCutter;
        private int nextCutterLook;

        private boolean seesCutter(int now) {
            if (ended || called || lent || stuck() || cleanup || pillarTop != null || asked != null || relieved.contains(agent.alias())
                    || body == null || !body.isAlive() || body.level() != level || now - lastTurn > 1 || !body.onGround()
                    || !Farm.ready(body) || body.isUsingItem() || body.isShiftKeyDown() || body.getInventory().getFreeSlot() < 0
                    || away(body.blockPosition()) > CrewStock.YARD || !tasks.assigned(agent, this)
                    || shunned.getOrDefault(Stonecutting.WALL, 0) > now || benchless.getOrDefault(Stonecutting.WALL, 0) > now
                    || job != null && !Stonecutting.WALL.equals(job.item())
                    || child != null && !(child instanceof SiteErrand e && !e.out() && e.load().item().equals("brick"))) return false;
            if (Stonecutting.visibleCutter(tasks, body, seenCutter)) return true;
            if (lastTurn != now || now < nextCutterLook || child != null) return false;
            nextCutterLook = now + 40;
            seenCutter = Workshop.withinReach(body, Blocks.STONECUTTER, at -> true);
            return Stonecutting.visibleCutter(tasks, body, seenCutter);
        }

        private boolean cuttingWall(int now) {
            return wallCut != null && child == wallCut && now < wallUntil && !wallCut.called()
                    && !ended && !called && !lent && !stuck() && !relieved.contains(agent.alias())
                    && body != null && body.isAlive() && body.level() == level && now - lastTurn <= 1
                    && away(body.blockPosition()) <= CrewStock.YARD && tasks.assigned(agent, this);
        }

        /** Like a paid grid craft, this can be done before the crew sets out for raw materials. */
        private boolean cutWall(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            if (!Stonecutting.spareBrick(remaining, held) || job != null && !Stonecutting.WALL.equals(job.item())
                    || cleanup || called || lent || stuck() || pillarTop != null || asked != null || !p.onGround()
                    || away(p.blockPosition()) > CrewStock.YARD || !tasks.assigned(agent, this)
                    || shunned.getOrDefault(Stonecutting.WALL, 0) > now || benchless.getOrDefault(Stonecutting.WALL, 0) > now
                    || supplyRetry.getOrDefault(Stonecutting.WALL, 0) > now || cover(Stonecutting.WALL).counts(false) > 0
                    || !Stonecutting.wallHere(tasks, p, held, origin, upper())) return false;
            drop();
            var load = new SupplyPlan.Load(SupplyPlan.Work.CRAFT, Stonecutting.WALL, 1);
            child = wallCut = new SiteErrand(tasks, agent, load, recipes, origin, upper(), needs);
            wallUntil = now + 40;
            owing = false;
            reason = "cutting the last brick wall";
            return true;
        }

        private final SiteErrand.Needs needs = new SiteErrand.Needs() {
            @Override public boolean needs(String item) { return remaining.getOrDefault(item, 0) > 0; }
            @Override public int smelting(String product) { return supply().smelting(product); }
            @Override public int kilns() { return SchematicBuild.this.kilns(); }

            @Override public Skill approve(EntityPlayerMPFake p, Skill step, int count) {
                if (wallCut != null && child == wallCut && !(step instanceof StonecutterCut || step instanceof SchematicSupply.Bench))
                    return null;
                int now = level.getServer().getTickCount(), load = Math.clamp(count, SupplyPlan.LEAST, SupplyPlan.PACK);
                // An errand digs for what it went for. Nobody opens an iron mine on the way to sixteen stones.
                // The stonecutter is worth its ingot when it saves a whole stack.
                if (step instanceof Procure dig && child instanceof SiteErrand own && !dig.wants().getFirst().item().equals(own.load().item())
                        && Stonecutting.lacks(p, own.load().item(), own.load().count(), SchematicSupply.held(p)) == null) return null;
                // Out of fuel between two furnaces. The errand ends here, and the next one asks the crew before anybody walks to the grove.
                if (child instanceof SiteErrand own && own.load().work() == SupplyPlan.Work.SMELT && own.worked()
                        && (step instanceof Gather || step instanceof MaterialTrip)) return null;
                // With no rock in sight the way is down.
                if (count > 0 && step instanceof RockFaces rock && !rock.slate()) step = empties.wait(EmptyTrips.goal(rock), now) == 0
                        ? new RockFaces(tasks.claims(), load, false)
                        : shaft(p, SchematicSupply.held(p).getOrDefault("cobblestone", 0) + Math.min(64, load));
                String goal = EmptyTrips.goal(step, p.blockPosition());
                if (step instanceof Gather && empties.wait(goal, now) > 0) {
                    step = SchematicSupply.wood(tasks, agent, p, Math.max(4, Math.min(load, SupplyPlan.LEAST)), origin, upper());
                    goal = EmptyTrips.goal(step, p.blockPosition());
                }
                boolean shut = step instanceof MaterialTrip blocked && blocked.item().equals(shutItem) && now < shutUntil && shutAt.closerThan(p.blockPosition(), 8);
                if (goal != null && (shut || empties.wait(goal, now) > 0)) return null;
                if (step instanceof MaterialTrip trip && trip.item().equals("timber")
                        && tendingFire(now, SchematicSupply.held(p))) return null;
                limited(p, step, child instanceof SiteErrand own && own.load().quick());
                return step;
            }

            @Override public void begun(EntityPlayerMPFake p, Skill step) {
                sought = step;
                soughtFor = EmptyTrips.goal(step, p.blockPosition());
                if (step instanceof SchematicSupply.Bench bench) benched(bench.spot());
            }

            @Override public void report(EntityPlayerMPFake p, Skill step, Outcome outcome) {
                Worker.this.report(p, step, outcome);
                tables(step);
            }
        };

        /** This errand is for raw material that the crew lacked when it set out. */
        private boolean owing;

        /**
         * With nothing in the pack for an open cell: a whole load for the site by its own plan, instead of a trip for this
         * one cell. True when that takes care of this turn. Without anything left to bring, the cell's own way goes on.
         */
        private SchematicMaterials.Step vineTool(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            if (pillarTop != null || shunned.getOrDefault("vine", 0) > now || supplyRetry.getOrDefault("vine", 0) > now
                    || empties.wait("vine", now) > 0 || shunned.getOrDefault("shears", 0) > now
                    || supplyRetry.getOrDefault("shears", 0) > now || benchless.getOrDefault("shears", 0) > now) return null;
            return SchematicSupply.vineTool(tasks, p, remaining, held, recipes, () -> {
                // A purchase assigned earlier this tick may not be in the stock snapshot yet.
                for (var m : members) {
                    if (m == this || m.ended) continue;
                    if (m.child instanceof SiteErrand run && (run.load().item().equals("shears") || run.load().item().equals("vine"))
                            || m.child instanceof Craft && ("mossy_cobblestone".equals(m.sourcing) || "vine".equals(m.sourcing))
                            || m.child instanceof MaterialTrip trip && trip.item().equals("vine")) return true;
                    if (m.body == null || !m.body.isAlive() || m.body.level() != level || relieved.contains(m.agent.alias())
                            || m.called || m.lent || m.stuck() || m.asked != null || m.child != null || now - m.lastTurn > CrewStock.QUIET
                            || m.pillarTop != null || !m.body.onGround() || m.shunned.getOrDefault("vine", 0) > now
                            || away(m.body.blockPosition()) > CrewStock.YARD) continue;
                    if (SchematicSupply.fieldReady(m.body) && SchematicSupply.vineLead(tasks, m.body, remaining)) return true;
                }
                return false;
            });
        }

        /** No load was payable from one pack. A nearby idle peer can finish the exact grid or bench run. */
        private boolean wallBricks(EntityPlayerMPFake p, int now, Map<String, Integer> held, SupplyPlan supply) {
            if (called || cleanup || now < nextAsk || remaining.getOrDefault("brick_wall", 0) <= 0
                    || !held.containsKey("brick") && !held.containsKey("bricks")
                    || p.getInventory().getFreeSlot() < 0 || cover("brick_wall").counts(false) > 0) return false;
            for (String id : List.of("brick_wall", "bricks"))
                if (shunned.getOrDefault(id, 0) > now || benchless.getOrDefault(id, 0) > now || supplyRetry.getOrDefault(id, 0) > now) return false;
            var packs = new LinkedHashMap<Worker, Map<String, Integer>>();
            for (var m : members) {
                if (m.taking != null && m.taking.open() && (m.taking.item().equals("brick") || m.taking.item().equals("bricks"))) return false;
                if (m.ended || m.called || m.lent || m.stuck() || m.fetching || m.pillarTop != null || m.asked != null
                        || m.child != null || m.kilnCargo != null || m.yardFuel != null
                        || m.body == null || !m.body.isAlive() || m.body.level() != level || !m.body.onGround()
                        || now - m.lastTurn > 20 || away(m.body.blockPosition()) > CrewStock.YARD
                        || relieved.contains(m.agent.alias()) || !tasks.assigned(m.agent, m)) continue;
                packs.put(m, m == this ? held : SchematicSupply.held(m.body));
            }
            var batch = BrickBatch.request(this, packs, m -> m.job != null, remaining, supply);
            if (batch == null || wallCutter(now)
                    || !ask(p, batch.item(), batch.count(), false, batch.donor())) return false;
            // errand already ruled out funded and craftable jobs. Keep the claim until a real step starts.
            drop();
            sourcingDue = 0;
            return true;
        }

        private boolean errand(EntityPlayerMPFake p, int now) {
            if (!scannedAll || frontier >= n || now < nextErrand || !Protection.permits(p, p.blockPosition())) return false;
            var held = SchematicSupply.held(p);
            if (job != null && (job.kind() != Kind.PLACE || job.item().equals("dirt") || funded(p, held, job.item())
                    || SchematicSupply.readyCraft(job.item(), held))) return false;
            boolean cutting = remaining.getOrDefault(Stonecutting.WALL, 0) == 1 && members.stream().anyMatch(m -> m.cuttingWall(now));
            if (cutting && job != null && Stonecutting.WALL.equals(job.item())) {
                drop();
                settle = 5;
                return true;
            }
            if (!cutting && ticks() >= 20 && cutWall(p, held, now)) return true;
            // The third of three comes a second later and has a third of the house in the pack. Nobody saws logs for that before.
            if (mustered == 0) mustered = now + MUSTER;
            if (now < mustered && members.size() > 1) {
                release(job);
                job = null;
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
            var supply = supply(cutting);
            // One has the sand and another one the furnace. It is handed over, so that the fire burns before the next walk.
            if (!kilns && pillarTop == null && p.onGround() && loads.count(home, now) < kilns() && supply.burns(held) && ask(p, "furnace", 1, true)) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
            }
            var load = ripe != null && ripe.product() != null && shunned.getOrDefault(ripe.product(), 0) <= now ? new SupplyPlan.Load(SupplyPlan.Work.SMELT, ripe.product(), 0)
                    : supply.next(held, next -> shunned.getOrDefault(next.item(), 0) <= now && supplyRetry.getOrDefault(next.item(), 0) <= now
                    && switch (next.work()) {
                        case CRAFT -> benchless.getOrDefault(next.item(), 0) <= now;
                        case SMELT -> kilns && SiteKiln.handles(next.item()) && !loadingAtYard(next.item());
                        case GATHER -> SchematicSupply.fieldReady(p) && NetherMaterial.source(next.item()) == null
                                && (!StudioHarvest.supports(next.item()) || WayWant.passing(next.item()) && StudioHarvest.slot(p, next.item()) >= 0)
                                && empties.wait(next.item(), now) == 0;
                    }, SchematicSupply.vineLead(tasks, p, remaining),
                            (empties.wait("moss_block", now) > 0 || supplyRetry.getOrDefault("moss_block", 0) > now
                                    || shunned.getOrDefault("moss_block", 0) > now) ? vineTool(p, held, now) : null);
            var stores = stores(p, now);
            if (load == null && stores == null) {
                if (!cutting && wallBricks(p, now, held, supply)) return true;
                nextErrand = now + 40;
                return false;
            }
            // Those who dig rock find the coal for all, and those who fell trees have wood to spare. Both are handed over
            // before anybody walks to the grove for fuel the current load still needs.
            boolean cold = stores == null && load.work() == SupplyPlan.Work.SMELT && load.count() > 0 && !SiteKiln.fuelled(held, load.count());
            if (cold && pillarTop == null && p.onGround() && fuelFrom(p, Math.min(64, load.count()))) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
            }
            if (cold && supply.kindling(Math.min(64, load.count())) instanceof SupplyPlan.Load wood && shunned.getOrDefault(wood.item(), 0) <= now
                    && supplyRetry.getOrDefault(wood.item(), 0) <= now && empties.wait(wood.item(), now) == 0 && SchematicSupply.fieldReady(p)) load = wood;
            else if (cold && ripe == null && waitForGlassFuel(load, held, SchematicSupply.fieldReady(p), tasks.storage())) {
                // Give another load a turn without releasing a placement or blocking the rest of the crew.
                shunned.put(load.item(), now + 20);
                return false;
            }
            // One has the copper and another one the ingot for the stonecutter, which gets several times as many stairs out of it.
            String part = load != null && load.work() == SupplyPlan.Work.CRAFT ? Stonecutting.lacks(p, load.item(), load.count(), held) : null;
            if (part != null && pillarTop == null && p.onGround() && ask(p, part, part.equals("stone") ? 3 : 1)) {
                release(job);
                job = null;
                fetching = false;
                sourcing = null;
                return true;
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
            boolean here = stores == null && load.work() == SupplyPlan.Work.CRAFT
                    && (SchematicSupply.onSite(tasks, p, load.item(), load.count(), load.quote()) != null || stationed(p, load.item()));
            // Nor from the top of a wall or out of a closed shaft. No walk leads anywhere from up there.
            if (!here && (firstDown(p, now) || outFirst(p, now))) return true;
            if (stores != null) {
                if (++outings <= 3 && leave(p, "cobblestone")) return true;
                outings = idle = 0;
                heading = null;
                child = stores;
                reason = "fetching blocks from the crew's house";
                return true;
            }
            if (load.work() == SupplyPlan.Work.GATHER && localForSeed(p, now, load.item(), held, supply)) return true;
            if (!here && ++outings <= 3
                    && (load.work() == SupplyPlan.Work.CRAFT && borrow(p, load.item()) || leave(p, load.work() == SupplyPlan.Work.GATHER || load.count() == 0 ? "cobblestone" : "brick"))) return true;
            outings = idle = 0;
            heading = null;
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
                if (done.get(t) || waitingGrass(t)) continue;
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

        /** Coal for so many pieces out of a pack on the site, or else boards or logs. */
        private boolean fuelFrom(EntityPlayerMPFake p, int pieces) {
            if (ask(p, "coal", Math.ceilDiv(pieces, SmeltPlan.LEAST))) return true;
            int boards = SmeltPlan.boards(pieces);
            var kinds = new HashMap<String, Integer>();
            for (var m : members) if (m != this && !m.ended && m.body != null) for (var item : SchematicSupply.held(m.body).keySet())
                if (item.endsWith("_planks") || CraftPlan.logFamily(item) != null) kinds.merge(item, SiteKiln.spare(SchematicSupply.held(m.body), item), Math::max);
            // Boards first, since they burn as they are. A pack that holds less than half of it is not worth the stop.
            return kinds.entrySet().stream().sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> !e.getKey().endsWith("_planks")).thenComparing(Map.Entry::getKey))
                    .limit(8).anyMatch(e -> {
                        int need = e.getKey().endsWith("_planks") ? boards : Math.ceilDiv(boards, 4);
                        return 2 * e.getValue() >= need && ask(p, e.getKey(), need, true);
                    });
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
            if (!errand.out() || errand.called() || stats.gap() <= SupplyPlan.PATIENCE || errand.brought(p) < SiteDispatch.recallAt(errand.load())) return false;
            int called = 0;
            for (var m : members) {
                if (m == this || m.ended || m.body == null || !(m.child instanceof SiteErrand other) || !other.out()) continue;
                if (other.called() && ++called >= Math.clamp(members.size() / 3, 1, 3)) return false;
                if (!other.called() && other.load().item().equals(errand.load().item()) && other.brought(m.body) >= SiteDispatch.recallAt(other.load())
                        && away(m.body.blockPosition()) < away(p.blockPosition())) return false;
            }
            return supply().calls(errand.load().item());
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
            if (errand == wallCut) wallCut = null;
            int now = lastTurn;
            String item = errand.load().item();
            Olympus.LOG.info("event=schematic_errand agent={} work={} item={} count={} quick={} brought={} ticks={} called={} result={} detail=\"{}\"", agent.alias(),
                    errand.load().work(), item, errand.load().count(), errand.load().quick(), body == null ? 0 : errand.brought(body), errand.ticks(now),
                    errand.called(), outcome, errand.detail());
            // A completed search already set a longer personal retry in closed().
            if (outcome == Outcome.FAILED && errand.load().work() == SupplyPlan.Work.GATHER)
                shunned.merge(item, now + 400, Math::max);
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
            if (step == tillWalk) {
                tillWalk = null;
                reachUntil = retryStation = 0;
                if (outcome == Outcome.FAILED) defer(p, 60, "cannot approach the planting bed");
                else {
                    // The receipts say nothing about the landing or the air over the next row.
                    if (tillEntrance != null && take(14) == 14) {
                        sight.glance(p, tillEntrance.landing().above());
                        sight.glance(p, tillEntrance.corner().above());
                        var head = tillEntrance.head();
                        if (!sight.known(head) && take(FoundationWork.POINTS.length) == FoundationWork.POINTS.length)
                            sight.peek(p, head);
                    }
                    drop(); // Select and check the actual click from here.
                }
                tillEntrance = null;
                settle = 2;
                return Outcome.RUNNING;
            }
            if (step instanceof SiteTimber && outcome == Outcome.FAILED)
                Olympus.LOG.info("event=site_timber_failed agent={} at={} detail={}",
                        agent.alias(), p.blockPosition().toShortString(), step.detail());
            if (step instanceof VillagePickup) return Outcome.RUNNING;
            if (step == unloadForTrip && unloadForTrip != null) {
                unloadForTrip = null;
                nextExpedition = 0;
                reason = step.detail();
                return Outcome.RUNNING;
            }
            if (step instanceof FieldHelp) {
                nextFieldMeal = level.getServer().getTickCount() + 1200;
                reason = step.detail();
                return Outcome.RUNNING;
            }
            if (step == expedition && expedition != null) {
                int now = level.getServer().getTickCount();
                int brought = Procure.stock(p, expedition.item()) - expeditionStart;
                Olympus.LOG.info("event=field_return agent={} item={} result={} farthest={} gained={} at={} detail={}",
                        agent.alias(), expedition.item(), outcome, expedition.farthest(), brought, p.blockPosition().toShortString(), expedition.detail());
                boolean delivered = outcome == Outcome.SUCCESS && brought > 0 && away(p.blockPosition()) <= CrewStock.YARD;
                if (kilnCargo != null) kilnCargo = kilnCargo.arrived(p, expedition, outcome, brought, now);
                if (delivered) {
                    gained = now;
                    empties.found(expedition.item());
                    notFound.remove(expedition.item());
                }
                nextExpedition = now + (brought > 0 ? 600 : 120);
                // A full pack stranded under the bank must take the normal
                // loaded approach even when its horizontal coordinates match.
                if (!delivered && brought > 0) fruitless = Math.max(fruitless, FRUITLESS);
                reason = expedition.detail();
                expedition = null;
                return Outcome.RUNNING;
            }
            if (step instanceof BankFill bank) {
                if (bank.placed() > 0) {
                    Olympus.LOG.info("event=schematic_bank_fill agent={} bottom={} paid={}", agent.alias(),
                            bank.bottom().toShortString(), bank.placed());
                    stuckDefers = fruitless = 0;
                    belowSinceAt = null;
                } else {
                    int tick = level.getServer().getTickCount();
                    bankRetry.put(bank.bottom(), tick + 120);
                    if (tick >= nextBankReport) {
                        nextBankReport = tick + 1200;
                        Olympus.LOG.info("event=schematic_bank_retry agent={} bottom={} from={} stage={}",
                                agent.alias(), bank.bottom().toShortString(), p.blockPosition().toShortString(), bank.failure());
                    }
                }
                return Outcome.RUNNING;
            }
            if (step instanceof SiteErrand errand) return delivered(errand, outcome);
            if (yardVisit != null && step == yardVisit) {
                var finished = yardLoad;
                yardVisit = null;
                yardLoad = null;
                yardFiring.paid(finished, outcome, level.getServer().getTickCount());
                if (finished.second() && outcome == Outcome.SUCCESS && !YardFiring.Fuel.otherUses(remaining, recipes)
                        && members.stream().noneMatch(m -> !m.ended && m.yardFuel != null && m.yardFuel.open(lastTurn)))
                    yardFuel = new YardFiring.Fuel(finished, lastTurn);
                // Only a paid first visit earns one immediate recheck. No waiting or reservation for the next oven.
                if (finished.mayFollow(tasks.claims().loads, SiteKiln.cell(hearth), outcome)
                        && !called && !cleanup && frontier < n && pillarTop == null && p.onGround() && Farm.ready(p)
                        && p.level() == level && p.getHealth() > 12 && p.getFoodData().getFoodLevel() >= 12)
                    fireBeforeTrip(p, level.getServer().getTickCount(), SchematicSupply.held(p), finished);
                return Outcome.RUNNING;
            }
            if (step instanceof KilnClear) { reason = step.detail(); return Outcome.RUNNING; }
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
                    if (step instanceof HoleExit exit) Olympus.LOG.info("event=schematic_pocket_left agent={} at={} cut={} placed={}",
                            agent.alias(), p.blockPosition().toShortString(), exit.cuts(), exit.placed());
                    trapped = null;
                    belowSinceAt = null;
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
                            else leave(p, null, true);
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
                    // A shallow ray to the middle of the support can hit the preceding
                    // floor tile. Keep this job if its actual top face is already in view.
                    if (surveyedFloor && job.kind() == Kind.PLACE && soil(job.target())
                            && holds(p, "dirt") && gradeFace(p, job.pos())) return Outcome.RUNNING;
                    defer(p, 40, "no view of floor at " + job.pos().toShortString());
                    enterFoundation(p);
                }
                return Outcome.RUNNING;
            }
            if (fetching) {
                fetching = false;
                if (job.kind() == Kind.PLACE && sourcing != null && sourcing.equals(job.item()) && sourcing.endsWith("_stairs")) {
                    int left = remaining.getOrDefault(sourcing, 0);
                    if (outcome == Outcome.FAILED && step.skillName().equals("share") && taking != null && taking.failed()
                            && sourcing.equals(taking.item()))
                        stairAccess.computeIfAbsent(sourcing, k -> new StairAccess()).handoffFailed(left);
                    var access = stairAccess.get(sourcing);
                    if (access != null && outcome == Outcome.SUCCESS && sourcingDue == 1 && holds(p, sourcing)
                            && (step instanceof SchematicCraft || step instanceof StonecutterCut)) access.bought(left, agent.alias());
                }
                if (outcome == Outcome.SUCCESS && sourcing != null) {
                    int now = level.getServer().getTickCount();
                    // A step that worked: planks for the bench, a load of sand, the block itself. A failed one changes nothing.
                    after.put(sourcing, now);
                    gained = now;
                    if (holds(p, sourcing)) served.put(sourcing, now);
                    if (step.skillName().equals("share")) nextAsk = now;
                }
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
                // A successful local haul normally keeps its old job. Rejoin the return decision
                // before searching from a quarry below the house, without parking the block.
                if (job.kind() == Kind.PLACE && floorOffset() > 0 && p.getBlockY() < floorY() - 2
                        && job.pos().getY() >= floorY() && holds(p, job.item()) && pillarTop == null) {
                    drop();
                    return Outcome.RUNNING;
                }
                if (outcome == Outcome.FAILED && ++supplies % 5 == 1)
                    Olympus.LOG.info("event=schematic_supply_failed agent={} job={} step=\"{}\" tries={}", agent.alias(),
                            job.pos().toShortString(), step.detail(), supplies);
                // No earth beside the site. This builder stays there and takes up something that needs none.
                if (step instanceof EarthLoad) barren = outcome == Outcome.FAILED;
                if (step instanceof EarthLoad && outcome == Outcome.FAILED) {
                    // Somebody is asked first. Only then is it left to the others.
                    shunned.put("dirt", level.getServer().getTickCount() + 40);
                    defer(p, 100, "no earth beside the site");
                    return Outcome.RUNNING;
                }
                // Three fruitless searches mean this worker's surroundings are bare. Teammates may hold
                // the inputs already, so hand the target back instead of wandering further.
                if (away(p.blockPosition()) > 16 && p.level() == level
                        && (step instanceof Procure || step instanceof RockFaces || step instanceof Gather)) {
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
                if (job.kind() == Kind.LIFT) {
                    var tile = job.pos();
                    if (level.getBlockState(tile).isAir()) {
                        takenOut(tile, ReopenSource.LIFT);
                        altered(tile);
                        stir(tile);
                        Olympus.LOG.info("event=schematic_floor_open agent={} at={} for={}", agent.alias(), tile.toShortString(), job.item());
                        // Keep the builder on the rim with the paid masonry. Never follow the
                        // drop into the opening or start a supply trip between the cut and fill.
                        if (!done.get(job.target()) && holds(p, job.item())) {
                            var next = afterLift(job.target(), lift(p, job.target()));
                            if (next == null) {
                                defer(p, 40, "waiting for the side opening at " + tile.toShortString());
                                return Outcome.RUNNING;
                            }
                            claimedFix.remove(tile);
                            job = next;
                            heading = null;
                            pending = null;
                            again();
                            return Outcome.RUNNING;
                        }
                    } else avoid.put(tile, level.getServer().getTickCount() + 200);
                    drop();
                    return Outcome.RUNNING;
                }
                if (job.kind() == Kind.REGLAZE) {
                    if (level.getBlockState(job.pos()).isAir()) {
                        takenOut(job.pos(), ReopenSource.REGLAZE);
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
                    if (job.kind() == Kind.FILL || job.kind() == Kind.REMOVE && cut.position().equals(job.pos().above())) {
                        // Only the snow is gone. The job itself is still to be done.
                        again();
                        return Outcome.RUNNING;
                    }
                    belowSinceAt = null;
                    if (job.kind() == Kind.CLEAR) stuckDefers = fruitless = 0;
                    if (job.kind() == Kind.CLEAR && ++clearances % 64 == 1)
                        Olympus.LOG.info("event=schematic_cleared agent={} cleared={} at={}", agent.alias(), clearances, cut.position().toShortString());
                    if (job.kind() == Kind.SWEEP) indoorSnow.remove(job.pos());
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
                                obstructions.addLast(job.pos());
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
                // A legal click across a blind corner is still useful. Look from the end of
                // the porch before marking its landing unreachable for the next minute.
                if (route.isEmpty() && step instanceof Hop && aim != null && heading.equals(aim.stance())
                        && surveyTurn(p, heading)) return Outcome.RUNNING;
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
            // Whoever comes to rest in the cell can click meanwhile.
            settle = outcome == Outcome.SUCCESS && (step instanceof Hop hop && hop.rest > 0 || step instanceof Follow follow && follow.rest > 0) ? 0 : 2;
            return Outcome.RUNNING;
        }

        /** The walk is over as soon as the body will come to rest so near the middle of the cell. */
        private static void rest(Skill walk, double near) {
            if (walk instanceof Hop hop) hop.rest = near;
            else if (walk instanceof Follow follow) follow.rest = near;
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
            return before != null && p.onGround() && p.getBlockY() >= floorY() + 2 && pits.ledge(p, RIM).contains(before);
        }

        private static final String NO_WAY = "no way up to ";

        private void defer(EntityPlayerMPFake p, int ticks, String why) {
            if (job == null) return;
            stats.deferred(job.pos(), why);
            var here = p.blockPosition();
            if (!here.equals(stuckAt)) {
                if (!ledge(p, stuckAt)) stuckDefers = peeks = 0;
                stuckAt = here.immutable();
            }
            stuckDefers++;
            fruitless++;
            if (job.kind() == Kind.PLACE) {
                tries[job.target()]++;
                missedTargets.merge(job.target(), 1, Integer::sum);
                if (mend == null && tries[job.target()] >= 4 && sealedWindows.size() < 16
                        && why.startsWith("no reachable click") && job.want() != null
                        && (job.item().endsWith("_log") || job.item().endsWith("_stem"))
                        && job.want().getOptionalValue(BlockStateProperties.AXIS).orElse(null) == Direction.Axis.Y
                        && finished(job.pos().above())) {
                    int glass = targetAt(job.pos().below());
                    if (glass >= 0 && done.get(glass) && plan.targets.get(glass).item().equals("glass")
                            && (paidHere.get(glass) || restoredCovers.get(glass))) sealedWindows.add(job.pos().below());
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
                boolean alternate = !rest && !why.startsWith(ROOM) && members.size() > 1 && (tries[job.target()] >= 2 || why.startsWith(NO_WAY)) && ticks >= 200
                        && members.stream().anyMatch(m -> m != this && m.body != null && !m.ended
                        && !relieved.contains(m.agent.alias()) && m.body.isAlive() && carriesForPlacement(m.body, job.item()));
                if (alternate) avoid.put(job.pos(), level.getServer().getTickCount() + ticks);
                park(job.target(), alternate ? 20 : ticks, why);
            } else {
                claimedFix.remove(job.pos());
                if (job.kind() == Kind.LIFT) park(job.target(), ticks, why);
                boolean steps = job.kind() == Kind.TEMP && job.target() < 0 && job.temp() < 0;
                if (job.temp() >= 0) {
                    // Something stands there already, such as rising ground. That is face enough, and not ours to take down.
                    if (closest == ClickStats.Miss.TAKEN) tempPlaced.set(job.temp());
                    // Otherwise the whole crew would come back to this one support for ever.
                    else park(job.target(), why.startsWith("no reachable click") ? NearbyWork.pause(++tries[job.target()]) : ticks, why);
                }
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
                    fillTries.merge(job.pos(), FoundationWork.miss(job.pos().getX() - here.getX(), job.pos().getY() - here.getY(),
                            job.pos().getZ() - here.getZ()), Integer::sum);
                    if (!given(job.pos())) fills.addLast(job.pos());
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

        private void approachBed(EntityPlayerMPFake p, BlockPos bed, int now) {
            tillEntrance = Tilling.entrance(bed, pos -> {
                int t = targetAt(pos);
                return t >= 0 && done.get(t) && !busy.get(t) && !claimedFix.contains(pos)
                        && !stations.others(stationOwner, t, now) && !tasks.claims().inUse(p, pos)
                        && sight.known(pos) && level.isLoaded(pos) && !avoids(pos, now)
                        ? level.getBlockState(pos) : null;
            });
            var walk = tillEntrance == null ? new Walk(bed.above(), 3.2) : new Walk(tillEntrance.path().above(), 0.82);
            tillWalk = walk.withoutTrail().surfaceTrip(p.blockPosition());
        }

        private int distantBed(EntityPlayerMPFake p, Map<String, Integer> held, int now) {
            if (mend != null || called || cleanup || pillarTop != null || stuck() || !p.onGround() || p.isInLiquid()
                    || remaining.getOrDefault("wheat_seeds", 0) <= 0) return -1;
            var here = p.blockPosition();
            return surveyTill(here, reach, held, p.getInventory().getNonEquipmentItems(), now, missedTargets,
                    at -> sight.known(at) && level.isLoaded(at) && !avoids(at, now)
                            && !claimedFix.contains(at) && !tasks.claims().inUse(p, at)
                            ? level.getBlockState(at) : null, index -> {
                        var pos = at(plan.targets.get(index));
                        return cutOff(pos, here, now) && !stations.others(stationOwner, index, now)
                                && !stations.others(stationOwner, targetAt(pos.above()), now);
                    });
        }

        /** Where this builder can get to, from its last look round, and until when that counts. */
        private SiteWays reach;
        private int reachUntil;

        private final StairSurvey stairSurvey = new StairSurvey();
        private Follow stairLeg;

        /** A complete search of the upper yard may end before anyone sees the first step down.
         * Walk one observed step, without claiming a target or authorizing a handoff. */
        private boolean surveyStairs(EntityPlayerMPFake p, int now) {
            var here = p.blockPosition();
            if (!scannedAll || mend != null || cleanup || called || lent || asked != null || pillarTop != null
                    || floorOffset() <= 0 || away(here) != 0 || !p.onGround() || !Follow.healthy(p) || p.isInLiquid()
                    || Math.abs(p.getY() - here.getY()) > 0.01 || reach == null || now >= reachUntil
                    || !reach.whole() || reach.places() <= LEDGE || reach.to(here.getX(), here.getY(), here.getZ()) == null
                    || !stairSurvey.begin(cell(here), now)) return false;
            var held = SchematicSupply.held(p);
            BlockPos goal = null;
            double best = 48 * 48;
            for (int k = openRanks.nextSetBit(frontier), left = 96; k >= 0 && left-- > 0; k = openRanks.nextSetBit(k + 1)) {
                int t = plan.order[k];
                var target = plan.targets.get(t);
                if (target.y() >= floorOffset() || !target.item().endsWith("_stairs")
                        || held.getOrDefault(target.item(), 0) < target.units()) continue;
                var at = at(target);
                double distance = here.distSqr(at);
                if (distance >= best || at.getY() >= here.getY() || !cutOff(at, here, now) || avoids(at, now)
                        || stations.others(stationOwner, t, now) || !ready(t, now) || facing(t, now) != FACED
                        || tasks.claims().inUse(p, at)) continue;
                goal = at;
                best = distance;
            }
            if (goal == null) return false;
            var column = StairSurvey.toward(cell(here), cell(goal));
            if (column == null) return false;
            var steps = StairSurvey.step(ground(), cell(here), column);
            if (steps.isEmpty() && take(7) == 7) {
                sight.glance(p, pos(column));
                steps = StairSurvey.step(ground(), cell(here), column);
            }
            if (steps.isEmpty() || !safeStairStep(p, steps) || pitted(steps)) return false;
            heading = null;
            reachUntil = retryStation = 0;
            child = stairLeg = new Follow(steps);
            reason = "looking for a way down to the stairs";
            return true;
        }

        private boolean safeStairStep(EntityPlayerMPFake p, List<SchematicRoute.Step> steps) {
            var from = pos(steps.getFirst().feet());
            var to = pos(steps.getLast().feet());
            var here = p.blockPosition();
            if (!Follow.healthy(p) || p.isInLiquid() || called || !here.equals(from) && !here.equals(to)
                    && !here.equals(to.atY(from.getY()))) return false;
            if (!StairSurvey.intact(ground(), cell(from), cell(to)) || !available(p, to) || inTheWay(to))
                return false;
            for (int y = to.getY() - 1; y <= from.getY() + 1; y++) {
                var at = to.atY(y);
                if (!Protection.canWalk(p, at) || tasks.claims().inUse(p, at) || claimedFix.contains(at)
                        || Place.occupied(p, at)) return false;
            }
            return true;
        }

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
                if (feet.getY() < p.getY() && path.size() <= 1 && leftUp(p) && shaftNear(p))
                    return leap(p, leapt) instanceof ShelfDescent leap && p.getBlockY() - leap.landing().getY() <= 5 ? leap : new NoWay();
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

        private int nextBank, bankCursor, nextBankReport;
        private final Map<BlockPos, Integer> bankRetry = new HashMap<>();

        /** A steep bank left half built can have narrow pits with no click
         * face visible from the rim. Look only at nearby planned dirt runs. */
        private boolean bank(EntityPlayerMPFake p, int now) {
            if (bankLayers.isEmpty() || now < nextBank || !scannedAll || cleanup || pillarTop != null
                    || !p.onGround() || remaining.getOrDefault("dirt", 0) <= 0 || !inSite(p.blockPosition())) return false;
            nextBank = now + 20;
            int stock = Progression.count(p, Items.DIRT);
            if (stock == 0) return false;
            var here = p.blockPosition();
            BlockPos bottom = null, top = null, rim = null;
            // Send at most two workers from the supply yard. A builder
            // already at the rim may always take an unclaimed hole.
            boolean nearby = members.stream().filter(m -> m.child instanceof BankFill).limit(2).count() >= 2;
            double best = nearby ? 49 : 24 * 24;
            for (int i = 0; i < Math.min(192, bankLayers.size()); i++) {
                int last = bankLayers.get(bankCursor);
                bankCursor = (bankCursor + 1) % bankLayers.size();
                if (busy.get(last)) continue;
                var cap = at(plan.targets.get(last));
                if (here.distSqr(cap) > best + 12) continue;
                int over = targetAt(cap.above());
                if (soil(over)) continue;
                var low = cap;
                while (cap.getY() - low.getY() < BankFill.LIMIT - 1 && soil(targetAt(low.below()))) low = low.below();
                while (low.getY() < cap.getY() && done.get(targetAt(low))) low = low.above();
                int count = cap.getY() - low.getY() + 1;
                if (count < 2 || count > stock || !permittedJob(low) || bankRetry.getOrDefault(low, 0) > now) continue;
                boolean skin = over >= 0 && plan.state(plan.targets.get(over)).is(Blocks.GRASS_BLOCK)
                        && (done.get(over) || growing.contains(over));
                if (skin && (busy.get(over) || claimedFix.contains(cap.above()) || stock <= count)) continue;
                boolean clear = true, covered = skin;
                for (int y = low.getY(); y <= cap.getY(); y++) {
                    var pos = low.atY(y);
                    int t = targetAt(pos);
                    covered |= done.get(t);
                    if (busy.get(t) || missing[t] > 0 || claimedFix.contains(pos) || benches.contains(pos)
                            || helperOf.containsKey(pos) || !Protection.permits(p, pos)) { clear = false; break; }
                }
                if (!clear || count < 3 && !covered) continue;
                for (var side : Direction.Plane.HORIZONTAL) for (int rise = skin ? 2 : 0; rise <= 2; rise++) {
                    var edge = cap.above(rise).relative(side);
                    if (!BankFill.safeDrop(p.getHealth(), edge.getY() - low.getY())) continue;
                    double score = here.distSqr(edge);
                    if (score >= best || !edge.equals(here) && (!sight.known(edge.below()) || !standable(p, edge) || crowded(edge))) continue;
                    double stand = edge.equals(here) ? p.getY() : ground().stand(cell(edge));
                    if (!BankFill.safeDrop(p.getHealth(), (int) Math.ceil(stand) - low.getY())) continue;
                    best = score;
                    bottom = low;
                    top = cap;
                    rim = edge;
                }
            }
            if (rim == null) return false;
            var reserved = new BitSet();
            var supports = new HashSet<BlockPos>();
            var lids = new HashSet<BlockPos>();
            int skin = targetAt(top.above());
            if (skin >= 0 && plan.state(plan.targets.get(skin)).is(Blocks.GRASS_BLOCK)
                    && (done.get(skin) || growing.contains(skin))) {
                reserved.set(skin);
                lids.add(top.above());
            }
            for (int y = bottom.getY(); y <= top.getY(); y++) {
                var pos = bottom.atY(y);
                int t = targetAt(pos);
                reserved.set(t);
                if (done.get(t)) lids.add(pos);
                if (scaffold.contains(pos) || outstanding.contains(pos)) supports.add(pos);
            }
            busy.or(reserved);
            child = new BankFill(tasks.claims(), rim, bottom, top, rim.equals(here) ? null : hop(p, rim),
                    supports, lids, pos -> escapeSoil.contains(pos) && scaffold.contains(pos)
                            && !finished(pos) && !claimedFix.contains(pos), pos -> {
                if (lids.remove(pos)) {
                    int lid = targetAt(pos);
                    growing.remove(lid);
                    isolated.remove(lid);
                    if (!done.get(lid)) paidHere.clear(lid);
                    Olympus.LOG.info("event=schematic_bank_open agent={} at={}", agent.alias(), pos.toShortString());
                }
                takenOut(pos, ReopenSource.BANK);
                altered(pos);
            }, pos -> {
                int t = targetAt(pos);
                paidHere.set(t);
                placements++;
                markDone(t);
            }, () -> busy.andNot(reserved));
            reason = child.detail();
            return true;
        }

        // Give ordinary selection one turn before an optional outside repair. A
        // missed click cannot keep the crater waiting without another contribution.
        private boolean gradeTurn(EntityPlayerMPFake p) {
            if (!scannedAll || cleanup || called || lent || fetching || stuck() || floorOffset() <= 0
                    || contributions == lastGradeTurn || remaining.getOrDefault("dirt", 0) <= 0
                    || !p.onGround() || !holds(p, "dirt")) return false;
            int now = level.getServer().getTickCount(), looks = 0;
            var feet = p.blockPosition();
            for (var offset : NEAREST.get(1)) {
                if (offset.distSqr(BlockPos.ZERO) > 16) break;
                var at = feet.offset(offset);
                int t = targetAt(at);
                if (!soil(t) || !sight.known(at) || !ready(t, now) || avoid.getOrDefault(at, 0) > now) continue;
                if (++looks > 4) break;
                if (gradeFace(p, at)) {
                    lastGradeTurn = contributions;
                    return true;
                }
            }
            return false;
        }

        private boolean gradeFace(EntityPlayerMPFake p, BlockPos at) {
            if (!p.onGround() || !sight.known(at) || !p.isWithinBlockInteractionRange(at, 0)
                    || !level.isLoaded(at) || tasks.claims().inUse(p, at) || !Protection.permits(p, at)
                    || !level.getBlockState(at).isAir()
                    || p.getBoundingBox().intersects(new AABB(at)) || Place.occupied(p, at)) return false;
            var point = Vec3.atBottomCenterOf(at).add(0, -0.01, 0);
            if (p.getEyePosition().distanceTo(point) > SchematicPlace.REACH || take(1) == 0) return false;
            var hit = Sight.ray(p, point, 5, net.minecraft.world.level.ClipContext.Fluid.ANY);
            var below = at.below();
            if (!Sight.hits(hit, below) || hit.getDirection() != Direction.UP || !Protection.permits(p, below)) return false;
            var support = level.getBlockState(below);
            return support.getFluidState().isEmpty() && support.isFaceSturdy(level, below, Direction.UP);
        }

        // After arrival or a confirmed payment, leave the claim and click to ordinary selection.
        private boolean buildOnArrival(EntityPlayerMPFake p) {
            int now = p.level().getServer().getTickCount();
            if (!course.due(now) || !scannedAll || cleanup || called || lent || fetching || stuck()
                    || asked != null || taking != null && taking.open() || roomFor != null
                    || !p.onGround() || !Farm.ready(p) || p.isUsingItem()) return false;
            int[] budget = {take(60)};
            if (budget[0] == 0) return false;
            try {
                boolean payable = arrivalCourse(course, p.blockPosition(), now, stationOwner, SchematicSupply.held(p), t -> {
                    var target = plan.targets.get(t);
                    var pos = at(target);
                    if (budget[0] <= 0 || !p.isWithinBlockInteractionRange(pos, 0) || !level.isLoaded(pos)
                            || avoid.getOrDefault(pos, 0) > now || !Protection.permits(p, pos)
                            || tasks.claims().inUse(p, pos) || p.getBoundingBox().intersects(new AABB(pos))) return false;
                    int slot = slot(p, target.item());
                    if (slot < 0) return false;
                    if (!sight.known(pos)) {
                        if (budget[0] <= FoundationWork.POINTS.length) return false;
                        budget[0] -= FoundationWork.POINTS.length;
                        if (!sight.peek(p, pos)) return false;
                    }
                    if (!level.getBlockState(pos).canBeReplaced() || Place.occupied(p, pos)) return false;
                    var stack = p.getInventory().getItem(slot);
                    var hit = SchematicPlace.plan(p, p.blockPosition(), pos, want(target), stack, budget);
                    return hit != null && !tasks.claims().inUse(p, hit.support()) && p.mayUseItemAt(pos, hit.face(), stack);
                });
                return course.keep(payable);
            } finally {
                searchLeft += Math.max(0, budget[0]);
            }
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

        /** The next block from where this builder stands, in the order worked out for this place. */
        private Job next(EntityPlayerMPFake p, Map<String, Integer> held, int now, int[] budget) {
            if (post == null || !post.equals(p.blockPosition())) return null;
            // A cell that gave no click comes last from now on, or it would eat up the search before every other block.
            for (boolean again : new boolean[]{false, true}) {
                if (again && (missedHere.isEmpty() || missedProgress == confirmed)) return null;
                for (int t : section) {
                    if (missedHere.contains(t) != again || done.get(t) || busy.get(t) || !ready(t, now, true) || !floatsNot(t)) continue;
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
            int who = stationOwner;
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
                for (var s : StationPlan.find(site, body, lo, hi, 6)) {
                    var feet = new BlockPos(s.x(), s.y(), s.z());
                    var base = feet.atY(s.base());
                    if (stations.isPoor(feet, now)) continue;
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
                        stations.poor(feet, now);
                        if (!up || !stays || s.height() == 0 || (first = unseen(p, held, s, now)) == null) continue;
                    }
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
                stations.keep(stationOwner, section, now + 400);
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
                if (done.get(t) || waitingGrass(t)) continue;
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
            int now = level.getServer().getTickCount();
            // The site-wide payment bit can belong to somebody else. Only this worker's
            // successful placement on this same job earns a follow-up.
            if (job == paidJob && target.mode() == Mode.PLACE && !soil(job.target()))
                course.confirmed(now, job.pos());
            paidJob = null;
            served.put(target.item(), now);
            after.remove(target.item());
            stuckDefers = fruitless = 0;
            belowSinceAt = null;
            if (++contributions % 64 == 1)
                Olympus.LOG.info("event=schematic_contribution agent={} paid={} item={} at={}",
                        agent.alias(), contributions, target.item(), job.pos().toShortString());
            job = restoreWall(job.target(), now);
            if (job != null) {
                heading = null;
                pending = null;
                supplies = attempts = 0;
                again();
            }
        }

        /** Where to look for a drift: its middle, then near its four sides. Between finished blocks the rim hides the middle,
         * while the far side still shows over it. The same points as the cut itself, never more than five rays. */
        private List<Vec3> snowPoints(BlockPos pos) {
            var shape = level.getBlockState(pos).getShape(level, pos);
            var middle = Vec3.atBottomCenterOf(pos).add(0, shape.isEmpty() ? .06 : shape.bounds().getCenter().y, 0);
            var points = new ArrayList<Vec3>(List.of(middle));
            for (var side : Direction.Plane.HORIZONTAL) points.add(middle.add(side.getUnitVec3().scale(.45)));
            return points;
        }

        /** The block to clear cannot be seen from this eye. */
        private boolean hidden(EntityPlayerMPFake p, Vec3 eye, BlockPos pos) {
            if (!level.getBlockState(pos).is(Blocks.SNOW)) return veiled(SchematicPlace.ray(p, eye, Vec3.atCenterOf(pos)), pos);
            return snowPoints(pos).stream().noneMatch(at -> {
                var hit = SchematicPlace.ray(p, eye, at);
                return hit != null && hit.getBlockPos().equals(pos);
            });
        }

        private Outcome clearSnow(EntityPlayerMPFake p, BlockPos pos) {
            if (p.onGround() && p.isWithinBlockInteractionRange(pos, 0)
                    && !p.blockPosition().equals(failedCutFrom)
                    && snowPoints(pos).stream().anyMatch(at -> Sight.hits(Sight.ray(p, at), pos))) {
                child = new SchematicBreak(tasks.claims(), pos).snowOnly();
                reason = "clearing snow at " + pos.toShortString();
            } else if (job.kind() != Kind.SWEEP || frontier >= n) return approach(p, pos, null);
            else drop();
            return Outcome.RUNNING;
        }

        private Outcome work(EntityPlayerMPFake p) {
            var pos = job.pos();
            if (job.temp() == LAWN_LINK && (growing.isEmpty() || !lawnGap(p, pos))) {
                drop();
                return Outcome.RUNNING;
            }
            if (job.kind() == Kind.PLACE && job.item().equals("grass_block") && !isolated.contains(job.target())
                    && !holds(p, "grass_block"))
                job = new Job(Kind.PLACE, job.target(), -1, pos, Blocks.DIRT.defaultBlockState(), "dirt");
            if (job.kind() == Kind.SWEEP) {
                if (level.getBlockState(pos).is(Blocks.SNOW)) return clearSnow(p, pos);
                indoorSnow.remove(pos);
                drop();
                return Outcome.RUNNING;
            }
            if (job.kind() == Kind.LIFT) {
                if (!safeLift(p) || !holds(p, job.item()) || !level.isLoaded(pos)
                        || level.getBlockState(pos) != job.want() || !Protection.permits(p, pos)
                        || !Protection.permits(p, pos.below())) drop();
                else if (!canRemoveNow(this, pos, level.getServer().getTickCount())) return approach(p, pos, null);
                else if (!clearAbove(p, pos)) defer(p, 200, "floor tile covered at " + pos.toShortString());
                else if (lacksTool(p, pos)) return equip(p, pos);
                else child = new SchematicBreak(tasks.claims(), pos).only(job.want());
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
                if (job.kind() == Kind.REMOVE && (inside >= 0 && done.get(inside) || buried(pos)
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
                        && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)
                        && !pos.equals(p.blockPosition().below())) {
                    child = new SchematicBreak(tasks.claims(), pos, at -> pits.trap(p, at, level.getServer().getTickCount()));
                    return Outcome.RUNNING;
                }
                return approach(p, pos, null);
            }
            if (job.kind() == Kind.PLACE) {
                var target = plan.targets.get(job.target());
                if (wallRepair(job.target())) {
                    var wall = wallAccess.get(job.target());
                    if (wall != null && sideBlocked(job.target())) {
                        if (!holds(p, job.item())) return fetch(p, job.item());
                        defer(p, 40, "waiting for the side opening at " + pos.toShortString());
                        return Outcome.RUNNING;
                    }
                    if (!level.isLoaded(pos) || !Protection.permits(p, pos) || tasks.claims().inUse(p, pos)) {
                        drop();
                        return Outcome.RUNNING;
                    }
                    if (!sight.peek(p, pos) && !(wall != null && seeOpening(p, pos, wall))) {
                        // After a restart the builder may be on the far side of the beam. Use the inside footing.
                        int gap = sideFor.getOrDefault(job.target(), job.target());
                        var rim = at(plan.targets.get(wallAccess.get(gap).rim()));
                        var feet = rim.offset(rim.subtract(at(plan.targets.get(gap)))).above();
                        if (!surveyedFloor && pillarTop == null && p.onGround() && !p.blockPosition().equals(feet)
                                && finished(feet.below()) && available(p, feet)) {
                            surveyedFloor = true;
                            heading = feet;
                            child = hop(p, feet);
                            return Outcome.RUNNING;
                        }
                        defer(p, 40, "waiting for a view into the opening at " + pos.toShortString());
                        return Outcome.RUNNING;
                    }
                    var seen = level.getBlockState(pos);
                    if (!seen.isAir() && !complete(target, seen)) {
                        defer(p, 200, "another block in the opening at " + pos.toShortString());
                        return Outcome.RUNNING;
                    }
                    // The masonry is in. Try once to recover the real drop before sourcing another floor tile.
                    if (wall == null && seen.isAir() && supplies == 0 && !holds(p, job.item())
                            && p.isWithinBlockInteractionRange(pos, 0) && done.get(sideFor.get(job.target()))) {
                        supplies++;
                        if (canInspectRim(p, pos, sideFor.get(job.target()))) {
                            heading = pos;
                            child = hop(p, pos);
                            settle = 6;
                        } else child = new VillagePickup(tasks.claims(), Vec3.atCenterOf(pos), job.want().getBlock().asItem(), 0);
                        return Outcome.RUNNING;
                    }
                }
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
                if (target.item().equals("grass_block") && actual.is(Blocks.DIRT)) {
                    // Do not dig out a pending lawn to start an unfunded search.
                    if (isolated.contains(job.target()) && !holds(p, "grass_block")) return fetch(p, "grass_block");
                    if (!isolated.contains(job.target())) {
                        growing.add(job.target());
                        drop();
                        return Outcome.RUNNING;
                    }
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
            // No block goes into a drift, not even earth.
            if ((job.kind() == Kind.FILL || job.kind() == Kind.TEMP) && level.getBlockState(pos).is(Blocks.SNOW)
                    && level.getBlockState(pos).getValue(BlockStateProperties.LAYERS) > 1) return clearSnow(p, pos);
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
                int retry = level.getServer().getTickCount() + 400;
                shunned.put(item, retry);
                reason = supplyWait.released(item, retry, p.getHealth());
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
            boolean panes = item.equals("glass_pane");
            // A deferred kiln or an unavailable sand trip can release the job without starting a child.
            if (panes) reason = "waiting for glass panes";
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
            int left = footing ? 1 : remaining.getOrDefault(item, 1);
            if (item.equals("dirt") && job.kind() == Kind.PLACE && plan.targets.get(job.target()).item().equals("grass_block"))
                left = Math.max(left, remaining.getOrDefault("grass_block", 1));
            int crew = (int) Math.max(1, members.stream().filter(m -> m.body != null && m.body.isAlive()
                    && !relieved.contains(m.agent.alias())).count());
            var pack = SchematicSupply.held(p);
            boolean maker = SchematicSupply.readyCraft(item, pack);
            var others = hands(item);
            int reserved = cover(item, others).counts(maker);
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
            var access = stairAccess.get(item);
            if (maker && access != null && job.kind() == Kind.PLACE && item.equals(job.item()))
                due = access.request(left, due, others, m -> m.agent.alias());
            // Check coverage and the worker's own grid before planning an exit. A worker on
            // the upper floor can often pay for the next course from the same stance.
            int now = level.getServer().getTickCount();
            var local = SchematicSupply.onSite(tasks, p, item, due);
            if (local == null && due > 0) {
                if (panes && !maker && PaneBatch.needed(remaining, reserved) && paneGlass(p, now))
                    return Outcome.RUNNING;
                // Skip only the preliminary walk. Gifts, withdrawals and kiln pickups plan their own routes.
                boolean exit = !panes || PaneBatch.needsYardExit(pack, maker, Prospect.packHeavy(p), SchematicSupply.fieldReady(p));
                if (!stationed(p, item) && (borrow(p, item) || exit && leave(p, item)
                        || offHouse(p, now) || firstDown(p, now) || outFirst(p, now))) return Outcome.RUNNING;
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
            if (due == 0 || local == null && job.kind() == Kind.PLACE && !footing && remaining.containsKey(item) && CrewStock.soon(others, left)) {
                shunned.put(item, now + 40);
                reason = "waiting for " + item + " from whoever has it";
                drop();
                return Outcome.RUNNING;
            }
            after.putIfAbsent(item, now);
            sourcing = item;
            sourcingDue = due;
            // Glass and stone burn in furnaces that a worker fills and leaves.
            int burning = SiteKiln.smelting(tasks.claims(), hearth, item, now);
            kiln = local != null ? null : SiteKiln.step(tasks, agent, p, hearth, item, left, reserved - burning, burning, supplies,
                    raw -> Math.max(0, cover(raw).counts(false) - remaining.getOrDefault(raw, 0)), needs::needs, needs.kilns());
            // The direct PLACE fallback otherwise prices six blocks even while the one is on its way.
            if (kiln != null && Stonecutting.WALL.equals(item) && "clay_ball".equals(kiln.gather()) && wallCutter(now)) {
                int held = p.getInventory().countItem(Items.CLAY_BALL);
                int count = supply().wallClay(held, kiln.count());
                if (count <= held) {
                    kiln = null;
                    drop();
                    settle = 10;
                    return Outcome.RUNNING;
                }
                kiln = new SiteKiln.Step(null, "clay_ball", count, kiln.due());
            }
            if (kiln == SiteKiln.Step.LATER) {
                shunned.put(item, now + 100);
                drop();
                return Outcome.RUNNING;
            }
            if (kiln != null) sourcingDue = kiln.due();
            var skill = local != null ? local : kiln != null && kiln.skill() != null ? kiln.skill()
                    : item.equals("dirt") ? earthLoad(p, due)
                    : SchematicSupply.siteNext(tasks, agent, p, kiln == null ? item : kiln.gather(), kiln == null ? due : kiln.count(),
                            supplies, recipes, origin, upper(), () -> vineTool(p, pack, now) != null);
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
            if (skill instanceof RockFaces rock && !rock.slate() && ask(p, "cobblestone", RockFaces.load(due))) return Outcome.RUNNING;
            // Sand for sandstone may be all over the crew, in packs too small for one craft each.
            if (skill instanceof MaterialTrip trip && !trip.item().endsWith("_log")) {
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
            // Nobody repeats a look in vain. With no rock in sight the way is down.
            if (skill instanceof RockFaces rock && !rock.slate() && empties.wait(EmptyTrips.goal(rock), now) > 0)
                skill = shaft(p, RockFaces.load(due));
            String goal = EmptyTrips.goal(skill, p.blockPosition());
            // A bare spot is no reason to wait. There may be a grove just out of sight of it.
            boolean wood = skill instanceof Gather && empties.wait(goal, now) > 0;
            if (wood) {
                skill = SchematicSupply.wood(tasks, agent, p, 4, origin, upper());
                goal = EmptyTrips.goal(skill);
            }
            boolean shut = skill instanceof MaterialTrip blocked && blocked.item().equals(shutItem) && now < shutUntil && shutAt.closerThan(p.blockPosition(), 8);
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
                // Distant searches stay reserved until the scout returns or abandons the trip.
                var out = scouting();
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
            if (job.kind() == Kind.PLACE && remaining.containsKey(item) && !mayFetchMore(item, now) && CrewStock.stock(others) >= left) {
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

        /** Earth for the tallest climb at this house, on top of what the plan itself needs. It comes back with the pillar. */
        private Skill earthLoad(EntityPlayerMPFake p, int due) {
            int held = p.getInventory().countItem(Items.DIRT);
            int load = earthReserve();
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
                    at -> Workshop.free(tasks.claims(), p, at)) != null;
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
            return leave(p, item, false);
        }

        private boolean leave(EntityPlayerMPFake p, String item, boolean required) {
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
                // Do not walk an idle carrier back down to the very apron that
                // keeps calling it upstairs. Requests, jobs and safety exits win.
                if (yardReturns.repeats(goal, item, required, lastTurn, contributions)
                        && !called && asked == null && job == null && !cleanup && stuckDefers < 2
                        && !(volunteer && idle >= 120) && atSiteFloor(feet)) return false;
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
        private CrewStock.Cover cover(String item) { return cover(item, hands(item)); }

        private CrewStock.Cover cover(String item, List<CrewStock.Hand<Worker>> others) {
            var cover = CrewStock.cover(others);
            // What burns in the furnaces of the site needs nobody any more.
            int burning = SiteKiln.smelting(tasks.claims(), hearth, item, level.getServer().getTickCount());
            return new CrewStock.Cover(cover.atHand() + burning, cover.coming());
        }

        private boolean mayFetchMore(String item, int now) { return item.equals(more) && now < moreUntil; }

        /** The rest of the crew and this material, straight from their packs. Bounded by the crew and its 36 slots each. */
        private List<CrewStock.Hand<Worker>> hands(String item) {
            var found = new ArrayList<CrewStock.Hand<Worker>>();
            int now = level.getServer().getTickCount();
            String raw = SchematicRules.unstripped(item);
            // Somebody is out for more of what the crew only fails to lay. For all others there is enough of it.
            boolean enough = empties.wait("more " + item, now) > 0 && !mayFetchMore(item, now);
            for (var m : members) {
                if (m == this || m.body == null) continue;
                var held = SchematicSupply.held(m.body);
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
                found.add(new CrewStock.Hand<>(m, !m.ended && !m.stuck() && m.body.isAlive() && m.body.level() == level && !relieved.contains(m.agent.alias()),
                        away(m.body.blockPosition()), now - m.lastTurn, trip, have,
                        enough ? 0 : now - Math.max(waiting.getOrDefault(item, now), m.served.getOrDefault(item, 0)),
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
                found.add(new CrewStock.Hand<>(m, !m.ended && !m.stuck() && m.body.isAlive() && m.body.level() == level && !other.relieved.contains(m.agent.alias()),
                        away(m.body.blockPosition()), now - m.lastTurn, m.child instanceof MaterialTrip || m.child instanceof SlateTrip || m.child instanceof QuartzTrip,
                        SchematicSupply.held(m.body).getOrDefault(item, 0), Integer.MAX_VALUE, CrewStock.Promise.NONE, 0, 0));
            }
            return found;
        }

        /** One bench run from two packs. Yield the pane job briefly so the larger holder can request the balance. */
        private boolean paneGlass(EntityPlayerMPFake p, int now) {
            if (job.kind() != Kind.PLACE) return false;
            var packs = new LinkedHashMap<Worker, Integer>();
            for (var m : members) {
                // The donor clears "asked" as soon as it starts walking. The recipient keeps the same gift until pickup.
                if (m.taking != null && m.taking.item().equals("glass") && m.taking.open()) {
                    reason = "waiting for the crew's glass handoff";
                    shunned.put("glass_pane", now + 40);
                    drop();
                    return true;
                }
                if (m.ended || m.body == null || !m.body.isAlive() || m.body.level() != level || m.stuck()
                        || relieved.contains(m.agent.alias()) || m.called || m.lent || now - m.lastTurn > CrewStock.QUIET
                        || away(m.body.blockPosition()) > CrewStock.YARD || m.asked != null || m.child != null) continue;
                var pack = SchematicSupply.held(m.body);
                if (pack.getOrDefault("glass_pane", 0) >= remaining.get("glass_pane")) return false;
                int held = pack.getOrDefault("glass", 0);
                if (held > 0) packs.put(m, held);
            }
            var batch = PaneBatch.split(packs);
            if (batch == null) return false;
            if (batch.receiver() == this) return ask(p, "glass", batch.missing(), false, batch.donor());
            var holder = batch.receiver();
            if (now < nextHandoff || holder.job != null && !"glass_pane".equals(holder.job.item())
                    || holder.shunned.getOrDefault("glass_pane", 0) > now || holder.body.getInventory().getFreeSlot() < 0) return false;
            nextHandoff = now + 200;
            reason = "leaving the pane job for " + holder.agent.alias();
            shunned.put("glass_pane", now + 40);
            drop();
            return true;
        }

        /** Before anybody sets out for a material: does somebody have it who gets nowhere with it? Then it is brought here. */
        private boolean ask(EntityPlayerMPFake p, String item, int need) { return ask(p, item, need, item.equals("coal")); }

        /** @param fire for the furnaces and not for the wall. Whoever has more than its own fire takes gives some of it at once. */
        private boolean ask(EntityPlayerMPFake p, String item, int need, boolean fire) {
            return ask(p, item, need, fire, null);
        }

        private boolean ask(EntityPlayerMPFake p, String item, int need, boolean fire, Worker paneDonor) {
            int now = level.getServer().getTickCount();
            if (item.isEmpty() || now < nextAsk || pillarTop != null || !p.onGround() || !Protection.permits(p, p.blockPosition())
                    || !fire && remaining.getOrDefault(item, 0) > 0 && passes.getOrDefault(item, 0) >= CrewStock.PASSES || p.getInventory().getFreeSlot() < 0) return false;
            if (taking != null && taking.failed()) closed.merge(taking.pair(), taking.ended() + CrewStock.CLOSED, Math::max);
            taking = null;
            var hands = new ArrayList<CrewStock.Hand<Worker>>();
            boolean planned = remaining.getOrDefault(item, 0) > 0;
            for (var hand : hands(item)) {
                if (paneDonor != null && hand.who() != paneDonor) continue;
                if (hand.who().asked != null || closed.getOrDefault(CrewGift.pair(hand.who().body, item), 0) > now || hand.who().child instanceof SchematicPillar) continue;
                // Earth and raw material are nobody's next block, but whoever has just come back with some goes on with it.
                // What is on the bill stays with whoever is laying it.
                var pack = SchematicSupply.held(hand.who().body);
                int spare = fire ? SiteKiln.spare(pack, item) : SCAFFOLD.contains(item) ? hand.held() - CrewStock.COLUMN : hand.held();
                var fuel = hand.who().yardFuel;
                if (fire && item.equals("coal") && fuel != null) {
                    int pieces = fuel.pieces(tasks.claims().loads, SiteKiln.cell(hearth), now, remaining, pack);
                    spare = fuel.available(spare, pieces, remaining, pack, SchematicSupply.held(p));
                }
                boolean free = !planned && hand.who().sourcing == null;
                hands.add(new CrewStock.Hand<>(hand.who(), hand.able(), hand.away(), hand.quiet(), hand.out(), spare,
                        fire ? CrewStock.HOLD + 1 : free ? now - hand.who().gained : hand.idle(), hand.promise(), hand.promised(), hand.since()));
            }
            var donor = CrewStock.donor(hands, need, CrewStock.YARD, hand -> arrives(hand.who(), p, item, now));
            if (donor == null && paneDonor == null) {
                for (var hand : neighbours(item)) if (hand.who().asked == null && closed.getOrDefault(CrewGift.pair(hand.who().body, item), 0) <= now) hands.add(hand);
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
            // A pane ingredient handoff must not spend a future plain-glass placement's retry budget.
            if (!fire && paneDonor == null) passes.merge(item, 1, Integer::sum);
            var gift = new CrewGift(donor.who().body, p, item, Math.min(donor.held(), Math.min(64, need)));
            donor.who().asked = gift;
            taking = gift;
            after.put(item, now);
            sourcing = item;
            // The gift moves existing glass. It produces neither new glass nor panes.
            sourcingDue = paneDonor == null ? Math.min(donor.held(), need) : 0;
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

        /** Between two jobs: bring what somebody has asked for. Null once there is nothing to bring. */
        private Outcome handOver(EntityPlayerMPFake p) {
            int now = level.getServer().getTickCount();
            boolean mine = remaining.getOrDefault(asked.item(), 0) > 0 && !asked.item().equals("dirt");
            // It got one laid meanwhile. Then it goes on with it.
            if (mine && now - Math.max(waiting.getOrDefault(asked.item(), now), served.getOrDefault(asked.item(), 0)) <= CrewStock.HOLD)
                asked.cancel("in use again");
            if (!asked.open()) {
                asked = null;
                return null;
            }
            if (!p.onGround()) return Outcome.RUNNING;
            drop();
            if (pillarTop != null) return descend(p);
            // From above the house floor the known way to the yard comes first.
            if (p.getBlockY() > floorY() + 1) {
                exits = 0;
                if (leave(p, null) || offHouse(p, now)) return Outcome.RUNNING;
            }
            child = asked.give();
            asked = null;
            reason = child.detail();
            return Outcome.RUNNING;
        }

        private boolean surveyTurn(EntityPlayerMPFake p, BlockPos stance) {
            if (looks >= 2 || pillarTop != null || !p.onGround() || job.kind() != Kind.PLACE || floorOffset() <= 0
                    || stance.getY() != floorY()
                    || p.getBlockY() != floorY() + 2 || away(p.blockPosition()) != 0) return false;
            var target = plan.targets.get(job.target());
            Direction direction;
            int lead = 0;
            if (target.mode() == Mode.TILL) {
                var bed = job.pos();
                var observed = sight.known(bed) && level.isLoaded(bed) ? level.getBlockState(bed) : null;
                if (!tillSurvey(target, floorOffset(), observed, p.getInventory().getNonEquipmentItems().stream()
                        .anyMatch(s -> s.is(ItemTags.HOES) && usableGardenTool(s)))) return false;
                var edge = ClickSurvey.bedEdge(cell(p.blockPosition()), cell(bed), c -> {
                    var next = new BlockPos(c.x(), c.y(), c.z());
                    int t = targetAt(next);
                    return t >= 0 && done.get(t) && sight.known(next) && level.isLoaded(next)
                            && level.getBlockState(next).is(Blocks.FARMLAND);
                });
                if (edge == null) return false;
                direction = edge.look();
                lead = edge.lead();
                stance = bed;
            } else {
                int look = entryLook[target.entry()];
                if (job.pos().getY() <= floorY() + 2 || look < 0) return false;
                direction = Direction.values()[look];
            }
            // A fresh approach may not yet have swept the headroom over the stair.
            if (take(7) == 7) sight.glance(p, p.blockPosition().relative(direction.getOpposite(), lead + 2));
            var turn = ClickSurvey.turn(cell(p.blockPosition()), p.getY(), cell(stance), direction, ground(), lead);
            if (turn == null || pitted(turn.walk())) return false;
            for (int i = 1; i < turn.walk().size(); i++) {
                var c = turn.walk().get(i).feet();
                var feet = new BlockPos(c.x(), c.y(), c.z());
                if (!available(p, feet) || inTheWay(feet) || Place.occupied(p, feet)
                        || level.getBlockState(feet).is(Blocks.FARMLAND)) return false;
            }
            var dark = turn.columns().stream().map(c -> new BlockPos(c.x(), c.y(), c.z())).toList();
            child = new ClickLook(new Follow(turn.walk()), job.pos(), sight, dark);
            reason = child.detail();
            looks++;
            heading = null;
            again();
            return true;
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
            child = SchematicPillar.up(tasks.claims(), scaffold, pending[0], pending[1], pendingBlock);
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
                if (sight.known(pos) || observed(p, pos, new int[]{take(1)})) return seen(p);
                // Not in the middle of a jump. In water nobody ever stands, so ten seconds later it ends all the same.
                if (++ticks > 1200 && (p.onGround() || ticks > 1400)) return shut(p);
                if (leg != null) {
                    if (leg.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
                    leg.stop(p);
                    leg = null;
                    settle = 60;
                }
                // The sweep needs about this long to go round once.
                if (settle > 0) { settle--; return Outcome.RUNNING; }
                if (!p.onGround()) return Outcome.RUNNING;
                if (last || legs++ == 8) return shut(p);
                var way = way(p);
                var sure = SchematicScout.sure(ground(), way);
                var behind = SchematicScout.behindDoor(drawing, way);
                if (sure.size() > 1) leg = new Follow(sure);
                // The next stride has not been seen yet. The sweep gets there while the worker stands still.
                else if (behind == null && rounds++ < 2) settle = 60;
                else {
                    // Only a door is in the way. The surface navigator goes through an open one, and nobody opens a closed one
                    // for a look. Or it may know another way.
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

        /** No footing sees a block to break. Pillar up beside it with spare scaffold, as for a placement. With nothing in the
         * pack to climb with, dig earth for it first. */
        private boolean pillarTo(EntityPlayerMPFake p, BlockPos pos) {
            noClimb = "";
            if (pillarTop != null || pos.getY() <= p.getBlockY() && pos.getY() == origin.getY()) return false;
            var held = SchematicSupply.held(p);
            int taken = 0, cutOff = 0, hidden = 0;
            for (var column : columns(p, pos)) {
                if (crowded(column[0]) || Place.occupied(p, column[0])) { taken++; continue; }
                if (!reachable(column[0]) || pit(column[0])) { cutOff++; continue; }
                var eye = SchematicPlace.eye(level, column[1]);
                if (eye.distanceTo(Vec3.atCenterOf(pos)) > SchematicPlace.REACH) continue;
                if (hidden(p, eye, pos)) { hidden++; continue; }
                int height = column[1].getY() - column[0].getY();
                String block = scaffoldFor(p, held, height);
                if (block == null && TreeRest.grown(level.getBlockState(pos)) && (block = timberFor(held, height)) != null)
                    for (int up = 0; up < height; up++) timberSteps.add(column[0].above(up));
                if (block == null) {
                    noClimb = "has " + held.getOrDefault("dirt", 0) + " earth for a climb of " + height;
                    // For a block of the house that waits behind this one, or for a support left up at the roof.
                    if (job.kind() != Kind.PLACE && job.kind() != Kind.REMOVE) return false;
                    fetch(p, "dirt");
                    return true;
                }
                pending = column;
                pendingBlock = block;
                return true;
            }
            // The state that came closest to a climb tells most.
            noClimb = taken > 0 ? "somebody stands at the foot of the climb" : cutOff > 0 ? "no way to the foot of the climb"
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
                walk = there ? null : new Walk(from, 2.5);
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
            boolean shaft = false;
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
            noClimb = "no footing after twelve tries";
            if (attempts <= 12 && (job.kind() != Kind.LIFT && pillarTo(p, pos) || gaze(p, pos))) return Outcome.RUNNING;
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
            // With the house done there is nothing else to do meanwhile, and the others move about.
            defer(p, frontier >= n ? 160 : 600, "cannot reach " + pos.toShortString() + (noClimb.isEmpty() ? "" : ": " + noClimb));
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
            if ((job.temp() == LAWN_LINK || target != null && target.mode() != Mode.WATERLOG) && pillarTop == null && p.onGround()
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
                    // Look around a blind porch for the existing bed before gathering blocks for a pillar.
                    if (target != null && target.mode() == Mode.TILL && surveyTurn(p, job.pos())) return Outcome.RUNNING;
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
                                    lookoutMisses(tries[job.target()], closest, blockedGarden == job && p.onGround()
                                            && !p.isInLiquid() && Follow.healthy(p) && p.getHealth() >= 12, turnedAfterGarden),
                                    observedAt[job.target()], confirmed)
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
            else {
                if (job.kind() == Kind.PLACE && job.item().endsWith("_stairs"))
                    stairAccess.computeIfAbsent(job.item(), k -> new StairAccess()).missed(remaining.getOrDefault(job.item(), 0), cause);
                defer(p, retry, "no reachable click for " + job.pos().toShortString() + ": " + cause.words);
            }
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

        /** A drop can settle below the visible lip. Inspect only a verified one-step recess
         * beside our standing tile, with the headroom and footing to climb straight back out. */
        private boolean canInspectRim(EntityPlayerMPFake p, BlockPos pos, int gap) {
            var feet = p.blockPosition();
            if (!p.onGround() || pillarTop != null || pos.getY() != feet.getY() - 1
                    || pos.distManhattan(feet.below()) != 1 || !finished(feet.below()) || !safeSupport(p, gap)
                    || !available(p, pos) || !available(p, feet) || Place.occupied(p, pos) || Place.occupied(p, pos.above())
                    || !sight.peek(p, pos.above(2)) || !ground().clear(cell(pos.above(2)))
                    || !tasks.claims().salvage.safePath(p, Vec3.atBottomCenterOf(pos))) return false;
            for (int support : wallAccess.get(gap).supports())
                if (!done.get(support) || busy.get(support) || !safeSupport(p, support)) return false;
            return true;
        }

        /** The beam hides the centre even from the rim. Look just inside the lower edge of the opening. */
        private boolean seeOpening(EntityPlayerMPFake p, BlockPos pos, WallAccess wall) {
            var toward = at(plan.targets.get(wall.rim())).subtract(pos);
            var point = Vec3.atBottomCenterOf(pos).add(toward.getX() * .3, .1, toward.getZ() * .3);
            var hit = Sight.ray(p, point, 5, net.minecraft.world.level.ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS && !Sight.hits(hit, pos)) return false;
            sight.learn(pos);
            return true;
        }

        private Job lift(EntityPlayerMPFake p, int t) {
            int tile = liftTile(t);
            var lower = plan.targets.get(t);
            if (tile < 0 || !covered(t) && sight.known(at(lower)) && tries[t] == 0) return null;
            var pos = at(plan.targets.get(tile));
            if (claimedFix.contains(pos) || avoids(pos, level.getServer().getTickCount()) || !Protection.permits(p, at(lower))
                    || !intactTile(p, tile) || !baseIntact(p, t, tile) || covered(t) && Place.occupied(p, pos.above())) return null;
            claimedFix.add(pos);
            busy.set(t);
            return new Job(Kind.LIFT, t, -1, pos, plan.state(plan.targets.get(tile)), lower.item());
        }

        private boolean safeLift(EntityPlayerMPFake p) {
            int t = job.target(), tile = targetAt(job.pos());
            return !done.get(t) && tile >= 0 && tile == liftTile(t) && claimedFix.contains(job.pos())
                    && Protection.permits(p, at(plan.targets.get(t))) && baseIntact(p, t, tile);
        }

        private boolean baseIntact(EntityPlayerMPFake p, int t, int tile) {
            var wall = wallAccess.get(t);
            if (wall != null) {
                if (!safeSupport(p, wall.beam())) return false;
                for (int support : wall.supports()) if (!safeSupport(p, support)) return false;
                var rim = at(plan.targets.get(tile));
                var gap = at(plan.targets.get(t));
                return !claimedFix.contains(gap) && !tasks.claims().inYard(rim, SchematicBuild.this)
                        && (child instanceof SchematicBreak || !tasks.claims().inUse(p, rim))
                        && !tasks.claims().inUse(p, gap);
            }
            var side = sideAccess.get(t);
            return side == null || tile != side.rim()
                    || !claimedFix.contains(at(plan.targets.get(side.base()))) && intactTile(p, side.base());
        }

        private boolean safeSupport(EntityPlayerMPFake p, int t) {
            var pos = at(plan.targets.get(t));
            return !claimedFix.contains(pos) && !scaffold.contains(pos) && !outstanding.contains(pos)
                    && !tasks.claims().inUse(p, pos) && intactTile(p, t);
        }

        private boolean intactTile(EntityPlayerMPFake p, int t) {
            var target = plan.targets.get(t);
            var pos = at(target);
            return sight.known(pos) && level.isLoaded(pos) && Protection.permits(p, pos)
                    && level.getBlockState(pos) == plan.state(target);
        }

        private boolean clearAbove(EntityPlayerMPFake p, BlockPos pos) {
            return !p.blockPosition().below().equals(pos) && !Place.occupied(p, pos.above()) && standsOn(p, pos) == null
                    && sight.peek(p, pos.above()) && level.getBlockState(pos.above()).isAir();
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

        private int nextEaveLook;
        private Job blockedGarden;
        private boolean turnedAfterGarden;

        /** Give the surface walker first refusal. It cannot start in a shutter.
         * After a failed start, try one checked yard step and a fresh walk.
         * The entire sequence stays under the original ClickLook deadline. */
        private Skill gardenWalk(BlockPos from, BlockPos path, Direction out) {
            return new JobSteps() {
                private final Walk first = new Walk(path.above(), 0.82).withoutTrail().surfaceTrip(from);
                private Skill leg = first;

                @Override String name() { return "approaching the garden steps"; }
                @Override Skill next(EntityPlayerMPFake p) { return leg; }

                @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
                    if (failed != first || !from.equals(p.blockPosition()) || !p.onGround() || !Follow.healthy(p)
                            || p.getHealth() < 12 || p.isInLiquid() || job == null || !holds(p, job.item())
                            || !sight.known(from.above()) || !level.isLoaded(from.above()) || !Protection.canWalk(p, from.above())) return false;
                    var next = from.relative(out);
                    if ((!sight.known(next) || !sight.known(next.above()) || !sight.known(next.below())) && take(7) == 7)
                        sight.glance(p, next);
                    var steps = shutterStep(from, p.getBoundingBox(), level.getBlockState(from.above()), out, ground());
                    if (steps.isEmpty() || !available(p, next) || inTheWay(next) || Place.occupied(p, next)
                            || Place.occupied(p, next.above()) || tasks.claims().inUse(p, next) || tasks.claims().inUse(p, next.below())
                            || tasks.claims().inUse(p, next.above()) || pitted(steps)) return false;
                    leg = new Follow(steps);
                    return true;
                }

                // ClickLook finishes its scan even on a failed walk. Record only a
                // terminal route failure after the shutter retry has been considered.
                @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
                    if (failed instanceof Walk) blockedGarden = job;
                    return false;
                }

                @Override void completed(EntityPlayerMPFake p, Skill step) {
                    leg = step instanceof Follow ? new Walk(path.above(), 0.82).withoutTrail().surfaceTrip(p.blockPosition()) : null;
                }
            };
        }

        /** No witnessed landing behind the wall. Go only as far as the observed
         * path and let the normal search check every footing, ray and payment. */
        private boolean lookFromSteps(EntityPlayerMPFake p, int now, List<BlockPos> dark) {
            var here = p.blockPosition();
            if (now < nextEaveLook || away(here) != 0 || p.isInLiquid() || p.getHealth() < 12
                    || reach == null || reach.places() <= LEDGE || !holds(p, job.item())) return false;
            var entry = eaveEntrance(here, job.pos(), job.want(), floorY(), closest, pos -> {
                int t = targetAt(pos);
                return t >= 0 && done.get(t) && !busy.get(t) && !claimedFix.contains(pos)
                        && !stations.others(stationOwner, t, now) && !tasks.claims().inUse(p, pos)
                        && sight.known(pos) && level.isLoaded(pos) && !avoids(pos, now)
                        ? level.getBlockState(pos) : null;
            });
            if (entry == null) return false;
            var path = entry.path();
            if (!reachable(path) || crowded(path) || inTheWay(path) || pits.pit(path, now)
                    || !Protection.canWalk(p, path.above()) || !Protection.canWalk(p, path.above(2))) return false;
            var walk = gardenWalk(here, path, entry.inward().getOpposite());
            // The first steps of the turn can lie outside the click radius.
            // Survey these columns under ClickLook's existing two-column budget.
            var columns = new ArrayList<>(List.of(entry.landing().above(), entry.corner().above(), entry.head()));
            columns.addAll(dark);
            child = new ClickLook(walk, job.pos(), sight, columns);
            nextEaveLook = now + ClickSurvey.AGAIN;
            return true;
        }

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
                int now = level.getServer().getTickCount();
                var offset = cell(job.pos().subtract(origin));
                var view = survey.view(offset, cell(p.blockPosition().subtract(origin)), now);
                if (view == null && floorOffset() > 0 && maySurveyInset(looks, blockedGarden == job)
                        && job.pos().getY() > floorY() + 2) {
                    int look = entryLook[plan.targets.get(job.target()).entry()];
                    if (look < 0) return false;
                    var local = survey.inset(offset, Direction.values()[look], floorOffset(), now, c -> {
                        var feet = origin.offset(c.x(), c.y(), c.z());
                        return !feet.equals(p.blockPosition()) && available(p, feet) && !inTheWay(feet);
                    });
                    if (local == null) {
                        if (looks > 0 || !lookFromSteps(p, now, dark)) return false;
                    } else child = new ClickLook(hop(p, origin.offset(local.x(), local.y(), local.z())), job.pos(), sight, dark);
                    reason = child.detail();
                    looks++;
                    heading = null;
                    again();
                    return true;
                }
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
            // closest spans the entire claim, including the search that sent us to the garden.
            if (blockedGarden == job && SchematicPlace.miss == ClickStats.Miss.STATE) turnedAfterGarden = true;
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
                    if (target.mode() == Mode.TILL && sight.known(pos) && sight.known(pos.above())
                            && p.isWithinBlockInteractionRange(pos, 0) && Protection.permits(p, pos)
                            && Protection.permits(p, pos.above()) && level.getBlockState(pos.above()).isAir()
                            && Tilling.waitForRoom(passing, pos, Sight.ray(p, aim.point()), cell -> Place.occupied(p, cell))) {
                        if (passing++ == 0) roomAt(p, pos.above(), now);
                        reason = ROOM + pos.above().toShortString();
                        return Outcome.RUNNING;
                    }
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
                            paidJob = job;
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
                            if (job.temp() == LAWN_LINK) {
                                grassBridges.add(pos.immutable());
                                sight.learn(pos);
                            }
                            outstanding.add(pos.immutable());
                            stats.face();
                            stir(pos);
                        }
                        claimedFix.remove(pos);
                        boolean more = job.kind() == Kind.TEMP && job.temp() == -1;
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
            // A surveyed stance in a planted row needs the field walker's level landing rules.
            if (ticks == 0 && level.getBlockState(feet).is(Blocks.FARMLAND)) route.overFields();
            var goal = new Vec3(feet.getX() + 0.5, y, feet.getZ() + 0.5);
            if (++ticks > limit) {
                var gap = goal.subtract(p.position());
                detail = String.format(java.util.Locale.ROOT, "step timed out (%s, gap %.2f/%.2f, speed %.3f, ground %s)", last,
                        gap.horizontalDistance(), gap.y, p.getDeltaMovement().horizontalDistance(), p.onGround());
                return Outcome.FAILED;
            }
            if (keys) return Follow.keys(p, goal, this::stopped);
            if (rest > 0 && rests(p, goal, rest)) return Outcome.SUCCESS;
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

        /** The end of the present straight stretch, chosen once where it begins. */
        private int far;
        private boolean single;

        @Override public Outcome tick(EntityPlayerMPFake p) {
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
                if (slot(p, block) < 0) return fail("missing scaffold material");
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

    Map<String, Integer> due() { return SchematicPlan.sorted(materialsDue()); }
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
                if (done.get(t) || waitingGrass(t)) continue;
                left--;
                if (ready(t, now)) {
                    String item = suppliedSoil.contains(t) ? "" : Objects.requireNonNullElse(plan.targets.get(t).item(), "");
                    open.merge(item, 1, Integer::sum);
                }
            }
        }
        var materials = materialsDue();
        for (var item : open.keySet()) {
            int due = materials.getOrDefault(item, 0);
            if (item.isEmpty() || held.getOrDefault(item, 0) >= due) continue;
            // What the crew can craft or strip on the spot is as good as there.
            String raw = SchematicRules.unstripped(item);
            if (raw != null && held.containsKey(raw)) held.merge(item, held.get(raw), Integer::sum);
            else if (SchematicSupply.readyCraft(item, held)) held.put(item, due);
        }
        return new CrewBalance.Site(width() * depth(), MAX_WORKERS, open, materials, held, hands, now < quietUntil);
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
    /** What each worker of the site is doing now. */
    List<String> actions() {
        return members.stream().map(m -> m.agent.alias() + (m.body == null ? "" : "@" + m.body.blockPosition().toShortString().replace(" ", ""))
                + "[" + (m.child == null ? "-" : m.child.skillName()) + "] " + m.reason).toList();
    }
}
