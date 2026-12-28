package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/** Refill a crater or a hole near home, bottom-up, with owned natural blocks placed by ordinary use.
 * Only cells on record: what the explosion or the crew's own digging took, and for a hole nobody has a record of, what is
 * seen open from its edge. A paid block of a building is left to the building's own repair. An opening that is not on
 * record, including anything a human dug, stays open. */
final class CraterFill implements Skill {
    private enum Stage { APPROACH, DROPS, FILL, SUPPLY, SWEEP }
    /** A steady, human rhythm: four placements a second at most. */
    private static final int PACE = 5;
    /** Blocks of ore one job takes along before it buries them, and the most earth one trip fetches. */
    private static final int ORES = 8, LOAD = 128;
    /** How far an unrecorded hole may lead on, in cells and downwards, before it counts as a cave or a mine. */
    private static final int BEYOND = 64, DEEPEST = 7;
    /** Ticks without a block set, a cell found or a drop picked up, after which the job ends. A walk round two houses takes about 400. */
    private static final int STILL = 1000;
    private static final Direction[] FACES = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST,
            Direction.WEST, Direction.UP};

    private final Tasks tasks;
    private final Agent agent;
    private final Craters.Crater crater;
    private final Set<BlockPos> recorded = new HashSet<>();
    private final Set<BlockPos> receipts = new HashSet<>();
    private final Set<BlockPos> pockets = new HashSet<>();
    private final Set<BlockPos> openings = new HashSet<>();
    private final Set<BlockPos> refused = new HashSet<>();
    /** Not now: a crew still works on that ground, or nobody knows yet whose cell it is. */
    private final Set<BlockPos> later = new HashSet<>();
    /** Cells of an unrecorded hole that have been looked round. */
    private final Set<BlockPos> surveyed = new HashSet<>();
    /** Looked at from the footing the worker has now. */
    private final Set<BlockPos> glanced = new HashSet<>();
    private int progress, moved, nearest = Integer.MAX_VALUE;
    /** For the next one who would try, see {@link Craters.Crater#free}. */
    private String stopped = "";
    /** The dark under a cave's roof that the blast has torn open. The ground is closed over it. */
    private final Set<BlockPos> caves = new HashSet<>();
    private final boolean crew;
    private int grown, ores, beyond;
    private final Map<BlockPos, Integer> attempts = new HashMap<>();
    private final Map<String, Integer> used = new TreeMap<>();
    private final Map<String, Integer> brought = new HashMap<>();
    private final Set<UUID> chased = new HashSet<>();
    /** Footings already tried for each cell. A doorway that failed for one cell may suit the next. */
    private final Map<BlockPos, Set<BlockPos>> stances = new HashMap<>();
    private final Set<BlockPos> tried = new HashSet<>();
    /** Somebody else in the bowl keeps a way out too. */
    private final SitePits pits = new SitePits(this::ground);
    private BlockPos focus, door;
    private int closeTries, doorWalks;
    private boolean revisited, complete;
    private ServerLevel level;
    private UUID worker;
    private int surface;
    private Stage stage = Stage.APPROACH;
    private Stage resume = Stage.FILL;
    private Skill child;
    private String detail;
    private int ticks, deadline, pause, placed, scoops, borrowTrips, chestTrips, approaches, visits, stageVisits, rays;
    private boolean visited, supplying, fallback, wanting;
    private String needBefore;
    private boolean failed;
    /** The ore that is being taken out. */
    private BlockPos digging;
    private ItemEntity pursued;
    private int pickupWait;
    private BlockPos finishing;
    private String finishingBefore;
    // An incremental stance search for one target, a few columns per tick.
    private BlockPos seeking;
    private List<BlockPos> columns = List.of();
    private int cursor;
    private BlockPos best;
    private double bestCost;
    private NavigationTerrain terrain;

    /** @param crew the crew that repairs the building asks: then the ground under its own site is part of the job */
    CraterFill(Tasks tasks, Agent agent, Craters.Crater crater, boolean crew) {
        this.tasks = tasks;
        this.agent = agent;
        this.crater = crater;
        this.crew = crew;
        detail = "checking the " + hole();
    }

    /** A few cells that no creeper took and no builder waits for. */
    private boolean small() { return !crew && crater.chore() && recorded.size() <= HoleChore.SMALL; }

    private String hole() {
        return (crater.kind == CraterPlan.Kind.BLAST ? "crater at " : "hole at ") + crater.center.toShortString();
    }

    @Override public String skillName() { return "crater"; }

    /** The door of a house stands open for this job. */
    boolean doorOpen() { return door != null; }

    private void start(EntityPlayerMPFake p) {
        level = p.level();
        worker = p.getUUID();
        deadline = 1800;
        sync();
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            brought.merge(MenuActions.read(stack).id(), stack.getCount(), Integer::sum);
        }
    }

    /** Another blast, sand that slid in, or a dug ore can add cells while the job is on. */
    private void sync() {
        int before = recorded.size();
        grown = crater.grown;
        recorded.addAll(crater.cells.keySet());
        surface = before == 0 ? crater.surface() : Math.max(surface, crater.surface());
        deadline += 150 * (recorded.size() - before);
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (level == null) start(p);
        rays = 0;
        if (p.level() != level) return fail("left the Overworld");
        if (!p.getUUID().equals(crater.worker)) return fail("another worker took the crater");
        if (!Craters.remembered(level, crater)) {
            if (!crater.cells.isEmpty()) return fail("someone is digging in the crater");
            // Every cell is back. All that remains is to shut a door opened for the job.
            complete = true;
        } else {
            Craters.renew(level, crater, worker);
            if (Craters.interrupted(level, crater)) return fail("a player is digging at the " + hole());
            if (grown != crater.grown) sync();
        }
        if (++ticks > deadline) return placed > 0 ? succeed(p) : fail("crater fill deadline");
        int now = placed + recorded.size() + visits, away = (int) horizontal(p);
        boolean nearer = !crew && crater.chore() && away < nearest;
        if (nearer) nearest = away;
        if (now != progress || supplying || nearer) {
            progress = now;
            moved = ticks;
        } else if (ticks - moved > (small() || !crew && crater.chore() && away > 8 ? HoleChore.STILL : STILL))
            return placed > 0 ? succeed(p) : fail("no footing at the " + hole(), "footing");
        if (!Farm.ready(p) || p.getHealth() <= 8) return fail("unsafe or busy");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            var done = child;
            child = null;
            glanced.clear();
            done.stop(p);
            finished(p, done, result);
            return failed ? Outcome.FAILED : Outcome.RUNNING;
        }
        if (complete) return finish(p);
        if (pickupWait > 0) {
            if (--pickupWait > 0 && pursued != null && pursued.isAlive()
                    && p.distanceToSqr(pursued) < 4) return Outcome.RUNNING;
            pickupWait = 0;
            pursued = null;
        }
        return switch (stage) {
            case APPROACH -> approach(p);
            case DROPS, SWEEP -> drops(p);
            case FILL -> fill(p);
            case SUPPLY -> supply(p);
        };
    }

    private void finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (digging != null) {
            var at = digging;
            digging = null;
            if (level.getBlockState(at).canBeReplaced()) {
                Craters.extend(level, crater, at, "stone");
                Olympus.LOG.info("event=crater_ore agent={} at={}", agent.alias(), at.toShortString());
            } else refused.add(at);
            return;
        }
        if (stage == Stage.APPROACH && result == Outcome.FAILED && ++approaches > 2 && horizontal(p) > 10) {
            fail("cannot reach the crater", "footing");
        } else if (supplying) {
            supplying = false;
            stage = Stage.APPROACH;
            approaches = 0;
        } else if (pursued != null && done instanceof Walk) pickupWait = 12;
    }

    private double horizontal(EntityPlayerMPFake p) {
        return Math.hypot(p.getX() - crater.center.getX() - .5, p.getZ() - crater.center.getZ() - .5);
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if ((horizontal(p) > 6 || Math.abs(p.getY() - surface) > 3) && approaches <= 2) {
            detail = "walking to the " + hole();
            child = new Walk(new BlockPos(crater.center.getX(), surface, crater.center.getZ()), 3.5);
            return Outcome.RUNNING;
        }
        enter(visited ? Stage.FILL : Stage.DROPS);
        resume = Stage.FILL;
        visited = true;
        return Outcome.RUNNING;
    }

    private void enter(Stage next) {
        stage = next;
        stageVisits = 0;
    }

    // ----- Loose blocks thrown by the blast -----

    private ItemEntity nearestDrop(EntityPlayerMPFake p) {
        var placeable = CraterMaterials.placeable();
        ItemEntity nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(crater.center).inflate(7, 5, 7), ItemEntity::isAlive)) {
            if (chased.contains(drop.getUUID()) || !placeable.contains(MenuActions.read(drop.getItem()).id())
                    || drop.isInLava() || drop.isOnFire() || !Salvage.unclaimed(drop)
                    || tasks.claims().salvage.protectedDrop(drop) || !Recovery.visible(p, drop)
                    || !MenuActions.hasRoom(p, drop.getItem().copyWithCount(1))) continue;
            // Never climb into a hole nobody recorded, or under a wall or floor, to reach a block.
            var at = drop.blockPosition();
            if (!recorded.contains(at) && at.getY() < surface - 1 || covered(at)) continue;
            double d = p.distanceToSqr(drop);
            if (d < distance) {
                distance = d;
                nearest = drop;
            }
        }
        return nearest;
    }

    private Outcome drops(EntityPlayerMPFake p) {
        int limit = stage == Stage.SWEEP ? 6 : 12;
        var drop = visits < 32 && stageVisits < limit ? nearestDrop(p) : null;
        if (drop == null) {
            if (stage == Stage.SWEEP) return finish(p);
            enter(resume);
            return Outcome.RUNNING;
        }
        visits++;
        stageVisits++;
        chased.add(drop.getUUID());
        pursued = drop;
        detail = "picking up blocks the explosion threw";
        child = new Walk(drop.blockPosition(), 0.6);
        return Outcome.RUNNING;
    }

    // ----- Filling -----

    private List<BlockPos> open(EntityPlayerMPFake p) {
        var open = new ArrayList<BlockPos>();
        later.clear();
        for (var entry : List.copyOf(crater.cells.entrySet())) {
            var pos = entry.getKey();
            if (receipts.contains(pos) || pockets.contains(pos) || openings.contains(pos) || refused.contains(pos)) continue;
            if (!Protection.permits(p, pos)) {
                refused.add(pos);
                continue;
            }
            var owner = SiteDamage.owner(level, pos);
            if (owner == SiteDamage.Owner.BUILDING) {
                receipts.add(pos);
                continue;
            }
            if (owner == SiteDamage.Owner.UNDECIDED || !crew && Craters.plot(level, pos)) {
                later.add(pos);
                continue;
            }
            var state = level.getBlockState(pos);
            // An empty or flooded cell, or one with nothing but snow or grass in it. Anything else got there by itself.
            if (!state.canBeReplaced()) {
                refused.add(pos);
                continue;
            }
            open.add(pos);
        }
        return open;
    }

    /** Nobody knows how far an unrecorded hole goes, under a floor for example. Look from its edge into every cell beside the
     * known ones. True while there is more to look at in this tick. Null when it leads on into a cave or a mine. */
    private Boolean survey(EntityPlayerMPFake p, List<BlockPos> open) {
        for (var at : open) {
            // From one footing every cell gets one look. The same hidden corners would use up the rays of every tick for ever.
            if (surveyed.contains(at) || glanced.contains(at)) continue;
            // A cell that is out of sight from here gets another look from the next footing.
            if (at.distToCenterSqr(p.getEyePosition()) > 36) continue;
            if (rays > 12) return true;
            boolean all = true;
            for (var side : Direction.values()) {
                var next = at.relative(side);
                if (side == Direction.UP || recorded.contains(next) || next.getY() >= surface
                        || next.getY() == surface - 1 && !Craters.under(level, next)) continue;
                rays++;
                var hit = Sight.ray(p, Vec3.atCenterOf(next));
                if (hit != null && hit.getType() != HitResult.Type.MISS
                        && hit.getLocation().distanceToSqr(Vec3.atCenterOf(next)) > 0.0004 && !hit.getBlockPos().equals(next)) {
                    all = false;
                    continue;
                }
                if (!level.getBlockState(next).canBeReplaced() || !level.getFluidState(next).isEmpty()) continue;
                if (++beyond > BEYOND || surface - next.getY() > DEEPEST) return null;
                if (Craters.extend(level, crater, next, "dirt")) {
                    recorded.add(next);
                    deadline += 150;
                }
            }
            glanced.add(at);
            if (all) surveyed.add(at);
        }
        return false;
    }

    private boolean solid(BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && !state.canBeReplaced() && state.isCollisionShapeFullBlock(level, pos);
    }

    private static CraterPlan.Cell cell(BlockPos pos) { return new CraterPlan.Cell(pos.getX(), pos.getY(), pos.getZ()); }
    private static BlockPos pos(CraterPlan.Cell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }

    private Map<String, Integer> spendable(EntityPlayerMPFake p) { return spendable(p, brought); }

    /** What somebody can lay here, less a few blocks for tools and climbs. Without a list of what they came with, all of it is their own. */
    static Map<String, Integer> spendable(EntityPlayerMPFake p, Map<String, Integer> brought) {
        var placeable = CraterMaterials.placeable();
        var counts = new HashMap<String, Integer>();
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) continue;
            var id = MenuActions.read(stack).id();
            if (placeable.contains(id)) counts.merge(id, stack.getCount(), Integer::sum);
        }
        counts.replaceAll((id, count) -> CraterMaterials.spendable(id, count, brought == null ? count : brought.getOrDefault(id, 0)));
        return counts;
    }

    private Outcome fill(EntityPlayerMPFake p) {
        if (pause > 0) {
            pause--;
            return Outcome.RUNNING;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.05) return Outcome.RUNNING;
        if (finishing != null) {
            refinish(p, finishing, finishingBefore);
            finishing = null;
            pause = PACE;
            return Outcome.RUNNING;
        }
        var open = open(p);
        if (open.isEmpty() && !revisited && pockets.removeIf(pos -> passable(pos.above()))) {
            // Cells skipped earlier may be in reach now that the ground around them is back.
            // One more pass, from fresh footing. Enclosed pockets stay as they are.
            revisited = true;
            attempts.clear();
            stances.clear();
            tried.clear();
            doorWalks = 0;
            focus = null;
            Olympus.LOG.info("event=crater_revisit agent={} at={}", agent.alias(), crater.center.toShortString());
            return Outcome.RUNNING;
        }
        if (open.isEmpty()) {
            enter(Stage.SWEEP);
            return Outcome.RUNNING;
        }
        if (crater.kind == CraterPlan.Kind.FOUND) {
            var more = survey(p, open);
            if (more == null) {
                Craters.settle(level, crater, "leads on underground");
                return fail("the " + hole() + " leads on underground");
            }
            if (more || grown != crater.grown) return Outcome.RUNNING;
        }
        var pending = open.stream().map(CraterFill::cell).toList();
        var bridged = new HashSet<CraterPlan.Cell>();
        for (var at : pockets) bridged.add(cell(at));
        for (var at : caves) bridged.add(cell(at));
        var layer = CraterPlan.classify(pending, bridged, c -> solid(pos(c).below()));
        for (var c : layer.overOpening()) {
            // The floor of a found hole counts only once somebody has looked at it from close by.
            if (crater.kind == CraterPlan.Kind.FOUND && !surveyed.contains(pos(c))) return seek(p, pos(c), new HashSet<>(open));
            if (crater.kind == CraterPlan.Kind.BLAST && cave(p, pos(c).below())) {
                caves.add(pos(c).below());
                return Outcome.RUNNING;
            }
            openings.add(pos(c));
            Olympus.LOG.info("event=crater_opening agent={} cell={} below={}", agent.alias(), pos(c).toShortString(),
                    pos(c).below().toShortString());
        }
        if (layer.ready().isEmpty()) return Outcome.RUNNING;
        var eye = p.getEyePosition();
        var ready = new ArrayList<>(layer.ready());
        // A roof grows from its edge inwards.
        if (!caves.isEmpty() && ready.stream().anyMatch(c -> !hangs(pos(c)))) ready.removeIf(c -> hangs(pos(c)));
        ready.sort(CraterPlan.order(eye.x, eye.y, eye.z, c -> {
            var above = pos(c).above();
            return !recorded.contains(above) && !level.getBlockState(above).getCollisionShape(level, above).isEmpty();
        }));
        int lowest = ready.getFirst().y();
        // The cell this stance was chosen for leads its layer. The sort is stable.
        if (focus != null) {
            var f = cell(focus);
            if (ready.remove(f)) ready.addFirst(f);
            else focus = null;
            ready.sort(Comparator.comparingInt(CraterPlan.Cell::y));
        }
        var openSet = new HashSet<>(open);
        var spend = spendable(p);
        int soilTops = 0;
        for (var pos : open) if (!recorded.contains(pos.above())
                && CraterMaterials.family(crater.cells.get(pos)) == CraterMaterials.Family.SOIL) soilTops++;
        BlockPos stanceFor = null;
        BlockPos needFor = null;
        int checks = 0;
        // Something else left the worker in a pocket under a wall or floor. Climb out before
        // filling anything, so the worker can never close the way out over their own head.
        var feet = p.blockPosition();
        boolean pinned = (recorded.contains(feet) || feet.getY() < surface - 1) && covered(feet);
        for (var c : ready) {
            if (c.y() != lowest) break;
            var target = pos(c);
            boolean top = !recorded.contains(target.above());
            String before = crater.cells.get(target);
            if (before == null) continue;
            boolean raised = target.getY() >= crater.center.getY();
            var item = CraterMaterials.choose(before, top, raised, solid(target.below()), spend, top ? 0 : soilTops, fallback);
            if (item == null) {
                if (needFor == null) {
                    needFor = target;
                    needBefore = before;
                }
                continue;
            }
            if (stanceFor == null) stanceFor = target;
            // Standing in the next cell. Step aside before filling it.
            if (pinned || p.getBoundingBox().intersects(new AABB(target))) continue;
            if (checks++ >= 3 || rays > 24) break;
            if (scoop(p, target)) {
                pause = PACE;
                return Outcome.RUNNING;
            }
            if (Place.occupied(p, target) || !keepsExit(p, target)
                    || pits.shutsIn(p, target, level.getServer().getTickCount(), other -> other == p) != null) continue;
            if (sweep(p, target) || ore(p, target)) return Outcome.RUNNING;
            var hit = support(p, target, openSet);
            if (hit != null) {
                place(p, target, item, hit, before, top);
                return Outcome.RUNNING;
            }
        }
        if (stanceFor != null) return seek(p, stanceFor, openSet);
        if (needFor != null) {
            enter(Stage.SUPPLY);
            return Outcome.RUNNING;
        }
        return Outcome.RUNNING;
    }

    /** Nothing solid on any side yet that a block could be set against. */
    private boolean hangs(BlockPos at) {
        for (var side : Direction.values()) if (side != Direction.UP && solid(at.relative(side))) return false;
        return true;
    }

    /** Wide open under the crater, with nothing in sight that a player has set there. A narrow shaft is somebody's way down. */
    private boolean cave(EntityPlayerMPFake p, BlockPos below) {
        if (Craters.kept(level, below) || !level.getFluidState(below).isEmpty()) return false;
        int wide = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = below.relative(side);
            if (!recorded.contains(next) && passable(next)) wide++;
        }
        if (wide < 2) return false;
        for (var near : BlockPos.betweenClosed(below.offset(-3, -3, -3), below.offset(3, 1, 3)))
            if (GroundHoles.sign(BuiltInRegistries.BLOCK.getKey(level.getBlockState(near).getBlock()).getPath())
                    && Sight.sees(p, near)) return false;
        return true;
    }

    /** Snow of two layers and more is in the way of a block. A single layer gives way to it by itself. */
    private boolean sweep(EntityPlayerMPFake p, BlockPos target) {
        var state = level.getBlockState(target);
        if (!state.is(Blocks.SNOW) || state.getValue(SnowLayerBlock.LAYERS) < 2
                || Sight.aim(p, target, Vec3.atBottomCenterOf(target).add(0, 0.1, 0)) == null) return false;
        detail = "clearing snow from the " + hole();
        child = new SchematicBreak(tasks.claims(), target).snowOnly();
        return true;
    }

    /** Ore laid open beside the next cell comes out first if this worker has the pick for it. Its place is filled like the rest. */
    private boolean ore(EntityPlayerMPFake p, BlockPos target) {
        if (ores >= ORES || p.getInventory().getFreeSlot() < 0) return false;
        for (var side : Direction.values()) {
            var at = target.relative(side);
            if (side == Direction.UP || recorded.contains(at) || refused.contains(at)) continue;
            var state = level.getBlockState(at);
            if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_ore")) continue;
            int tool = SchematicBreak.tool(p, state);
            var stack = tool < 0 ? null : p.getInventory().getItem(tool);
            if (stack == null || !stack.isCorrectToolForDrops(state) || stack.getMaxDamage() - stack.getDamageValue() < 5
                    || SiteDamage.owner(level, at) != SiteDamage.Owner.NONE || !Protection.permits(p, at) || lavaNear(at)
                    || Sight.aim(p, at, Vec3.atCenterOf(at).add(side.getOpposite().getUnitVec3().scale(0.49))) == null) continue;
            ores++;
            digging = at;
            detail = "taking the ore out of the " + hole();
            child = new SchematicBreak(tasks.claims(), at);
            return true;
        }
        return false;
    }

    /** The exact visible face of a solid neighbour that bounds the target, within reach. */
    private BlockHitResult support(EntityPlayerMPFake p, BlockPos target, Set<BlockPos> open) {
        if (!Protection.permits(p, target) || !p.isWithinBlockInteractionRange(target, 0)) return null;
        var there = level.getBlockState(target);
        if (!there.isAir() && there.getFluidState().isEmpty()) {
            // A click on thin snow or a tuft of grass puts the block in its place.
            var shape = there.getShape(level, target);
            var hit = shape.isEmpty() ? null : Sight.aim(p, target, shape.bounds().getCenter().add(Vec3.atLowerCornerOf(target)));
            if (hit != null) return hit;
        }
        for (var toward : FACES) {
            var support = target.relative(toward);
            if (open.contains(support) || !Protection.permits(p, support)) continue;
            var state = level.getBlockState(support);
            var visible = toward.getOpposite();
            if (state.canBeReplaced() || !state.isFaceSturdy(level, support, visible)) continue;
            var center = Vec3.atCenterOf(target).add(toward.getUnitVec3().scale(0.501));
            if (++rays > 24) return null;
            var hit = Sight.aim(p, support, center);
            if (hit != null && hit.getDirection() == visible) return hit;
            for (var side : Direction.values()) {
                if (side.getAxis() == toward.getAxis()) continue;
                if (++rays > 24) return null;
                hit = Sight.aim(p, support, center.add(side.getUnitVec3().scale(0.32)));
                if (hit != null && hit.getDirection() == visible) return hit;
            }
        }
        return null;
    }

    private int slot(EntityPlayerMPFake p, String item) {
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.getItem() instanceof BlockItem && MenuActions.read(stack).id().equals(item))
                return i;
        }
        return -1;
    }

    private void place(EntityPlayerMPFake p, BlockPos target, String item, BlockHitResult hit, String before, boolean top) {
        int slot = slot(p, item);
        if (slot < 0) return;
        var block = ((BlockItem) p.getInventory().getItem(slot).getItem()).getBlock();
        var claims = tasks.claims();
        if (!claims.acquire(p, target, this)) {
            miss(target, "claimed");
            return;
        }
        try {
            if (!Craft.select(p, slot) || !p.mayUseItemAt(target, hit.getDirection(), p.getMainHandItem())) {
                miss(target, "cannot select or use material");
                return;
            }
            var prior = level.getBlockState(target);
            int count = p.getInventory().countItem(block.asItem());
            var input = Survival.inputs(p);
            input.setSneaking(true);
            try {
                UseBlock.click(p, hit);
            } finally {
                input.setSneaking(false);
            }
            if (!level.getBlockState(target).is(block) || p.getInventory().countItem(block.asItem()) != count - 1) {
                Olympus.LOG.info("event=placement_unconfirmed agent={} target={} hit={} face={} material={} prior={}",
                        agent.alias(), target.toShortString(), hit.getBlockPos().toShortString(), hit.getDirection(),
                        item, prior.getBlock());
                miss(target, "placement unconfirmed");
                return;
            }
        } finally {
            claims.release(this);
        }
        placed++;
        if (target.equals(focus)) focus = null;
        used.merge(item, 1, Integer::sum);
        pause = PACE;
        detail = "filling the " + hole() + ", " + placed + " placed";
        Olympus.LOG.info("event=crater_place agent={} at={} before={} item={} top={} feet={}", agent.alias(),
                target.toShortString(), before, item, top, p.blockPosition().toShortString());
        if (top && CraterMaterials.finish(before) != null) {
            finishing = target;
            finishingBefore = before;
        }
    }

    private void miss(BlockPos target, String reason) {
        if (attempts.merge(target, 1, Integer::sum) >= 4) {
            pockets.add(target);
            Olympus.LOG.info("event=crater_unreachable agent={} cell={} reason={}", agent.alias(), target.toShortString(), reason);
        }
        pause = PACE;
    }

    /** A real bucket on a flooded source, if one is carried and there is room for it. */
    private boolean scoop(EntityPlayerMPFake p, BlockPos target) {
        var fluid = level.getFluidState(target);
        if (scoops >= 4 || fluid.isEmpty() || !fluid.isSource()) return false;
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < 36; i++) if (MenuActions.read(inv.getItem(i)).id().equals("bucket")) {
            slot = i;
            break;
        }
        if (slot < 0 || inv.getItem(slot).getCount() > 1 && inv.getFreeSlot() < 0) return false;
        var point = Vec3.atBottomCenterOf(target).add(0, 0.88, 0);
        if (Sight.aim(p, target, point, ClipContext.Fluid.SOURCE_ONLY) == null || !Craft.select(p, slot)) return false;
        var hit = Sight.aim(p, target, point, ClipContext.Fluid.SOURCE_ONLY);
        if (hit == null || !p.mayUseItemAt(target.relative(hit.getDirection()), hit.getDirection(), p.getMainHandItem()))
            return false;
        boolean lava = level.getBlockState(target).is(Blocks.LAVA);
        var full = lava ? Items.LAVA_BUCKET : Items.WATER_BUCKET;
        int empty = inv.countItem(Items.BUCKET), filled = inv.countItem(full);
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        scoops++;
        boolean ok = inv.countItem(Items.BUCKET) == empty - 1 && inv.countItem(full) == filled + 1;
        Olympus.LOG.info("event=crater_scoop agent={} cell={} fluid={} confirmed={}", agent.alias(),
                target.toShortString(), lava ? "lava" : "water", ok);
        return ok;
    }

    /** A path or a tilled plot comes back as dirt. Finish it with the worker's own tool if it has one. */
    private void refinish(EntityPlayerMPFake p, BlockPos pos, String before) {
        var tool = CraterMaterials.finish(before);
        if (tool == null || !level.getBlockState(pos).is(Blocks.DIRT) || !level.getBlockState(pos.above()).isAir()
                || !p.isWithinBlockInteractionRange(pos, 0)) return;
        var tag = tool.equals("shovel") ? ItemTags.SHOVELS : ItemTags.HOES;
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.is(tag) && stack.getDamageValue() < stack.getMaxDamage() - 1) {
                slot = i;
                break;
            }
        }
        var point = Vec3.atBottomCenterOf(pos).add(0, 0.999, 0);
        if (slot < 0 || !Craft.select(p, slot)) return;
        var hit = Sight.aim(p, pos, point);
        if (hit == null || hit.getDirection() != Direction.UP) return;
        UseBlock.click(p, hit);
        var expected = tool.equals("shovel") ? Blocks.DIRT_PATH : Blocks.FARMLAND;
        Olympus.LOG.info("event=crater_refinish agent={} cell={} surface={} confirmed={}", agent.alias(),
                pos.toShortString(), before, level.getBlockState(pos).is(expected));
    }

    // ----- Choosing where to stand -----

    private Outcome seek(EntityPlayerMPFake p, BlockPos target, Set<BlockPos> open) {
        if (!target.equals(seeking)) {
            seeking = target;
            cursor = 0;
            best = null;
            bestCost = Double.POSITIVE_INFINITY;
            var list = new ArrayList<BlockPos>();
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++)
                if (dx != 0 || dz != 0) list.add(target.offset(dx, 0, dz));
            list.sort(Comparator.comparingDouble(c -> Math.hypot(c.getX() + .5 - p.getX(), c.getZ() + .5 - p.getZ())));
            columns = list;
            terrain = NavigationTerrain.grade(p);
            detail = "finding footing beside the crater";
        }
        var pending = open.stream().map(CraterFill::cell).collect(Collectors.toSet());
        for (int n = 0; n < 8 && cursor < columns.size(); n++) consider(p, terrain, columns.get(cursor++), target, pending);
        if (cursor < columns.size()) return Outcome.RUNNING;
        seeking = null;
        int tries = attempts.merge(target, 1, Integer::sum);
        // A cell under a house's own floor is reached through its door. Elsewhere, only when other footing fails.
        if (tries >= (tasks.claims().building(target.above()) ? 1 : 3) && openDoor(p, target)) return Outcome.RUNNING;
        if (best == null && tries <= 3) {
            // Nothing in view from here. Look again from beside the column: over it, then from
            // its open sides. A route may lead round through a door into a room.
            var vantage = new ArrayList<BlockPos>();
            vantage.add(new BlockPos(target.getX(), surface, target.getZ()));
            for (var side : Direction.Plane.HORIZONTAL) vantage.add(new BlockPos(target.getX(), surface, target.getZ()).relative(side));
            vantage.removeIf(v -> !level.getBlockState(v).getCollisionShape(level, v).isEmpty() || tried.contains(v));
            if (!vantage.isEmpty()) {
                vantage.sort(Comparator.comparingDouble(v -> v.distToCenterSqr(p.position())));
                var next = vantage.getFirst();
                tried.add(next);
                child = new Walk(next, tries == 1 ? 1.5 : 0.8);
                return Outcome.RUNNING;
            }
        }
        if (best == null || tries > (small() ? HoleChore.FOOTINGS : 6)) {
            pockets.add(target);
            focus = null;
            Olympus.LOG.info("event=crater_unreachable agent={} cell={} reason=no_stance tries={} feet={}", agent.alias(),
                    target.toShortString(), tries, p.blockPosition().toShortString());
            return Outcome.RUNNING;
        }
        Olympus.LOG.info("event=crater_stance agent={} cell={} stance={} tries={}", agent.alias(), target.toShortString(),
                best.toShortString(), tries);
        stances.computeIfAbsent(target, k -> new HashSet<>()).add(best);
        focus = target;
        child = new Walk(best, 0.3);
        best = null;
        return Outcome.RUNNING;
    }

    private void consider(EntityPlayerMPFake p, NavigationTerrain terrain, BlockPos column, BlockPos target,
                          Set<CraterPlan.Cell> pending) {
        var floor = terrain.at(new NavigationRoute.Cell(column.getX(), column.getZ()));
        if (!floor.usable()) return;
        var feet = new BlockPos(column.getX(), (int) Math.floor(floor.y() + 1e-3), column.getZ());
        // Firm ground, or up to three layers of snow on it.
        if (floor.y() - feet.getY() > (level.getBlockState(feet).is(Blocks.SNOW) ? 0.26 : 1e-3)) return;
        if (stances.getOrDefault(target, Set.of()).contains(feet) || feet.equals(p.blockPosition())) return;
        var f = cell(feet);
        var t = cell(target);
        if (!CraterPlan.stance(f, t, pending, surface)) return;
        if (!Protection.permits(p, feet) || !Protection.permits(p, feet.above()) || !Protection.permits(p, feet.below())) return;
        double eye = p.getEyeHeight();
        if (CraterPlan.reach(feet.getX() + .5, feet.getY() + eye, feet.getZ() + .5, t) > 4.0) return;
        if (lavaNear(feet) || !escapable(feet)) return;
        boolean inside = pending.contains(f) || recorded.contains(feet);
        // Never down into a hole under a wall, an overhang or a house's own floor.
        if (inside && (covered(feet) || tasks.claims().building(feet.above()))) return;
        double cost = CraterPlan.cost(f, p.getX(), p.getZ(), inside, t);
        if (cost < bestCost) {
            best = feet;
            bestCost = cost;
        }
    }

    /** Something solid over a cell inside the bowl, below the old ground: a wall, a floor or an overhang. */
    private boolean covered(BlockPos at) {
        for (int y = at.getY() + 2; y <= surface + 1; y++) {
            var above = new BlockPos(at.getX(), y, at.getZ());
            if (!recorded.contains(above) && !passable(above)) return true;
        }
        return false;
    }

    /** Inside the bowl, fill only at or below the feet, and only while a way out remains:
     * an open side to walk through or a filled side to step up on. */
    private boolean keepsExit(EntityPlayerMPFake p, BlockPos target) {
        var feet = p.blockPosition();
        if (!recorded.contains(feet) && feet.getY() >= surface - 1) return true;
        if (target.getY() > feet.getY()) return false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = feet.relative(side);
            boolean open = !next.equals(target) && passable(next) && passable(next.above());
            boolean step = (next.equals(target) || solid(next)) && passable(next.above()) && passable(next.above(2))
                    && passable(feet.above(2)) && passable(feet.above(3));
            if (open || step) return true;
        }
        return false;
    }

    private SchematicRoute.Ground ground() {
        return new SchematicRoute.Ground() {
            @Override public double stand(SchematicRoute.Cell c) { return clear(c) && !clear(c.offset(0, -1, 0)) ? c.y() : Double.NaN; }
            @Override public boolean clear(SchematicRoute.Cell c) { return passable(new BlockPos(c.x(), c.y(), c.z())); }
        };
    }

    private boolean lavaNear(BlockPos feet) {
        for (var near : BlockPos.betweenClosed(feet.offset(-1, -1, -1), feet.offset(1, 1, 1)))
            if (level.getBlockState(near).is(Blocks.LAVA)) return true;
        return false;
    }

    private boolean passable(BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
    }

    /** At least one side where a player could walk out or step up a single block. */
    private boolean escapable(BlockPos feet) {
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = feet.relative(side);
            if (passable(next) && passable(next.above()) || passable(next.above()) && passable(next.above(2))) return true;
        }
        return false;
    }

    // ----- Supplies -----

    /** Earth still needed: every waiting cell, less all that is carried and fits somewhere. One trip should do for the whole hole. */
    private int shortfall(EntityPlayerMPFake p) {
        int cells = 0, room = 0;
        for (var pos : crater.cells.keySet()) if (waiting(pos) && !later.contains(pos)) cells++;
        for (int n : spendable(p).values()) cells -= n;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty()) room += 64;
            else if (stack.is(Items.DIRT)) room += 64 - stack.getCount();
        }
        // One slot stays free for what turns up on the way.
        return Math.clamp(cells + 2, 4, Math.clamp(room - 64, 4, LOAD));
    }

    private boolean waiting(BlockPos pos) {
        return !receipts.contains(pos) && !pockets.contains(pos) && !openings.contains(pos) && !refused.contains(pos);
    }

    private Outcome supply(EntityPlayerMPFake p) {
        enter(Stage.FILL);
        if (visits < 32 && nearestDrop(p) != null) {
            enter(Stage.DROPS);
            resume = Stage.FILL;
            return Outcome.RUNNING;
        }
        // Only dirt can be fetched or dug here. A stone layer takes another owned fill first.
        boolean soil = CraterMaterials.fills(needBefore, false, false, false).stream().anyMatch(CraterMaterials::soil);
        if (!soil && !fallback && spendable(p).values().stream().anyMatch(n -> n > 0)) {
            fallback = true;
            Olympus.LOG.info("event=crater_substitute agent={} layer={}", agent.alias(), needBefore);
            return Outcome.RUNNING;
        }
        int need = shortfall(p);
        if (chestTrips++ == 0) {
            var visit = tasks.furnishings.withdraw(agent, p, tasks, new HashSet<>(),
                    new StockRun.Need(0, 0, Map.of("dirt", need)));
            if (visit != null) {
                detail = "fetching dirt from home for the crater";
                child = visit;
                supplying = true;
                return Outcome.RUNNING;
            }
        }
        if (borrowTrips < 3 && !small()) {
            var home = Craters.home(level, crater.center);
            borrowTrips++;
            deadline += 3000 + 160 * need;
            detail = "digging dirt outside town for the crater";
            child = new BorrowSoil(tasks.claims(), level, crater.center, home == null ? p.blockPosition() : home, need, borrowTrips);
            supplying = true;
            return Outcome.RUNNING;
        }
        if (!fallback) {
            fallback = true;
            Olympus.LOG.info("event=crater_substitute agent={} layer={}", agent.alias(), needBefore);
            return Outcome.RUNNING;
        }
        // Nothing more to spend. Report what was done and leave the rest.
        return placed > 0 ? finish(p) : fail("no fill material for the crater", "fill");
    }

    // ----- Completion -----

    /** Leave the house as it was found: close a door opened for the job, from within reach. */
    private Outcome finish(EntityPlayerMPFake p) {
        if (door != null) {
            var state = level.getBlockState(door);
            // Shut it from outside, never from the doorway or the room.
            boolean out = !p.getBoundingBox().intersects(new AABB(door).expandTowards(0, 1, 0))
                    && !tasks.claims().building(p.blockPosition());
            boolean range = out && p.isWithinBlockInteractionRange(door, 0), empty = false;
            if (!state.is(BlockTags.WOODEN_DOORS) || !state.getValue(DoorBlock.OPEN) || closeTries > 3) door = null;
            else if ((empty = range && hand(p)) && toggle(p, door, true)) {
                Olympus.LOG.info("event=crater_door agent={} at={} open=false", agent.alias(), door.toShortString());
                door = null;
            } else {
                closeTries++;
                var front = front(p, door, true);
                Olympus.LOG.info("event=crater_door agent={} at={} close=retry tries={} out={} reach={} hand={} feet={} front={}",
                        agent.alias(), door.toShortString(), closeTries, out, range, empty, p.blockPosition().toShortString(),
                        front == null ? "none" : front.toShortString());
                if (front != null && front.equals(p.blockPosition())) {
                    // Already there and still no clean click. Step back a block and look again.
                    var back = front.relative(Direction.getApproximateNearest(front.getX() - door.getX(), 0, front.getZ() - door.getZ()));
                    front = solid(back.below()) && passable(back) && passable(back.above()) ? back : null;
                }
                if (front != null) {
                    child = new Walk(front, 0.6);
                    return Outcome.RUNNING;
                }
            }
        }
        return succeed(p);
    }

    /** A closed wooden door of the house hides the floor inside. Go to it and open it as a player would. */
    private boolean openDoor(EntityPlayerMPFake p, BlockPos target) {
        if (doorWalks > 4) return false;
        if (door != null) {
            var state = level.getBlockState(door);
            if (state.is(BlockTags.WOODEN_DOORS) && state.getValue(DoorBlock.OPEN)) {
                // Already open. The floor of the room is seen from the doorway, or through it from
                // just outside while the floor beyond the threshold is still a hole to fall into.
                if (!door.closerThan(target, 4) || !tasks.claims().building(target.above()) || !passable(target.above()))
                    return false;
                var facing = state.getValue(DoorBlock.FACING);
                var inward = tasks.claims().building(door.relative(facing)) ? facing : facing.getOpposite();
                var spot = solid(door.below()) && solid(door.relative(inward).below()) ? door : front(p, door, true);
                if (spot == null || spot.equals(p.blockPosition())) return false;
                doorWalks++;
                attempts.merge(target, -1, Integer::sum);
                detail = "looking in through the doorway";
                Olympus.LOG.info("event=crater_door agent={} cell={} walk={}", agent.alias(), target.toShortString(), spot.toShortString());
                child = new Walk(spot, 0.6);
                return true;
            }
            // Shut since. Remember it anyway: if it is opened again for the job, it is shut again after.
            Olympus.LOG.info("event=crater_door agent={} at={} shut=elsewhere", agent.alias(), door.toShortString());
        }
        BlockPos nearest = null;
        double nearestCost = Double.POSITIVE_INFINITY;
        for (var pos : BlockPos.betweenClosed(target.offset(-3, 0, -3), target.offset(3, 2, 3))) {
            var state = level.getBlockState(pos);
            if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                    || state.getValue(DoorBlock.OPEN) || !Protection.permits(p, pos) || !Protection.permits(p, pos.above())
                    || !tasks.claims().building(pos)) continue;
            var at = pos.immutable();
            if (door != null && !door.equals(at)) continue;
            if (p.isWithinBlockInteractionRange(at, 0) && hand(p) && toggle(p, at, false)) {
                door = at;
                Olympus.LOG.info("event=crater_door agent={} at={} open=true", agent.alias(), at.toShortString());
                // Step into the doorway, where the floor inside comes into view.
                if (solid(at.below())) child = new Walk(at, 0.6);
                return true;
            }
            var front = front(p, at, false);
            if (front != null && front.distSqr(p.blockPosition()) < nearestCost) {
                nearest = front;
                nearestCost = front.distSqr(p.blockPosition());
            }
        }
        if (nearest == null || nearest.equals(p.blockPosition())) return false;
        doorWalks++;
        // Going round to the door is not a failed footing for this cell.
        attempts.merge(target, -1, Integer::sum);
        detail = "going round to the door";
        Olympus.LOG.info("event=crater_door agent={} cell={} walk={}", agent.alias(), target.toShortString(), nearest.toShortString());
        child = new Walk(nearest, 0.8);
        return true;
    }

    /** Firm ground in front of or behind a door, outside the house where it can be. A door is only seen
     * and clicked from there. The far side of a closed door is not reachable through it. */
    private BlockPos front(EntityPlayerMPFake p, BlockPos at, boolean through) {
        var facing = level.getBlockState(at).getValue(DoorBlock.FACING);
        var from = p.blockPosition();
        BlockPos best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (var side : List.of(facing, facing.getOpposite())) {
            if (!through && side.getStepX() * (from.getX() - at.getX()) + side.getStepZ() * (from.getZ() - at.getZ()) < 0) continue;
            for (int k = 1; k <= 2; k++) {
                var front = at.relative(side, k);
                if (!solid(front.below()) || !passable(front) || !passable(front.above()) || !Protection.permits(p, front)) continue;
                double cost = front.distSqr(from) + (tasks.claims().building(front) ? 100 : 0);
                if (cost < bestCost) {
                    best = front;
                    bestCost = cost;
                }
            }
        }
        return best;
    }

    private boolean toggle(EntityPlayerMPFake p, BlockPos at, boolean close) {
        var claims = tasks.claims();
        try {
            return claims.acquire(p, at, this) && claims.acquire(p, at.above(), this)
                    && level.getEntities(p, new AABB(at).expandTowards(0, 1, 0), e -> e.isAlive() && e.isPickable()).isEmpty()
                    && (DoorCheck.toggle(p, at, close, null) || panel(p, at, !close));
        } finally {
            claims.release(this);
        }
    }

    /** An open door is a thin panel at one side of its doorway. Aim at the panel's own faces,
     * nearest first, and click it as a player would. */
    private boolean panel(EntityPlayerMPFake p, BlockPos at, boolean open) {
        var state = level.getBlockState(at);
        if (!state.is(BlockTags.WOODEN_DOORS) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || state.getValue(DoorBlock.OPEN) == open) return false;
        var shape = state.getShape(level, at);
        if (shape.isEmpty()) return false;
        var box = shape.bounds().move(at);
        var center = box.getCenter();
        var eye = p.getEyePosition();
        var faces = new ArrayList<Vec3>();
        for (var side : Direction.Plane.HORIZONTAL)
            faces.add(center.add(side.getStepX() * box.getXsize() * .49, 0, side.getStepZ() * box.getZsize() * .49));
        faces.sort(Comparator.comparingDouble(eye::distanceToSqr));
        for (var point : faces) {
            var hit = Sight.aim(p, at, point);
            if (hit == null) continue;
            UseBlock.click(p, hit);
            var after = level.getBlockState(at);
            return after.is(state.getBlock()) && after.getValue(DoorBlock.OPEN) == open;
        }
        return false;
    }

    /** An empty hand, so the click opens the door and never places a block. */
    private boolean hand(EntityPlayerMPFake p) {
        if (p.getMainHandItem().isEmpty()) return true;
        int free = p.getInventory().getFreeSlot();
        return free >= 0 && Craft.select(p, free) && p.getMainHandItem().isEmpty();
    }

    private Outcome succeed(EntityPlayerMPFake p) {
        int left = 0;
        for (var pos : crater.cells.keySet()) if (!receipts.contains(pos)) left++;
        String materials = used.isEmpty() ? "nothing" : used.entrySet().stream()
                .map(e -> e.getValue() + " " + e.getKey().replace('_', ' ')).collect(Collectors.joining(", "));
        detail = "filled the " + hole() + " with " + materials
                + (left > 0 ? ", " + left + " cells left" : "");
        Olympus.LOG.info("event=crater_filled agent={} at={} placed={} materials={} left={} openings={} pockets={} receipts={} ticks={}",
                agent.alias(), crater.center.toShortString(), placed, materials.replace(", ", "+"), left, openings.size(),
                pockets.size(), receipts.size(), ticks);
        // A building's cells belong to its own repair. Openings stay open. A cell that only lacked material
        // keeps the crater for a later visit, after a backoff.
        wanting = crater.cells.keySet().stream().anyMatch(this::waiting);
        if (placed > 0) {
            crater.failures = 0;
            report(p, left == 0 ? "I filled the " + hole() + " with " + materials + "."
                    : !wanting ? "I patched the " + hole() + " with " + materials + ". A few blocks were out of reach."
                    : later.isEmpty() ? "I filled most of the " + hole() + " with " + materials + ". I'll finish it when I have more dirt."
                    : "I filled part of the " + hole() + " with " + materials + ". The rest has to wait for the builders.");
        }
        if (!wanting) Craters.settle(level, crater, left > 0 ? "partly filled" : "filled");
        else for (var pos : List.copyOf(crater.cells.keySet())) if (!waiting(pos)) Craters.leave(level, crater, pos);
        return Outcome.SUCCESS;
    }

    private void report(EntityPlayerMPFake p, String text) {
        var line = Component.literal("[" + agent.profileName() + "] " + text);
        for (var human : level.getServer().getPlayerList().getPlayers()) {
            if (human instanceof EntityPlayerMPFake || human.level() != level || !Olympus.canChat(human)
                    || human.distanceToSqr(p) > 32 * 32) continue;
            human.sendSystemMessage(line);
        }
        Olympus.LOG.info("event=crater_report agent={} text={}", agent.alias(), text);
    }

    private Outcome fail(String reason, String why) {
        stopped = why;
        return fail(reason);
    }

    private Outcome fail(String reason) {
        detail = reason;
        failed = true;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        return child == null ? detail : detail + ", " + child.detail();
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (p.containerMenu != p.inventoryMenu) return false;
        if (child != null) {
            if (!child.yieldForRetreat(p)) return false;
            child.stop(p);
            child = null;
        }
        pursued = null;
        pickupWait = 0;
        seeking = null;
        supplying = false;
        if (stage == Stage.FILL || stage == Stage.SUPPLY) stage = Stage.APPROACH;
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        tasks.claims().release(this);
        if (level != null) Craters.release(level, crater, worker, failed || wanting ? stopped : null);
    }
}
