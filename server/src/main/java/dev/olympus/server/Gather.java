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
    private enum Stage { SCAN, SCOUT, APPROACH, BREAK, PICKUP, STEP_DOWN, REPLANT, LIFT, RECLAIM, REJOIN, UNMASK }
    private Skill step;
    private BlockPos temporary;
    private Treetops.Tree tree;
    private boolean returning;
    private boolean lowering;
    private boolean extending;
    private boolean reachedOverLip;
    private int borrowed;

    Gather resume(Treetops.Tree unfinished) {
        tree = unfinished;
        column = tree.root;
        stump = tree.steps.isEmpty() ? tree.base : tree.steps.peekLast();
        drop = tree.wood.asItem();
        returning = true;
        transition(Stage.REJOIN);
        return this;
    }

    private final Claims claims;
    private final CanopyStep leaves;
    private final TimberCut cut;
    private final boolean targeted;
    private Workshop.BenchJob bench;
    private final Set<BlockPos> skipped = new HashSet<>();
    /** Trunk cells we walked into the opened column to look at. Look once per cell. */
    private Walk lead;
    private boolean followed;
    private int scouted;
    /** A high log we could not stand under, but can reach from the current stance. */
    private BlockPos fromBelow;
    private boolean striding;
    private double strideY;
    /** Leaves opened on the way into one trunk column. */
    private LeafShake tunnel;
    private BlockPos tunnelColumn;
    private Navigator navigator = new Navigator();
    private final Scout scout;
    private Survey survey = new Survey();
    private Survey ahead;
    private Stage stage;
    private BlockPos target;
    private BlockPos lastBroken;
    private BlockPos column;
    private Replant replant;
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
    private java.util.List<Vec3> lookouts;
    private int ticks;
    private int stageTicks;
    private int attempts;
    private int interruptions;
    private int deferrals;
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
     * Never abandon a chosen trunk, a paid drop, a stump or a partial delivery. */
    boolean canRegroup() {
        return collected == 0 && bench == null && canReceiveWood();
    }

    boolean canReceiveWood() {
        return !targeted && (stage == Stage.SCAN || stage == Stage.SCOUT && scout.travelling())
                && outstanding == 0 && stump == null && replant == null;
    }
    private boolean ranging;
    private boolean supply;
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

    /** Keep searching from witnessed bearings throughout a long house order. */
    Gather forCrew() {
        supply = true;
        ranging = true;
        scout.supply();
        return this;
    }

    Gather search(int bearing) {
        scout.searchBearing(bearing);
        ranging = true;
        return this;
    }

    private boolean inaccessible;
    boolean inaccessible() { return inaccessible; }
    boolean lostPickup() { return outstanding > 0 && stage == Stage.PICKUP; }

    Gather(Claims claims, int requested, BlockPos target) {
        this(claims, requested, target, 120);
    }

    static Gather pack(Claims claims, BlockPos table, Workshop.BenchJob owner) {
        var gather = new Gather(claims, 1, table);
        gather.bench = java.util.Objects.requireNonNull(owner);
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
        if (++ticks > 4500 + cut.minimum() * 440 || stageTicks++ > (stage == Stage.REJOIN || lead != null ? 1000 : 400))
            return fail("timeout");
        if (player.isPassenger() || player.isSleeping() || player.isInWater() || player.isOnFire()
                || player.isInLava() || player.getHealth() <= 6 || player.getFoodData().getFoodLevel() == 0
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
                if (followLead(player)) yield Outcome.RUNNING;
                if (ranging && scout.travelling()) {
                    if (ahead == null) ahead = new Survey().ofWood(species);
                    if (supply || collected == 0) ahead.travelling(player);
                    else ahead.tick(player);
                }
                var progress = scout.tick(player, survey);
                if (progress == Outcome.FAILED) yield fail("no reachable unclaimed trunk in surveyed area");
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
            case LIFT, RECLAIM, UNMASK -> step(player);
            case BREAK -> mine(player);
            case PICKUP -> pickup(player);
            case STEP_DOWN -> stepDown(player);
            case REPLANT -> plant(player);
        };
    }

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
                || claims.inYard(column)) return fail("old trunk unavailable");
        if (step != null) {
            var result = step.tick(player);
            if (result == Outcome.RUNNING) return result;
            step.stop(player);
            step = null;
            if (result != Outcome.SUCCESS) return fail("cannot return to tree");
        }
        if (player.blockPosition().distSqr(column) > 6 * 6 && !tree.trunk(player.blockPosition())) {
            var destination = tree.stance.atY(column.getY());
            step = new Walk(destination, 2).timberTrip(player.blockPosition(), claims);
            return Outcome.RUNNING;
        }
        if (!claims.tree(player, column, this)) return fail("tree in use");
        if (stump != null && (!Protection.permits(player, stump) || claims.inYard(stump)
                || claims.building(stump) || !Treetops.Tree.visible(player, stump)
                || !player.level().getBlockState(stump).is(tree.wood) || !claims.tree(player, stump, this)))
            return fail("old stump changed");
        if (!tree.steps.isEmpty() && !player.blockPosition().equals(stump.above()))
            return fail("lost temporary footing");
        return nextCrown(player);
    }

    private Outcome nextCrown(EntityPlayerMPFake p) {
        if (tree != null) {
            if (lastBroken != null && !lowering && tree.cut.contains(lastBroken)) {
                tree.observe(p, claims, survey, lastBroken.above());
                if (tree.trunk(lastBroken) && lastBroken.getY() > tree.root.getY() && !lastBroken.below().equals(stump))
                    tree.observe(p, claims, survey, lastBroken.below());
            }
            // Prefer reachable lower branches before climbing to the next level.
            BlockPos chosen = null;
            double best = Double.POSITIVE_INFINITY;
            for (var entry : tree.seen.entrySet()) {
                var pos = entry.getKey();
                if (skipped.contains(pos) || !Protection.permits(p, pos) || claims.inYard(pos)
                        || claims.building(pos) || !Treetops.Tree.visible(p, pos)) continue;
                if (p.level().getBlockState(pos) != entry.getValue()) { skipped.add(pos); continue; }
                double distance = Vec3.atCenterOf(pos).distanceToSqr(p.getEyePosition());
                double score = distance + (!tree.trunk(pos) && distance > 4.3 * 4.3 ? 32 : 0);
                if (score < best) { chosen = pos; best = score; }
            }
            if (chosen != null && claims.tree(p, chosen, this)) {
                target = chosen;
                expected = tree.seen.get(target);
                navigator = new Navigator();
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
            if (stump != null) return descend(p);
            if (!tree.seen.isEmpty()) {
                claims.treetops.remember(p, tree);
                Olympus.LOG.info("event=tree_pending agent={} root={} remaining={} skipped={}",
                        p.getScoreboardName(), tree.root.toShortString(), tree.seen.size(), skipped.size());
                tree = null;
                return returning || cut.satisfied(collected) ? Outcome.SUCCESS : rescan(p);
            }
            tree = null;
        }
        if (beginPlanting(p)) return Outcome.RUNNING;
        return returning || cut.satisfied(collected) ? Outcome.SUCCESS : rescan(p);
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

    /** A log seen through its crown: punch the natural leaf in front of it, as a player would, then cut. */
    private boolean leafInFront(EntityPlayerMPFake p) {
        if (tree == null || targeted || lowering) return false;
        var key = new BlockPos(target.getX(), 0, target.getZ());
        if (tunnel == null || !key.equals(tunnelColumn)) {
            if (tunnel != null) tunnel.stop(p);
            tunnel = new LeafShake(claims);
            tunnelColumn = key;
        }
        for (var point : new Vec3[] {Vec3.atCenterOf(target), Vec3.atBottomCenterOf(target).add(0, 0.012, 0)}) {
            var hit = Sight.ray(p, point, Sight.RANGE);
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) continue;
            var pos = hit.getBlockPos();
            // Only this tree's own crown. clear() takes natural leaves in reach and nothing else.
            if (pos.equals(target) || Math.abs(pos.getX() - tree.root.getX()) > 3
                    || Math.abs(pos.getZ() - tree.root.getZ()) > 3) continue;
            if (tunnel.clear(p, pos)) {
                navigator.stop(p);
                return true;
            }
        }
        return false;
    }

    private Outcome scan(EntityPlayerMPFake player) {
        if (ranging && (supply || collected == 0)) {
            if (!survey.covered() && !survey.horizon(player)) return Outcome.RUNNING;
        } else if (!survey.tick(player)) return Outcome.RUNNING;
        for (var seen : survey.trees(player, claims)) {
            if (!requestedWood(player.level().getBlockState(seen))) continue;
            // A coarse pitch sweep from uphill can skip a clearly visible bottom log.
            // Verify the lower face directly before deciding whether to save a stump.
            var pos = seen;
            for (int i = 0; i < 3 && pos.getY() >= player.getBlockY(); i++) {
                var below = pos.below();
                if (!Protection.permits(player, below) || !Sight.sees(player, below)
                        || player.level().getBlockState(below) != player.level().getBlockState(pos)) break;
                pos = below;
            }
            if (!skipped.contains(pos) && !scout.rejected(pos) && !claims.building(pos) && !claims.inYard(pos)
                    && !survey.joinery(player, pos) && claims.tree(player, pos, this)) {
                target = pos;
                column = pos.immutable();
                reachedOverLip = false;
                if (cut.keepStump(player.getBlockY(), pos.getY(), survey.tall(pos))
                        && Sight.sees(player, pos.above()) && Protection.permits(player, pos.above())
                        && player.level().getBlockState(pos) == player.level().getBlockState(pos.above())
                        && claims.tree(player, pos.above(), this)) {
                    // Leave the bottom log as a real one-block step until the crown is down.
                    stump = pos;
                    target = pos.above();
                }
                interruptions = 0;
                transition(Stage.APPROACH);
                return Outcome.RUNNING;
            }
        }
        transition(Stage.SCOUT);
        return Outcome.RUNNING;
    }

    private boolean beginPlanting(EntityPlayerMPFake p) {
        if (targeted || !cut.finishColumn() || replantAttempts >= 16 || ticks + 70 > 4500 + cut.minimum() * 440)
            return false;
        replant = Replant.plan(p, claims, column, drop);
        if (replant == null) return false;
        claims.release(this);
        replantAttempts++;
        transition(Stage.REPLANT);
        return true;
    }

    private Outcome plant(EntityPlayerMPFake p) {
        var result = replant.tick(p);
        if (result == Outcome.RUNNING) return result;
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
        var center = Vec3.atCenterOf(pos);
        if (Sight.hits(Sight.ray(player, center), pos)) return center;
        if (targeted || pos.getY() <= player.getEyeY()) return null;
        var bottom = Vec3.atBottomCenterOf(pos).add(0, 0.012, 0);
        return Sight.hits(Sight.ray(player, bottom), pos) ? bottom : null;
    }

    /**
     * A trunk log seen through the crown can still have leaves between it and a side stance's swing. The
     * column we cut ourselves is the one place with a clear swing straight up, and the trunk lift starts
     * there. Its floor while we stand outside it, or null.
     */
    private BlockPos columnFloor(EntityPlayerMPFake p) {
        if (tree == null || targeted || lowering || temporary != null || !tree.trunk(target)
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
        if (tunnel != null && tunnel.active()) {
            if (tunnel.tick(player) != Outcome.RUNNING) navigator.stop(player);
            return Outcome.RUNNING;
        }
        var point = workFace(player, target);
        if (point == null && Protection.permits(player, target)) {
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
        if (point == null || !Protection.permits(player, target)) {
            if (point == null && tree != null && !targeted && stump == null && !lowering && tunnel(player, target))
                return Outcome.RUNNING;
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
                && target.getY() > player.getBlockY() && lowerLog(player)) return Outcome.RUNNING;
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
        boolean overhead = !targeted && target.getY() >= player.getY() + 5;
        boolean high = overhead && target.getY() > player.getEyeY() + 4.5;
        // An elevated worker stays centred on the paid support even when
        // reaching sideways. A branch is never used as an unseen landing.
        boolean overreach = !targeted && !lowering && tree != null
                && target.getY() >= player.getY() + 4 && !player.isWithinBlockInteractionRange(target, 0);
        var anchor = stump == null ? column : stump;
        if ((overhead || overreach) && !target.equals(fromBelow) && (branch ? Vec3.atCenterOf(anchor) : point)
                .subtract(player.position()).horizontalDistance() > (high || overreach ? 0.15 : 0.32)) {
            // A high log's bottom face can be within normal reach even when its centre isn't.
            // Walk directly under it, stepping onto the saved stump when available.
            var goal = Vec3.atBottomCenterOf(branch ? anchor : target).with(Direction.Axis.Y, stump == null ? player.getY() : stump.getY() + 1);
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
        boolean far = !player.onGround() && striding || player.getEyePosition().distanceTo(point) > 4.3;
        if (!overhead && !overreach && (far || (!targeted && player.getY() > target.getY() + 1.25))) {
            // Keep the goal height chosen at takeoff while airborne.
            if (player.onGround() || !striding) strideY = Math.min(player.getY(), target.getY());
            var goal = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, strideY);
            var result = navigator.tick(player, goal, 1.65);
            striding = result == Navigator.Result.WALKING;
            if (striding) return Outcome.RUNNING;
            return retry(player, "out of reach " + result);
        }
        striding = false;
        navigator.stop(player);
        // Wait for the previous walk's momentum to settle before swinging beside a slope.
        if (!player.onGround() || !targeted && player.getDeltaMovement().horizontalDistance() > 0.035) return Outcome.RUNNING;
        if ((high || overreach) && tree != null && !lowering && temporary == null
                && tree.steps.size() < 28 && tree.trunk(player.blockPosition())
                && (stump == null || player.blockPosition().equals(stump.above()))
                && player.getInventory().countItem(drop) > 0) {
            var feet = player.blockPosition().immutable();
            if (claims.building(feet) || claims.inYard(feet) || !Protection.permits(player, feet)
                    || !Protection.permits(player, feet.below()) || Place.occupied(player, feet)
                    || !Sight.sees(player, feet.below()) || !player.level().getBlockState(feet).isAir()
                    || stump != null && !player.level().getBlockState(feet.below()).is(tree.wood))
                return retry(player, "no safe trunk lift");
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
                    || !Protection.permits(player, feet) || landingBeside(player, feet) == null)
                return retry(player, "no safe crown step");
            temporary = feet;
            step = new Place(claims, "dirt", feet).raiseSpan();
            transition(Stage.LIFT);
            return Outcome.RUNNING;
        }
        if (!Navigator.face(player, point, 28)) return Outcome.RUNNING;
        var hit = Sight.aim(player, target, point);
        if (hit == null) {
            if (interruptions > 0 && stageTicks <= 25) return Outcome.RUNNING;
            return retry(player, "no clear swing");
        }
        var inventory = player.getInventory();
        if (inventory.getFreeSlot() < 0 && inventory.getSlotWithRemainingSpace(new ItemStack(drop)) < 0) {
            return fail("inventory full");
        }
        if (!equip(player, state) || !player.hasCorrectToolForDrops(state)) return fail("missing suitable tool");
        if (outstanding == 0) before = inventory.countItem(drop);
        tool = player.getMainHandItem().copy();
        side = hit.getDirection();
        progress = 0;
        transition(Stage.BREAK);
        action(player, Action.START_DESTROY_BLOCK);
        swing(player);
        return Outcome.RUNNING;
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
        if (skipped.contains(lower) || !Protection.permits(p, lower) || !Sight.sees(p, lower)
                || p.level().getBlockState(lower) != expected || !claims.tree(p, lower, this)) return false;
        column = target = lower;
        if (cut.keepStump(p.getBlockY(), lower.getY(), survey.tall(lower)) && outstanding == 0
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

    private Outcome mine(EntityPlayerMPFake player) {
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
                    || !targeted && expected.is(BlockTags.OVERWORLD_NATURAL_LOGS) && !held.isDamageableItem()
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
        if (progress < 1) return Outcome.RUNNING;
        if (outstanding == 0) before = player.getInventory().countItem(drop);
        action(player, Action.STOP_DESTROY_BLOCK);
        side = null;
        if (!player.level().getBlockState(target).isAir()) return fail("break rejected");
        if (expected.is(BlockTags.OVERWORLD_NATURAL_LOGS)) {
            timber = claims.timberDrops.witnessed(player, drop, target, timber, claims);
            if (!targeted && cut.finishColumn()) {
                if (tree == null) tree = new Treetops.Tree(column, expected.getBlock(), stump);
                if (lowering) tree.steps.removeLast();
                else tree.opened(player, claims, survey, target);
                tree.stance = player.blockPosition().immutable();
            }
        }
        lastBroken = target;
        interruptions = 0;
        outstanding++;
        transition(Stage.PICKUP);
        navigator = new Navigator();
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
        var witnessed = timber == null ? null : timber.nearest(player);
        if (player.getInventory().countItem(drop) >= before + outstanding && witnessed == null) {
            if (!targeted && outstanding > 0) claims.timberPickup(player);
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
            if (cut.finishColumn() && cut.continueUp(collected, 0, false) && column != null
                    && column.getY() >= player.getBlockY() && !survey.joinery(player, column.below())
                    && Protection.permits(player, column.below()) && Sight.sees(player, column.below())
                    && (tree == null || !tree.cut.contains(column.below()))
                    && !occupiedByWorker(player, column.below()) && !claims.inYard(column.below())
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
            if (!player.onGround() || stageTicks < 18 || !lowering && reachOverLip(player)) return Outcome.RUNNING;
            if (lowering) {
                lowering = false;
                stump = tree.steps.isEmpty() ? tree.base : tree.steps.peekLast();
                if (stump != null) return descend(player);
            } else return outstanding >= 30 ? descend(player) : nextCrown(player);
        }
        if (stageTicks > (timber != null ? 175 : 120)) return recover(player, "drop not recovered");
        // A dropped log takes time to fall and become collectible. Use that time
        // to fell the next exposed log without leaving this stance. Keep one
        // inventory baseline and the witnessed drops until the whole batch lands.
        if (!targeted && !lowering && stageTicks == 1 && witnessed != null && stump == null && cut.finishColumn()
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
        if (!targeted && !lowering && cut.finishColumn() && stump == null && column != null && outstanding < 6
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
        if (!targeted && !lowering && (stageTicks == 15 || stageTicks == 68 && stump != null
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
        // Never switch to another player's loose stack. A missing receipt only
        // authorizes returning to the block we just broke.
        var nearest = expected.is(BlockTags.OVERWORLD_NATURAL_LOGS) ? witnessed
                : player.level().getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(3.5, 9, 3.5),
                item -> item.isAlive() && !item.isInvisibleTo(player) && player.hasLineOfSight(item)
                        && Salvage.unclaimed(item) && item.getItem().is(drop)
                        && !Protection.blocked(player.level(), item.blockPosition()))
                .stream().min(java.util.Comparator.comparingDouble(item -> item.distanceToSqr(player))).orElse(null);
        if (nearest == null) {
            if (timber != null && stageTicks >= 25 && outstanding > 0 && target.getY() == player.getBlockY()
                    && uncover(player, target.above())) return Outcome.RUNNING;
            // A lower drop can be hidden by the next log as it spawns. After
            // clearing the column, walk right through that known opening. A
            // one-block stop can miss a bouncing stack on the far side.
            var base = Vec3.atBottomCenterOf(target).with(Direction.Axis.Y, Math.min(player.getY(), target.getY()));
            double reach = !targeted && stump == null && stageTicks > 22 ? 0.20 : 1.02;
            // A witnessed log can roll past the broken cell and out of sight behind a leaf left over it.
            // When the stance beside the cell does not show it, look from the other sides in turn.
            if (timber != null && timber.opening()) {
                navigator.stop(player);
                // Choose lookouts afresh once the leaf is gone.
                if (!timber.openPocket(player, target)) lookouts = null;
                return Outcome.RUNNING;
            }
            var view = timber != null && stageTicks > 40 ? lookout(player) : null;
            // Every side of the cut is under the crown. Open a stance beside it and look again.
            if (timber != null && stageTicks > 40 && view == null && timber.openPocket(player, target)) {
                navigator.stop(player);
                return Outcome.RUNNING;
            }
            if (view != null) {
                navigator.tick(player, view, 0.3);
            } else if (stageTicks > 10 && player.position().distanceTo(base) > reach) {
                navigator.tick(player, base, reach);
            } else navigator.stop(player);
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
        }
        return Outcome.RUNNING;
    }

    /** A standable cell beside the broken block at the worker's level: the far side first, a new one every 30 ticks. */
    private Vec3 lookout(EntityPlayerMPFake player) {
        if (lookouts == null) {
            lookouts = new java.util.ArrayList<>();
            var terrain = new NavigationTerrain(player, true);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                var cell = new NavigationRoute.Cell(target.getX() + dx, target.getZ() + dz);
                var floor = terrain.at(cell);
                if (floor.usable() && Math.abs(floor.y() - player.getY()) <= 1.1)
                    lookouts.add(new Vec3(cell.x() + .5, floor.y(), cell.z() + .5));
            }
            var from = player.position();
            lookouts.sort(java.util.Comparator.comparingDouble(point -> -point.distanceToSqr(from)));
            Olympus.LOG.info("event=timber_lookout agent={} at={} stances={}", player.getGameProfile().name(),
                    target.toShortString(), lookouts.size());
        }
        return lookouts.isEmpty() ? null : lookouts.get((stageTicks - 41) / 30 % lookouts.size());
    }

    private Outcome recover(EntityPlayerMPFake player, String message) {
        if (targeted) return fail(message);
        // Record only matching pickups. Unrecovered drops never satisfy the order.
        int recovered = Math.clamp(player.getInventory().countItem(drop) - before, 0, outstanding);
        if (recovered > 0) claims.timberPickup(player);
        int repaid = Math.min(borrowed, recovered);
        borrowed -= repaid;
        collected += recovered - repaid;
        outstanding -= recovered;
        boolean resume = (supply || ranging) && TimberDrops.room(player, drop) && ++deferrals <= 2
                && player.onGround() && stump == null;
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
            // A lost drop is no reason to leave the rest of the trunk hanging.
            if (tree != null && !tree.seen.isEmpty() && !cut.satisfied(collected)) return nextCrown(player);
            if (cut.satisfied(collected)) return Outcome.SUCCESS;
            return rescan(player);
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
        survey.lookAgain();
        navigator = new Navigator();
        transition(Stage.SCAN);
        return Outcome.RUNNING;
    }

    private Outcome descend(EntityPlayerMPFake player) {
        navigator.stop(player);
        navigator = new Navigator();
        landing = null;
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

    private static BlockPos landingBeside(EntityPlayerMPFake player, BlockPos base) {
        var terrain = new NavigationTerrain(player, true);
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = base.relative(side);
            var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (surface.usable() && Math.abs(surface.y() - next.getY()) < 0.1 && Protection.permits(player, next))
                return next;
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
            landing = landingBeside(player, stump);
            if (landing == null) return fail("no safe landing beside stump");
        }
        if (landing != null) {
            var result = navigator.tick(player, Vec3.atBottomCenterOf(landing), 0.18);
            if (result == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (result != Navigator.Result.ARRIVED) return fail("cannot descend from stump");
            navigator.stop(player);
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

    private Outcome retry(EntityPlayerMPFake player, String cause) {
        inaccessible = targeted && stage == Stage.APPROACH && outstanding == 0;
        if (targeted || lowering || ++attempts > 12) return fail(cause);
        if (outstanding > 0) {
            // The new, higher target is obstructed. Only the confirmed lower breaks can earn credit.
            if (tree == null || !tree.seen.containsKey(target) || attempts > 1) skipped.add(target);
            target = lastBroken;
            navigator.stop(player);
            transition(Stage.PICKUP);
            return Outcome.RUNNING;
        }
        skipped.add(target);
        if (stump != null && expected != null) return descend(player);
        if (supply || ranging) scout.reject(target);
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
        if (bench != null) return "workbench " + (reason.isEmpty() ? stage : reason);
        if (replant != null && reason.isEmpty()) return replant.detail();
        String doing = lead != null ? "joining a teammate's cut" : tunnel != null && tunnel.active() ? "opening leaves" : stage.toString();
        return "gather " + collected + "/" + cut.minimum() + " " + (reason.isEmpty() ? doing : reason);
    }
}
