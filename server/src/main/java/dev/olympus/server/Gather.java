package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** A harvest is credited only after server break confirmation and a matching inventory increase. */
final class Gather implements Skill {
    private enum Stage { SCAN, SCOUT, APPROACH, BREAK, PICKUP, STEP_DOWN, REPLANT, LIFT, RECLAIM, REJOIN, UNMASK, LOOK_ROUND }
    private Skill step;
    private BlockPos temporary;
    private Treetops.Tree tree;
    private boolean returning;
    /** Looks taken around a tree we came back to. None until we stand there. */
    private int looks, adopted;
    /** This tree has been climbed down from once. */
    private Treetops.Tree descended;
    private boolean lowering;
    private boolean extending;
    private boolean reachedOverLip;
    /** The last log that was cut to make room for a step. */
    private BlockPos cleared;
    private int borrowed;
    /** The house lays the logs of this pack at once, and the rest of the tree is for later, see {@link SmallOrder#hurries}. */
    private boolean hurried, leaving;
    private final LargeTrees largeTrees = new LargeTrees();

    /** From the next log on. The way down, the logs of the pole and what lies in view below still belong to it. */
    void hurry() { hurried = true; }

    Gather resume(Treetops.Tree unfinished) {
        tree = unfinished;
        column = tree.pole();
        stump = tree.steps.isEmpty() ? tree.base : tree.steps.peekLast();
        drop = tree.wood.asItem();
        returning = true;
        looks = reviewed = 0;
        aside = null;
        transition(Stage.REJOIN);
        return this;
    }

    private final Claims claims;
    private final CanopyStep leaves;
    private TimberCut cut;
    private final boolean targeted;
    private Workshop.BenchJob bench;
    private PickupRoute benchRoute;
    private final Set<BlockPos> skipped = new HashSet<>();
    /** Trunk cells we walked into the opened column to look at. Look once per cell. */
    private Walk lead;
    private boolean followed;
    private int scouted;
    /** A high log we could not stand under, but can reach from the current stance. */
    private BlockPos fromBelow;
    private boolean striding;
    private double strideY;
    /** The trunk that no way led up to. */
    private BlockPos noWayUp;
    private final BankSides banks = new BankSides();
    /** Leaves opened on the way into one trunk column. */
    private LeafShake tunnel;
    private BlockPos tunnelColumn;
    private final java.util.ArrayDeque<BlockPos> branchFalls = new java.util.ArrayDeque<>();
    private Navigator navigator = new Navigator();
    private final TrunkWalk trunkWalk = new TrunkWalk();
    /** The walk that climbs under branches, once the ordinary one found no way to this trunk. */
    private Navigator climb;
    /** Whether the walk to a hidden trunk still comes closer. A trunk 20 blocks off takes longer than one time limit for all allows. */
    private Nearing nearing;
    /** Ticks without coming a block closer before a walk to a trunk ends, and the longest time a jump down a bank takes. */
    private static final int COMING = 90, LANDING = 20;
    /** Ticks since the feet last touched the ground. */
    private int aloft;
    /** How the last walk to a trunk nobody has cut yet ended. Only for the log. */
    private Navigator.Result walked;
    private final Scout scout;
    private Survey survey = new Survey();
    private Survey ahead;
    private Stage stage;
    private BlockPos target;
    private BlockPos lastBroken;
    /** Ticks in one pickup without any of our own logs in sight. */
    private int unseen;
    /** The first tick on which the hand may start on another block. */
    private int rested;
    private BlockPos column;
    private BlockPos paidSpruce;
    private Replant replant;
    // MaterialTrip requests a spare sapling only on wide expeditions beyond 64 blocks.
    private boolean returnSapling;

    Gather bringSapling(boolean needed) {
        returnSapling = needed;
        return this;
    }

    boolean distantTimber() {
        return returnSapling && supply && species != null && !local() && !targeted;
    }

    private int replantAttempts;
    private BlockPos stump;
    private BlockPos landing;
    private BlockState expected;
    private Item drop;
    private int before;
    private int collected;
    private int outstanding;
    private TimberDrops.Lot timber;
    /** Where to look from for a witnessed drop hidden from the stance beside the broken block. */
    private TimberSweep lookouts;
    private LeafShake nurseryLeaves;
    private int nurserySettle;
    private int ticks;
    private int stageTicks;
    private int attempts;
    /** How many logs this tree had yielded when its skipped logs last got a second try. */
    private int reviewed;
    /** Spots around a trunk that did not show its first log yet, and the one we are walking to. */
    private final java.util.Set<BlockPos> sides = new java.util.HashSet<>();
    private BlockPos aside;
    /** Sides of the stump that turned out to be closed on the way down. */
    private final java.util.Set<BlockPos> shut = new java.util.HashSet<>();
    private int interruptions;
    private final Groves.Misses misses = new Groves.Misses();
    private int benchWait;
    private Direction side;
    private ItemStack tool;
    private float progress;
    private String reason = "";

    int collected() { return collected; }

    /** The survey has no pending swing or pickup. Keep assigned trunks and partial loads intact. */
    boolean availableForCrew() {
        return !targeted && stage == Stage.SCAN && collected == 0 && outstanding == 0 && stump == null;
    }

    /** An independent scout can turn back during the walk to a vantage point.
     * Never abandon a chosen trunk, a paid drop, a stump or a partial delivery. Only {@link #hurry} leaves a tree, on record. */
    boolean canRegroup() {
        return collected == 0 && bench == null && canReceiveWood();
    }

    boolean canReceiveWood() {
        return !targeted && (stage == Stage.SCAN || stage == Stage.SCOUT && scout.travelling())
                && outstanding == 0 && stump == null && replant == null;
    }

    /** Looks all round since the last tree that showed none. */
    private int views;

    /**
     * No tree here is free, and nothing is begun. From here on it only walks about for another view. Whoever has just come takes a
     * second look from a few steps on, since a crown can hang down to the ground in front of its own trunk.
     */
    boolean strays() { return stage == Stage.SCOUT && canReceiveWood() && views >= (collected > 0 || passes ? 1 : 2); }
    private boolean ranging;
    private boolean supply;
    /** Logs that were in the pack for the same errand before this grove. */
    private int carried;
    /** Whether another grove is known that is worth the walk, asked when only a large tree stands here for a small order. */
    private java.util.function.BooleanSupplier others;
    /** It leaves the large tree to somebody who needs more. */
    private boolean passes;
    /** The trees of the last look round still stand, all but the one just felled. */
    private boolean known;
    /** Logs in hand at the last look round. Without a new one in between, the next look starts afresh. */
    private int counted;
    private boolean starter;
    private BlockPos localOrigin;
    private int nurseryReserve = -1;
    private BlockPos nurseryReplacement;
    private boolean bare;
    private String species;

    Gather ofWood(String wood) {
        species = wood;
        survey.ofWood(wood);
        return this;
    }

