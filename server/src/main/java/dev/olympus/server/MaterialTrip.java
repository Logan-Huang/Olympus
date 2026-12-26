package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Search along one bearing, mine a visible outcrop and follow actual footfalls home with the batch. */
final class MaterialTrip implements Skill {
    static final int RANGE = 4096;
    /** How far a crew goes for something that one of them has seen. */
    static final int KNOWN = RANGE;
    private enum Step { EXIT, OUT, APPROACH, RECOVER, CUT, TIMBER, ANIMAL, GROW, EAT, ASIDE, BACK, DELIVER }
    private final Claims claims;
    private final Settlement town;
    private final WildSource wild;
    private final boolean animal, timber;
    private final boolean anyTimber;
    /** For a building site, where others can go instead. */
    private final boolean crew;
    /** Ticks within which a trip for a site has to be sixteen blocks away from where it began. */
    private static final int SHUT = 1200;
    /** Ticks without a single piece after which a trip for a site turns round, on the first round of the country. */
    static final int PATIENCE = 1200;
    /** The longest stop for something beside the way. */
    private static final int STOP = 400;
    private int vain;
    private boolean spent;
    /** What else the site needs, and the stop for it. Such a stop is a trip of its own that never leaves the place. */
    private Wayside wayside;
    private Wayside.Stop along;
    private int taken;
    private boolean aside;
    private boolean localSand;
    private final OutcropSight sight;
    private final BlockPos from, to;
    private final SchematicBuild site;
    private BlockPos home;
    /** The trip began in a tunnel or a shaft. Nobody carries logs back into that. */
    private boolean buried;
    private final Direction bearing;
    private final float yaw;
    private final Vec3 axis;
    private final String item;
    private final int due, start;
    private final Map<String, Integer> departurePack;
    private int stopMined, stopPicked;
    private Receipt cargo = Receipt.EMPTY;
    private final int previousMisses;
    /** How far from home this trip looks without a report to follow. */
    private int reach;
    private final List<BlockPos> path = new ArrayList<>();
    private int ticks, stalls, distance, failures, settle, nearby, cuts, eatAfter, settleWait, looks;
    /** Ticks for one look all round, and how far from here more of a found material may lie. */
    private static final int ROUND = 16, MORE = 24;
    /** Groves felled for one load, and what was in the pack before the last of them. */
    private int groves, before;
    private BlockPos spentSpruce;
    private int looseLeaves;
    private final StemCheck stemCheck = new StemCheck();
    private boolean returning, departed, fertilized, recalled;
    private boolean explored, wide;
    private boolean triedRecovery;
    private TimberExit exit;
    private final ScoutPorch porch = new ScoutPorch();
    private int exitUntil;
    private EmptyReturn emptyReturn;
    private int farthest;
    private SpruceTripReport spruce;
    private OutcropSight.Find seed;
    /** A paid patch for one final block gets one successful break, even if the drop is hard to reach. */
    private int lastMossMined = -1;
    private MossTripReport moss;
    private ForageMap.Patch lead;
    private boolean checkingCrown;
    private final ForageMap.Dispatch dispatch;
    private boolean scanningRoots;
    private GroveChart.Crown grove;
    private final EmptyGroves emptyGroves;
    private MossApproach mossApproach;
    private int reports, nextReport;
    /** It has got away from where it started. Until then a report it cannot follow says nothing about the place reported. */
    private boolean outside;
    private double lastRange;
    private OutcropSight.Find target, bankTried;
    private Skill child;
    private Step step;
    private BlockPos leg;
    private ScoutPockets pockets;
    private BlockPos legStart;
    private String detail;

    MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to) {
        this(claims, p, item, due, from, to, null);
    }

    MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to, Settlement town) {
        this(claims, p, item, due, from, to, town, null);
    }

    static MaterialTrip timber(Claims claims, EntityPlayerMPFake p, int count, Direction direction) {
        return timber(claims, p, count, direction.toYRot());
    }

    static MaterialTrip timber(Claims claims, EntityPlayerMPFake p, int count, float bearing) {
        return new MaterialTrip(claims, p, "oak_log", count, null, null, null, bearing);
    }

    static MaterialTrip sand(Claims claims, EntityPlayerMPFake p, String grain, int count, BlockPos origin) {
        var trip = new MaterialTrip(claims, p, grain, count, origin, origin.offset(6, 0, 6));
        trip.localSand = true;
        trip.sight.bank(origin.getY());
        return trip;
    }

    private MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to,
                         Settlement town, Float timberDirection) {
        this(claims, p, item, due, from, to, town, timberDirection, -1);
    }

    private MaterialTrip(Claims claims, EntityPlayerMPFake p, String item, int due, BlockPos from, BlockPos to,
                         Settlement town, Float timberDirection, int occupied) {
        wide = occupied >= 0;
        anyTimber = timberDirection != null;
        crew = from != null;
        previousMisses = anyTimber ? claims.timberFailures(p) : 0;
        wild = WildSource.of(item);
        animal = wild != null && wild.shape() == WildSource.Shape.ANIMAL;
        timber = HouseEnvelope.log(item) && item.endsWith("_log");
        if (!timber && !FieldMaterials.source(item) && wild == null || animal && town == null)
            throw new IllegalArgumentException("Not a field material");
        this.town = town;
        this.claims = claims;
        this.item = anyTimber ? "timber" : item;
        this.due = Math.clamp(due, 1, wild != null ? wild.load() : FieldMaterials.source(item) ? SupplyPlan.PACK : 64);
        sight = new OutcropSight(claims, item, from, to, anyTimber);
        this.from = from;
        this.to = to;
        site = timber && crew && !from.equals(to) ? timberSite(claims, from) : null;
        dispatch = crew && (wide && timber && !anyTimber || item.equals("moss_block")) ? new ForageMap.Dispatch() : null;
        home = p.blockPosition().immutable();
        path.add(home);
        buried = anyTimber && CaveAscent.underBank(p);
        var map = claims.vision.forage;
        int initial = p.getUUID().hashCode() ^ item.hashCode();
        bearing = Direction.from2DDataValue(anyTimber ? Math.round(timberDirection / 90f)
                : wide ? map.freeHeading(item, initial, occupied) : map.heading(item, initial));
        yaw = anyTimber ? timberDirection : bearing.toYRot()
                + (wide ? map.expeditionOffset(item, bearing.get2DDataValue()) : crew ? map.offset(item) : 0);
        axis = Vec3.directionFromRotation(0, yaw);
        reach = anyTimber ? TimberRange.RADIUS : from == null ? RANGE : map.reach(item);
        if (crew && Trim.late(item)) dressing();
        start = stock(p);
        emptyGroves = wide && crew && timber && !anyTimber && start == 0 ? new EmptyGroves() : null;
        departurePack = wide && timber && crew && start == 0 ? pack(p) : null;
        detail = "scouting " + bearing.getName() + " for " + this.item;
    }

    /** Reserve a distinct bearing before the next scout chooses. These are
     * actual assignments, unlike speculative recipe and stock checks. */
    static MaterialTrip expedition(Claims claims, EntityPlayerMPFake p, String item, int due,
                                   BlockPos from, BlockPos to, int occupied) {
        var trip = new MaterialTrip(claims, p, item, due, from, to, null, null, occupied);
        trip.departed = true;
        trip.reach = RANGE;
        claims.vision.forage.departed(item, trip.bearing.get2DDataValue());
        if (trip.wide && trip.timber)
            Olympus.LOG.info("event=field_bearing agent={} item={} heading={} yaw={} range={}",
                    p.getScoreboardName(), item, trip.bearing.getName(), trip.yaw, trip.reach);
        return trip;
    }

    int farthest() { return farthest; }

    private static Map<String, Integer> pack(EntityPlayerMPFake p) {
        var counts = new java.util.HashMap<String, Integer>();
        for (var stack : MenuActions.inventory(p))
            if (stack.count() > 0) counts.merge(stack.id(), stack.count(), Integer::sum);
        return counts;
    }

    /** Only the owning worker may offer its expedition here, after HoleWatch.AGAIN.
     * Release the failed compass walk. The next ordinary tick handles meals and the return. */
    boolean turnAfterEscape(EntityPlayerMPFake p) {
        if (departurePack == null || !outside || step != Step.OUT || !(child instanceof Walk walk)
                || legStart == null || lead != null || grove != null || target != null
                || aside || along != null || returning || recalled || spent) return false;
        var feet = p.blockPosition();
        if (p.level() != p.level().getServer().overworld() || !p.onGround() || !Farm.ready(p)
                || p.hurtTime > 0 || p.isInPowderSnow || p.isInWall() || p.isFallFlying()
                || !Protection.canWalk(p, feet) || !claims.salvage.safePath(p, p.position())) return false;
        if (!MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel()) || stock(p) != 0) return false;
        var limit = Turn.limit(p.getInventory().getFreeSlot(), failures, cuts >= 80,
                ticks >= 120000, home.distSqr(feet) >= reach * reach);
        var reason = escapeTurn(limit, path, feet, departurePack, pack(p), cargo);
        if (reason == null || !walk.yieldForRetreat(p)) return false;
        child = null;
        if (cargo.units() > 0) wayside = null; // Retrace now. Release the remaining stops for other scouts.
        reportTurn(p, reason);
        returning = true;
        return true;
    }

    static Turn escapeTurn(Turn pending, List<BlockPos> trail, BlockPos feet,
                           Map<String, Integer> departure, Map<String, Integer> current) {
        return escapeTurn(pending, trail, feet, departure, current, 0);
    }

    enum Cargo {
        SAND("sand", 1), CLAY("clay_ball", 4);

        final String item;
        final int perBlock;
        Cargo(String item, int perBlock) { this.item = item; this.perBlock = perBlock; }

        static Cargo of(String item) {
            return SAND.item.equals(item) ? SAND : CLAY.item.equals(item) ? CLAY : null;
        }

        int mined(EntityPlayerMPFake p) {
            return p.getStats().getValue(Stats.BLOCK_MINED, this == CLAY ? Blocks.CLAY : Blocks.SAND);
        }
        int picked(EntityPlayerMPFake p) {
            return p.getStats().getValue(Stats.ITEM_PICKED_UP, this == CLAY ? Items.CLAY_BALL : Items.SAND);
        }
    }

    // A later empty stop preserves the receipt. A second kind or an unverified gain
    // closes the exception, even if a later inventory change hides the discrepancy.
    record Receipt(Cargo kind, int units) {
        static final Receipt EMPTY = new Receipt(null, 0), INVALID = new Receipt(null, -1);

        Receipt settle(Cargo next, int due, Outcome result, int got, int mined, int picked) {
            if (units < 0 || got == 0) return this;
            if (next == null || units > 0 && next != kind || result != Outcome.SUCCESS
                    || got < 0 || got > due || (long) mined * next.perBlock != got || picked != got) return INVALID;
            return new Receipt(next, units + got);
        }
    }

    static int settledSand(int paid, String item, int due, Outcome result, int got, int mined, int picked) {
        return new Receipt(Cargo.SAND, paid).settle(item.equals("sand") ? Cargo.SAND : null,
                due, result, got, mined, picked).units();
    }

    static Turn escapeTurn(Turn pending, List<BlockPos> trail, BlockPos feet,
                           Map<String, Integer> departure, Map<String, Integer> current, int paidSand) {
        return escapeTurn(pending, trail, feet, departure, current, new Receipt(Cargo.SAND, paidSand));
    }

    static Turn escapeTurn(Turn pending, List<BlockPos> trail, BlockPos feet,
                           Map<String, Integer> departure, Map<String, Integer> current, Receipt receipt) {
        if (pending != null || trail.size() < 2 || trail.getFirst().distSqr(feet) <= 9) return null;
        if (receipt.units() < 0) return null;
        String item = receipt.units() == 0 ? null : receipt.kind().item;
        if (item != null && current.getOrDefault(item, 0) - departure.getOrDefault(item, 0) != receipt.units()) return null;
        for (var stack : current.entrySet()) {
            int gained = stack.getValue() - departure.getOrDefault(stack.getKey(), 0);
            if (gained > 0 && !stack.getKey().equals(item)) return null;
        }
        // A breadcrumb at the landing itself would be popped immediately by returnGoal.
        for (int i = trail.size() - 1; i > 0; i--)
            if (trail.get(i).distSqr(feet) > 16)
                return trail.get(i).distSqr(trail.getFirst()) > 9 ? Turn.BLOCKED_ROUTE : null;
        return null;
    }

    // Only this order knows the height of its surveyed floor. Neither the
    // bottom of the cut nor a neighbouring crew's meeting point will do.
    static SchematicBuild timberSite(Claims claims, BlockPos origin) {
        for (var job : claims.sites())
            if (job instanceof SchematicBuild build && build.corner().equals(origin) && build.active()
                    && build.rally().getY() > origin.getY()) return build;
        return null;
    }

    /** The first reason to leave the search. Delivery and any blocked return are separate outcomes. */
    enum Turn {
        RECALL, SEARCH_TIMEOUT, SUCCESS, PARTIAL, HUNGER, HEALTH, FULL_PACK, FAILURES, CUT_LIMIT,
        TIMEOUT, RANGE, BLOCKED_ROUTE, BLOCKED_EXIT, BORDER, LOCAL_LIMIT, UNSUPPLIED;

        static Turn checkpoint(boolean recalled, boolean spent, boolean complete, boolean hungry, float health) {
            if (recalled) return RECALL;
            if (spent) return SEARCH_TIMEOUT;
            if (complete) return SUCCESS;
            if (hungry) return HUNGER;
            return health <= 10 ? HEALTH : null;
        }

        static Turn limit(int freeSlot, int failures, boolean cutLimit, boolean timedOut, boolean atRange) {
            if (freeSlot < 0) return FULL_PACK;
            if (failures >= 16) return FAILURES;
            if (cutLimit) return CUT_LIMIT;
            if (timedOut) return TIMEOUT;
            return atRange ? RANGE : null;
        }

        static Turn noTarget(int load, int stalls, boolean shut) {
            if (load > 0) return PARTIAL;
            if (stalls >= 6) return BLOCKED_ROUTE;
            return shut ? BLOCKED_EXIT : null;
        }
    }

    private void reportTurn(EntityPlayerMPFake p, Turn reason) {
        if (moss != null) moss.turn(reason, (int) Math.hypot(p.getBlockX() - home.getX(), p.getBlockZ() - home.getZ()));
        claims.vision.forage.release(dispatch);
        if (!wide || !timber || returning) return;
        var at = p.blockPosition();
        int range = (int) Math.hypot(at.getX() - home.getX(), at.getZ() - home.getZ());
        Olympus.LOG.info("event=field_turn agent={} item={} heading={} yaw={} reason={} distance={} ticks={} loaded={} due={} food={} health={} stalls={} failures={}",
                p.getScoreboardName(), item, bearing.getName(), yaw, reason, range, ticks, stock(p) - start, due,
                p.getFoodData().getFoodLevel(), p.getHealth(), stalls, failures);
        if (spruce != null) spruce.end(p, reason, ticks, failures);
    }

    /** A single Gather can reach another tree beyond the original grove. Its disconnected
     * skirt is not a new grove. Keep live foliage, trunks and all other sightings. */
    static boolean spentLeaf(BlockPos column, int load, int skipped, OutcropSight.Find seen) {
        if (column == null || load <= 0 || skipped >= 16 || !Replant.looseSpruce(seen.state())) return false;
        var pos = seen.pos();
        return Math.abs(pos.getX() - column.getX()) <= 2 && Math.abs(pos.getZ() - column.getZ()) <= 2
                && pos.getY() > column.getY() && pos.getY() <= column.getY() + 6;
    }

    // A horizontal walk can pass under a high bank and lose the trunk before reaching
    // the usual ten-block handoff. Take one fresh look on entry to Gather's range.
    static final class StemCheck {
        private int next;

        boolean confirmed(int tick, BlockPos feet, double eyeY, OutcropSight.Find seen,
                          java.util.function.Function<BlockPos, OutcropSight.Find> observe) {
            if (tick < next || seen.state() != Blocks.SPRUCE_LOG.defaultBlockState()) return false;
            var pos = seen.pos();
            double d2 = feet.distSqr(pos);
            // Match Gather's high-log reach and the expedition's maximum approach rise.
            if (pos.getY() <= eyeY + 4.5 || pos.getY() > feet.getY() + 10 || d2 <= 100 || d2 > 256) return false;
            next = tick + 5;
            var fresh = observe.apply(pos);
            return fresh != null && pos.equals(fresh.pos()) && fresh.state() == seen.state();
        }
    }

    private boolean highSpruce(EntityPlayerMPFake p, BlockPos feet) {
        return wide && crew && item.equals("spruce_log") && stemCheck.confirmed(ticks, feet, p.getEyeY(), target, pos -> {
            if (claims.inUse(p, pos)) return null;
            var hit = Sight.ray(p, Vec3.atCenterOf(pos), Sight.RANGE);
            return Sight.hits(hit, pos) ? sight.inspect(p, hit) : null;
        });
    }

    /** Nothing but flowers, lamps or beds is made of it. */
    MaterialTrip dressing() {
        // A failed local trip is not a permanent ban on exploring for this material.
        if (crew && claims.vision.forage.localFirst(item)) {
            reach = Math.min(reach, Trim.FAR);
        }
        return this;
    }

    private int known() { return anyTimber ? TimberRange.RADIUS : KNOWN; }

    /** The site needs these as well. Whatever of them shows beside the way comes along. */
    MaterialTrip also(Wayside wayside) {
        this.wayside = wayside;
        return this;
    }

    /** A recall ends the search, but a detour already under way can still pay out. */
    void reserveWayside(Map<String, Integer> held, Map<String, Integer> pack) {
        if (wayside != null) wayside.reserve(held, pack, !recalled);
    }

    private static MaterialTrip aside(Claims claims, EntityPlayerMPFake p, Wayside.Stop stop, BlockPos from, BlockPos to) {
        var trip = new MaterialTrip(claims, p, stop.item(), stop.count(), from, to);
        trip.aside = true;
        trip.target = stop.find();
        return trip;
    }

    /** Allow walking time and detours on the wider sweeps. Keep the first local attempt short. */
    private int patience() { return reach <= ForageMap.FIRST_ROUND ? PATIENCE : 10 * reach; }

    Direction heading() { return bearing; }
    // Keep delivery legs and an actual tree approach intact. Budget one longer
    // exploration stop per outbound independent scout, even along a long coast.
    boolean canExplore() {
        return anyTimber && !returning && !explored && step == Step.OUT && child instanceof Walk;
    }
    void explored() { explored = true; }
    /** The crew has the material meanwhile. Turn round at the next safe step, without a cut or a drop left behind. */
    void recall() {
        claims.vision.forage.release(dispatch);
        recalled = true;
        if (child instanceof MaterialTrip side) side.recall();
    }
    /** It looked for the material somewhere else than where it started, and nobody called it back. */
    boolean searched() { return (outside || spent) && !recalled; }
    String item() { return item; }
    // Use distinct canopy sightings for large orders. A chart is a bearing
    // only. Gather must still see and claim a natural tree of the right wood.
    void assignGrove(EntityPlayerMPFake p) {
        // A generic canopy pixel cannot identify a mangrove. Prefer an actual
        // species report to the general chart for other woods as well.
        if (timber && !anyTimber && !wide && !item.equals("mangrove_log") && claims.vision.forage.localFirst(item)
                && p.getHealth() > 10 && p.getFoodData().getFoodLevel() > 12
                && !MealPolicy.low(p.getFoodData().getFoodLevel(),p.getHealth())
                && !claims.vision.forage.sighted(item, p.getBlockX(), p.getBlockZ(), known(), p.level().getServer().getTickCount()))
            grove = claims.supplyGrove(p);
    }

    /** On the way home with what it has. */
    boolean homebound() { return returning; }
    @Override public String skillName() { return anyTimber ? "forage" : Skill.super.skillName(); }
    @Override public boolean canResumeAway() { return timber && (child == null || child instanceof Walk); }
    @Override public String detail() {
        if ((step == Step.TIMBER || step == Step.RECOVER) && child != null) return item + " · " + child.detail();
        return (step == Step.ANIMAL || step == Step.GROW) && child != null ? child.detail() : detail;
    }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child == null) return true;
        if (step == Step.RECOVER) {
            child.stop(p);
            child = null;
            return true;
        }
        if (!child.yieldForRetreat(p)) return false;
        checkingCrown = false;
        // Walk released its inputs. Rejoin the trail from the new landing,
        // keeping the original stock baseline, trail and failed-leg budget.
        if (step == Step.EXIT || site != null && (step == Step.BACK || step == Step.DELIVER)) child = null;
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        claims.vision.forage.release(dispatch);
        stopChild(p);
        if (moss != null) moss.stop(p, bearing.getName(), due, ticks, recalled);
        if (spruce != null) spruce.end(p, null, ticks, failures);
    }

    // Changing a walking leg keeps the same report assignment.
    private void stopChild(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        Survival.inputs(p).stopMovement();
    }

    private int stock(EntityPlayerMPFake p) {
        if (anyTimber) return MenuActions.inventory(p).stream().filter(s -> HouseEnvelope.log(s.id()))
                .mapToInt(CraftPlan.Stack::count).sum();
        int have = Procure.stock(p, item);
        String ingredient = FieldMaterials.substitute(item);
        return ingredient.isEmpty() ? have : have + Procure.stock(p, ingredient) / 4;
    }

    /** Quick errands can omit Wayside. Check this order at the patch, even if the shrub can't be planted yet. */
    static boolean needsFloweringAzalea(Claims claims, BlockPos origin, int carried) {
        if (origin == null) return false;
        for (var job : claims.sites()) {
            if (!(job instanceof SchematicBuild build) || !origin.equals(build.corner()) || !build.active()) continue;
            var need = build.need();
            // The gatherer's pack may already be counted by the crew.
            return need.due().getOrDefault("flowering_azalea", 0)
                    > Math.max(carried, need.held().getOrDefault("flowering_azalea", 0));
        }
        return false;
    }

    /** Look beside our feet before the normal sweep starts at the far corner of the patch. */
    private OutcropSight.Find adjacentMoss(EntityPlayerMPFake p) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var at = p.blockPosition().below().relative(side);
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(at).add(0, .98, 0));
            if (!Sight.hits(hit, at)) continue;
            var found = sight.inspect(p, hit);
            if (found != null && sight.cut(p, found) != null) return found;
        }
        return null;
    }

    /** PickupRoute can step down into the fresh opening from at most 1.6 blocks away. */
    static boolean approachMoss(Vec3 feet, BlockPos cut) {
        return cut.getY() == (int) Math.floor(feet.y) - 1
                && Vec3.atBottomCenterOf(cut).subtract(feet).horizontalDistanceSqr() > 1.6 * 1.6;
    }

    /** Whether an empty cut can be an ordinary outcome for this request. */
    static boolean chanceCut(String item, BlockState seen) {
        var wild = WildSource.of(item);
        // A flowering shrub drops itself, but its leaves only sometimes drop a shrub.
        return item.equals("gravel") || wild != null && wild.yieldOn(StudioHarvest.id(seen)) == WildSource.Yield.CHANCE;
    }

    /** Gravel is flint one time in ten. That is picked up as well. */
    private static java.util.Set<net.minecraft.world.item.Item> drops(net.minecraft.world.item.Item drop) {
        return drop == Items.GRAVEL ? java.util.Set.of(drop, Items.FLINT) : java.util.Set.of(drop);
    }

    private Outcome run(Step next, Skill action) {
        if (moss != null && next == Step.GROW) moss.growth(Outcome.RUNNING);
        // Walking burns no sprint exhaustion. Reserve the food budget for slopes and the journey home.
        if ((timber || crew && (reach > ForageMap.FIRST_ROUND || lead != null)) && action instanceof Walk walk) walk.conserveFood();
        step = next;
        child = action;
        return Outcome.RUNNING;
    }

    private int forward(BlockPos at) {
        return (int) Math.round((at.getX() - home.getX()) * axis.x + (at.getZ() - home.getZ()) * axis.z);
    }

    private boolean supplied(EntityPlayerMPFake p) {
        if (timber) return true;
        if (item.equals("leather"))
            return Hunt.axe(p) && Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        if (item.equals("ink_sac")) return MeleeDefense.weapon(p, false) >= 0;
        if (wild != null) return StudioHarvest.slot(p, item) >= 0;
        return FieldMaterials.BANK.contains(item) || FieldTools.level(p, "pickaxe") >= 1;
    }

    private Skill herd(EntityPlayerMPFake p) {
        if (item.equals("ink_sac")) return SquidPrey.find(p, claims);
        return item.endsWith("_wool") ? StudioWool.find(p, claims, town, item) : Hunt.forRoom(p, claims, town, false);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.level() != p.level().getServer().overworld() || ++ticks > (wide ? 240000 : 120000))
            return fail("interrupted while fetching " + item);
        if (ticks == 1) moss = MossTripReport.start(p, item, crew, aside);
        if (ticks == 1) spruce = SpruceTripReport.start(p, item, wide, crew, aside);
        var feet = p.blockPosition();
        if (dispatch != null && lead != null) dispatch.passing(lead, feet.getX(), feet.getZ());
        if (wide && ticks % 20 == 1) {
            int range = (int) Math.hypot(feet.getX() - home.getX(), feet.getZ() - home.getZ());
            if (range / 128 > farthest / 128) {
                // Each new band extends a productive search. Walking back
                // and forth across the same boundary earns no extra time.
                vain = 0;
                Olympus.LOG.info("event=field_range agent={} item={} distance={} loaded={}", p.getScoreboardName(), item, range, stock(p) - start);
            }
            farthest = Math.max(farthest, range);
        }
        boolean steady = p.onGround() && !p.isInLiquid();
        if (buried && steady && !CaveAscent.underBank(p)) {
            // Out in the open for the first time: the trip begins here.
            buried = false;
            home = feet.immutable();
            path.clear();
            path.add(home);
        }
        // A place that somebody has seen is worth the way there. Nobody looks for ever for one that nobody has seen.
        if (crew && !aside && !localSand && ticks % 20 == 0 && step != Step.ASIDE && !returning && lead == null && stock(p) <= start
                && (vain += 20) > patience()) spent = true;
        int food = p.getFoodData().getFoodLevel();
        boolean needMeal = timber && (wide ? food <= 7 || food < 13 && p.getHealth() <= 12 : MealPolicy.low(food, p.getHealth()));
        // A stump or temporary lift can be gone by the time the load is down.
        if (steady && !returning && path.size() < 512 && !(wide && child instanceof Gather g && !g.canReceiveWood())
                && (path.getLast().distSqr(feet) >= 16 * 16
                || wide && Math.abs(feet.getY() - path.getLast().getY()) >= 5))
            path.add(feet.immutable());
        if (child != null) {
            if (step == Step.RECOVER && (recalled || spent || needMeal || p.getHealth() <= 10)) {
                stopChild(p);
                return Outcome.RUNNING;
            }
            if (step == Step.EXIT && (ticks > exitUntil || p.getHealth() <= 10
                    || steady && !(child instanceof Walk) && (needMeal || spent || recalled))) {
                stopChild(p);
                return Outcome.RUNNING;
            }
            // A detour can reach the working floor before its old waypoint.
            if (steady && site != null && (step == Step.BACK || step == Step.DELIVER)
                    && site.atSiteFloor(feet) && stock(p) > start && child.yieldForRetreat(p)) {
                child = null;
                return homeward(p, stock(p) - start);
            }
            // Stop for a meal or turn back at a reversible checkpoint. Never leave a pending cut or drop.
            if (needMeal && !returning && steady
                    && (child instanceof Walk || child instanceof Gather g && g.canReceiveWood())) {
                stopChild(p);
                return Outcome.RUNNING;
            }
            if ((recalled || spent) && !returning && steady && (child instanceof Walk || child instanceof Gather g && g.canReceiveWood())) {
                stopChild(p);
                reportTurn(p, recalled ? Turn.RECALL : Turn.SEARCH_TIMEOUT);
                returning = true;
                return Outcome.RUNNING;
            }
            // Gather verifies its own trunk. Do not try to walk into the crown that revealed it.
            if (timber && step == Step.APPROACH && steady
                    && (sight.byTree(feet, target.pos(), 10) || highSpruce(p, feet))) {
                stopChild(p);
                return Outcome.RUNNING;
            }
            // Incidental pickups can finish a scout's load before the current tree work ends.
            if ((anyTimber || wide) && step == Step.TIMBER && child instanceof Gather g && g.canReceiveWood()) {
                int carried = stock(p) - start;
                if (emptyGroves != null && carried > 0) emptyGroves.disable();
                if (carried >= due) {
                    stopChild(p);
                    reportTurn(p, Turn.SUCCESS);
                    returning = true;
                    return Outcome.RUNNING;
                }
            }
            // A reported stem can already be in sight while still many blocks away.
            // Yield only a reversible outward walk, never Gather or the final approach.
            if (wide && crew && timber && !anyTimber && !triedRecovery && !returning && !aside
                    && steady && ticks % 10 == 0 && p.getHealth() > 10 && !p.isUsingItem() && !p.isSwinging()
                    && (step == Step.OUT || step == Step.APPROACH && !sight.byTree(feet, target.pos(), 16))
                    && child instanceof Walk walk && claims.salvage.hasReports() && stock(p) - start < due) {
                var pickup = claims.salvage.timber(p, claims, item);
                if (pickup != null) {
                    triedRecovery = true;
                    if (walk.yieldForRetreat(p)) return run(Step.RECOVER, pickup);
                    pickup.stop(p);
                }
            }
            if (wayside != null && ticks % 2 == 1 && steady && !recalled && (step == Step.OUT || step == Step.BACK) && child instanceof Walk) {
                along = wayside.look(p, p.getYRot());
                if (along != null) {
                    var kind = Cargo.of(along.item());
                    if (departurePack != null && !returning && kind != null) {
                        stopMined = kind.mined(p);
                        stopPicked = kind.picked(p);
                    }
                    stopChild(p);
                    stalls = 0;
                    detail = "taking " + along.item() + " along";
                    return run(Step.ASIDE, aside(claims, p, along, from, to));
                }
            }
            if (step == Step.OUT && steady && ticks % 2 == 0) {
                if (animal && ticks % 20 == 0) {
                    var order = herd(p);
                    if (order != null) {
                        stopChild(p);
                        return run(Step.ANIMAL, order);
                    }
                }
                if (!animal && lead != null && ticks % 10 == 0) target = candidate(p, sight.recheck(p, lead));
                if (!animal && target == null && grove == null) target = candidate(p, sight.sweep(p, yaw));
                if (moss != null && target != null) moss.sighted();
                // Reset the horizon when the scout has climbed or descended
                // a slope. Don't walk back uphill to chase an imaginary Y.
                boolean slope = legStart != null && Math.abs(feet.getY() - legStart.getY()) >= 5
                        && legStart.atY(feet.getY()).distSqr(feet) >= 36;
                if (target != null || slope || lead != null && lead.byRoots(item, feet.getX(), feet.getZ())
                        || feet.atY(leg.getY()).distSqr(leg) <= 9 || p.getHealth() <= 10) {
                    stalls = 0;
                    stopChild(p);
                    return Outcome.RUNNING;
                }
                if (wide && timber && site != null && !outside && !returning && !aside && !recalled && !spent
                        && lead == null && grove == null && target == null && legStart != null && child instanceof Walk walk) {
                    var out = porch.look(p, site, claims);
                    if (out != null && stock(p) == start && claims.salvage.safePath(p, p.position())) {
                        var turn = porch.turn();
                        var next = TimberExit.fromPorch(p, turn == null ? feet : turn, out);
                        if (next != null && walk.yieldForRetreat(p)) {
                            exit = next;
                            exitUntil = ticks + 140;
                            detail = "leaving the porch to scout " + bearing.getName() + " for " + item;
                            if (turn != null) return run(Step.EXIT,
                                    new Walk(turn, .14).withoutTrail().roofTrip(feet).mineApproach(feet.getY(), true));
                            return run(Step.EXIT, exit.approach(feet));
                        }
                    }
                }
            }
            if (step == Step.BACK && emptyReturn != null) emptyReturn.walking(feet, steady);
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (spruce != null && step == Step.APPROACH && result == Outcome.FAILED) spruce.failedApproach();
            if (step == Step.GROW && result == Outcome.FAILED)
                Olympus.LOG.info("event=field_growth_failed agent={} item={} reason={}",
                        p.getScoreboardName(), item, child.detail());
            if (lastMossMined >= 0 && result == Outcome.FAILED && child instanceof FieldCut
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK) > lastMossMined) {
                // A broken block is not a receipt. Try the loose drop once and head home even if it is lost.
                stopChild(p);
                claims.vision.forage.release(dispatch);
                returning = true;
                if (stock(p) - start >= due || !MenuActions.hasRoom(p, Items.MOSS_BLOCK.getDefaultInstance()))
                    return Outcome.RUNNING;
                detail = "retrieving loose moss";
                return run(Step.CUT, new VillagePickup(claims, Vec3.atCenterOf(target.pos()), Items.MOSS_BLOCK,
                        p.getInventory().countItem(Items.MOSS_BLOCK)));
            }
            if (child instanceof MaterialTrip side) taken = side.stock(p) - side.start;
            if (child instanceof Gather gather) {
                if (spruce != null && step == Step.TIMBER) spruce.gathered(gather.bare(), gather.collected());
                spentSpruce = gather.spentSpruce();
                looseLeaves = 0;
            }
            boolean emptySearch = (checkingCrown || emptyGroves != null) && step == Step.TIMBER && result == Outcome.FAILED
                    && child instanceof Gather gather && gather.bare() && gather.collected() == 0
                    && steady && Farm.ready(p) && !needMeal && p.getHealth() > 10
                    && !returning && !recalled && !spent;
            if (emptyGroves != null && step == Step.TIMBER) emptyGroves.finish(emptySearch && stock(p) == 0);
            boolean exhausted = checkingCrown && emptySearch && eligibleCrown(p);
            stopChild(p);
            return finish(p, result, exhausted);
        }
        if (settle-- > 0) return Outcome.RUNNING;
        if (!steady) return ++settleWait > 120 ? fail("no safe footing while fetching " + item) : Outcome.RUNNING;
        settleWait = 0;
        int load = stock(p) - start;
        if ((food <= 14 || needMeal) && Meal.slot(p) >= 0 && ticks >= eatAfter) return run(Step.EAT, new Meal());
        int radius = lead == null ? reach : Math.max(reach, known());
        if (!returning) {
            Turn turn = Turn.checkpoint(recalled, spent || aside && ticks > STOP, load >= due,
                    needMeal || food <= (wide ? 7 : 11), p.getHealth());
            if (turn == null) turn = Turn.limit(p.getInventory().getFreeSlot(), failures,
                    cuts >= (wild == null ? 80 : wild.chance() ? 200 : Math.max(80, wild.load())),
                    ticks >= (wide ? 120000 : 55000), home.distSqr(feet) >= radius * radius);
            if (turn == null && localSand && (home.distSqr(feet) > 96 * 96 || ticks > 3200)) turn = Turn.LOCAL_LIMIT;
            if (turn == null && !supplied(p)) turn = Turn.UNSUPPLIED;
            if (turn != null) {
                reportTurn(p, turn);
                returning = true;
            }
        }
        if (returning) return homeward(p, load);
        // Re-grow ordinary meadow flowers on a witnessed patch away
        // from the build. The yield is biome-dependent; harvest only a
        // matching flower that comes into sight after using the bone meal.
        if (crew && !aside && !fertilized && target == null && load == 0
                && (item.equals("cornflower") || item.equals("poppy") || item.equals("oxeye_daisy"))
                && home.distSqr(feet) >= 24 * 24 && home.distSqr(feet) <= 96 * 96) {
            var grow = SeedPatch.grass(p, claims, "growing flowers for " + item);
            if (grow != null) {
                fertilized = true;
                return run(Step.GROW, grow);
            }
        }
        if (grove != null) {
            int dx = grove.x() - feet.getX(), dz = grove.z() - feet.getZ();
            lastRange = Math.hypot(dx,dz);
            if (stalls >= 3) {
                claims.stalledGrove(p,grove);
                grove = null;
                stalls = 0;
            } else if (lastRange <= 10) {
                grove = null;
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due-load,1,16), null, 32)
                        .ofWood(StudioTimber.species(item)).forCrew());
            } else {
                double scale = Math.min(1,24 / lastRange);
                leg = feet.offset((int)Math.round(dx*scale),0,(int)Math.round(dz*scale));
                detail = "heading to mapped grove for " + item + " · " + (int)lastRange + " blocks";
                return run(Step.OUT,new Walk(leg,3).timberTrip(feet,claims));
            }
        }
        if (animal) {
            var order = herd(p);
            if (order != null) return run(Step.ANIMAL, order);
        } else if (target == null && nearby < sight.passes()) {
            target = nearby < 0 ? adjacentMoss(p) : candidate(p, sight.near(p, nearby));
            if (moss != null && target != null) moss.sighted();
            nearby++;
            if (target != null && spentLeaf(spentSpruce, load, looseLeaves, target)) {
                // Repeat this pass next tick. A different ray in the same pass may hit a standing tree.
                sight.skip(target);
                looseLeaves++;
                nearby--;
                target = null;
            }
            if (target == null) return Outcome.RUNNING;
        }
        if (target != null) {
            pockets = null;
            if (timber && sight.byTree(feet, target.pos(), 16)) {
                // For a site the whole load is felled in one go. The way there and back costs as much as two trees.
                before = load;
                checkingCrown = load == 0 && eligibleCrown(p);
                sight.elsewhere(feet.immutable());
                if (spruce != null) spruce.handoff(target, lead);
                return run(Step.TIMBER, new Gather(claims, Math.clamp(due - load, 1, crew ? 64 : 16), null, 24)
                        .ofWood(anyTimber ? null : StudioTimber.species(item))
                        .bringSapling(wide && farthest > 64).forCrew(load == 0 ? emptyGroves : null));
            }
            mossApproach = null;
            boolean closeIn = lastMossMined >= 0 && approachMoss(p.position(), target.pos());
            if (!closeIn && p.getEyePosition().distanceTo(target.point()) <= 4.25) {
                if (!fertilized && item.equals("moss_block")) {
                    var grow = SeedPatch.moss(p, claims, target.pos());
                    int left = due - load;
                    // A final block can also give a missing shrub a chance. Keep the source
                    // only if there's somewhere visible to grow a replacement for this cut.
                    if (grow != null && (left > 1 || left == 1 && crew
                            && needsFloweringAzalea(claims, from, p.getInventory().countItem(Items.FLOWERING_AZALEA))
                            && grow.canSpreadMoss(p))) {
                        fertilized = true;
                        seed = target;
                        return run(Step.GROW, grow);
                    }
                }
                if (item.equals("honeycomb")) {
                    detail = "taking honeycomb · " + load + "/" + due;
                    return run(Step.CUT, new HoneyShear(claims, target));
                }
                var cut = sight.cut(p, target);
                if (cut == null) {
                    if (target != bankTried && target.state().is(Blocks.CLAY)) {
                        bankTried = target;
                        var stepAlongBank = sight.bankStep(p, target);
                        if (stepAlongBank != null) return run(Step.APPROACH, stepAlongBank);
                    }
                    if (moss != null) moss.accessMiss();
                    reject();
                    return Outcome.RUNNING;
                }
                var drop = wild != null ? BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item))
                        : target.state().is(Blocks.CLAY) ? Items.CLAY_BALL : target.state().getBlock().asItem();
                detail = "mining " + item + " · " + load + "/" + due;
                // Sand, clay and rock lie in beds. A person digs out what is in reach before the next step.
                if (wild == null && FieldMaterials.source(item)) return run(Step.CUT, new Seam(claims, cut, Math.ceilDiv(due - load, drop == Items.CLAY_BALL ? 4 : 1), drops(drop),
                        (body, at) -> sight.beside(body, at)));
                var harvest = new FieldCut(claims, cut, p, drop);
                if (wild != null && wild.shape() == WildSource.Shape.STALK && !item.equals("sugar_cane")) harvest.pieces();
                if (chanceCut(item, target.state())) harvest.chance();
                return run(Step.CUT, harvest);
            }
            int rise = target.pos().getY() - feet.getY();
            if (rise < -10 || rise > (item.equals("mangrove_log") ? Sight.RANGE : 10) || step == Step.APPROACH) {
                if (spruce != null) spruce.outOfRange(step == Step.APPROACH);
                if (moss != null) moss.accessMiss();
                reject();
                return Outcome.RUNNING;
            }
            detail = "approaching visible " + item;
            var approach = new Walk(target.pos().atY(feet.getY()), closeIn ? 1.1 : 1.8);
            return run(Step.APPROACH, item.equals("mangrove_log") ? approach.crossCountry(feet, claims) : approach.surfaceTrip(feet));
        }
        // The place is found, so the whole load comes from here. One look round shows whether there is more of it close by.
        if (load > 0 && load < due && !timber && !animal && looks < ROUND) {
            looks++;
            step = Step.OUT;
            target = sight.sweep(p, yaw);
            if (moss != null && target != null) moss.sighted();
            if (target != null && p.getEyePosition().distanceTo(target.point()) > MORE) target = null;
            return Outcome.RUNNING;
        }
        // Steps to and fro on a roof are no way out. Somebody else has to go.
        if (aside) return homeward(p, load);
        // A slope can replace the Walk before finish(OUT) sees the failed leg.
        // Count repeated dry starts across replans without feeding them back
        // into the next leg's ordinary failure count if it finds fresh ground.
        int repeated = 0;
        if (wide && timber && outside && load <= 0 && lead == null) {
            if (pockets == null) pockets = new ScoutPockets();
            repeated = pockets.start(feet, farthest);
        }
        int retries = Math.max(stalls, repeated);
        var turn = Turn.noTarget(load, retries, crew && !outside && path.size() == 1 && ticks > SHUT);
        if (turn != null) {
            // Check for a fresh sighting once before giving up on this pocket,
            // even during the usual 400-tick delay. Keep the four-report limit.
            if (repeated > 0 && reports < 4) {
                var guide = followReport(p, feet);
                if (guide != null) return guide;
            }
            stalls = retries;
            reportTurn(p, turn);
            return homeward(p, load);
        }
        if (!outside && path.size() > 1) {
            outside = true;
            reports = nextReport = 0;
        }
        // One short departure from the room or porch. Neither a miss nor a sideways
        // step here counts as a failed search leg or changes the original bearing.
        if (wide && timber && site != null && exitUntil == 0 && !outside) {
            exitUntil = ticks + 140;
            if (home.equals(feet)) exit = TimberExit.find(p, site, axis);
            if (exit != null) {
                detail = "leaving the house to scout " + bearing.getName() + " for " + item;
                return run(Step.EXIT, exit.approach(feet));
            }
        }
        if (!localSand && (lead != null || reports < 4 && ticks >= nextReport)) {
            var guide = followReport(p, feet);
            if (guide != null) return guide;
        }
        distance = forward(feet);
        int drift = switch (retries) { case 1 -> 12; case 2 -> -12; case 3 -> 20; case 4 -> -20; default -> 0; };
        int span = retries < 3 ? wide ? 44 : 28 : 12;
        leg = feet.offset((int) Math.round(axis.x * span - axis.z * drift), 0,
                (int) Math.round(axis.z * span + axis.x * drift));
        if (!p.level().getWorldBorder().isWithinBounds(leg)) {
            reportTurn(p, Turn.BORDER);
            return homeward(p, load);
        }
        if (!departed) {
            departed = true;
            if (!anyTimber) claims.vision.forage.localDeparture(item, bearing.get2DDataValue());
        }
        detail = "scouting " + bearing.getName() + " for " + item + " · " + Math.max(0, distance) + " blocks";
        return outward(feet);
    }

    /** Revisiting a landing three times in six legs without getting closer to the
     * same report. A long detour over fresh ground can continue. */
    static final class MossApproach {
        private final BlockPos[] starts = new BlockPos[6];
        private ForageMap.Patch report;
        private double closest;
        private int legs;

        boolean circling(ForageMap.Patch lead, BlockPos feet) {
            double range = lead.distance(feet.getX(), feet.getZ());
            if (!lead.equals(report) || range < closest) {
                report = lead;
                closest = range;
                legs = 0;
            }
            if (legs >= starts.length) {
                int prior = 0;
                for (var at : starts) if (feet.equals(at) && ++prior == 2) return true;
            }
            starts[legs++ % starts.length] = feet.immutable();
            return false;
        }
    }

    private Outcome outward(BlockPos feet) {
        var walk = new Walk(leg, 3);
        if (wide || crew && !aside && !localSand && (lead != null || reach > ForageMap.FIRST_ROUND)) {
            legStart = feet.immutable();
            return run(Step.OUT, walk.crossCountry(feet, claims));
        }
        legStart = null;
        return run(Step.OUT, walk.timberTrip(feet, claims));
    }

    // Only an actual close handoff to Gather can establish an empty named crown. A leaf
    // intercepted on the way to another square, or a direct trunk, is different evidence.
    private boolean eligibleCrown(EntityPlayerMPFake p) {
        if (!wide || !crew || anyTimber || lead == null || target == null || !sameCrown(item, lead, target)) return false;
        return open(p, target.pos()) && open(p, new BlockPos(lead.x(), lead.y(), lead.z()));
    }

    private boolean open(EntityPlayerMPFake p, BlockPos at) {
        return Protection.permits(p, at) && !claims.inYard(at) && !claims.building(at)
                && !claims.inUse(p, at) && !claims.harvesting(p, at);
    }

    static boolean sameCrown(String log, ForageMap.Patch report, OutcropSight.Find seen) {
        var pos = seen.pos();
        return log.endsWith("_log") && report.item().equals(log.replace("_log", "_leaves"))
                && (report.x() >> 3) == (pos.getX() >> 3) && (report.z() >> 3) == (pos.getZ() >> 3)
                && !seen.state().getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && BuiltInRegistries.BLOCK.getKey(seen.state().getBlock()).getPath().equals(report.item());
    }

    // Filter the leaf hit, not the coordinate. A stem in its place is immediately usable.
    private OutcropSight.Find candidate(EntityPlayerMPFake p, OutcropSight.Find seen) {
        if (wide && timber && !anyTimber && seen != null
                && bareLeaf(claims.vision.forage, item, seen, p.level().getServer().getTickCount())) return null;
        return seen;
    }

    static boolean bareLeaf(ForageMap map, String log, OutcropSight.Find seen, int now) {
        return !seen.state().getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && map.bareCanopy(log, seen.pos().getX(), seen.pos().getZ(), now);
    }

    /** Walk toward an observed patch in short surface legs. Search again when close, and retire empty leads. */
    private Outcome followReport(EntityPlayerMPFake p, BlockPos feet) {
        var map = claims.vision.forage;
        int now = p.level().getServer().getTickCount();
        if (lead != null && (map.retired(lead)
                || lead.item().endsWith("_leaves") && map.bareCanopy(item, lead.x(), lead.z(), now))) {
            map.release(dispatch);
            lead = null;
            stalls = 0;
            return Outcome.RUNNING;
        }
        if (lead == null) {
            scanningRoots = false;
            lead = map.lead(item, feet.getX(), feet.getZ(), home.getX(), home.getZ(),
                    Math.max(reach, known()), now, dispatch);
            if (lead == null) { nextReport = ticks + 400; return null; }
            pockets = null;
            reports++;
            if (spruce != null) spruce.report(lead);
            if (moss != null) moss.report(lead.item());
            stalls = 0;
        }
        lastRange = lead.distance(feet.getX(), feet.getZ());
        if (!map.approachCarpet(dispatch, lastRange, now, stalls >= 3 && lastRange > 3.5)) {
            lead = null;
            stalls = 0;
            nextReport = ticks + 400;
            return Outcome.RUNNING;
        }
        var at = new BlockPos(lead.x(), lead.y(), lead.z());
        boolean shut = !outside && stalls >= 3;
        if (shut) {
            // Leave by the other side before trying reports again.
            reports = 4;
            map.release(dispatch);
        }
        if (shut || map.abandonReport(dispatch, item, lead, now, stalls,
                !p.level().getWorldBorder().isWithinBounds(at) || Protection.blocked(p.level(), at)
                || claims.building(at) || claims.inYard(at) || !timber && claims.nearSettlement(at))) {
            lead = null;
            stalls = 0;
            return Outcome.RUNNING;
        }
        if (!animal) target = candidate(p, sight.recheck(p, lead));
        if (moss != null && target != null) moss.sighted();
        if (target != null) return Outcome.RUNNING;
        // Keep the report's travel radius through one look up from the bank.
        // A local trip may already be well beyond its unaided search radius.
        if (lead.byRoots(item, feet.getX(), feet.getZ()) && !scanningRoots) {
            scanningRoots = true;
            nearby = 0;
            return Outcome.RUNNING;
        }
        if (scanningRoots || lastRange <= 3.5) {
            // Moss naturally grows both azalea forms. In a witnessed flower patch use one dose
            // to try to renew the local variety. Credit only pickups from subsequent real cuts.
            if (!fertilized) {
                var grow = lead.item().equals("moss_block") && item.endsWith("azalea") ? SeedPatch.moss(p, claims, at)
                        : item.endsWith("_tulip") && lead.item().endsWith("_tulip")
                        ? SeedPatch.grass(p, claims, "growing flowers for " + item) : null;
                if (grow != null) {
                    fertilized = true;
                    return run(Step.GROW, grow);
                }
            }
            map.checked(item, lead, now);
            map.release(dispatch);
            lead = null;
            if (!scanningRoots) nearby = 0;
            scanningRoots = false;
            return Outcome.RUNNING;
        }
        // A fresh sight or a close inspection above takes precedence. One scout's
        // route around a bank says nothing about access from another direction.
        if (crew && item.equals("moss_block") && item.equals(lead.item())) {
            if (mossApproach == null) mossApproach = new MossApproach();
            if (mossApproach.circling(lead, feet)) {
                reportTurn(p, Turn.BLOCKED_ROUTE);
                return homeward(p, stock(p) - start);
            }
        }
        double scale = Math.min(1, 26 / lastRange);
        leg = feet.offset((int) Math.round((lead.x() - feet.getX()) * scale), 0,
                (int) Math.round((lead.z() - feet.getZ()) * scale));
        detail = "checking reported " + lead.item() + " for " + item + " · " + (int) lastRange + " blocks";
        return outward(feet);
    }

    private Outcome finish(EntityPlayerMPFake p, Outcome result, boolean exhausted) {
        switch (step) {
            case EXIT -> {
                // Confirm the far side only after reaching the threshold or high tread.
                var opening = exit;
                exit = null;
                if (result == Outcome.SUCCESS && opening != null && ticks < exitUntil
                        && porch.atTurn(p, site, claims, opening.down()) && stock(p) == start
                        && claims.salvage.safePath(p, p.position())
                        && opening.equals(TimberExit.fromPorch(p, p.blockPosition(), opening.down()))) {
                    exit = opening;
                    return run(Step.EXIT, exit.approach(p.blockPosition()));
                }
                if (result == Outcome.SUCCESS && opening != null && p.onGround() && !p.isInLiquid()
                        && p.blockPosition().equals(opening.threshold()) && ticks < exitUntil) {
                    var next = opening.beyond(p);
                    if (next != null) return run(Step.EXIT, next);
                }
            }
            case OUT -> {
                double moved = grove != null ? lastRange - Math.hypot(grove.x()-p.getX(),grove.z()-p.getZ())
                        : lead == null ? forward(p.blockPosition()) - distance
                        : lastRange - lead.distance(p.getBlockX(), p.getBlockZ());
                stalls = moved < 3 ? stalls + 1 : 0;
            }
            // Recheck actual stock at the ordinary checkpoint. Keep the sighting if the pile vanished.
            case RECOVER -> { return Outcome.RUNNING; }
            case APPROACH -> {
                if (result == Outcome.FAILED) {
                    if (moss != null) moss.accessMiss();
                    reject();
                }
            }
            case EAT -> eatAfter = ticks + 100;
            case ASIDE -> {
                if (departurePack != null && !returning && taken != 0) {
                    var kind = Cargo.of(along.item());
                    cargo = kind == null ? Receipt.INVALID : cargo.settle(kind, along.count(), result, taken,
                            kind.mined(p) - stopMined, kind.picked(p) - stopPicked);
                }
                Olympus.LOG.info("event=wayside agent={} item={} got={} due={} on the way for {}", p.getScoreboardName(), along.item(), taken, along.count(), item);
                wayside.left(along, taken, p.blockPosition());
                if (departurePack != null && !returning && !recalled && !spent && !aside && !anyTimber
                        && cargo.kind() != null && cargo.kind().item.equals(along.item())
                        && YardFiring.paidStop(along.count(), taken, cargo.units(),
                                Procure.stock(p, along.item()) - departurePack.getOrDefault(along.item(), 0),
                                stock(p), lead != null || grove != null || target != null)) {
                    for (var job : claims.sites()) {
                        if (job instanceof SchematicBuild build && build.corner().equals(from)
                                && build.needsKilnCargo(p, this, along.item(), taken)) {
                            wayside = null;
                            recall(); // Use the ordinary meal, safe footing and return checks.
                            break;
                        }
                    }
                }
                settle = 3;
            }
            case BACK, DELIVER -> {
                stalls = returnMisses(stalls, result, step == Step.DELIVER ? site : null, p.blockPosition());
                if (stalls == 0) emptyReturn = null;
                else if (stalls >= RETURN_LIMIT || step == Step.BACK && emptyReturn != null && emptyReturn.stuck(stalls)) {
                    int load = stock(p) - start;
                    if (stalls >= RETURN_LIMIT || load <= 0) {
                        if (moss != null) moss.returned(MossTripReport.End.RETURN_BLOCKED, load);
                        return fail("return route blocked " + (load > 0 ? "while carrying " + load + " " : "without ") + item);
                    }
                }
            }
            case CUT -> {
                if (result == Outcome.FAILED) reject();
                else {
                    cuts++;
                    nearby = looks = 0;
                    target = null;
                    settle = 3;
                }
            }
            case ANIMAL -> {
                if (result == Outcome.FAILED) failures++;
                settle = 10;
            }
            case GROW -> {
                if (moss != null) moss.growth(result);
                nearby = 0;
                if (result == Outcome.SUCCESS && seed != null) {
                    sight.skip(seed);
                    if (due - (stock(p) - start) == 1) {
                        lastMossMined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK);
                        nearby = -1; // One adjacent look before the usual first pass.
                    }
                }
                target = null;
                seed = null;
                settle = 6;
            }
            case TIMBER -> {
                checkingCrown = false;
                int load = stock(p) - start;
                if (load <= 0) {
                    sight.elsewhere(null);
                    if (exhausted && load == 0) {
                        claims.vision.forage.checked(item, lead, p.level().getServer().getTickCount(), true);
                        if (spruce != null) spruce.retired();
                        claims.vision.forage.release(dispatch);
                        lead = null;
                        target = null;
                        nearby = stalls = 0;
                    } else {
                        if (spruce != null) spruce.gatherRejected();
                        reject();
                    }
                } else if (crew && !recalled && Groves.another(due, load, before, ++groves)) {
                    target = null;
                    nearby = 0;
                } else {
                    reportTurn(p, recalled ? Turn.RECALL : load >= due ? Turn.SUCCESS : Turn.PARTIAL);
                    returning = true;
                }
                settle = 5;
            }
        }
        return Outcome.RUNNING;
    }

    private void reject() {
        if (target != null) sight.skip(target);
        target = null;
        // Only the failed target has already had an approach.
        if (step == Step.APPROACH) step = Step.OUT;
        failures++;
    }

    static final int RETURN_LIMIT = 5;

    // A partial crossing is still a missed leg. Only a finished walk (on
    // the working floor for a delivery) can renew the failed-leg budget.
    static int returnMisses(int misses, Outcome result, SchematicBuild floor, BlockPos feet) {
        return result == Outcome.SUCCESS && (floor == null || floor.atSiteFloor(feet)) ? 0 : misses + 1;
    }

    private final HomeAttempt homeAttempt = new HomeAttempt();

    /** Spend the fourth walk on a fresh bearing to the actual departure.
     * Remember dispatch across a retreat, even if the walk never finished. */
    static final class HomeAttempt {
        private boolean spent;
        private BlockPos from;
        private int lastStalls;

        BlockPos goal(List<BlockPos> trail, BlockPos feet, SchematicBuild site, int load, int stalls, boolean wideTimber) {
            // A retreat can replan the same failed leg without earning another skip.
            boolean newMiss = stalls > lastStalls;
            lastStalls = stalls;
            var prior = from;
            from = null;
            if (wideTimber && site != null && load <= 0) {
                var home = trail.getFirst();
                if (home.distSqr(feet) <= 9) return null;
                if (!spent && stalls == 3 && trail.size() > 1) {
                    spent = true;
                    from = feet.immutable();
                    return home;
                }
                // Rejoin a real earlier landing after a partial detour.
                // Distance gained alone cannot erase the intervening climb.
                if (prior != null && home.distSqr(feet) < home.distSqr(prior)) rejoin(trail, feet);
            }
            return returnGoal(trail, feet, site, load, stalls, newMiss);
        }

        // The direct walk must settle inside the three-block departure
        // sphere even after rounding the player's position to a block.
        double radius() { return from == null ? 2.5 : 2; }
    }

    // Check only recorded footfalls (at most 512) and keep the climb over a ridge.
    private static void rejoin(List<BlockPos> trail, BlockPos feet) {
        for (int i = 1; i < trail.size() - 1; i++) {
            var point = trail.get(i);
            if (Math.abs(point.getY() - feet.getY()) <= 1 && point.distSqr(feet) <= 16) {
                trail.subList(i, trail.size()).clear();
                break;
            }
        }
    }

    /** The first entry is the actual departure. A loaded site trip may reach
     * its floor without ever passing back through that point. */
    static BlockPos returnGoal(List<BlockPos> trail, BlockPos feet, SchematicBuild site, int load, int stalls) {
        return returnGoal(trail, feet, site, load, stalls, true);
    }

    private static BlockPos returnGoal(List<BlockPos> trail, BlockPos feet, SchematicBuild site, int load,
                                       int stalls, boolean newMiss) {
        if (site != null && load > 0) {
            if (site.atSiteFloor(feet)) return null;
            if (site.away(feet) <= 12 || stalls >= 3) return site.arrival(feet);
            rejoin(trail, feet);
        } else if (trail.getFirst().distSqr(feet) <= 9) return null;
        while (trail.size() > 1 && trail.getLast().distSqr(feet) <= 16) trail.removeLast();
        if (newMiss && stalls == 2 && trail.size() > 1) trail.removeLast();
        return site != null && load > 0 && trail.size() == 1 ? site.arrival(feet) : trail.getLast();
    }

    /** A fresh Walk loses the previous walk's pocket. Two long failures on
     * the same bank need not send an empty scout across the channel again. */
    static final class EmptyReturn {
        private BlockPos anchor;
        private int ticks;

        void walking(BlockPos feet, boolean steady) {
            // Moving beyond a breadcrumb's radius or gaining a dry step is progress.
            if (anchor == null || anchor.distSqr(feet) > 16 || steady && feet.getY() > anchor.getY()) {
                anchor = feet.immutable();
                ticks = 0;
            }
            ticks++;
        }

        boolean stuck(int misses) { return misses >= 2 && ticks >= HoleWatch.Stay.PACING; }
    }

    private Outcome homeward(EntityPlayerMPFake p, int load) {
        // The trip that stopped here goes on by itself.
        if (aside) return load > 0 ? Outcome.SUCCESS : fail("no more " + item + " here");
        if (!returning || step != Step.BACK && step != Step.DELIVER && step != Step.EAT) stalls = 0;
        returning = true;
        var feet = p.blockPosition();
        boolean carrying = site != null && load > 0;
        var goal = homeAttempt.goal(path, feet, site, load, stalls, wide && timber);
        if (goal == null) {
            if (moss != null) moss.returned(MossTripReport.End.HOME, load);
            if (load <= 0) {
                if (recalled) {
                    detail = "called back from the search for " + item;
                    return Outcome.SUCCESS;
                }
                if (anyTimber) claims.missedTimber(p, previousMisses);
                return fail("returned without " + item + " from " + bearing.getName() + (spent ? ", nothing in " + vain + " ticks" : ""));
            }
            if (!anyTimber) claims.vision.forage.found(item);
            detail = carrying ? "reached the house floor with " + load + " " + item : "returned with " + load + " toward " + item;
            return Outcome.SUCCESS;
        }
        var end = carrying ? site.arrival(feet) : home;
        if (wide && timber && load <= 0 && emptyReturn == null) emptyReturn = new EmptyReturn();
        if (load > 0) emptyReturn = null;
        if (carrying) wayside = null;
        boolean last = carrying && goal.equals(end);
        detail = (load <= 0 ? "returning without " + item : "bringing " + load + " " + item + (carrying ? " to the house floor" : " back"))
                + " · " + (int) Math.sqrt(end.distSqr(feet)) + " blocks to go";
        double radius = last ? (stalls == 0 ? 4 : 0.45) : homeAttempt.radius();
        return run(last ? Step.DELIVER : Step.BACK, new Walk(goal, radius).timberReturn(feet, claims));
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }
}
