package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Down from a natural tree crown or a giant mushroom, where a first join can put a player. Walk to a lower tread in view, or open one
 * leaf beside the footing by hand and step into the gap, until there is ground underfoot. On a protected spawn tree
 * nothing can be cut, so a healthy resident steps off the edge instead, five blocks onto ground in view, or up to nine
 * when that is all there is.
 * Over a longer drop it lays a few stones across to a slope or another floor in view at about the same height. On a tall
 * tree the trunk is the way: step into it, or stand on its end, and cut the log underfoot, one block at a time, down to the
 * ground.
 */
final class TreeDescent implements Skill {
    private static final int LIMIT = 2400, CUTS = 40, REACH = 5, SPAN = 9, LOGS = 40;
    private final Claims claims;
    private final Set<Cell> refused = new HashSet<>();
    private final Set<Cell> stood = new HashSet<>();
    private CanopyStep cut;
    private BlockPos cutFrom;
    private Walk step;
    private ShelfDescent leap;
    private SchematicBreak dig;
    private SchematicBreak vine;
    private BlockPos vineFrom;
    private BridgeReach stone;
    private Direction across;
    private BlockPos far;
    private final Set<BlockPos> leapt = new HashSet<>();
    private SchematicBreak chop;
    private BlockPos trunk;
    private boolean shaft, missed, bold;
    private int logs, level, swings;
    private final Set<BlockPos> branches = new HashSet<>();
    private final TreeRest rest;
    private Cell target;
    private int ticks, cuts, settled;
    private String detail = "climbing down from a tree";

    TreeDescent(Claims claims) {
        this.claims = claims;
        rest = new TreeRest(claims);
    }

    /** For whoever has found no other way: a fall of up to twelve blocks, with nearly full health. It costs nine of twenty. */
    TreeDescent bold() {
        bold = true;
        return this;
    }

    /** Standing where no ordinary walk leads down from: in a crown, or on the bare end of a trunk. */
    static boolean stranded(EntityPlayerMPFake p) { return crowned(p) || perched(p); }

    /** Standing on leaves that grew there, or on the cap of a giant mushroom. */
    static boolean crowned(EntityPlayerMPFake p) {
        if (!p.onGround() || p.level() != p.level().getServer().overworld()) return false;
        return crown(p.level().getBlockState(p.blockPosition().below()));
    }

    /**
     * On the end of a wild trunk with nothing but leaves or air on all four sides, down to the three blocks that an ordinary
     * step may go. Four looks, and only for somebody who stands on a log.
     */
    private static boolean perched(EntityPlayerMPFake p) {
        if (!p.onGround() || p.level() != p.level().getServer().overworld()) return false;
        var top = p.blockPosition().below();
        if (!Survey.trunk(p.level().getBlockState(top)) || Survey.joinery(p, top)) return false;
        var terrain = new NavigationTerrain(p, true);
        for (var side : Direction.Plane.HORIZONTAL) {
            var cell = new Cell(top.getX() + side.getStepX(), top.getZ() + side.getStepZ());
            if (terrain.at(cell).usable() && !terrain.leaves(cell)) return false;
        }
        return true;
    }