    private boolean requestedWood(BlockState state) {
        return species == null || net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock()).getPath().equals(species + "_log");
    }

    /** Assist a busy schematic scout with one visible tree, without opening a second expedition. */
    static Gather localTree(Claims claims, BlockPos origin, String species) {
        var cut = new Gather(claims, 1, null, 16).ofWood(species);
        cut.localOrigin = origin.immutable();
        return cut;
    }

    /** Only the tree grown from this job's confirmed planting. */
    static Gather nursery(Claims claims, BlockPos planting, String wood, int reserve) {
        var cut = localTree(claims, planting, wood);
        cut.nurseryReserve = reserve;
        return cut;
    }

    boolean nurseryCut() { return lastBroken != null; }
    BlockPos nurseryReplacement() { return nurseryReplacement; }

    /** It only looks for a tree close to a site. */
    boolean local() { return localOrigin != null; }

    /** It has looked all around and there is no tree. Any other failure says nothing about the place. */
    boolean bare() { return bare; }

    /** A later rejected approach may have changed column since the last receipt. */
    BlockPos spentSpruce() { return bare ? paidSpruce : null; }

    Gather forCrew(EmptyGroves empty) {
        scout.remember(empty);
        return forCrew();
    }

    /** Keep searching from witnessed bearings throughout a long house order. */
    Gather forCrew() {
        supply = true;
        ranging = true;
        scout.supply();
        return this;
    }

    /** @param others whether the crew knows of other trees not far from here */
    Gather unless(java.util.function.BooleanSupplier others) {
        this.others = others;
        return this;
    }

    /** The same trip goes on after a short stop, with everything it has seen and given up on. */
    Gather goOn(EntityPlayerMPFake player, int total) {
        cut = new TimberCut(total, cut.finishColumn());
        rescan(player);
        return this;
    }

    /** Small shelter orders can retry a lost log without opening a long forest trip. */
    Gather forStarter() {
        starter = true;
        return this;
    }

    Gather search(int bearing) {
        scout.searchBearing(bearing);
        ranging = true;
        return this;
    }

    private boolean inaccessible;
    boolean inaccessible() { return inaccessible; }
    /** What it is at, for the times of a trip. */
    TripTimes.Phase phase() {
        return switch (stage) {
            case PICKUP -> TripTimes.Phase.PICKUP;
            case SCAN, SCOUT, LOOK_ROUND -> TripTimes.Phase.LOOK;
            default -> TripTimes.Phase.CUT;
        };
    }
    /** The times of the trip that this is part of, or null. Only for the log. */
    private TripTimes times;
    Gather carrying(int logs) {
        carried = logs;
        return this;
    }

    /** Leaves every tree within so many blocks of a finished house alone. */
    Gather keepOff(int margin) {
        this.margin = margin;
        return this;
    }
    private int margin;

    Gather timed(TripTimes times) {
        this.times = times;
        return this;
    }
    private TripTimes.Part part() {
        if (tunnel != null && tunnel.active() || stage == Stage.UNMASK) return TripTimes.Part.LEAVES;
        return switch (stage) {
            case BREAK -> lowering ? TripTimes.Part.DOWN : TripTimes.Part.SWING;
            case LIFT -> TripTimes.Part.CLIMB;
            case STEP_DOWN, RECLAIM -> TripTimes.Part.DOWN;
            case REPLANT -> TripTimes.Part.PLANT;
            default -> lowering ? TripTimes.Part.DOWN : TripTimes.Part.STEP;
        };
    }
    boolean lostPickup() { return outstanding > 0 && stage == Stage.PICKUP; }

    Gather(Claims claims, int requested, BlockPos target) {
        this(claims, requested, target, 120);
    }

    static Gather pack(Claims claims, BlockPos table, Workshop.BenchJob owner) {
        var gather = new Gather(claims, 1, table);
        gather.bench = java.util.Objects.requireNonNull(owner);
        gather.benchRoute = new PickupRoute();
        return gather;
    }

    Gather(Claims claims, int requested, BlockPos target, int range) {
        this(claims, requested, target, range, target == null);
    }

    Gather(Claims claims, int requested, BlockPos target, int range, boolean finishColumn) {
        scout = target == null && finishColumn ? Scout.timber(range, claims) : new Scout(range, target == null ? claims : null);
        this.claims = claims;
        this.leaves = new CanopyStep(claims);
        this.cut = new TimberCut(requested, finishColumn && target == null);
        this.targeted = target != null;
        this.target = target;
        this.stage = targeted ? Stage.APPROACH : Stage.SCAN;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (bench != null && !bench.owns(player, target)) return fail("portable table ownership lost");
        if (times != null && phase() == TripTimes.Phase.CUT) {
            times.cut(part());
            if (MaterialTrip.idle(player)) times.stood(part());
        }
        // Swim enforces its own timeout. A channel must not spend the entire approach budget.
        boolean crossing = scout.crossing() != null || (lead != null || step instanceof Walk) && Swim.deliberate(player);
        if (++ticks > patience() || !crossing && stageTicks++ > (stage == Stage.REJOIN || lead != null ? 1000 : 400))
            return fail("timeout");
        // Starvation may have hurt the miner during crafting. Finish packing
        // only the bench this escape just placed within arm's reach.
        boolean ownBench = bench != null && bench.escaping() && player.isAlive()
                && player.blockPosition().distSqr(target) <= 2;
        if (player.isPassenger() || player.isSleeping() || player.isInWater() && !crossing || player.isOnFire()
                || player.isInLava() || !ownBench && (player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0)
                || player.containerMenu != player.inventoryMenu) return fail("unsafe or busy");
        return switch (stage) {
            case REJOIN -> rejoin(player);
            case SCAN -> scan(player);
            case SCOUT -> {
                if (lead != null) {
                    var walked = lead.tick(player);
                    if (walked == Outcome.RUNNING) yield Outcome.RUNNING;
                    lead.stop(player);
                    lead = null;
                    Olympus.LOG.info("event=timber_lead agent={} result={}", player.getScoreboardName(), walked);
                    survey.lookAgain();
                    skipped.clear();
                    attempts = 0;
                    transition(Stage.SCAN);
                    yield Outcome.RUNNING;
                }
                if (!crossing && followLead(player)) yield Outcome.RUNNING;
                if (ranging && scout.travelling()) {
                    if (ahead == null) ahead = new Survey().ofWood(species);
                    if (supply || collected == 0) ahead.travelling(player);
                    else ahead.timberSweep(player);
                }
                var progress = scout.tick(player, survey);
                if (progress == Outcome.FAILED) {
                    if (ranging && !supply && collected == 0 && species == null && player.onGround()
                            && Farm.ready(player)) claims.missedTimber(player);
                    bare = true;
                    yield fail("no reachable unclaimed trunk in surveyed area");
                }
                if (progress == Outcome.SUCCESS) {
                    if (ahead == null) survey.lookAgain();
                    else {
                        ahead.recallFoliage(survey);
                        survey = ahead;
                        ahead = null;
                    }
                    skipped.clear();
                    attempts = 0;
                    transition(Stage.SCAN);
                }
                yield Outcome.RUNNING;
            }
            case APPROACH -> approach(player);
            case LOOK_ROUND -> lookRound(player);
            case LIFT, RECLAIM, UNMASK -> step(player);
            case BREAK -> mine(player);
            case PICKUP -> pickup(player);
            case STEP_DOWN -> stepDown(player);
            case REPLANT -> plant(player);
        };
    }

    /** A giant trunk has many times the logs of an oak. Allow for every log it has yielded. */
    private int patience() { return 4500 + cut.minimum() * 440 + (tree == null ? 0 : tree.cut.size() * 60); }

    /** An empty-handed search that keeps finding nothing follows a teammate's fresh
     * timber report instead, as a person would walk over to where others are cutting.
     * The report is a destination only. Every log there must still be seen. */
    private boolean followLead(EntityPlayerMPFake player) {
        if (targeted || supply || !ranging || followed || collected > 0 || outstanding > 0 || tree != null
                || stump != null || bench != null || (scouted += 1) < 300 || scouted % 100 != 0 || !player.onGround()) return false;
        var tip = claims.timberTip(player);
        if (tip == null) return false;
        followed = true;
        scout.stop(player);
        var goal = new BlockPos(tip.x(), tip.y(), tip.z());
        Olympus.LOG.info("event=timber_lead agent={} to={} after={}", player.getScoreboardName(), goal.toShortString(), scouted);
        lead = new Walk(goal, 3.5).timberTrip(player.blockPosition(), claims);
        stageTicks = 0;
        return true;
    }

    private Outcome rejoin(EntityPlayerMPFake player) {
        if (tree == null || !Protection.permits(player, column) || claims.building(column)
                || claims.inYard(column)) return leave(player, "old trunk unavailable");
        if (step != null) {
            var result = step.tick(player);
            if (result == Outcome.RUNNING) return result;
            step.stop(player);
            step = null;
            if (result != Outcome.SUCCESS) return leave(player, "cannot return to tree");
        } else if (looks == 0 && !tree.trunk(player.blockPosition())
                && Vec3.atCenterOf(column).subtract(player.position()).horizontalDistance() > 2.5) {
            // Returning to the old swing position at the foot of a hill
            // reproduces the same blind spot. Aim for our own cleared root.
            var destination = tree.stance == null || tree.cut.contains(column) || !column.equals(tree.root)
                    ? column : tree.stance.atY(column.getY());
            step = new Walk(destination, 2).timberTrip(player.blockPosition(), claims);
            return Outcome.RUNNING;
        }
        if (!claims.tree(player, column, this)) return leave(player, "tree in use");
        if (looks == 0) {
            // Somebody else may have come, or the worker fell off the paid logs. Whatever is left of them gets cut
            // from the ground like the rest of the trunk.
            if (stump != null && (!tree.steps.isEmpty() && !player.blockPosition().equals(stump.above())
                    || !Protection.permits(player, stump) || claims.inYard(stump) || claims.building(stump)
                    || !Treetops.Tree.visible(player, stump) || !player.level().getBlockState(stump).is(tree.wood)
                    || !claims.tree(player, stump, this))) {
                tree.abandonSteps();
                stump = null;
            }
            tree.lookAgain(player, TreeShape.LIMIT);
            tree.strike(pos -> !tree.trunk(pos) && survey.joinery(player, pos));
        }
        // Logs that were hidden when the last worker left may show from here. A big crown takes a few looks.
        if (looks++ < 4 && !tree.look(player, claims, survey, 96)) return Outcome.RUNNING;
        return nextCrown(player);
    }

    /** A tree this job came back for is out of reach. An order for wood goes on elsewhere. */
    private Outcome leave(EntityPlayerMPFake player, String cause) {
        if (returning) return fail(cause);
        Olympus.LOG.info("event=tree_left agent={} root={} cause={}", player.getScoreboardName(), column.toShortString(), cause);
        stump = null;
        return rescan(player);
    }

    /** Finish a tree somebody left standing close by before starting another one. */
    private boolean adopt(EntityPlayerMPFake player) {
        if (targeted || nurseryReserve >= 0 || !cut.finishColumn() || adopted >= 2 || outstanding > 0 || stump != null) return false;
        var found = claims.treetops.adopt(player, claims, this, species,
                localOrigin == null ? player.blockPosition() : localOrigin, localOrigin == null ? 24 : 16);
        if (found == null) return false;
        adopted++;
        resume(found);
        returning = false;
        return true;
    }

    /** Standing on the saved stump or on a paid step, above the ground around the tree. */
    private boolean raised(EntityPlayerMPFake p) {
        return tree != null && (!tree.steps.isEmpty() || stump != null && p.blockPosition().equals(stump.above()));
    }

    /** A log we can reach now or after walking or lifting, without leaving a lift for it. */
    private boolean attainable(EntityPlayerMPFake p, BlockPos pos) {
        if (raised(p)) return tree.spans(pos) && pos.getY() >= p.getBlockY() - 1;
        // From the ground, a low log is a short walk away. A high one needs the lift.
        return pos.getY() < p.getBlockY() + 4 || tree.spans(pos);
    }

    private Outcome nextCrown(EntityPlayerMPFake p) {
        if (tree != null) {
            tree.look(p, claims, survey, 192);
            tree.seen.keySet().removeIf(pos -> tree.vanished(p, pos));
            leaving = hurried && (leaving || rests(p));
            if (leaving && !tree.seen.isEmpty()) return raised(p) || temporary != null ? descend(p) : leaveRest(p);
            BlockPos chosen = null;
            do {
                if (chosen != null) skipped.add(chosen);
                // Prefer reachable lower branches before climbing to the next level.
                chosen = null;
                double best = Double.POSITIVE_INFINITY;
                for (var entry : tree.seen.entrySet()) {
                    var pos = entry.getKey();
                    if (skipped.contains(pos) || !Protection.permits(p, pos) || claims.inYard(pos)
                            || claims.building(pos) || !attainable(p, pos) || !Treetops.Tree.visible(p, pos)) continue;
                    var state = p.level().getBlockState(pos);
                    // A saved page knows the wood, not which way a limb runs.
                    if (state != entry.getValue() && state.is(tree.wood)) entry.setValue(state);
                    if (state != entry.getValue()) { skipped.add(pos); continue; }
                    double distance = Vec3.atCenterOf(pos).distanceToSqr(p.getEyePosition());
                    double score = distance + (!tree.trunk(pos) && distance > 4.3 * 4.3 ? 32 : 0);
                    if (score < best) { chosen = pos; best = score; }
                }
            } while (chosen != null && !claims.tree(p, chosen, this));
            if (chosen != null) {
                if (stump == null && occupiedByWorker(p, chosen)
                        && (tree.trunk(chosen) || tree.seen.get(chosen) == tree.wood.defaultBlockState())) {
                    // The pickup can put us on the newly sighted base.
                    // Step onto checked ground before taking that last log.
                    tree.base = stump = chosen;
                    return descend(p);
                }
                return pursue(chosen);
            }
            if (stump != null) return descend(p);
            // What was in the way before may be gone by now. Another pass needs a new cut to justify it.
            if (!tree.seen.isEmpty() && tree.cut.size() > reviewed) {
                reviewed = tree.cut.size();
                skipped.removeAll(tree.seen.keySet());
                attempts = 0;
                return nextCrown(p);
            }
            if (p.onGround()) for (var pos : java.util.List.copyOf(tree.seen.keySet())) {
                if (!Protection.permits(p, pos) || claims.inYard(pos) || claims.building(pos) || !claims.tree(p, pos, this)
                        || !tree.movePole(p, claims, pos)) continue;
                // Whatever the trunk could not reach deserves a second try from here.
                Olympus.LOG.info("event=tree_limb agent={} root={} limb={} from={} remaining={}", p.getScoreboardName(),
                        tree.root.toShortString(), pos.toShortString(), tree.pole().toShortString(), tree.seen.size());
                column = tree.pole();
                skipped.removeAll(tree.seen.keySet());
                attempts = 0;
                return pursue(pos);
            }
            if (p.onGround() && outstanding == 0 && tree.seen.isEmpty() && (aside = tree.viewpoint(p, claims)) != null) {
                navigator = new Navigator();
                transition(Stage.LOOK_ROUND);
                return Outcome.RUNNING;
            }
            if (downFirst(p)) return Outcome.RUNNING;
            if (!tree.seen.isEmpty()) {
                claims.treetops.remember(p, tree);
                Olympus.LOG.info("event=tree_pending agent={} root={} remaining={} skipped={}",
                        p.getScoreboardName(), tree.root.toShortString(), tree.seen.size(), skipped.size());
                tree.seen.keySet().forEach(scout::reject);
                tree = null;
                return returning || cut.satisfied(collected) ? Outcome.SUCCESS : rescan(p);
            }
            // A lift may have moved to a limb. Replant beside the original trunk.
            if (!tree.trunk(tree.root)) column = tree.root;
            tree = null;
        }
        if (beginPlanting(p)) return Outcome.RUNNING;
        return returning || cut.satisfied(collected) ? Outcome.SUCCESS : rescan(p);
    }

    /** Whether the rest of this tree is more than the call may wait for. One pass over the logs on record. A log beside the worker is cut before it leaves. */
    private boolean rests(EntityPlayerMPFake p) {
        return SmallOrder.leaves(tree.seen.size(), tree.seen.keySet().stream().anyMatch(log -> !tree.near(log)
                && Vec3.atCenterOf(log).distanceToSqr(p.getEyePosition()) > 4.3 * 4.3));
    }

    /** The page keeps the logs that show from here, and the stump stays as the first step up for whoever comes back. */
    private Outcome leaveRest(EntityPlayerMPFake p) {
        if (stump != null) tree.base = stump;
        stump = null;
        Olympus.LOG.info("event=tree_later agent={} root={} cut={} remaining={} base={} collected={}", p.getScoreboardName(),
                tree.root.toShortString(), tree.cut.size(), tree.seen.size(), tree.base != null, collected);
        claims.treetops.remember(p, tree);
        tree = null;
        return Outcome.SUCCESS;
    }

    /**
     * A rescue or a retreat can leave a worker on top of the crown, with the lower half of the trunk under the leaves. From up
     * there none of it shows, and five visits in a row ended without a cut. Down to the ground first, once for each tree.
     */
    private boolean downFirst(EntityPlayerMPFake p) {
        if (descended == tree || raised(p) || outstanding > 0 || !TreeDescent.stranded(p)
                || tree.seen.keySet().stream().noneMatch(pos -> pos.getY() < p.getBlockY() - 1)) return false;
        descended = tree;
        Olympus.LOG.info("event=tree_down agent={} root={} at={} remaining={}", p.getScoreboardName(), tree.root.toShortString(),
                p.blockPosition().toShortString(), tree.seen.size());
        skipped.removeAll(tree.seen.keySet());
        attempts = looks = 0;
        step = new TreeDescent(claims);
        transition(Stage.REJOIN);
        return true;
    }

    private Outcome lookRound(EntityPlayerMPFake p) {
        if (stageTicks < 100 && navigator.tick(p, Vec3.atBottomCenterOf(aside), .5) == Navigator.Result.WALKING)
            return Outcome.RUNNING;
        navigator.stop(p);
        aside = null;
        return nextCrown(p);
    }

    private Outcome pursue(BlockPos log) {
        target = log;
        expected = tree.seen.get(log);
        navigator = new Navigator();
        transition(Stage.APPROACH);
        return Outcome.RUNNING;
    }

    /** A low crown walls its trunk off at head height. Open the next natural leaf on the
     * straight line to the column, as a person pushes into the bush, a few per column. */
    private boolean tunnel(EntityPlayerMPFake p, BlockPos toward) {
        var key = new BlockPos(toward.getX(), 0, toward.getZ());
        if (tunnel == null || !key.equals(tunnelColumn)) {
            if (tunnel != null) tunnel.stop(p);
            tunnel = new LeafShake(claims);
            tunnelColumn = key;
        }
        var leaf = LeafShake.inTheWay(p, toward, 2);
        if (leaf == null || !tunnel.clear(p, leaf)) return false;
        navigator.stop(p);
        return true;
    }

    /**
     * The ordinary walk wants three free blocks over the feet before it steps up. Under trees there are often only two, which is
     * all that a jump of one block takes. Look again with the rule of long walks before giving a tree up, once for each walk.
     */
    private boolean underBranches(EntityPlayerMPFake p) {
        if (navigator == climb || targeted || lowering) return false;
        navigator.stop(p);
        navigator = climb = new Navigator().country();
        return true;
    }

    /** The crown of a small tree hangs over the bank it stands on. Cut the leaves that keep us from stepping up, eight at most. */
    private boolean crownOverStep(EntityPlayerMPFake p) {
        if (!p.onGround()) return false;
        opener(p, target);
        for (var cell : CrownStep.over(p.getX(), p.getY(), p.getZ(), column)) {
            if (!p.level().getBlockState(cell).is(BlockTags.LEAVES) || !tunnel.clear(p, cell)) continue;
            navigator.stop(p);
            Olympus.LOG.info("event=crown_step agent={} root={} leaf={} cut={}", p.getScoreboardName(), column.toShortString(), cell.subtract(column).toShortString(), tunnel.shakes());
            return true;
        }
        return false;
    }

    /** The logs of a tree that was cut from below lie one step up, under the same low crown. Up there its next leaf can still hang between. */
    private boolean upToDrops(EntityPlayerMPFake p, Navigator.Result result) {
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return false;
        if (underBranches(p)) return true;
        if (targeted || lowering || column == null) return false;
        return column.getY() > p.getY() + .5 ? crownOverStep(p) : column.closerThan(p.blockPosition(), 3) && tunnel(p, column);
    }

    /** One small allowance of cut foliage for each log or stance. */
    private void opener(EntityPlayerMPFake p, BlockPos key) {
        if (tunnel != null && key.equals(tunnelColumn)) return;
        if (tunnel != null) tunnel.stop(p);
        tunnel = LeafShake.toward(claims, key);
        tunnelColumn = key.immutable();
    }

    /** The first log can be hidden from one side only, by a pod, a neighbour's limb or a root. Walk round to it. */
    private boolean walkRound(EntityPlayerMPFake p) {
        if (targeted || tree != null || lowering || stump != null || column == null || !p.onGround()
                || claims.building(column) || claims.inYard(column)
                || Vec3.atCenterOf(target).subtract(p.position()).horizontalDistance() > 8) return false;
        if (aside == null) {
            if (sides.size() >= 5) return false;
            aside = Treetops.Tree.spotBeside(p, claims, target, sides::contains);
            if (aside == null) return false;
            sides.add(aside);
        }
        if (navigator.tick(p, Vec3.atBottomCenterOf(aside), .3) != Navigator.Result.WALKING) {
            navigator.stop(p);
            aside = null;
        }
        return true;
    }

    /** A log seen through its crown: punch the natural leaf in front of it, as a player would, then cut. */
    private boolean leafInFront(EntityPlayerMPFake p) {
        if (targeted || lowering) return false;
        var root = tree == null ? column : tree.root;
        if (root == null) return false;
        if (tree == null && (!Sight.spots(p, target) || claims.building(target) || claims.inYard(target)
                || !p.level().getBlockState(target).is(BlockTags.OVERWORLD_NATURAL_LOGS)
                || !requestedWood(p.level().getBlockState(target)) || survey.post(p, root))) return false;
        opener(p, target);
        if (tunnel.untangle(p)) {
            navigator.stop(p);
            return true;
        }
        for (var point : new Vec3[] {Vec3.atCenterOf(target), Vec3.atBottomCenterOf(target).add(0, 0.012, 0),
                Treetops.Tree.nearFace(p, target)}) {
            var hit = Sight.ray(p, point, Sight.RANGE);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) continue;
            var pos = hit.getBlockPos();
            // A grown leaf may go wherever it stands in the way: in a wood the crowns of two trees meet. Vines and moss farther off
            // stay. Foliage beside a recorded limb belongs to that limb, however far it reaches.
            if (pos.equals(target) || (tree == null || pos.distChessboard(target) > 3)
                    && (Math.abs(pos.getX() - root.getX()) > 4 || Math.abs(pos.getZ() - root.getZ()) > 4)
                    && !LeafShake.natural(p.level().getBlockState(pos))) continue;
            if (tunnel.clear(p, pos, point)) {
                navigator.stop(p);
                return true;
            }
        }
        return false;
    }

    private Outcome scan(EntityPlayerMPFake player) {
        if (stageTicks == 1 && adopt(player)) return Outcome.RUNNING;
        if (known) {
            known = false;
            if (stand(player)) return Outcome.RUNNING;
            survey.lookAgain();
        }
        if (ranging && (supply || collected == 0)) {
            // Whoever has walked to a grove has it in front. The look round took 62 ticks at each of 47 loads, and the tree was seen in the first twenty.
            if (supply) survey.facing(player);
            if (!survey.covered() && !survey.horizon(player)) {
                if (supply && survey.front()) stand(player, true);
                return Outcome.RUNNING;
            }
        } else if (!survey.timberSweep(player)) return Outcome.RUNNING;
        if (stand(player)) return Outcome.RUNNING;
        if (localOrigin != null) {
            bare = true;
            return fail("no unclaimed tree in sight of the site");
        }
        views++;
        // Record the completed empty scan before Scout releases its nearby chart mark.
        scout.surveyed(player, lastBroken != null || collected > 0);
        transition(Stage.SCOUT);
        return Outcome.RUNNING;
    }

    /**
     * Take the nearest tree that the last look round has shown and that still shows from here. One that somebody has just given up
     * comes last. In a crew, whoever failed at it leaves it alone for a while, and everyone does once two have: they look for another.
     */
    private boolean stand(EntityPlayerMPFake player) { return stand(player, false); }

    /** @param front only a part of the look round is done, and nobody settles for a second choice yet */
    private boolean stand(EntityPlayerMPFake player, boolean front) {
        var unsure = new java.util.LinkedHashSet<BlockPos>();
        var givenUp = new java.util.LinkedHashSet<BlockPos>();
        var large = new java.util.LinkedHashSet<BlockPos>();
        boolean laden = supply && SmallOrder.laden(carried + collected);
        boolean picky = laden || supply && SmallOrder.picky(cut.minimum(), collected, FieldTools.level(player, "axe") >= 1);
        int now = player.level().getServer().getTickCount();
        for (var seen : survey.trees(player, claims)) {
            if (localOrigin != null && (seen.distSqr(localOrigin) > 16 * 16 || !Sight.spots(player, seen))) continue;
            if (!requestedWood(player.level().getBlockState(seen))) continue;
            // A coarse pitch sweep from uphill can skip a clearly visible bottom log.
            // Verify the lower face directly before deciding whether to save a stump.
            var pos = seen;
            for (int i = 0; i < 3 && pos.getY() >= player.getBlockY(); i++) {
                var below = pos.below();
                if (!Protection.permits(player, below) || !Sight.spots(player, below)
                        || player.level().getBlockState(below) != player.level().getBlockState(pos)) break;
                pos = below;
            }
            // A fork with a clear gap under it also looks like a trunk of its own.
            // Follow the visible wood down to the log the whole tree stands on.
            var foot = Treetops.Tree.foot(player, claims, survey, pos);
            boolean limbs = supply && largeTrees.large(foot.pos(), survey.large(foot.pos()));
            if (supply && claims.vision.givenUp.closed(foot.pos(), now, player.getUUID())) continue;
            // Another limb can hide the trunk behind this one. First take a tree whose foot is in view.
            if (claims.vision.givenUp.times(foot.pos(), now) > 0) givenUp.add(foot.pos());
            else if (picky && limbs) large.add(foot.pos());
            else if (!foot.sure()) unsure.add(foot.pos());
            else if (begin(player, foot.pos())) return true;
        }
        if (front) return false;
        for (var pos : unsure) if (begin(player, pos)) return true;
        if (!large.isEmpty()) {
            boolean home = laden || SmallOrder.enough(carried + cut.minimum(), carried + collected);
            passes = !home && collected == 0 && others != null && others.getAsBoolean();
            Olympus.LOG.info("event=large_tree agent={} at={} due={} have={} home={} passes={}", player.getScoreboardName(), large.getFirst().toShortString(), cut.minimum(), collected, home, passes);
            if (home || passes) return false;
        }
        for (var pos : large) if (begin(player, pos)) return true;
        for (var pos : givenUp) if (begin(player, pos)) return true;
        return false;
    }

    /** Commit to the tree standing on this log, unless it is taken, protected or joined to a building. */
    private boolean begin(EntityPlayerMPFake player, BlockPos pos) {
        if (nurseryReserve >= 0 && !localOrigin.equals(pos)) return false;
        if (skipped.contains(pos) || scout.rejected(pos) || claims.building(pos) || claims.inYard(pos) || margin > 0 && claims.besideHouse(pos, margin)
                || survey.post(player, pos) || banks.same(pos, player.blockPosition()) || !claims.tree(player, pos, this)) return false;
        target = pos;
        column = pos.immutable();
        noWayUp = null;
        reachedOverLip = false;
        sides.clear();
        aside = null;
        if (cut.keepStump(player.getBlockY(), pos.getY(), beyond(player, pos))
                && Sight.sees(player, pos.above()) && Protection.permits(player, pos.above())
                && player.level().getBlockState(pos) == player.level().getBlockState(pos.above())
                && claims.tree(player, pos.above(), this)) {
            // Leave the bottom log as a real one-block step until the crown is down.
            stump = pos;
            target = pos.above();
        }
        interruptions = views = 0;
        transition(Stage.APPROACH);
        return true;
    }

    /** The trunk goes on above what an arm reaches from its foot. The lowest log then stays as a step until the end. */
    private boolean beyond(EntityPlayerMPFake p, BlockPos foot) {
        var top = foot.above(TimberRun.OVERHEAD + 1);
        return survey.tall(foot) && Sight.spots(p, top) && p.level().getBlockState(top).is(p.level().getBlockState(foot).getBlock());
    }

    /**
     * The next log of this tree that comes down without waiting for the last ones, or null. Looks at no more logs than the tree has on record.
     * By hand only at a tree that comes down whole from the ground. A swing then takes sixty ticks, and the last log is in the pack long before it ends.
     */
    private BlockPos along(EntityPlayerMPFake p) {
        if (targeted || lowering || leaving || tree == null || !tree.steps.isEmpty() || !cut.finishColumn() || !p.onGround() || outstanding >= TimberRun.LOOSE
                || !MenuActions.hasRoom(p, new ItemStack(drop, outstanding + 1))) return null;
        var floor = stump == null ? tree.root : stump.above();
        if (!p.getMainHandItem().is(ItemTags.AXES) && !(low(tree.seen.keySet(), floor) && low(tree.cut, floor))) return null;
        var places = new java.util.ArrayList<BlockPos>();
        var logs = new java.util.ArrayList<TimberRun.Log>();
        for (var entry : tree.seen.entrySet()) {
            var pos = entry.getKey();
            int rise = pos.getY() - floor.getY();
            if (skipped.contains(pos) || rise > TimberRun.OVERHEAD || !Protection.permits(p, pos) || claims.inYard(pos) || claims.building(pos)
                    || occupiedByWorker(p, pos) || !Treetops.Tree.visible(p, pos) || p.level().getBlockState(pos) != entry.getValue()) continue;
            var face = workFace(p, pos);
            places.add(pos);
            logs.add(new TimberRun.Log(rise, tree.trunk(pos), face == null ? Double.POSITIVE_INFINITY : p.getEyePosition().distanceTo(face)));
        }
        int gap = tree.moved() || !tree.cut.contains(floor) ? 0 : tree.cut.contains(floor.above()) ? 2 : 1;
        int next = TimberRun.next(logs, gap);
        return next < 0 || !claims.tree(p, places.get(next), this) ? null : places.get(next);
    }

    /** Whether the arm reaches another log of this tree without a further step up. Looks at no more logs than the tree has on record. */
    private boolean fromThisStep(EntityPlayerMPFake p) {
        for (var log : tree.seen.keySet()) if (!skipped.contains(log) && log.getY() < p.getBlockY() + TimberRun.HIGH
                && Vec3.atCenterOf(log).distanceToSqr(p.getEyePosition()) <= TimberRun.SWING * TimberRun.SWING) return true;
        return false;
    }

    private boolean low(java.util.Collection<BlockPos> logs, BlockPos floor) {
        for (var pos : logs) if (!TimberRun.low(pos.getY() - floor.getY(), tree.trunk(pos))) return false;
        return true;
    }

    private boolean beginPlanting(EntityPlayerMPFake p) {
        if (targeted || !cut.finishColumn() || replantAttempts >= 16 || ticks + 115 > patience())
            return false;
        if (nurseryReserve >= 0) {
            if (collected == 0 || !localOrigin.equals(column)) return false;
            replant = Replant.nursery(claims, species, localOrigin);
            if (replant != null) replant.afterHarvest(nurseryReserve);
        } else {
            // Regular site errands can reach the same forest as a long expedition.
            boolean spare = returnSapling || supply && "spruce".equals(species);
            replant = Replant.plan(p, claims, column, drop, spare);
        }
        if (replant == null) return false;
        claims.release(this);
        replantAttempts++;
        transition(Stage.REPLANT);
        return true;
    }

    private Outcome plant(EntityPlayerMPFake p) {
        var result = replant.tick(p);
        if (result == Outcome.RUNNING) return result;
        if (nurseryReserve >= 0 && result == Outcome.SUCCESS) nurseryReplacement = replant.plantedAt();
        replant.stop(p);
        replant = null;
        // A sapling never counts as timber, and a rejected planting cannot erase verified logs.
        if (returning || cut.satisfied(collected)) return Outcome.SUCCESS;
        return rescan(p);
    }

    /** Looking through a two-high opening, the overhead leaves can obscure a
     * crown's centre while its underside is in plain sight. Verify the same
     * face for continuation, aiming and each subsequent tick of the break. */
    private Vec3 workFace(EntityPlayerMPFake player, BlockPos pos) {
        if (tree != null && !tree.trunk(pos)) {
            var face = Treetops.Tree.nearFace(player, pos);
            if (Sight.hits(Sight.ray(player, face), pos)) return face;
        }
        var center = Vec3.atCenterOf(pos);
        if (Sight.hits(Sight.ray(player, center), pos)) return center;
        if (targeted) return null;
        if (pos.getY() > player.getEyeY()) {
            var bottom = Vec3.atBottomCenterOf(pos).add(0, 0.012, 0);
            if (Sight.hits(Sight.ray(player, bottom), pos)) return bottom;
        }
        return Treetops.Tree.openFace(player, pos, point -> Sight.ray(player, point));
    }

    /**
     * A trunk log seen through the crown can still have leaves between it and a side stance's swing. The
     * column we cut ourselves is the one place with a clear swing straight up, and the trunk lift starts
     * there. Its floor while we stand outside it, or null.
     */
    private BlockPos columnFloor(EntityPlayerMPFake p) {
        if (tree == null || targeted || lowering || temporary != null || tree.moved() || !tree.trunk(target)
                || target.getY() <= p.getEyeY()) return null;
        var floor = stump == null ? tree.root : stump.above();
        if (Vec3.atBottomCenterOf(floor).subtract(p.position()).horizontalDistance() < 0.5
                && Math.abs(p.getY() - floor.getY()) < 0.6) return null;
        // Only up an opening we cut, from the floor to just below the log.
        for (int y = floor.getY(); y < target.getY(); y++) if (!tree.cut.contains(floor.atY(y))) return null;
        if (!Protection.permits(p, floor) || claims.inYard(floor) || claims.building(floor)) return null;
        return floor;
    }

    private Outcome approach(EntityPlayerMPFake player) {
        if (scout.crossing() != null) {
            var result = scout.swimToBank(player);
            if (result == Outcome.FAILED) return fail("could not reach the far bank");
            if (result == Outcome.SUCCESS) transition(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        if (tree != null && !tree.steps.isEmpty() && !player.onGround()) return Outcome.RUNNING;
        if (tunnel != null && tunnel.active()) {
            if (tunnel.tick(player) != Outcome.RUNNING) navigator.stop(player);
            return Outcome.RUNNING;
        }
        // One awkward log may cost its own turn, never the rest of the tree.
        if (tree != null && !lowering && stageTicks > 300) return retry(player, "no way to it in time");
        aloft = player.onGround() ? 0 : aloft + 1;
        var point = workFace(player, target);
        // From inside the trunk nothing hides the rest of it, and what falls lands on the worker. One step comes before cutting leaves.
        if (point == null && Protection.permits(player, target)) {
            var inside = columnFloor(player);
            if (inside != null) {
                var result = navigator.tick(player, Vec3.atBottomCenterOf(inside), 0.25);
                if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED) return Outcome.RUNNING;
                navigator.stop(player);
            }
        }
        if (point == null && Protection.permits(player, target)) {
            // Walk up to the first natural screen or the lip of a hill.
            // Hold one landing height through a jump. Every swing below
            // still requires a fresh, clear ray.
            if (nearing == null) nearing = new Nearing(COMING);
            if (!targeted && tree == null && column != null && !claims.building(column) && !claims.inYard(column)
                    && !nearing.lost(Vec3.atCenterOf(column).distanceTo(player.position()), stageTicks)) {
                boolean screened = player.getEyePosition().distanceToSqr(Vec3.atCenterOf(target)) > 4.3 * 4.3
                        && Sight.spots(player, target);
                // A snow lip can hide a previously observed foot. Move closer on land,
                // but only the original clear sight can authorize a water crossing.
                boolean snow = !screened && stump == null && outstanding == 0 && !lowering && temporary == null
                        && (player.onGround() || striding)
                        && SnowApproach.toward(player, claims, this, column, target, stageTicks);
                // Whoever stands above a trunk has its crown or the lip of the bank before them, and walks down to it.
                boolean uphill = !snow && climbsTo(player);
                if (!striding || player.onGround()) strideY = snow ? player.getY() : uphill ? column.getY() : Math.min(column.getY(), player.getY() + (screened ? 0 : 1));
                var goal = Vec3.atBottomCenterOf(column).with(Direction.Axis.Y, strideY);
                var result = navigator.tick(player, goal, screened || snow ? 2.6 : 1.1);
                walked = result;
                if (uphill && staysBelow(player, result)) return Outcome.RUNNING;
                striding = result == Navigator.Result.WALKING;
                if (striding || result != Navigator.Result.ARRIVED && underBranches(player)) return Outcome.RUNNING;
                if (screened && crossForTree(player, goal, result)) return Outcome.RUNNING;
            }
            if (leafInFront(player)) return Outcome.RUNNING;
            var floor = columnFloor(player);
            if (floor != null) {
                var result = navigator.tick(player, Vec3.atBottomCenterOf(floor), 0.3);
                if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
                navigator.stop(player);
                // Look again from inside, or open the low crown that walls off the column.
                if (result == Navigator.Result.ARRIVED || tunnel(player, floor)) return Outcome.RUNNING;
            }
        }
        // The spot chosen beside a remaining log shows another side of it. Go there before giving up.
        if (point == null && tree != null && tree.moved() && tree.steps.isEmpty() && stump == null && !lowering
                && player.onGround() && Vec3.atBottomCenterOf(tree.pole()).subtract(player.position()).horizontalDistance() > .35) {
            if (navigator.tick(player, Vec3.atBottomCenterOf(tree.pole()), .3) == Navigator.Result.WALKING) return Outcome.RUNNING;
            navigator.stop(player);
        }
        // A leaf behind the reachable part of the crown cannot be punched
        // from down here. Walk or lift toward a still-visible log first.
        if (point == null && tree != null && !lowering && Protection.permits(player, target)
                && target.getY() >= player.getY() + 4
                && player.getEyePosition().distanceTo(Treetops.Tree.nearFace(player, target)) > 4.3
                && Treetops.Tree.visible(player, target)) point = Vec3.atCenterOf(target);
        if (point == null || !Protection.permits(player, target)) {
            if (point == null && tree != null && !targeted && stump == null && !lowering && tunnel(player, target))
                return Outcome.RUNNING;
            if (point == null && Protection.permits(player, target) && walkRound(player)) return Outcome.RUNNING;
            // Nobody can cut a leaf in the middle of a jump. Land first, then look again.
            if (point == null && !targeted && aloft > 0 && aloft < LANDING) return Outcome.RUNNING;
            return retry(player, "blocked or hidden");
        }
        var state = player.level().getBlockState(target);
        boolean trunk = state.is(BlockTags.OVERWORLD_NATURAL_LOGS);
        if (!targeted && (!trunk || !requestedWood(state) || claims.inYard(target) || claims.building(target)
                || tree != null && !state.is(tree.wood))) return retry(player, "trunk changed");
        if (bench != null && !state.is(Blocks.CRAFTING_TABLE)) return fail("portable table changed");
        if (!(trunk ? claims.tree(player, target, this) : claims.acquire(player, target, bench == null ? this : bench))) {
            return retry(player, "target claimed");
        }
        if (expected != null && state != expected) return abandon(player, "target changed");
        if (lowering && !safeLowering(player)) return fail("lost timber step");
        expected = state;
        // From a ridge we may have seen only the crown. As we descend, recheck
        // the column before the first swing so the drop cannot land on its own trunk.
        if (!targeted && !lowering && stump == null && outstanding == 0 && target.equals(column)
                && target.getY() >= player.getBlockY() && lowerLog(player)) return Outcome.RUNNING;
        if (bench != null) drop = Items.CRAFTING_TABLE;
        else if (trunk) drop = state.getBlock().asItem();
        else if (targeted && state.is(Blocks.STONE)) drop = Items.COBBLESTONE;
        else if (targeted && state.is(Blocks.DEEPSLATE)) drop = Items.COBBLED_DEEPSLATE;
        else return abandon(player, "only visible logs or stone may be mined");
        if (occupied(player)) {
            if (bench != null) return waitForBench(player);
            return retry(player, "cannot mine footing");
        }
        boolean branch = tree != null && !tree.trunk(target);
        // A trunk on top of a bank is no log high up in a tree. Under it there is only the hill.
        boolean climbs = !targeted && tree == null && stump == null && !lowering && climbsTo(player);
        boolean overhead = !targeted && !climbs && target.getY() >= player.getY() + 5;
        // Once on a paid lift, stay close enough to intercept top logs
        // before they bounce over the crown onto a neighbouring ledge.
        boolean high = overhead && (target.getY() > player.getEyeY() + 4.5
                || tree != null && !branch && !tree.steps.isEmpty() && !lowering);
        // An elevated worker stays centred on the paid support even when
        // reaching sideways. A branch is never used as an unseen landing.
        double span = branch ? swing(player, point) : player.getEyePosition().distanceTo(point);
        boolean raised = raised(player);
        boolean overreach = !targeted && !lowering && tree != null
                && (target.getY() >= player.getY() + 4 && (!player.isWithinBlockInteractionRange(target, 0)
                || branch && span > 4.3)
                // Another step brings a limb beside us closer until it is level with our eyes.
                || raised && branch && target.getY() >= player.getY() + 2 && span > 4.3);
        var anchor = stump == null ? column : stump;
        if ((overhead || overreach) && !target.equals(fromBelow) && (branch ? Vec3.atCenterOf(anchor) : point)
                .subtract(player.position()).horizontalDistance() > (high || overreach ? 0.15 : 0.32)) {
            // A high log's bottom face can be within normal reach even when its centre isn't.
            // Walk directly under it, stepping onto the saved stump when available.
            var goal = Vec3.atBottomCenterOf(branch ? anchor : target).with(Direction.Axis.Y, stump == null ? player.getY() : stump.getY() + 1);
            // If a ledge stops the first hop and the log is already in
            // reach, cut it from this side instead of retrying that jump.
            if (stump == null && !high && !overreach && player.isWithinBlockInteractionRange(target, 0))
                navigator.singleHop();
            var result = navigator.tick(player, goal, high || overreach ? 0.12 : 0.25);
            if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (result != Navigator.Result.ARRIVED && stump == null && !lowering && tree != null
                    && tunnel(player, branch ? anchor : target)) return Outcome.RUNNING;
            // A tree on a ledge above us has no stance underneath at our level. A log
            // already in reach is cut from here; its drop falls down the open column.
            if (result != Navigator.Result.ARRIVED && (stump != null || lowering || tree == null
                    || !player.isWithinBlockInteractionRange(target, 0) || target.getY() < player.getEyeY()))
                return retry(player, "cannot approach canopy " + result);
            navigator.stop(player);
            fromBelow = target.immutable();
        }
        // From a tree crown, descend before breaking a lower log whose drops could fall out of reach.
        // Judge reach from the ground. At the top of a step-up jump the eyes are a block
        // higher, so the log looked close enough to stop walking; the worker then landed
        // short and jumped again, bobbing on the spot. Finish the step in the air instead.
        // What stands one step above us and in reach is cut from here. Higher up a bank climb first, because the logs land on the
        // ledge. Two of them were lost and the tree left half cut when somebody cut from four blocks below without a way up.
        boolean uphill = !targeted && tree == null && column != null && column.getY() > player.getY() + 1.25
                && Vec3.atCenterOf(column).subtract(player.position()).horizontalDistance() > 1.7;
        boolean far = uphill || !player.onGround() && striding || span > 4.3;
        if (!overhead && !overreach && (far || (!targeted && player.getY() > target.getY() + 1.25))) {
            if (tree != null && !tree.steps.isEmpty()) return retry(player, "beyond this lift");
            // Keep the goal height chosen at takeoff while airborne.
            if (player.onGround() || !striding) strideY = climbs ? column.getY() : !targeted && tree == null
                    ? Math.min(player.getY() + 1, target.getY()) : Math.min(player.getY(), target.getY());
            var goal = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, strideY);
            var result = navigator.tick(player, goal, 1.65);
            walked = result;
            if (climbs && staysBelow(player, result)) return Outcome.RUNNING;
            striding = result == Navigator.Result.WALKING;
            if (striding) return Outcome.RUNNING;
            if (underBranches(player) || column != null && column.getY() > player.getY() + .5 && crownOverStep(player)) return Outcome.RUNNING;
            if (crossForTree(player, goal, result)) return Outcome.RUNNING;
            return retry(player, "out of reach " + result);
        }
        striding = false;
        navigator.stop(player);
        // Wait for the previous walk's momentum to settle before swinging beside a slope, and before a step is set under the feet.
        if (!player.onGround() || !targeted && player.getDeltaMovement().horizontalDistance() > 0.035
                && (high || overreach || !besideTrunk() || !TrunkWalk.slidesOut(player))) return Outcome.RUNNING;
        if ((high || overreach) && tree != null && !lowering && temporary == null
                && tree.steps.size() < 28 && tree.trunk(player.blockPosition())
                && (stump == null || player.blockPosition().equals(stump.above()))
                && player.getInventory().countItem(drop) > 0) {
            // The call came on the way up to this log. No further step for it, and first what has fallen.
            if (hurried && rests(player)) {
                if (outstanding == 0) return nextCrown(player);
                leaving = true;
                target = lastBroken;
                transition(Stage.PICKUP);
                return Outcome.RUNNING;
            }
            var feet = player.blockPosition().immutable();
            opener(player, feet);
            // Grass and moss carpets fill the very cell the first step needs.
            if (tunnel.untangle(player) || Sight.curtain(player.level().getBlockState(feet)) && tunnel.clear(player, feet))
                return Outcome.RUNNING;
            if (claims.building(feet) || claims.inYard(feet) || !Protection.permits(player, feet)
                    || !Protection.permits(player, feet.below()) || Place.occupied(player, feet)
                    || !Sight.sees(player, feet.below()) || !player.level().getBlockState(feet).isAir()
                    || stump != null && !player.level().getBlockState(feet.below()).is(tree.wood))
                return retry(player, "no safe trunk lift");
            if (headroom(player)) return Outcome.RUNNING;
            var over = overHead(player);
            if (over != null) return pursue(over);
            // Reuse a paid log. The first jump leases the opening, never a
            // new cell beyond this one tree. Descend only by undoing our steps.
            claims.vacateTrunk(player, feet, this);
            extending = true;
            temporary = feet;
            String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(drop).getPath();
            step = new Place(claims, id, feet).timber(true);
            transition(Stage.LIFT);
            return Outcome.RUNNING;
        }
        if (high && stump == null && cut.finishColumn() && outstanding == 0
                && target.getY() <= player.getEyeY() + 5.5 && player.getInventory().countItem(Items.DIRT) > 0) {
            // An abandoned crown has no stump. Check for an exit before spending a real dirt block.
            var feet = player.blockPosition().immutable();
            if (!feet.equals(target.atY(feet.getY())) || claims.building(feet) || claims.inYard(feet)
                    || !Protection.permits(player, feet) || landingBeside(player, feet, shut) == null)
                return retry(player, "no safe crown step");
            temporary = feet;
            step = new Place(claims, "dirt", feet).raiseSpan();
            transition(Stage.LIFT);
            return Outcome.RUNNING;
        }
        if (!Navigator.face(player, point, 28)) return Outcome.RUNNING;
        var hit = Sight.aim(player, target, point);
        if (hit == null) {
            if (interruptions > 0 && stageTicks <= 25 || walkRound(player)) return Outcome.RUNNING;
            return retry(player, "no clear swing");
        }
        var inventory = player.getInventory();
        if (inventory.getFreeSlot() < 0 && inventory.getSlotWithRemainingSpace(new ItemStack(drop)) < 0) {
            return fail("inventory full");
        }
        if (!equip(player, state) || !player.hasCorrectToolForDrops(state)) return fail("missing suitable tool");
        // The client holds the button for five ticks after a block before it starts on the next one.
        if (ticks < rested) return Outcome.RUNNING;
        if (outstanding == 0) before = inventory.countItem(drop);
        tool = player.getMainHandItem().copy();
        side = hit.getDirection();
        progress = 0;
        transition(Stage.BREAK);
        action(player, Action.START_DESTROY_BLOCK);
        swing(player);
        return Outcome.RUNNING;
    }

    /** Outside the trunk's own opening, foliage hangs over a lift. Clear the leaf our head would hit. */
    private boolean headroom(EntityPlayerMPFake p) {
        var key = p.blockPosition();
        for (int rise = 2; rise <= 3; rise++) {
            var leaf = key.above(rise);
            if (!Sight.sees(p, leaf) || !LeafShake.natural(p.level().getBlockState(leaf))) continue;
            opener(p, key);
            return tunnel.clear(p, leaf);
        }
        return false;
    }

    /**
     * A log of the trunk that leaves no room to jump onto the next step, or null. From the ground it may have been struck off as out of reach, and
     * then each limb that the step was for went the same way. From here it is right overhead. Each one is asked for once.
     */
    private BlockPos overHead(EntityPlayerMPFake p) {
        for (int rise = 2; rise <= 3; rise++) {
            var log = p.blockPosition().above(rise);
            var state = tree.seen.get(log);
            if (state == null || log.equals(cleared) || p.level().getBlockState(log) != state || !Protection.permits(p, log) || claims.inYard(log)
                    || claims.building(log) || !Treetops.Tree.visible(p, log) || !claims.tree(p, log, this)) continue;
            cleared = log;
            skipped.remove(log);
            return log;
        }
        return null;
    }

    /** How far the crosshair travels to the wood itself, not to the middle of the log. */
    private double swing(EntityPlayerMPFake player, Vec3 point) {
        var hit = Sight.ray(player, point);
        return player.getEyePosition().distanceTo(Sight.hits(hit, target) ? hit.getLocation()
                : Treetops.Tree.nearFace(player, target));
    }

    private boolean crossForTree(EntityPlayerMPFake player, Vec3 goal, Navigator.Result result) {
        if (targeted || tree != null || outstanding > 0 || column == null || result == Navigator.Result.ARRIVED
                || !scout.crossToTimber(player, goal, true)) return false;
        navigator.stop(player);
        return true;
    }

    private static boolean equip(EntityPlayerMPFake player, BlockState state) {
        int selected = -1;
        float best = 0;
        var tag = state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) ? ItemTags.PICKAXES : ItemTags.AXES;
        var inv = player.getInventory();
        for (int i = 0; i < 36; ++i) {
            var stack = inv.getItem(i);
            if (stack.is(tag) && stack.getDestroySpeed(state) > best) {
                selected = i;
                best = stack.getDestroySpeed(state);
            }
        }
        if (selected < 0 && tag != ItemTags.PICKAXES) {
            if (!player.getMainHandItem().isDamageableItem()) return true;
            for (int i = 0; i < 36; ++i) {
                if (!inv.getItem(i).isDamageableItem()) return Craft.select(player, i);
            }
        }
        return selected >= 0 && Craft.select(player, selected);
    }

    private boolean lowerLog(EntityPlayerMPFake p) {
        var lower = column.below();
        if (skipped.contains(lower) || occupiedByWorker(p, lower) || claims.inYard(lower) || claims.building(lower)
                || !Protection.permits(p, lower) || !Treetops.Tree.visible(p, lower)
                || p.level().getBlockState(lower) != expected || survey.post(p, lower)
                || !claims.tree(p, lower, this)) return false;
        column = target = lower;
        if (cut.keepStump(p.getBlockY(), lower.getY(), beyond(p, lower)) && outstanding == 0
                && Sight.sees(p, lower.above()) && Protection.permits(p, lower.above())
                && p.level().getBlockState(lower.above()) == expected && claims.tree(p, lower.above(), this)) {
            stump = lower;
            target = lower.above();
        }
        navigator.stop(p);
        transition(Stage.APPROACH);
        return true;
    }

    private static boolean occupiedByWorker(EntityPlayerMPFake p, BlockPos pos) {
        return p.getBoundingBox().intersects(new AABB(pos.above()));
    }

    /** Safety veto only. Never use an unseen entity to choose a goal or learn its location. */
    private boolean occupied(EntityPlayerMPFake player) {
        var above = new AABB(target.above());
        return player.getBoundingBox().intersects(above) && !safeLowering(player)
                || !player.level().getEntities(player, above, entity ->
                entity instanceof net.minecraft.world.entity.LivingEntity && entity.isAlive() && !entity.isSpectator()).isEmpty();
    }

    /** Keep the placement lease during a brief crossing. Never break under a passenger. */
    private boolean safeLowering(EntityPlayerMPFake p) {
        return lowering && tree != null && target.equals(tree.steps.peekLast()) && p.onGround()
                && p.blockPosition().equals(target.above()) && p.getHealth() > 6 && !p.isInLiquid()
                && !claims.inYard(target) && !claims.building(target) && Protection.permits(p, target)
                && Protection.permits(p, target.below()) && expected != null && expected.is(tree.wood);
    }

    private Outcome waitForBench(EntityPlayerMPFake player) {
        navigator.stop(player);
        if (side != null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            transition(Stage.APPROACH);
        }
        if (benchWait++ == 0) Olympus.LOG.info("event=bench_occupied agent={}", player.getScoreboardName());
        return benchWait > 80 ? fail("workbench still occupied") : Outcome.RUNNING;
    }

    /** On the ground at a tree that is being cut from there. */
    private boolean besideTrunk() { return !targeted && !lowering && (tree == null || tree.steps.isEmpty()); }

    private Outcome mine(EntityPlayerMPFake player) {
        trunkWalk.rest(player);
        if (!player.onGround() && !targeted && ++interruptions <= 4) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            transition(Stage.APPROACH);
            return outstanding > 0 ? retry(player, "regaining footing") : Outcome.RUNNING;
        }
        if (!player.onGround()) return fail("lost footing");
        if (occupied(player)) return bench == null ? fail("cannot mine occupied footing") : waitForBench(player);
        if (!ItemStack.isSameItemSameComponents(tool, player.getMainHandItem())) {
            // A teammate's nearby drops can fill our empty hand even before the first
            // cut. Abort, then check the face, tool and new pickup baseline from scratch.
            var held = player.getMainHandItem();
            if (tool.isEmpty() && (outstanding > 0 && held.is(drop)
                    || (bench != null || !targeted && expected.is(BlockTags.OVERWORLD_NATURAL_LOGS)) && !held.isDamageableItem()
                    && !held.isEmpty() && !held.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME))
                    && ++interruptions <= 3) {
                action(player, Action.ABORT_DESTROY_BLOCK);
                side = null;
                progress = 0;
                Olympus.LOG.info("event=timber_restart agent={} outstanding={}", player.getScoreboardName(), outstanding);
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
            return fail("tool changed");
        }
        if (!player.hasCorrectToolForDrops(expected)) return fail("tool no longer suitable");
        var point = workFace(player, target);
        if (point == null || Sight.aim(player, target, point) == null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            if (!Protection.permits(player, target) || point == null
                    || player.level().getBlockState(target) != expected) return abandon(player, "lost or changed target");
            if (++interruptions > 3) return retry(player, "repeatedly obstructed swing");
            // An animal or another player can cross the ray. Reacquire the same block and start fresh.
            Olympus.LOG.info("event=harvest_interrupted agent={} attempt={}", player.getGameProfile().name(), interruptions);
            transition(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        if (player.level().getBlockState(target) != expected) return abandon(player, "target changed during swing");
        float rate = expected.getDestroyProgress(player, player.level(), target);
        if (!Float.isFinite(rate) || rate <= 0) return fail("unbreakable");
        progress += rate;
        swing(player);
        if (progress < 1) {
            // Only at the height of feet and eyes. The view of a higher log can close on the way in.
            int rise = target.getY() - player.getBlockY();
            if (besideTrunk() && column != null && target.getX() == column.getX() && target.getZ() == column.getZ() && rise >= 0 && rise <= 1)
                trunkWalk.tick(player, target);
            return Outcome.RUNNING;
        }
        if (outstanding == 0) before = player.getInventory().countItem(drop);
        action(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        if (!player.level().getBlockState(target).isAir()) return fail("break rejected");
        if (expected.is(BlockTags.OVERWORLD_NATURAL_LOGS)) {
            if (!targeted && player.level() == player.level().getServer().overworld()) {
                String log = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(expected.getBlock()).getPath();
                claims.vision.forage.retireLog(log, target.getX(), target.getY(), target.getZ(),
                        player.level().getServer().getTickCount());
            }
            timber = claims.timberDrops.witnessed(player, drop, target, timber, claims);
            if (!targeted && cut.finishColumn()) {
                if (tree == null) {
                    tree = new Treetops.Tree(column, expected.getBlock(), stump);
                    claims.vision.givenUp.cut(column);
                    reviewed = 0;
                }
                if (lowering) tree.steps.removeLast();
                else tree.opened(player, claims, survey, target);
                tree.stance = player.blockPosition().immutable();
            }
        }
        if (times != null) times.log(FieldTools.level(player, "axe"));
        lastBroken = target;
        rested = ticks + Seam.PAUSE;
        interruptions = 0;
        attempts = 0;
        outstanding++;
        transition(Stage.PICKUP);
        navigator = new Navigator(bench != null);
        return Outcome.RUNNING;
    }

    private boolean uncover(EntityPlayerMPFake p, BlockPos pos) {
        if (tree == null || !tree.steps.isEmpty() || !p.onGround() || claims.inYard(pos) || claims.building(pos)
                || !leaves.uncover(p, pos, this)) return false;
        navigator.stop(p);
        step = leaves;
        transition(Stage.UNMASK);
        return true;
    }

    // A fork can shed a log on top of an adjacent leaf or a protected post.
    // From the last paid step, a vertical hop reaches over this lip. Never
    // dismantle the ledge, lean past our footing, or repeat the jump.
    private boolean reachOverLip(EntityPlayerMPFake p) {
        if (reachedOverLip || timber == null || !tree.seen.isEmpty() || tree.steps.isEmpty()
                || !p.blockPosition().equals(tree.steps.peekLast().above())
                || p.getDeltaMovement().horizontalDistance() > .02 || p.isUsingItem()) return false;
        var feet = p.blockPosition();
        var cell = new NavigationRoute.Cell(feet.getX(), feet.getZ());
        if (!new NavigationTerrain(p, false).at(cell).jumpClear()) return false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var lip = feet.above(2).relative(side);
            if (!Protection.permits(p, lip) || !Sight.sees(p, lip)) continue;
            var state = p.level().getBlockState(lip);
            if (!state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)) continue;
            Survival.inputs(p).start(carpet.helpers.EntityPlayerActionPack.ActionType.JUMP,
                    carpet.helpers.EntityPlayerActionPack.Action.once());
            reachedOverLip = true;
            return true;
        }
        return false;
    }

    private Outcome pickup(EntityPlayerMPFake player) {
        if (tunnel != null && tunnel.active()) {
            tunnel.tick(player);
            return Outcome.RUNNING;
        }
        var witnessed = timber == null ? null : timber.nearest(player);
        if (nurseryLeaves != null && nurseryLeaves.active()) {
            if (witnessed != null || player.getInventory().countItem(drop) >= before + outstanding
                    || lookouts == null || stageTicks > lookouts.deadline()) nurseryLeaves.stop(player);
            else {
                if (nurseryLeaves.tick(player) == Outcome.SUCCESS) nurserySettle = stageTicks + 12;
                return Outcome.RUNNING;
            }
        }
        if (player.getInventory().countItem(drop) >= before + outstanding && witnessed == null) {
            if (!targeted && outstanding > 0) claims.timberPickup(player, column);
            if (timber != null) timber.halt(player);
            claims.timberDrops.clear(timber);
            timber = null;
            int repaid = Math.min(borrowed, outstanding);
            borrowed -= repaid;
            collected += outstanding - repaid;
            outstanding = 0;
            navigator.stop(player);
            if (targeted) return Outcome.SUCCESS;
            if (lowering) {
                lowering = false;
                stump = tree.steps.isEmpty() ? tree.base : tree.steps.peekLast();
                return stump == null ? nextCrown(player) : descend(player);
            }
            // Follow the trunk upward as each pickup clears the view. Reacquire the column
            // only for a matching, reachable log. A neighbouring tree needs its own survey.
            var above = target.above();
            if (tree == null && cut.continueUp(collected, 0, stump != null) && !skipped.contains(above)
                    && workFace(player, above) != null && Protection.permits(player, above)
                    && player.level().getBlockState(above) == expected && claims.tree(player, above, this)) {
                navigator = new Navigator();
                target = above;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
            // An upper log can hide the base from the original stance. Once the
            // opening is clear, check only the same column before walking away.
            if (!leaving && cut.finishColumn() && cut.continueUp(collected, 0, false) && column != null
                    && column.getY() >= player.getBlockY() && !survey.joinery(player, column.below())
                    && Protection.permits(player, column.below()) && Treetops.Tree.visible(player, column.below())
                    && (tree == null || !tree.cut.contains(column.below()))
                    && !occupiedByWorker(player, column.below()) && !claims.inYard(column.below()) && !claims.building(column.below())
                    && player.level().getBlockState(column.below()) == expected
                    && claims.tree(player, column.below(), this)) {
                target = column = column.below();
                skipped.remove(target);
                navigator = new Navigator();
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
            if (stump == null && column != null && column.getY() > player.getBlockY()
                    && uncover(player, column.below())) return Outcome.RUNNING;
            return nextCrown(player);
        }
        if (!TimberDrops.room(player, drop)) return recover(player, "inventory full");
        // A branch can fall beside the support. Do not pursue it over the lip.
        // Carry the same receipt and adjusted inventory baseline until back at
        // ground level. Clear any higher wood before dismantling paid steps.
        if (tree != null && (!tree.steps.isEmpty() || lowering)) {
            navigator.stop(player);
            if (!player.onGround() || TimberRun.waits(lowering, stageTicks) && !fromThisStep(player)
                    || !lowering && reachOverLip(player)) return Outcome.RUNNING;
            if ((tree.seen.isEmpty() || lowering) && stageTicks < 240 && freeBranches(player, witnessed)) return Outcome.RUNNING;
            if (lowering) {
                lowering = false;
                stump = tree.steps.isEmpty() ? tree.base : tree.steps.peekLast();
                if (stump != null) return descend(player);
            } else return outstanding >= 30 ? descend(player) : nextCrown(player);
        }
        // The rest of the trunk comes down first. Its logs fall where the others lie, also those that a low leaf hides from here.
        var more = outstanding == 0 ? null : along(player);
        if (more != null) {
            if (timber != null) timber.halt(player);
            navigator.stop(player);
            return pursue(more);
        }
        unseen = witnessed == null && stageTicks > 1 ? unseen + 1 : 0;
        if (leaving && unseen > 40) return recover(player, "left for later");
        if (!targeted && !lowering && tree != null && stump == null && tree.steps.isEmpty() && tree.trunk(player.blockPosition())
                && TimberRun.leave(before + outstanding - player.getInventory().countItem(drop), unseen)
                && tree.cut.stream().allMatch(tree::trunk)) return recover(player, "left on the crown");
        int pickupLimit = timber == null || leaving ? 120 : lookouts == null ? 175 : witnessed != null ? lookouts.deadline()
                : TimberRun.search(lookouts.deadline(), before + outstanding - player.getInventory().countItem(drop));
        if (stageTicks > pickupLimit) return recover(player, "drop not recovered");
        // A dropped log takes time to fall and become collectible. Use that time
        // to fell the next exposed log without leaving this stance. Keep one
        // inventory baseline and the witnessed drops until the whole batch lands.
        if (!targeted && !lowering && !leaving && stageTicks == 1 && witnessed != null && stump == null && cut.finishColumn()
                && outstanding < 4 && cut.continueUp(collected, outstanding, false)
                && player.onGround() && player.getMainHandItem().is(ItemTags.AXES)
                && MenuActions.hasRoom(player, new ItemStack(drop, outstanding + 1))) {
            var above = target.above();
            if (!skipped.contains(above) && above.getY() < player.getBlockY() + 5
                    && Vec3.atCenterOf(above).distanceToSqr(player.getEyePosition()) <= 4.2 * 4.2
                    && Protection.permits(player, above) && workFace(player, above) != null
                    && player.level().getBlockState(above) == expected && claims.tree(player, above, this)) {
                navigator.stop(player);
                target = above;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
        }
        if (!targeted && !lowering && !leaving && cut.finishColumn() && stump == null && column != null && outstanding < 6
                && column.getY() > player.getBlockY() && stageTicks % 20 == 0
                && cut.continueUp(collected, outstanding, false) && lowerLog(player)) return Outcome.RUNNING;
        if (witnessed != null && player.getBoundingBox().inflate(1, 0.5, 1).intersects(witnessed.getBoundingBox())
                && stageTicks < 22) {
            navigator.stop(player);
            return Outcome.RUNNING;
        }
        // Under a standing crown, an item's position is often inside the collision
        // margin of the stump. Aim for its flat top once there is headroom to jump.
        if (stump != null && target.getY() >= stump.getY() + 4
                && player.getY() < stump.getY() + 0.9 && stageTicks < 65) {
            var route = navigator.tick(player, Vec3.atBottomCenterOf(stump.above()), 0.22);
            if (route == Navigator.Result.WALKING) return Outcome.RUNNING;
        }
        // A suspended trunk can hide its own drops. Continue up the same witnessed column.
        // Don't credit any outstanding logs until picked up.
        if (!targeted && !lowering && !leaving && (stageTicks == 15 || stageTicks == 68 && stump != null
                || stump == null && (stageTicks == 35 || stageTicks == 65))
                && (tree == null || tree.steps.isEmpty()) && outstanding < (stump == null ? 4 : 7) && cut.continueUp(collected, outstanding, stump != null)) {
            var above = target.above();
            if (!skipped.contains(above) && player.isWithinBlockInteractionRange(above, 0)
                    && workFace(player, above) != null && Protection.permits(player, above)
                    && player.level().getBlockState(above) == expected && claims.tree(player, above, this)) {
                navigator.stop(player);
                target = above;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
        }
        // The stump can hide fallen logs. Step down and remove it, carrying all outstanding
        // receipts into the final pickup instead of abandoning drops at the foot of the tree.
        if (stump != null && !lowering && stageTicks >= 24 && target.getY() >= stump.getY() + 4) {
            var above = target.above();
            if (Sight.sees(player, above) && player.level().getBlockState(above) != expected) return descend(player);
            if (stageTicks >= 75) return descend(player);
        }
        if (bench != null && !bench.escaping()) {
            var result = benchRoute.station(player,navigator,claims,target,Items.CRAFTING_TABLE,stageTicks);
            if (result == Navigator.Result.UNSAFE) return fail("unsafe table pickup");
            if (benchRoute.taken()) return fail("somebody else has picked it up");
            if (result != Navigator.Result.WALKING) navigator.stop(player);
            return Outcome.RUNNING;
        }
        // Never switch to another player's loose stack. A missing receipt only
        // authorizes returning to the block we just broke.
        var nearest = expected.is(BlockTags.OVERWORLD_NATURAL_LOGS) ? witnessed
                : player.level().getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(3.5, 9, 3.5),
                item -> item.isAlive() && !item.isInvisibleTo(player) && player.hasLineOfSight(item)
                        && Salvage.unclaimed(item) && item.getItem().is(drop)
                        && !Protection.blocked(player.level(), item.blockPosition()))
                .stream().min(java.util.Comparator.comparingDouble(item -> item.distanceToSqr(player))).orElse(null);
        if (bench != null && bench.escaping()) {
            // A packed table can bounce onto the next tread. At zero
            // hunger only follow a visible drop within one step of its
            // dry placement, otherwise walk to the opening we just made.
            if (stageTicks <= 8) return Outcome.RUNNING;
            var cell = nearest != null && nearest.blockPosition().distSqr(target) <= 2
                    ? nearest.blockPosition() : target;
            var result = navigator.recover(player, Vec3.atBottomCenterOf(cell), 0.22);
            if (result != Navigator.Result.WALKING) navigator.stop(player);
            return Outcome.RUNNING;
        }
        if (nearest == null) {
            if (timber != null && stageTicks >= 25 && outstanding > 0 && target.getY() == player.getBlockY()
                    && uncover(player, target.above())) return Outcome.RUNNING;
            // A lower drop can be hidden by the next log as it spawns. After
            // clearing the column, walk right through that known opening. A
            // one-block stop can miss a bouncing stack on the far side.
            // On a bank the trunk stood a step above us. A goal at our own height would lie in the ground.
            double floor = targeted || column == null ? player.getY() : Math.clamp(column.getY(), player.getY(), player.getY() + 1);
            var base = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, Math.min(floor, target.getY()));
            double reach = !targeted && stump == null && stageTicks > 22 ? 0.20 : 1.02;
            // A witnessed log can roll past the broken cell and out of sight behind a leaf left over it.
            // When the stance beside the cell does not show it, look from the other sides in turn.
            if (timber != null && timber.opening()) {
                navigator.stop(player);
                // Choose lookouts afresh once the leaf is gone.
                if (!timber.openPocket(player, target)) lookouts = null;
                return Outcome.RUNNING;
            }
            if (timber != null && stageTicks > TimberRun.SEARCH) {
                if (lookouts == null)
                    lookouts = new TimberSweep(player, target, stump == null && tree != null && tree.steps.isEmpty() ? tree : null);
                // A high cut is too far above us for openPocket. Look through the felled
                // nursery crown before a nonempty ring consumes the entire pickup budget.
                boolean nursery = nurseryReserve >= 0 && drop == Items.SPRUCE_LOG && outstanding > 0
                        && stump == null && tree != null && tree.steps.isEmpty() && tree.cut.contains(target)
                        && tree.seen.isEmpty() && target.equals(lastBroken);
                boolean look = TimberSweep.lookBeforeRing(supply, nursery, stageTicks, lookouts.deadline());
                if (nursery && look && stageTicks >= nurserySettle) {
                    if (nurseryLeaves == null) nurseryLeaves = new LeafShake(claims);
                    if (lookouts.reveal(player, localOrigin, target, nurseryLeaves)) {
                        navigator.stop(player);
                        return Outcome.RUNNING;
                    }
                }
                if (!(supply && look) && lookouts.tick(player, navigator)) return Outcome.RUNNING;
                // All sides are covered. Open one natural leaf and look again.
                if (timber.openPocket(player, target)) {
                    navigator.stop(player);
                    return Outcome.RUNNING;
                }
            }
            boolean looked = lookouts != null && timber != null;
            if (stageTicks > 10 && player.position().distanceTo(base) > reach) {
                var result = navigator.tick(player, base, reach);
                if (result == Navigator.Result.WALKING || upToDrops(player, result)) return Outcome.RUNNING;
            }
            navigator.stop(player);
            // Every side has been looked at and the way to the trunk is walked or closed. Standing here shows nothing more.
            if (looked) return recover(player, "drop not recovered");
            return Outcome.RUNNING;
        }
        var destination = nearest.position();
        // A drop can rest against the next stone, with the center of that cell occupied.
        // Approach the witnessed opening first, then close the remaining pickup distance.
        if (targeted && (drop == Items.COBBLESTONE || drop == Items.COBBLED_DEEPSLATE) && stageTicks <= 45)
            destination = Vec3.atBottomCenterOf(target);
        var result = witnessed == null ? navigator.tick(player, destination, stageTicks > 24 ? 0.6 : 1.0)
                : timber.approach(player, navigator, witnessed, stageTicks);
        if (result != Navigator.Result.ARRIVED && result != Navigator.Result.WALKING) {
            navigator.stop(player);
            if (stageTicks > (witnessed == null ? 40 : 100)) return recover(player, "unreachable drop " + result);
            if (witnessed != null && upToDrops(player, result)) return Outcome.RUNNING;
        }
        return Outcome.RUNNING;
    }

    private Outcome recover(EntityPlayerMPFake player, String message) {
        if (targeted) return fail(message);
        // Record only matching pickups. Unrecovered drops never satisfy the order.
        int recovered = Math.clamp(player.getInventory().countItem(drop) - before, 0, outstanding);
        if (recovered > 0) claims.timberPickup(player, column);
        int repaid = Math.min(borrowed, recovered);
        borrowed -= repaid;
        collected += recovered - repaid;
        outstanding -= recovered;
        // A lost drop is no reason to leave the rest of the trunk hanging, nor to stay up on a stump.
        boolean standing = tree != null && (!tree.seen.isEmpty() || stump != null);
        // A tree that gave most of its logs is no failure. The time for the whole job bounds those.
        boolean resume = (supply || ranging || starter || standing) && TimberDrops.room(player, drop)
                && (recovered > outstanding || misses.retry(standing, tree == null ? 0 : tree.cut.size()))
                && player.onGround() && (stump == null || tree != null);
        Olympus.LOG.info("event=timber_deferred agent={} reason={} recovered={} missing={} witnessed={} at={} resume={}",
                player.getGameProfile().name(), message, recovered, outstanding, timber != null,
                lastBroken.toShortString(), resume);
        if (resume) {
            // A stack picked up by a teammate or left beyond a drop is not payment.
            // Preserve the private receipt for later and start a fresh inventory baseline.
            scout.reject(lastBroken);
            if (timber != null) timber.halt(player);
            timber = null;
            outstanding = 0;
            // Nothing on record is not nothing left. A tree is only finished after the same look round as any other.
            if (tree != null) return nextCrown(player);
            if (cut.satisfied(collected)) return Outcome.SUCCESS;
            return rescan(player);
        }
        // All that was asked for is in the pack. One log more that rests on the crown is no failure, and its receipt stays for later.
        if (!standing && player.onGround() && cut.satisfied(collected)) {
            scout.reject(lastBroken);
            if (timber != null) timber.halt(player);
            timber = null;
            outstanding = 0;
            return Outcome.SUCCESS;
        }
        // Keep the receipt across cancellation and failures. A safe independent
        // shift can revisit it instead of walking off to chop a second tree.
        return fail(message);
    }

    private Outcome rescan(EntityPlayerMPFake player) {
        stop(player);
        expected = null;
        skipped.clear();
        attempts = 0;
        known = supply && collected > counted;
        if (supply) misses.rescan(counted, collected);
        counted = collected;
        if (!known) survey.lookAgain();
        navigator = new Navigator();
        transition(Stage.SCAN);
        // Only new, credited wood renews the search. SCAN still gets first choice of every visible tree.
        if (known && distantTimber() && canReceiveWood()) {
            scout.pickedUp(drop);
            if (drop == Items.SPRUCE_LOG && column != null) paidSpruce = column.immutable();
        }
        return Outcome.RUNNING;
    }

    // Drops on thick crowns cannot fall down the cleared trunk. Open the
    // natural leaves just below the actual cut limbs as we step down, while
    // their supports are still within reach. Never walk off the paid lift.
    private boolean freeBranches(EntityPlayerMPFake p, ItemEntity stack) {
        var key = p.blockPosition();
        if (!key.equals(tunnelColumn)) {
            tunnelColumn = key;
            // A leaf left half open would keep its claim, and with it this whole column, for good.
            if (tunnel != null) tunnel.stop(p);
            tunnel = LeafShake.forForks(claims);
            branchFalls.clear();
            var cells = new java.util.LinkedHashSet<BlockPos>();
            for (var pos : tree.cut) {
                if (tree.trunk(pos)) continue;
                for (int y = Math.min(key.getY() + 3, pos.getY() - 1); y >= key.getY(); y--)
                    cells.add(pos.atY(y));
            }
            branchFalls.addAll(cells);
        }
        if (tunnel.spent()) return false;
        if (stack != null && tunnel.begin(p, stack)) return true;
        // A drop resting on foliage level with our feet is out of arm's reach too. Let it fall before we climb down.
        if (stack != null && stack.onGround() && stack.getY() > p.getY()
                && tunnel.clear(p, BlockPos.containing(stack.getX(), stack.getY() - 0.05, stack.getZ()))) return true;
        // Process a few fall lines per tick. An intervening leaf may hide
        // another one, so check that same line again after a successful cut.
        for (int i = 0; i < 6 && !branchFalls.isEmpty(); i++) {
            var point = Vec3.atCenterOf(branchFalls.getFirst());
            var hit = Sight.ray(p, point, Sight.RANGE);
            if (hit != null && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && !hit.isInside()
                    && tunnel.clear(p, hit.getBlockPos(), point)) return true;
            branchFalls.removeFirst();
        }
        return !branchFalls.isEmpty();
    }

    private Outcome descend(EntityPlayerMPFake player) {
        navigator.stop(player);
        navigator = new Navigator();
        landing = null;
        shut.clear();
        transition(Stage.STEP_DOWN);
        return Outcome.RUNNING;
    }

    private Outcome step(EntityPlayerMPFake player) {
        var result = step.tick(player);
        if (result == Outcome.RUNNING) return result;
        step.stop(player);
        step = null;
        if (stage == Stage.UNMASK) {
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        if (stage == Stage.LIFT && result == Outcome.SUCCESS) {
            stump = temporary;
            if (extending) {
                tree.steps.addLast(temporary);
                tunnelColumn = null;
                claims.tree(player, temporary, this);
                temporary = null;
                extending = false;
                if (collected > 0) collected--;
                else borrowed++;
                if (outstanding > 0) before--;
            }
            transition(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        temporary = null;
        if (stage == Stage.LIFT) {
            extending = false;
            return retry(player, "couldn't place crown step");
        }
        if (result != Outcome.SUCCESS) return fail("couldn't recover crown step");
        if (tree != null) tree.base = null;
        if (outstanding > 0) {
            target = lastBroken;
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        return nextCrown(player);
    }

    /** Level ground beside the stump. On a slope one block higher or lower will do. */
    private static BlockPos landingBeside(EntityPlayerMPFake player, BlockPos base, java.util.Set<BlockPos> shut) {
        var terrain = new NavigationTerrain(player, true);
        for (int rise : new int[] {0, 1, -1}) for (var side : Direction.Plane.HORIZONTAL) {
            var next = base.relative(side).above(rise);
            var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (!shut.contains(next) && surface.usable() && Math.abs(surface.y() - next.getY()) < 0.1
                    && Protection.permits(player, next)) return next;
        }
        return null;
    }

    private Outcome stepDown(EntityPlayerMPFake player) {
        if (!player.onGround() && landing == null) return Outcome.RUNNING;
        if (tree != null && !tree.steps.isEmpty()) {
            target = tree.steps.peekLast();
            expected = tree.wood.defaultBlockState();
            lowering = true;
            if (!safeLowering(player) || !Sight.sees(player, target) || player.level().getBlockState(target) != expected)
                return fail("temporary timber changed");
            transition(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        if (landing == null && player.getBoundingBox().intersects(new AABB(stump.above()))) {
            landing = landingBeside(player, stump, shut);
            if (landing == null) return fail("no safe landing beside stump");
        }
        if (landing != null) {
            var result = navigator.tick(player, Vec3.atBottomCenterOf(landing), 0.18);
            if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (result != Navigator.Result.ARRIVED) {
                // Low leaves can close one side. There are three more.
                navigator.stop(player);
                navigator = new Navigator();
                shut.add(landing);
                landing = landingBeside(player, stump, shut);
                return landing == null ? fail("cannot descend from stump") : Outcome.RUNNING;
            }
            navigator.stop(player);
        }
        if (leaving && tree != null && temporary == null) {
            tree.base = stump;
            stump = null;
            if (outstanding == 0) return nextCrown(player);
            target = lastBroken;
            navigator = new Navigator();
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        target = stump;
        stump = null;
        if (tree != null) expected = tree.wood.defaultBlockState();
        navigator = new Navigator();
        if (temporary != null) {
            if (!target.equals(temporary) || !Sight.sees(player, target) || !Protection.permits(player, target)
                    || !player.level().getBlockState(target).is(Blocks.DIRT)) return fail("crown step changed");
            step = new Excavate(claims, target, Blocks.DIRT.defaultBlockState(), Vec3.atCenterOf(target));
            transition(Stage.RECLAIM);
            return Outcome.RUNNING;
        }
        transition(Stage.APPROACH);
        return Outcome.RUNNING;
    }

    private void transition(Stage next) {
        stage = next;
        stageTicks = 0;
        lookouts = null;
        nearing = null;
        striding = false;
    }

    private Outcome abandon(EntityPlayerMPFake player, String cause) {
        if (targeted) return fail(cause);
        // End the old swing before choosing another observed tree. Never credit
        // the missing block, even if we still need to collect a lower log.
        if (side != null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
        }
        progress = 0;
        Olympus.LOG.info("event=timber_replan agent={} avoided={} collected={} cause={}",
                player.getGameProfile().name(), target.toShortString(), collected, cause);
        return retry(player, cause);
    }

    /** What the crosshair meets on the way to the log, for the record of a skipped one. */
    private String inFront(EntityPlayerMPFake player) {
        var hit = Sight.ray(player, Vec3.atCenterOf(target), Sight.RANGE);
        if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return "nothing";
        return player.level().getBlockState(hit.getBlockPos()).getBlock().getDescriptionId() + "@"
                + hit.getBlockPos().subtract(target).toShortString() + (hit.isInside() ? " inside" : "");
    }

    /** With a trunk up on a bank a goal at the walker's own height led along the foot of the bank to the far side. The way goes to the foot of the trunk then. */
    private boolean climbsTo(EntityPlayerMPFake player) {
        return column != null && !column.equals(noWayUp) && TimberRun.uphill(column.getY() - player.getY());
    }

    /** No way leads up there. From then on the goal lies at the walker's own height. */
    private boolean staysBelow(EntityPlayerMPFake player, Navigator.Result result) {
        if (result == Navigator.Result.WALKING || result == Navigator.Result.ARRIVED || !player.onGround()) return false;
        noWayUp = column;
        navigator.stop(player);
        return true;
    }

    private Outcome retry(EntityPlayerMPFake player, String cause) {
        inaccessible = targeted && stage == Stage.APPROACH && outstanding == 0;
        // Each log of a big crown may cost one try. After the last one the stump comes out and opens another way up.
        if (targeted || lowering || ++attempts > 12 + (tree == null ? 0 : tree.seen.size())) return fail(cause);
        var root = tree == null ? column : tree.root;
        if (root != null) Olympus.LOG.info("event=timber_skip agent={} root={} log={} feet={} pole={} loose={} behind={} leaves={} walk={} ticks={} cause={}", player.getScoreboardName(),
                root.toShortString(), target.subtract(root).toShortString(), player.blockPosition().subtract(root).toShortString(),
                tree == null ? "none" : tree.pole().subtract(root).toShortString(), outstanding, inFront(player), tunnel == null ? "none" : tunnel.shakes() + (tunnel.spent() ? " spent" : "") + (Sight.spots(player, target) ? " seen" : " hidden"), walked, stageTicks, cause);
        if (outstanding > 0) {
            // The new, higher target is obstructed. Only the confirmed lower breaks can earn credit.
            if (tree == null || !tree.seen.containsKey(target) || attempts > 1) skipped.add(target);
            target = lastBroken;
            navigator.stop(player);
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        // A bank has a second side, and there the same tree may stand at the top of a slope.
        boolean side = tree == null && root != null && stump == null && cause.equals("blocked or hidden") && TimberRun.uphill(root.getY() - player.getY())
                && banks.first(root, player.blockPosition());
        // The place of the tree was at fault, not a neighbour with an axe in it.
        if (!side && tree == null && root != null && (cause.startsWith("out of reach") || cause.startsWith("cannot approach") || cause.equals("blocked or hidden")))
            claims.vision.givenUp.add(root, player.level().getServer().getTickCount(), player.getUUID());
        if (!side) skipped.add(target);
        // One log out of reach is no reason to leave the rest of the tree.
        if (tree != null) return nextCrown(player);
        if (stump != null && expected != null) return descend(player);
        if (!side && (supply || ranging || claims.aboveStarter(player.blockPosition().below()))) scout.reject(target);
        stump = null;
        stop(player);
        if (returning || cut.satisfied(collected)) {
            Olympus.LOG.info("event=timber_remaining agent={} target={} cause={}",
                    player.getScoreboardName(), target.toShortString(), cause);
            return Outcome.SUCCESS;
        }
        expected = null;
        navigator = new Navigator();
        transition(Stage.SCAN);
        return Outcome.RUNNING;
    }

    private void action(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, target, side, 0));
    }

    private static void swing(EntityPlayerMPFake player) {
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
    }

    private Outcome fail(String message) {
        reason = message;
        return Outcome.FAILED;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (bench != null || replant != null || step != null) return false;
        if (stage == Stage.BREAK && side != null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
            progress = 0;
            transition(Stage.APPROACH);
        }
        if (outstanding > 0 && stage == Stage.APPROACH) {
            target = lastBroken;
            transition(Stage.PICKUP);
        }
        if (tunnel != null) tunnel.stop(player);
        if (nurseryLeaves != null) nurseryLeaves.stop(player);
        if (timber != null) timber.halt(player);
        if (lead != null) lead.stop(player);
        navigator.stop(player);
        scout.stop(player);
        return true;
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (step != null) step.stop(player);
        if (timber != null) timber.halt(player);
        if (tunnel != null) tunnel.stop(player);
        if (nurseryLeaves != null) nurseryLeaves.stop(player);
        if (lead != null) lead.stop(player);
        claims.treetops.remember(player, tree);
        tree = null;
        if (replant != null) replant.stop(player);
        claims.release(this);
        scout.stop(player);
        navigator.stop(player);
        if (stage == Stage.BREAK && side != null) {
            action(player, Action.ABORT_DESTROY_BLOCK);
            side = null;
        }
    }

    @Override
    public String detail() {
        if (scout.crossing() != null) return scout.crossing().detail();
        if (bench != null) return "workbench " + (reason.isEmpty() ? stage : reason);
        if (replant != null && reason.isEmpty()) return replant.detail();
        String doing = lead != null ? "joining a teammate's cut" : tunnel != null && tunnel.active() ? "opening leaves" : stage.toString();
        return "gather " + collected + "/" + cut.minimum() + " " + (reason.isEmpty() ? doing : reason);
    }
}