    private static boolean crown(BlockState state) {
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true) || cap(state);
    }

    private static boolean cap(BlockState state) {
        return state.is(Blocks.RED_MUSHROOM_BLOCK) || state.is(Blocks.BROWN_MUSHROOM_BLOCK);
    }

    @Override public String skillName() { return "descent"; }
    @Override public String detail() { return detail; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > LIMIT) return fail("found no way down from the tree");
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire()) return fail("lost footing in the tree");
        if (step != null) {
            var outcome = step.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            if (outcome == Outcome.FAILED) {
                refused.add(target);
                trace(p, "walk to " + target + " " + step.detail());
            }
            step.stop(p);
            step = null;
            settled = 0;
            return Outcome.RUNNING;
        }
        if (leap != null) {
            var outcome = leap.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            leap.stop(p);
            leapt.add(leap.landing());
            leap = null;
            settled = 0;
            return Outcome.RUNNING;
        }
        if (vine != null) {
            // Stop as soon as the vine is gone. Never follow drops off the lip.
            if (p.blockPosition().equals(vineFrom) && stranded(p) && clearable(p, vine.position())
                    && claims.tree(p, vine.position(), vine) && vine.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            vine.stop(p);
            vine = null;
            settled = 0;
            return Outcome.RUNNING; // Survey again. Only the ordinary walk can take the step.
        }
        if (dig != null) {
            // Falling ends the cut. The drop was measured against ground in view before the first swing.
            var outcome = p.onGround() ? dig.tick(p) : Outcome.SUCCESS;
            if (outcome == Outcome.RUNNING) return outcome;
            dig.stop(p);
            dig = null;
            settled = 0;
            if (outcome == Outcome.FAILED) return fail("found no way down from the tree");
            return Outcome.RUNNING;
        }
        if (chop != null) {
            // The log underfoot is gone as soon as the fall begins. Its wood lands in the pack or stays behind.
            var outcome = p.level().getBlockState(chop.position()).isAir() ? Outcome.SUCCESS : chop.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            chop.stop(p);
            settled = 0;
            if (outcome == Outcome.FAILED) {
                trace(p, "could not cut the trunk: " + chop.detail());
                // The first log often lands in the empty hand that cut it, which ends the next cut. That is worth another swing.
                if (!shaft && ++swings > 2) leaveTrunk();
            } else rest.cut(p, chop.position(), chop.broken());
            chop = null;
            return Outcome.RUNNING;
        }
        if (stone != null) {
            var outcome = stone.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            stone.stop(p);
            settled = 0;
            String told = stone.detail();
            stone = null;
            if (outcome == Outcome.FAILED) {
                trace(p, "could not lay a stone toward " + far.toShortString() + " from " + p.position() + ": " + told);
                return fail("found no way down from the tree");
            }
            return Outcome.RUNNING;
        }
        if (cut != null && cut.active()) {
            var outcome = cut.tick(p);
            if (outcome == Outcome.RUNNING) return outcome;
            cut.stop(p);
            if (outcome != Outcome.SUCCESS) trace(p, "cut stopped");
            if (outcome != Outcome.SUCCESS || cut.finishOpening(p, true)) return Outcome.RUNNING;
            var next = cut.landing(p, view(p));
            if (next != null) walk(p, next.cell(), next.y());
            else {
                missed = true;
                trace(p, "no landing beside the cut");
            }
            return Outcome.RUNNING;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.025) {
            settled = 0;
            return Outcome.RUNNING;
        }
        if (++settled < 3) return Outcome.RUNNING;
        if (across != null && onward(p)) return Outcome.RUNNING;
        if (trunk != null && downTrunk(p)) return Outcome.RUNNING;
        if (treetop(p)) {
            var top = p.blockPosition();
            if (look(p, top)) return Outcome.RUNNING;
            trace(p, "down the trunk underfoot");
            trunk = top;
            return Outcome.RUNNING;
        }
        if (!stranded(p)) {
            Olympus.LOG.info("event=tree_descent agent={} at={} cuts={} ticks={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), cuts, ticks);
            return Outcome.SUCCESS;
        }
        var here = p.blockPosition();
        stood.add(new Cell(here.getX(), here.getZ()));
        if (look(p, here)) return Outcome.RUNNING;
        // Down its trunk nobody falls more than a block. That takes longer than a leap, and costs no health.
        if (!bold && trunk(p, here)) return Outcome.RUNNING;
        leap = ShelfDescent.offCrown(p, leapt);
        if (leap != null) return Outcome.RUNNING;
        // Nothing can be cut on the protected ground around the spawn, and leaves are all there is up here. After a look
        // around, a longer drop onto ground in view is what a player would take.
        if (!Protection.permits(p, here.below()) && stood.size() >= 3 && plunge(p)) return Outcome.RUNNING;
        // A gap with no floor in reach below means a tall tree. Go for the trunk while there are leaves left to walk on.
        if (missed && trunk(p, here)) return Outcome.RUNNING;
        if (cuts++ >= CUTS) return fail("found no way down from the tree");
        if (cut == null || !here.equals(cutFrom)) {
            cut = new CanopyStep(claims);
            cutFrom = here;
        }
        // Away from the last heading each time, so one stubborn side is not tried forever.
        var bearing = Vec3.directionFromRotation(0, p.getYRot() + 90 * (cuts % 4));
        if (cut.begin(p, view(p), bearing) || cut.openSide(p, view(p))) return Outcome.RUNNING;
        if (aside(p, here)) return Outcome.RUNNING;
        if (vineFrom == null && !cap(p.level().getBlockState(here.below()))) {
            for (var side : Direction.Plane.HORIZONTAL) {
                var gap = here.relative(side);
                if (refused.contains(new Cell(gap.getX(), gap.getZ())) || !clearable(p, gap)) continue;
                var trim = new SchematicBreak(claims, gap).only(p.level().getBlockState(gap));
                if (!claims.tree(p, gap, trim)) continue;
                vineFrom = here;
                vine = trim;
                trace(p, "clearing vine over a visible tread at " + gap.toShortString());
                return Outcome.RUNNING;
            }
        }
        if (underfoot(p, here, 5) || trunk(p, here) || reach(p, here) || underfoot(p, here, 9) || bold && underfoot(p, here, 12) || plunge(p)) return Outcome.RUNNING;
        trace(p, "nothing to open or walk to, refused=" + refused.size() + " stood=" + stood.size());
        return fail("found no way down from the tree");
    }

    private boolean clearable(EntityPlayerMPFake p, BlockPos gap) {
        var perch = p.blockPosition().below();
        if (!Farm.ready(p) || p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) < 1
                || !permitted(p, perch) || claims.inUse(p, perch) || claims.harvesting(p, gap)
                || !vineTread(p.level(), gap, pos -> permitted(p, pos),
                        point -> Sight.ray(p, point, Sight.RANGE, ClipContext.Fluid.ANY))) return false;
        var space = new AABB(gap.below()).expandTowards(0, 2, 0);
        return !p.getBoundingBox().intersects(space) && p.level().noCollision(p, space)
                && p.level().getEntities(p, space, e -> e instanceof LivingEntity || e instanceof FallingBlockEntity).isEmpty();
    }

    private boolean permitted(EntityPlayerMPFake p, BlockPos pos) {
        // claims.tree checks the entire landing column, allowing only this cut's own lease.
        return Protection.permits(p, pos) && !claims.inYard(pos) && !claims.building(pos);
    }

    /** One side vine at shoulder height over a visible, independent one-step landing. */
    static boolean vineTread(BlockGetter level, BlockPos gap, Predicate<BlockPos> allowed,
                             Function<Vec3, BlockHitResult> ray) {
        var base = gap.below(2);
        for (int y = -2; y <= 1; y++) if (!allowed.test(gap.above(y))) return false;
        var floor = ray.apply(Vec3.atBottomCenterOf(gap.below()).add(0, -.01, 0));
        if (!Sight.hits(floor, base) || floor.getDirection() != Direction.UP) return false;
        var support = level.getBlockState(base);
        if (!(support.is(BlockTags.OVERWORLD_NATURAL_LOGS) || support.is(Blocks.DIRT)
                || support.is(Blocks.GRASS_BLOCK) || support.is(Blocks.STONE))
                || !support.getFluidState().isEmpty() || !support.isCollisionShapeFullBlock(level, base)) return false;
        for (var at : new BlockPos[]{gap.below(), gap.above()}) {
            var hit = ray.apply(Vec3.atCenterOf(at));
            if (hit == null || hit.getType() != HitResult.Type.MISS || !level.getBlockState(at).isAir()) return false;
        }
        // A side vine's thin outline usually misses a ray through the cell centre.
        for (var face : Direction.Plane.HORIZONTAL) {
            if (!Sight.hits(ray.apply(Vec3.atCenterOf(gap).add(face.getUnitVec3().scale(.48))), gap)) continue;
            var state = level.getBlockState(gap);
            return state.is(Blocks.VINE) && state.getFluidState().isEmpty() && state.getCollisionShape(level, gap).isEmpty();
        }
        return false;
    }

    private boolean plunge(EntityPlayerMPFake p) {
        leap = ShelfDescent.offCrown(p, leapt, 6, bold ? 12 : 9);
        return leap != null;
    }

    /**
     * Open the leaf underfoot and drop through, as a player would. Only where cutting is allowed, and only when ground in
     * view around the tree shows how far the fall is: at most five blocks, or nine with nearly full health when there
     * is no other way. Nine blocks cost six health. {@link #bold} allows twelve.
     */
    private boolean underfoot(EntityPlayerMPFake p, BlockPos here, int most) {
        if (!Protection.permits(p, here.below()) || claims.building(here.below()) || claims.inYard(here.below())) return false;
        int near = Integer.MAX_VALUE, ground = Integer.MAX_VALUE;
        for (int i = 0; i < 16; i++) for (int reach = 2; reach <= 7; reach++) {
            double turn = i * Math.PI / 8;
            var hit = Sight.ray(p, new Vec3(p.getX() + Math.cos(turn) * reach, here.getY() - most - 3, p.getZ() + Math.sin(turn) * reach));
            if (hit == null || hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.isInside()) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            if (!state.getFluidState().isEmpty()) return false;
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || cap(state) || !state.isCollisionShapeFullBlock(p.level(), hit.getBlockPos())) continue;
            int top = hit.getBlockPos().getY() + 1;
            ground = Math.min(ground, top);
            if (hit.getLocation().subtract(p.position()).horizontalDistance() <= 4) near = Math.min(near, top);
        }
        // On a slope the ground far off says little about the ground below.
        if (near != Integer.MAX_VALUE) ground = near;
        if (ground == Integer.MAX_VALUE || here.getY() - ground > most
                || here.getY() - ground > 3 && !ShelfDescent.fit(p, here.getY() - ground)
                || here.getY() - ground > 5 && p.getHealth() < 19) return false;
        trace(p, "opening the leaf underfoot, ground in view at " + ground);
        dig = new SchematicBreak(claims, here.below());
        return true;
    }

    /**
     * The nearest place on this crown beside a trunk: two logs above each other in view at body height. Whether a third one
     * carries them shows once those two are cut. A side branch has no three. The end of a trunk to step onto does as well.
     */
    private boolean trunk(EntityPlayerMPFake p, BlockPos here) {
        if (p.getHealth() < 14 || logs >= LOGS) return false;
        var terrain = view(p);
        var start = new Cell(here.getX(), here.getZ());
        Map<Cell, NavigationRoute.Surface> floors = new HashMap<>();
        floors.put(start, terrain.at(start));
        if (!floors.get(start).usable()) return false;
        var queue = new ArrayDeque<Cell>();
        queue.add(start);
        while (!queue.isEmpty() && floors.size() < 64) {
            var cell = queue.remove();
            var floor = floors.get(cell);
            var feet = new BlockPos(cell.x(), (int) Math.floor(floor.y() + 1e-4), cell.z());
            if (!cell.equals(start) && !branches.contains(feet) && Survey.trunk(p.level().getBlockState(feet.below()))
                    && log(p, feet.below()) && !Survey.joinery(p, feet.below())) {
                trunk = feet;
                trace(p, "onto the end of the trunk at " + feet.toShortString());
                walk(p, cell, floor.y());
                return true;
            }
            for (var side : Direction.Plane.HORIZONTAL) {
                var beside = feet.relative(side);
                if (!branches.contains(beside) && log(p, beside) && log(p, beside.above())
                        && Sight.sees(p, beside.above()) && Sight.sees(p, beside)) {
                    trunk = beside;
                    trace(p, "down the trunk at " + beside.toShortString());
                    if (!cell.equals(start)) walk(p, cell, floor.y());
                    return true;
                }
                var next = new Cell(cell.x() + side.getStepX(), cell.z() + side.getStepZ());
                if (floors.containsKey(next) || refused.contains(next)
                        || Math.max(Math.abs(next.x() - start.x()), Math.abs(next.z() - start.z())) > REACH) continue;
                var surface = terrain.at(next);
                floors.put(next, surface);
                if (surface.reachableFrom(floor, surface.y())) queue.add(next);
            }
        }
        return false;
    }

    private boolean log(EntityPlayerMPFake p, BlockPos pos) {
        return p.level().getBlockState(pos).is(BlockTags.LOGS) && Protection.permits(p, pos)
                && !claims.building(pos) && !claims.inYard(pos);
    }

    /**
     * On the end of a trunk, in its own crown or without one. That is no ground, although it is no leaf either. A post somebody
     * built is left alone, and so is a trunk that could not be cut before. Down a bare trunk each fall is one block and hurts
     * nobody, so it takes no health to begin.
     */
    private boolean treetop(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        var top = here.below();
        if (!Survey.trunk(p.level().getBlockState(top)) || !log(p, top) || branches.contains(here) || logs >= LOGS
                || Survey.joinery(p, top)) return false;
        if (perched(p)) return true;
        if (p.getHealth() < 14) return false;
        for (var side : Direction.Plane.HORIZONTAL) for (var beside : new BlockPos[]{here.relative(side), top.relative(side)})
            if (crown(p.level().getBlockState(beside)) && Sight.sees(p, beside)) return true;
        return false;
    }

    /** Open the trunk, step in, and cut the log underfoot as long as there is one. */
    private boolean downTrunk(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (here.getX() == trunk.getX() && here.getZ() == trunk.getZ()) {
            if (!shaft || here.getY() < level) {
                level = here.getY();
                logs++;
                swings = 0;
                // Bare hands take four seconds for a log. Every one of them is a way down, so the clock waits.
                ticks = Math.min(ticks, LIMIT - 600);
            }
            shaft = true;
            if (log(p, here.below()) && logs < LOGS && ++swings <= 5) {
                chop = new SchematicBreak(claims, here.below());
                return true;
            }
            trace(p, "out of the trunk after " + logs + " logs");
        } else if (!shaft && here.getY() == trunk.getY() && here.distManhattan(trunk) == 1) {
            for (var cell : new BlockPos[]{trunk.above(), trunk}) if (log(p, cell)) {
                chop = new SchematicBreak(claims, cell);
                return true;
            }
            if (log(p, trunk.below()) && !refused.contains(new Cell(trunk.getX(), trunk.getZ()))) {
                walk(p, new Cell(trunk.getX(), trunk.getZ()), trunk.getY());
                return true;
            }
        }
        leaveTrunk();
        return false;
    }

    private void leaveTrunk() {
        if (trunk != null) branches.add(trunk);
        trunk = null;
        shaft = false;
        swings = 0;
    }

    /** A floor straight across open air in view, level with this one or up to three lower, and the stones to get there. */
    private boolean reach(EntityPlayerMPFake p, BlockPos here) {
        String material = NightHole.material(p);
        if (material == null || p.isCrouching()) return false;
        int stones = p.getInventory().getNonEquipmentItems().stream()
                .filter(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals(material))
                .mapToInt(net.minecraft.world.item.ItemStack::getCount).sum();
        int best = Integer.MAX_VALUE;
        for (var side : Direction.Plane.HORIZONTAL) for (int far = 1; far <= SPAN && far < best; far++) {
            var cell = here.relative(side, far);
            if (!open(p, cell) || !open(p, cell.above())) break;
            BlockPos floor = null;
            for (int drop = 1; drop <= 4 && floor == null; drop++) {
                var ground = cell.below(drop);
                var state = p.level().getBlockState(ground);
                if (state.isAir() || state.getFluidState().isEmpty()
                        && state.getCollisionShape(p.level(), ground).isEmpty()) continue;
                var hit = Sight.ray(p, Vec3.atCenterOf(ground).add(0, 0.499, 0));
                if (!Sight.hits(hit, ground) && !Sight.hits(hit, ground.above())
                        || !state.getFluidState().isEmpty() || state.is(BlockTags.LEAVES) || cap(state)
                        || !state.isCollisionShapeFullBlock(p.level(), ground)) break;
                floor = ground.above();
            }
            if (floor != null && far - 1 <= stones) {
                best = far;
                across = side;
                this.far = floor;
            }
            var under = cell.below();
            if (!p.level().getBlockState(under).isAir() || !Protection.permits(p, under)
                    || claims.building(under) || claims.inYard(under)) break;
        }
        if (across == null) return false;
        trace(p, "laying stones across to " + far.toShortString());
        return true;
    }

    private static boolean open(EntityPlayerMPFake p, BlockPos pos) {
        var hit = Sight.ray(p, Vec3.atCenterOf(pos));
        return hit != null && hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS && p.level().getBlockState(pos).isAir();
    }

    /** The next stone, or the next step along the stones laid so far. False once the far side is reached. */
    private boolean onward(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (here.getX() == far.getX() && here.getZ() == far.getZ()) {
            across = null;
            return false;
        }
        var next = here.relative(across);
        boolean last = next.getX() == far.getX() && next.getZ() == far.getZ();
        if (last || !p.level().getBlockState(next.below()).isAir()) {
            if (refused.contains(new Cell(next.getX(), next.getZ()))) {
                across = null;
                return false;
            }
            walk(p, new Cell(next.getX(), next.getZ()), last ? far.getY() : here.getY());
            return true;
        }
        String material = NightHole.material(p);
        if (material == null) {
            across = null;
            return false;
        }
        // The last stone was set from its near edge. Stand in the middle of it before the next one.
        if (Vec3.atBottomCenterOf(here).subtract(p.position()).horizontalDistance() > 0.2) {
            if (refused.contains(new Cell(here.getX(), here.getZ()))) {
                across = null;
                return false;
            }
            target = new Cell(here.getX(), here.getZ());
            step = new Walk(here, 0.17).surfaceTrip(here);
            return true;
        }
        stone = new BridgeReach(claims, next.below(), across, material);
        if (p.level().getBlockState(here.below()).is(BlockTags.LEAVES)) stone.offLeaf();
        return true;
    }

    private static NavigationTerrain view(EntityPlayerMPFake p) { return new NavigationTerrain(p, true).surfaceTrip(); }

    /** The nearest lower tread that can be walked to over the crown. Ground beats another leaf. */
    private boolean look(EntityPlayerMPFake p, BlockPos here) {
        return search(p, here, true);
    }

    /** Another place on the same crown, to open the leaves from a different side. */
    private boolean aside(EntityPlayerMPFake p, BlockPos here) {
        return search(p, here, false);
    }

    private boolean search(EntityPlayerMPFake p, BlockPos here, boolean lower) {
        var terrain = view(p);
        var start = new Cell(here.getX(), here.getZ());
        Map<Cell, NavigationRoute.Surface> floors = new HashMap<>();
        floors.put(start, terrain.at(start));
        if (!floors.get(start).usable()) return false;
        var queue = new ArrayDeque<Cell>();
        queue.add(start);
        Cell best = null;
        double height = p.getY() - 0.9;
        boolean leaf = true;
        while (!queue.isEmpty() && floors.size() < 64) {
            var cell = queue.remove();
            var floor = floors.get(cell);
            for (var side : Direction.Plane.HORIZONTAL) {
                var next = new Cell(cell.x() + side.getStepX(), cell.z() + side.getStepZ());
                if (floors.containsKey(next) || refused.contains(next)
                        || Math.max(Math.abs(next.x() - start.x()), Math.abs(next.z() - start.z())) > REACH) continue;
                var surface = terrain.at(next);
                floors.put(next, surface);
                if (!surface.reachableFrom(floor, surface.y())) continue;
                if (lower) {
                    boolean leaves = terrain.leaves(next);
                    if (surface.y() <= height && (best == null || leaf && !leaves)) {
                        best = next;
                        leaf = leaves;
                        if (!leaves) queue.clear();
                    }
                    if (best != null) continue;
                } else if (!stood.contains(next)) best = next;
                queue.add(next);
            }
        }
        if (best == null) return false;
        walk(p, best, floors.get(best).y());
        return true;
    }

    private void walk(EntityPlayerMPFake p, Cell cell, double y) {
        target = cell;
        step = new Walk(new BlockPos(cell.x(), (int) Math.floor(y + 1e-4), cell.z()), 0.28).surfaceTrip(p.blockPosition());
    }

    private void trace(EntityPlayerMPFake p, String what) {
        Olympus.LOG.info("event=tree_descent_step agent={} at={} cuts={} what=\"{}\"", p.getScoreboardName(),
                p.blockPosition().toShortString(), cuts, what);
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        halt(p);
        return true;
    }

    /** Whoever cut a trunk to get down comes back for the rest of the tree. */
    @Override public void stop(EntityPlayerMPFake p) {
        halt(p);
        rest.handOn(p);
    }

    private void halt(EntityPlayerMPFake p) {
        if (step != null) step.stop(p);
        if (cut != null) cut.stop(p);
        if (leap != null) leap.stop(p);
        if (dig != null) dig.stop(p);
        if (vine != null) vine.stop(p);
        vine = null;
        if (stone != null) stone.stop(p);
        if (chop != null) chop.stop(p);
        chop = null;
        stone = null;
        step = null;
        leap = null;
        dig = null;
        cut = null;
        settled = 0;
    }
}
